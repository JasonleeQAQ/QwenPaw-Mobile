package local.jason.qwenpaw

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import local.jason.qwenpaw.core.Json
import local.jason.qwenpaw.core.MemoryKeyValues
import local.jason.qwenpaw.core.Preferences
import local.jason.qwenpaw.model.*
import local.jason.qwenpaw.net.*
import local.jason.qwenpaw.state.*
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okio.BufferedSink
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** 断线续接：对着本机假服务器跑真实的网络层和会话状态机。 */
class ReconnectTests {
    private val server = MockWebServer()
    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + main)
    private val prefs = Preferences(MemoryKeyValues())

    @Volatile private var running = false
    private val sent = CopyOnWriteArrayList<Json>()
    private val reattached = CopyOnWriteArrayList<Json>()
    @Volatile private var history = """{"messages":[],"has_more":false}"""
    @Volatile private var onSend: () -> MockResponse = { stream() }
    @Volatile private var onReattach: (Int) -> MockResponse = { stream() }

    private fun stream(vararg events: String) = MockResponse.Builder().addHeader("Content-Type", "text/event-stream").body(events.joinToString("") { "data: $it\n\n" }).build()
    private fun json(s: String, code: Int = 200) = MockResponse.Builder().code(code).body(s).build()

    private val created = """{"object":"response","status":"in_progress","metadata":{"turn_id":"t1"}}"""
    private val message = """{"object":"message","id":"m1","type":"message","role":"assistant","status":"in_progress","content":[]}"""
    private fun delta(t: String) = """{"object":"content","type":"text","delta":true,"msg_id":"m1","text":"$t"}"""
    private val completed = """{"object":"response","status":"completed","metadata":{"turn_id":"t1"}}"""

    @Before fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                return when {
                    path.endsWith("/chats") && request.method == "POST" -> json("""{"id":"c","session_id":"s","channel":"console","name":"n"}""")
                    path.endsWith("/status") -> json("""{"status":"${if (running) "running" else "idle"}"}""")
                    path.endsWith("/messages") -> json(history)
                    path.endsWith("/stop") -> { running = false; json("{}") }
                    path.endsWith("/console/chat") -> {
                        val body = Json.parse(request.body!!.utf8())
                        if (body["reconnect"]?.bool == true) { reattached += body; onReattach(reattached.size) } else { sent += body; onSend() }
                    }
                    else -> json("{}", 404)
                }
            }
        }
        server.start()
        Conversation.overflowPoll = 50
    }

    @After fun tearDown() { scope.cancel(); server.close(); main.close(); Conversation.overflowPoll = 5000 }

    private val host = object : ConversationHost {
        override fun conversationCreated(c: Conversation, chat: Chat) = Unit
        override fun conversationStarted(c: Conversation) = Unit
        override fun conversationSettled(c: Conversation) = Unit
    }

    private fun conversation(chat: Chat? = null) = Conversation(ApiClient(server.url("/"), "t") {}, host, prefs, "a", chat, scope)

    private fun run(c: Conversation, text: String = "你好", during: suspend (Conversation) -> Unit = {}) = runBlocking {
        withContext(main) { c.draft = text; assertTrue(c.canSend); c.send() }
        during(c)
        until(c) { !it.isBusy }
    }

    private suspend fun until(c: Conversation, what: (Conversation) -> Boolean) =
        withTimeout(15_000) { while (!withContext(main) { what(c) }) delay(20) }

    private fun saved(client: String?, answer: String) =
        """{"messages":[{"id":"h1","role":"user","content":[{"type":"text","text":"你好"}],"metadata":{"qwenpaw_transcript_position":{"turn_id":"t1"},"metadata":{"qwenpaw_client_message_id":"$client"}}},""" +
            """{"id":"h2","role":"assistant","content":[{"type":"text","text":"$answer"}],"metadata":{"qwenpaw_transcript_position":{"turn_id":"t1"}}}],"has_more":false}"""

    private fun users(c: Conversation) = (c.historyItems + c.liveItems).mapNotNull { (it.body as? ChatItem.Body.User)?.text }
    private fun answers(c: Conversation) = (c.historyItems + c.liveItems).mapNotNull { (it.body as? ChatItem.Body.Assistant)?.source }

    @Test fun plainTurn() {
        onSend = { stream(created, message, delta("好"), delta("的"), completed) }
        val c = conversation()
        run(c)
        assertEquals(listOf("你好"), users(c))
        assertEquals(listOf("好的"), answers(c))
        assertEquals(0, reattached.size)
    }

    /** 流被切断 → 用 reconnect 接回，消息只发一次，内容不重复。 */
    @Test fun cutStreamReattachesWithoutResending() {
        onSend = { running = true; stream(created, message, delta("前半")) }
        onReattach = {
            history = saved(sent[0]["input"]?.array?.get(0)?.get("metadata")?.get("qwenpaw_client_message_id")?.string, "前半后半")
            stream(created, message, delta("前半"), """{"type":"replay_end"}""", delta("后半"), completed)
        }
        val c = conversation()
        run(c)
        assertEquals(1, sent.size)
        assertEquals(1, reattached.size)
        assertNull(reattached[0]["input"])
        assertEquals("s", reattached[0]["session_id"]?.string)
        assertEquals(listOf("你好"), users(c))
        assertEquals(listOf("前半后半"), answers(c))
        assertNull(c.alert)
    }

    /** 请求送达但响应丢失：绝不重发，由历史确认已送达。 */
    @Test fun lostResponseIsNeverResent() {
        onSend = {
            history = saved(sent[0]["input"]?.array?.get(0)?.get("metadata")?.get("qwenpaw_client_message_id")?.string, "答")
            MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build()
        }
        val c = conversation()
        run(c)
        assertEquals(1, sent.size)
        assertEquals(listOf("你好"), users(c))
        assertEquals("", c.draft)
    }

    /** 明确没有送达：气泡撤回，文字放回输入框。 */
    @Test fun undeliveredMessageReturnsToComposer() {
        onSend = { MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build() }
        val c = conversation()
        run(c)
        assertEquals(1, sent.size)
        assertEquals(emptyList<String>(), users(c))
        assertEquals("你好", c.draft)
        assertTrue(c.alert!!.contains("未送达"))
    }

    @Test fun rejectedMessageReturnsToComposer() {
        onSend = { json("""{"detail":"bad"}""", 422) }
        val c = conversation()
        run(c)
        assertEquals("你好", c.draft)
        assertEquals("bad（422）", c.alert)
    }

    /** 反复要求重连时，不能无限快速重试：有限次后改为明确提示并等待结束。 */
    @Test fun repeatedOverflowStopsReplaying() {
        val overflow = """{"type":"reconnect_required","reason":"buffer_overflow"}"""
        onSend = { running = true; stream(created, message, delta("前"), overflow) }
        onReattach = { stream(overflow) }
        val c = conversation()
        run(c) {
            until(it) { c -> c.phase == Conversation.Phase.Overflowed }
            val n = reattached.size
            delay(500)
            assertEquals(n, reattached.size)
            assertEquals(Conversation.OVERFLOW_LIMIT - 1, n)
            history = saved(null, "完整结果")
            running = false
        }
        assertEquals(1, sent.size)
        assertEquals(listOf("完整结果"), answers(c))
    }

    /** 偶尔一次溢出照常接回。 */
    @Test fun singleOverflowReattaches() {
        onSend = { running = true; stream(created, """{"type":"reconnect_required"}""") }
        onReattach = { history = saved(null, "好"); stream(created, message, delta("好"), completed) }
        val c = conversation()
        run(c)
        assertEquals(1, reattached.size)
        assertEquals(listOf("好"), answers(c))
    }

    /** 回到前台：丢弃僵死的连接并接回，不重发。 */
    @Test fun nudgeDropsStalledStream() {
        val release = CountDownLatch(1)
        onSend = {
            running = true
            // 发出一半后不再有任何数据，连接也不关闭。
            MockResponse.Builder().addHeader("Content-Type", "text/event-stream").body(object : MockResponseBody {
                override val contentLength = -1L
                override fun writeTo(sink: BufferedSink) {
                    sink.writeUtf8("data: $created\n\ndata: $message\n\ndata: ${delta("前")}\n\n").flush()
                    release.await(20, TimeUnit.SECONDS)
                }
            }).build()
        }
        onReattach = { history = saved(null, "前后"); stream(created, message, delta("前后"), completed) }
        val c = conversation()
        run(c) {
            until(it) { c -> c.liveItems.isNotEmpty() }
            withContext(main) { it.nudge() }
        }
        release.countDown()
        assertEquals(1, sent.size)
        assertEquals(1, reattached.size)
        assertEquals(listOf("前后"), answers(c))
    }

    @Test fun openingRunningChatReattaches() {
        running = true
        history = """{"messages":[{"id":"h1","role":"user","content":[{"type":"text","text":"你好"}]}],"has_more":false}"""
        onReattach = { history = saved(null, "完成"); stream(created, message, delta("完成"), completed) }
        val c = conversation(Chat.of(Json.obj("id" to "c", "session_id" to "s"))!!)
        runBlocking { withContext(main) { c.open() }; until(c) { !it.isBusy && answers(it) == listOf("完成") } }
        assertEquals(0, sent.size)
    }

    /** 刷新只取到最近几轮：能衔接时保留已显示的旧消息和原来的游标，不能衔接时以服务端为准。 */
    @Test fun refreshKeepsEarlierMessages() = runBlocking {
        fun page(ids: IntRange, before: String?) = """{"messages":[${ids.joinToString(",") { """{"id":"u$it","role":"user","content":[{"type":"text","text":"问$it"}]}""" }}],"has_more":${before != null},"next_before":${before?.let { "\"$it\"" }}}"""
        val chat = Chat.of(Json.parse("""{"id":"c","session_id":"s","channel":"console","name":"n"}"""))!!
        val c = conversation(chat)
        history = page(1..3, "p1"); withContext(main) { c.open() }
        history = page(3..5, "p3"); withContext(main) { c.open() }
        assertEquals((1..5).map { "问$it" }, users(c))
        assertTrue(c.hasMore)
        history = page(-1..0, null); withContext(main) { c.loadOlder() }
        assertEquals((-1..5).map { "问$it" }, users(c))
        assertFalse(c.hasMore)
        history = page(8..9, "p8"); withContext(main) { c.open() }
        assertEquals(listOf("问8", "问9"), users(c))
        assertTrue(c.hasMore)
    }

    /** Token 只能出现在请求头里；跨站重定向不跟随。 */
    @Test fun foreignRedirectIsNotFollowed() {
        val other = MockWebServer().apply { start() }
        onSend = { MockResponse.Builder().code(307).addHeader("Location", other.url("/steal")).build() }
        val c = conversation()
        run(c)
        assertEquals(0, other.requestCount)
        assertEquals("你好", c.draft)
        other.close()
    }
}
