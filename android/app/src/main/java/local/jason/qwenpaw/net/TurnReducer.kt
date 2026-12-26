package local.jason.qwenpaw.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import local.jason.qwenpaw.core.Json
import local.jason.qwenpaw.model.ChatItem
import local.jason.qwenpaw.model.ChatItemBuilder
import local.jason.qwenpaw.model.ContextUsage
import local.jason.qwenpaw.model.WireContent
import local.jason.qwenpaw.model.WireMessage
import java.io.IOException

/** 把一轮对话的事件流还原为消息列表。语义与服务端 `replay_message_state` 相同，因此实时流、回放和历史三者结果一致。 */
class TurnReducer {
    sealed interface Outcome {
        data object Completed : Outcome
        data class Failed(val text: String) : Outcome
        data object Cancelled : Outcome
    }

    private val list = ArrayList<WireMessage>()
    private val index = HashMap<String, Int>()
    val messages: List<WireMessage> get() = list.toList()
    var turnID: String? = null; private set
    var usage: ContextUsage? = null; private set
    var outcome: Outcome? = null; private set

    fun apply(event: StreamEvent) {
        when (event) {
            is StreamEvent.Response -> {
                event.turnID?.let { turnID = it }
                event.output.filter { it.role != "user" }.forEach(::upsert)
                when (event.status) {
                    "completed" -> outcome = Outcome.Completed
                    "failed" -> outcome = Outcome.Failed(event.error ?: "任务执行失败")
                    "cancelled" -> outcome = Outcome.Cancelled
                }
            }
            is StreamEvent.Message -> upsert(event.message)
            is StreamEvent.Content -> locate(event.messageID, event.content)?.let { if (event.delta) append(event.content, it) else replace(event.content, it) }
            is StreamEvent.Usage -> event.usage?.let { usage = it }
            is StreamEvent.StreamError -> outcome = Outcome.Failed(event.text)
            StreamEvent.ReplayEnd, StreamEvent.Overflow, StreamEvent.Ignored -> Unit
        }
    }

    private fun upsert(m: WireMessage) {
        val i = index[m.id]
        if (i == null) { index[m.id] = list.size; list += m; return }
        // 空 content 的状态更新不能抹掉已收到的正文。
        list[i] = m.copy(content = m.content.ifEmpty { list[i].content }, turnID = m.turnID ?: list[i].turnID)
    }

    /** 工具收尾快照可能不带 msg_id，此时按 call_id 和消息类别归位。 */
    private fun locate(id: String?, c: WireContent): Int? {
        if (id != null) return index[id]
        val call = c.data?.get("call_id")?.string ?: return null
        val isOutput = c.data["output"] != null
        return list.indexOfLast { it.callID == call && if (isOutput) it.isToolOutput else it.isToolCall }.takeIf { it >= 0 }
    }

    private fun setLast(i: Int, c: WireContent) { list[i] = list[i].copy(content = list[i].content.dropLast(1) + c) }

    private fun append(c: WireContent, i: Int) {
        val last = list[i].content.lastOrNull()
        if (last == null || !last.open || last.type != c.type) { list[i] = list[i].copy(content = list[i].content + c); return }
        if (c.type == "data") {
            val old = last.data?.obj
            val new = c.data?.obj
            if (!list[i].isToolCall || old == null || new == null) { setLast(i, last.copy(data = c.data)); return }
            val merged = LinkedHashMap(old)
            for ((k, v) in new) {
                val a = old[k]?.string
                if (k == "arguments" && a != null && v.string != null) merged[k] = Json.Str(a + v.string)
                else if (v != Json.Null && v != Json.Str("")) merged[k] = v
            }
            setLast(i, last.copy(data = Json.Obj(merged)))
        } else if (c.text != null) setLast(i, last.copy(text = (last.text ?: "") + c.text))
    }

    private fun replace(c: WireContent, i: Int) {
        if (list[i].content.lastOrNull()?.type == c.type) setLast(i, c) else list[i] = list[i].copy(content = list[i].content + c)
    }
}

class TurnSnapshot(val messages: List<WireMessage>, val items: List<ChatItem>, val turnID: String?, val usage: ContextUsage?, val outcome: TurnReducer.Outcome?)

sealed interface StreamEnd {
    data class Terminal(val outcome: TurnReducer.Outcome) : StreamEnd
    data object Interrupted : StreamEnd
    data object Overflow : StreamEnd
    data class Failed(val text: String) : StreamEnd
}

/** [receivedAny] 为 false 表示服务端返回了空流（任务已结束）。 */
class StreamResult(val end: StreamEnd, val receivedAny: Boolean)

/** 在后台解码、归并并生成界面数据，最多约每 50 毫秒提交一次。 */
class TurnPump(private val emit: suspend (TurnSnapshot) -> Unit) {
    private val reducer = TurnReducer()
    private val cache = ChatItemBuilder.Cache()

    /** 读完一条流。返回时最后一次快照已提交到界面。协程取消时立即断开连接。 */
    suspend fun run(stream: EventStream): StreamResult = coroutineScope {
        val dirty = Channel<Unit>(Channel.CONFLATED)
        val publisher = launch(Dispatchers.Default) { for (x in dirty) { emit(snapshot()); delay(50) } }
        val closer = launch { try { awaitCancellation() } finally { stream.close() } }
        var end: StreamEnd? = null
        var any = false
        withContext(Dispatchers.IO) {
            val parser = SseParser()
            val buffer = ByteArray(8192)
            try {
                read@ while (true) {
                    val n = stream.source.read(buffer)
                    if (n < 0) { parser.finish()?.let { any = true; if (end == null) end = ingest(it) }; break }
                    for (k in 0 until n) {
                        val data = parser.feed(buffer[k]) ?: continue
                        any = true
                        val e = ingest(data)
                        dirty.trySend(Unit)
                        if (end != null || e == null) continue
                        end = e
                        if (e !is StreamEnd.Terminal) break@read
                        // 终态之后服务端还会补发一次用量，随后关闭连接；最多再等 2 秒。
                        this@coroutineScope.launch(Dispatchers.Default) { delay(2000); stream.close() }.also { late = it }
                    }
                }
            } catch (_: IOException) {}
        }
        late?.cancel()
        publisher.cancelAndJoin()
        emit(snapshot())
        closer.cancel()
        StreamResult(end ?: StreamEnd.Interrupted, any)
    }
    private var late: kotlinx.coroutines.Job? = null

    private fun ingest(data: String): StreamEnd? = when (val event = StreamEvent.decode(data)) {
        StreamEvent.Ignored, StreamEvent.ReplayEnd -> null
        StreamEvent.Overflow -> StreamEnd.Overflow
        is StreamEvent.StreamError -> StreamEnd.Failed(event.text)
        else -> synchronized(reducer) { reducer.apply(event); reducer.outcome?.let(StreamEnd::Terminal) }
    }

    private fun snapshot(): TurnSnapshot {
        val r = reducer
        val (messages, turn, usage, outcome) = synchronized(r) { Frame(r.messages, r.turnID, r.usage, r.outcome) }
        return TurnSnapshot(messages, synchronized(cache) { ChatItemBuilder.build(messages, outcome == null, cache) }, turn, usage, outcome)
    }
    private data class Frame(val messages: List<WireMessage>, val turn: String?, val usage: ContextUsage?, val outcome: TurnReducer.Outcome?)
}
