package local.jason.qwenpaw.state

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import local.jason.qwenpaw.core.Preferences
import local.jason.qwenpaw.model.*
import local.jason.qwenpaw.net.*
import java.util.UUID

/** 会话状态变化时通知工作区刷新列表与轮询。 */
interface ConversationHost {
    fun conversationCreated(c: Conversation, chat: Chat)
    fun conversationStarted(c: Conversation)
    fun conversationSettled(c: Conversation)
}

/** 一个会话的全部状态，只在主线程访问。切换到别的会话后对象仍保留，各自的流互不影响。 */
class Conversation(
    private val api: ApiClient, private val host: ConversationHost, private val prefs: Preferences,
    val agentID: String, chat: Chat?, private val scope: CoroutineScope,
) {
    sealed interface Phase {
        data object Idle : Phase
        data object Sending : Phase
        data object Streaming : Phase
        data object Stopping : Phase
        data class Reconnecting(val attempt: Int) : Phase
        /** 输出超出服务端回放上限，只能等任务结束后读取历史。 */
        data object Overflowed : Phase
    }
    sealed interface Loading { data object None : Loading; data object Busy : Loading; data class Failed(val reason: String) : Loading }

    data class Upload(val id: String, val name: String, val kind: Attachment.Kind, val state: State, val preview: ByteArray? = null) {
        sealed interface State { data object Uploading : State; data class Ready(val file: Attachment) : State; data class Failed(val why: String) : State }
        override fun equals(other: Any?) = other is Upload && id == other.id && name == other.name && kind == other.kind && state == other.state && preview === other.preview
        override fun hashCode() = id.hashCode()
    }

    val key: String = UUID.randomUUID().toString()
    var chat by mutableStateOf(chat); private set
    var phase by mutableStateOf<Phase>(Phase.Idle); private set
    var loading by mutableStateOf<Loading>(Loading.None); private set
    var loadingOlder by mutableStateOf(false); private set
    var hasMore by mutableStateOf(false); private set
    var historyItems by mutableStateOf(emptyList<ChatItem>()); private set
    var liveItems by mutableStateOf(emptyList<ChatItem>()); private set
    var usage by mutableStateOf<ContextUsage?>(null); private set
    /** 上一轮的结果提示（失败、已停止）。 */
    var notice by mutableStateOf<String?>(null); private set
    var alert by mutableStateOf<String?>(null)

    val input = TextFieldState(prefs.draft(chat?.id ?: "new.$agentID"))
    val uploads = mutableStateListOf<Upload>()
    var pendingModel by mutableStateOf<ModelSlot?>(null)
    var pendingThinking by mutableStateOf<String?>(null)
    /** 当前模型支持的思考强度与取值，输入框展开时读取。 */
    var thinking by mutableStateOf<ThinkingInfo?>(null)

    private var history = listOf<WireMessage>()
    private var live = listOf<WireMessage>()
    private var liveTurnID: String? = null
    private var nextBefore: String? = null
    private var loaded = false
    private var runJob: Job? = null
    private var streamJob: Deferred<StreamResult>? = null
    private var backoff: Job? = null
    private var generation = 0
    private var renderToken = 0

    var draft: String
        get() = input.text.toString()
        set(v) = input.setTextAndPlaceCursorAtEnd(v)
    private val draftKey get() = chat?.id ?: "new.$agentID"
    fun saveDraft() = prefs.setDraft(draft, draftKey)

    val isBusy get() = phase != Phase.Idle
    val isWritable get() = chat?.isWritable ?: true
    val isEmpty get() = historyItems.isEmpty() && liveItems.isEmpty()
    val canSend get() = !isBusy && isWritable && loading == Loading.None && uploads.all { it.state is Upload.State.Ready } &&
        (input.text.isNotBlank() || uploads.isNotEmpty())

    fun update(new: Chat) { if (chat?.id == new.id) chat = new }

    // MARK: 历史

    suspend fun open() {
        val chat = chat ?: return
        if (loading == Loading.Busy || runJob != null) return
        // 已加载过的会话静默刷新：其他设备可能追加了内容。
        if (!loaded) loading = Loading.Busy
        try {
            val running = api.isRunning(agentID, chat.id)
            if (runJob == null) {
                if (!loaded || !running) reloadHistory()
                if (running && runJob == null) recover()
            }
            loading = Loading.None
        } catch (e: ApiError) {
            loading = if (loaded) Loading.None else Loading.Failed(e.userMessage)
        } catch (e: CancellationException) { loading = Loading.None; throw e }
    }

    /** 以服务端历史为准重建内容，同时清空本轮的流式内容。 */
    private suspend fun reloadHistory() {
        val chat = chat ?: return
        val page = api.history(agentID, chat.id)
        // 只取到最近几轮。与已显示的内容能衔接时保留更早的部分，否则刚看过的旧消息会消失、画面会跳。
        val joint = page.messages.firstOrNull()?.let { first -> history.indexOfFirst { it.id == first.id } } ?: -1
        val keep = joint > 0
        history = if (keep) history.take(joint) + page.messages else page.messages
        if (!keep) nextBefore = page.nextBefore
        live = emptyList()
        liveTurnID = null
        usage = history.asReversed().firstNotNullOfOrNull { it.usage } ?: usage
        render(history)?.let { historyItems = it }
        liveItems = emptyList()
        if (!keep) hasMore = page.hasMore
        loaded = true
    }

    suspend fun loadOlder() {
        val chat = chat ?: return
        val cursor = nextBefore ?: return
        if (!hasMore || loadingOlder || isBusy) return
        loadingOlder = true
        try {
            val page = api.history(agentID, chat.id, cursor)
            if (cursor != nextBefore) return // 期间历史已被整体刷新
            val known = history.mapTo(HashSet()) { it.id }
            history = page.messages.filter { it.id !in known } + history
            nextBefore = page.nextBefore
            render(history)?.let { historyItems = it }
            hasMore = page.hasMore
        } catch (e: ApiError) { alert = e.userMessage } finally { loadingOlder = false }
    }

    /** 后台生成界面数据；被更新的请求取代时返回 null。 */
    private suspend fun render(messages: List<WireMessage>): List<ChatItem>? {
        val token = ++renderToken
        val items = withContext(Dispatchers.Default) { ChatItemBuilder.build(messages, false) }
        return items.takeIf { token == renderToken }
    }

    // MARK: 发送

    fun send() {
        if (!canSend || runJob != null) return
        val text = draft.trim()
        val saved = uploads.toList()
        val files = saved.mapNotNull { (it.state as? Upload.State.Ready)?.file }
        notice = null
        phase = Phase.Sending
        draft = ""
        saveDraft()
        uploads.clear()
        launchRun { perform(text, files, saved) }
    }

    private fun launchRun(block: suspend () -> Unit) {
        runJob = scope.launch {
            block()
            runJob = null
            phase = Phase.Idle
            host.conversationSettled(this@Conversation)
        }
    }

    private suspend fun perform(text: String, files: List<Attachment>, saved: List<Upload>) {
        fun restore(error: ApiError) {
            if (draft.isEmpty()) draft = text
            if (uploads.isEmpty()) uploads.addAll(saved)
            saveDraft()
            alert = error.userMessage
        }

        val clientID = UUID.randomUUID().toString()
        commitLive()
        val local = WireMessage(clientID, role = "user", content = localContent(text, files), clientID = clientID)
        history = history + local
        historyItems = historyItems + ChatItemBuilder.build(listOf(local), false)

        try {
            prepareChat(text.ifEmpty { files.firstOrNull()?.name ?: "附件" })
        } catch (e: ApiError) {
            removeLocal(clientID)
            restore(e)
            return
        }
        val chat = chat ?: return
        loaded = true
        host.conversationStarted(this)

        val body = chatBody(SessionRef(chat), text, files, clientID, prefs.approvalLevel(chat.id))
        try {
            finish(stream { api.startTurn(agentID, body) })
        } catch (e: ApiError) {
            if (!e.isAmbiguous) {
                // 服务端明确没有接收：撤回本地气泡，内容还给输入框。
                removeLocal(clientID)
                restore(e)
                if (e is ApiError.Conflict) {
                    alert = "该会话已有任务在运行，消息未发送，已放回输入框"
                    recoverLoop()
                }
                return
            }
            // 不确定是否送达：绝不重发，由服务端状态和历史判断。
            recoverLoop()
            currentCoroutineContext().ensureActive()
            val delivered = history.any { it.clientID == clientID && it.id != clientID } ||
                history.lastOrNull { it.role == "user" }?.let { m -> m.id != clientID && m.content.mapNotNull { it.text }.joinToString("") == text } == true
            if (!delivered) {
                removeLocal(clientID)
                restore(ApiError.Message("消息未送达服务器，已放回输入框"))
            }
        }
    }

    private fun localContent(text: String, files: List<Attachment>): List<WireContent> =
        (if (text.isEmpty()) emptyList() else listOf(WireContent.text(text))) + files.map { WireContent(it.kind.wire, url = it.url, fileName = it.name) }

    private fun removeLocal(id: String) {
        history = history.filter { it.id != id }
        historyItems = historyItems.filter { it.id != id }
    }

    private suspend fun prepareChat(firstMessage: String) {
        if (chat == null) {
            val oldKey = draftKey
            val created = api.createChat(agentID, firstMessage)
            chat = created
            prefs.setDraft("", oldKey)
            saveDraft()
            host.conversationCreated(this, created)
        }
        val id = chat?.id ?: return
        pendingModel?.let { api.setChatModel(agentID, id, it); pendingModel = null }
        pendingThinking?.let { api.setThinking(agentID, id, it); pendingThinking = null }
    }

    /** 上一轮的流式内容并入历史区，为新一轮腾出位置。 */
    private fun commitLive() {
        if (live.isEmpty()) return
        history = history + live
        historyItems = historyItems + liveItems
        live = emptyList()
        liveItems = emptyList()
        liveTurnID = null
    }

    // MARK: 流

    private suspend fun stream(open: suspend () -> EventStream): StreamResult {
        val current = ++generation
        var opened = false
        val main = currentCoroutineContext()[kotlin.coroutines.ContinuationInterceptor]!!
        return supervisorScope {
            val job = async {
                val source = open()
                opened = true
                TurnPump { s -> withContext(main) { if (generation == current) apply(s) } }.run(source)
            }
            streamJob = job
            try { job.await() } catch (e: CancellationException) {
                // 自己被取消则照常退出；只是这条流被 nudge 丢弃时，转去核对服务端状态。
                currentCoroutineContext().ensureActive()
                if (!opened) throw ApiError.Network("连接已重置", true)
                StreamResult(StreamEnd.Interrupted, true)
            } finally { streamJob = null }
        }
    }

    private fun apply(s: TurnSnapshot) {
        // 重连初期的空快照不覆盖屏幕上已有的内容。
        if (s.messages.isEmpty() && s.outcome == null && s.turnID == null) return
        if (s.outcome == null && phase != Phase.Stopping) phase = Phase.Streaming
        if (s.turnID != null && liveTurnID != s.turnID) {
            liveTurnID = s.turnID
            // 历史里可能已有本轮的部分助手内容，接回会完整重放，先移除以免重复。
            if (history.any { it.turnID == s.turnID && it.role != "user" }) {
                history = history.filterNot { it.turnID == s.turnID && it.role != "user" }
                renderToken++
                historyItems = ChatItemBuilder.build(history, false)
            }
        }
        if (s.messages.isNotEmpty() || live.isEmpty()) { live = s.messages; liveItems = s.items }
        s.usage?.let { usage = it }
    }

    private suspend fun finish(r: StreamResult) {
        when (val end = r.end) {
            is StreamEnd.Terminal -> noteOutcome(end.outcome)
            StreamEnd.Interrupted -> recoverLoop()
            StreamEnd.Overflow -> recoverLoop(overflowed = true)
            is StreamEnd.Failed -> { recoverLoop(); if (notice == null) notice = end.text }
        }
    }

    private fun noteOutcome(o: TurnReducer.Outcome) {
        when (o) {
            TurnReducer.Outcome.Completed -> Unit
            TurnReducer.Outcome.Cancelled -> notice = STOPPED
            is TurnReducer.Outcome.Failed -> notice = o.text
        }
    }

    // MARK: 接回

    /** 会话已知在服务端运行（刚打开、回到前台），接回输出。 */
    fun recover() {
        if (runJob != null || chat == null) return
        phase = Phase.Reconnecting(0)
        launchRun { recoverLoop() }
    }

    private suspend fun recoverLoop(overflowed: Boolean = false) {
        val chat = chat ?: return
        var attempt = 0
        // 偶尔一次溢出是手机读得慢，立即接回即可；连续溢出说明回放缓冲已满，再快速重试没有意义。
        var overflows = if (overflowed) 1 else 0
        while (currentCoroutineContext().isActive) {
            val waiting = overflows >= OVERFLOW_LIMIT
            if (phase != Phase.Stopping) phase = if (waiting) Phase.Overflowed else Phase.Reconnecting(attempt)
            val started = System.nanoTime()
            try {
                if (!api.isRunning(agentID, chat.id)) {
                    val stopped = phase == Phase.Stopping
                    reloadHistory()
                    if (stopped) notice = STOPPED
                    return
                }
                if (waiting) { pause(overflowPoll); continue }
                val r = stream { api.reattach(agentID, SessionRef(chat)) }
                val held = System.nanoTime() - started > 5_000_000_000
                when (val end = r.end) {
                    is StreamEnd.Terminal -> { noteOutcome(end.outcome); reloadHistory(); return }
                    StreamEnd.Overflow -> { overflows = if (held) 1 else overflows + 1; if (overflows >= OVERFLOW_LIMIT) continue }
                    else -> overflows = 0
                }
                // 正常保持过一段时间的连接被反代切断，立即接回；瞬断则退避。
                if (r.receivedAny && held) { attempt = 0; continue }
            } catch (_: ApiError.Unauthorized) { return
            } catch (_: ApiError.NotFound) { notice = "会话不存在或已被删除"; return
            } catch (_: ApiError) {}
            pause(delayMillis(attempt))
            attempt++
        }
    }

    private suspend fun pause(ms: Long) {
        val job = scope.launch { delay(ms) }
        backoff = job
        try { job.join() } finally { job.cancel(); backoff = null }
    }

    /** 回到前台或网络恢复：丢弃可能已僵死的连接，立即重新核对。之后只查询状态与历史，不会重发消息。 */
    fun nudge() { backoff?.cancel() ?: streamJob?.cancel() }

    // MARK: 停止

    suspend fun stop() {
        val chat = chat ?: return
        if (!isBusy || phase == Phase.Stopping) return
        phase = Phase.Stopping
        try {
            api.stop(agentID, chat.id)
            // 正常会收到 cancelled 终态；收不到就主动核对服务端状态。
            val current = generation
            backoff?.cancel()
            scope.launch {
                delay(4000)
                if (phase == Phase.Stopping && generation == current) nudge()
            }
        } catch (e: ApiError) {
            if (phase == Phase.Stopping) phase = Phase.Streaming
            alert = "停止失败：" + e.userMessage
        }
    }

    fun close() { runJob?.cancel(); streamJob?.cancel() }

    // MARK: 附件

    fun attach(name: String, kind: Attachment.Kind, load: suspend () -> UploadPreparer.Prepared) {
        val id = UUID.randomUUID().toString()
        fun edit(change: (Upload) -> Upload) { uploads.indexOfFirst { it.id == id }.takeIf { it >= 0 }?.let { uploads[it] = change(uploads[it]) } }
        uploads += Upload(id, name, kind, Upload.State.Uploading)
        scope.launch {
            try {
                val p = withContext(Dispatchers.IO) { load() }
                edit { it.copy(name = p.name, kind = p.kind, preview = p.preview) }
                if (uploads.none { it.id == id }) return@launch
                val url = api.upload(agentID, p.data, p.name, p.mime)
                edit { it.copy(state = Upload.State.Ready(Attachment.of(p.kind, url, p.name))) }
            } catch (e: CancellationException) { throw e
            } catch (e: Throwable) { edit { it.copy(state = Upload.State.Failed(e.userMessage)) } }
        }
    }

    fun removeUpload(id: String) { uploads.removeAll { it.id == id } }

    // MARK: 思考强度

    suspend fun reloadThinking() {
        // 读不到时输入框只显示模型名；具体错误在模型面板里展示。
        try { thinking = api.thinking(agentID, chat?.id, pendingModel) } catch (_: ApiError) {}
    }

    /** 输入框上显示的强度；模型不支持调整时为 null。 */
    val effort: String? get() {
        val t = thinking?.takeIf { it.options.isNotEmpty() } ?: return null
        val level = pendingThinking ?: t.level
        val shown = if (level == "inherit") t.effective else level
        return if (shown == "inherit") null else ThinkingInfo.title(shown)
    }

    companion object {
        const val STOPPED = "已停止"
        const val OVERFLOW_LIMIT = 3
        /** 溢出后轮询任务是否结束的间隔；测试里会缩短。 */
        internal var overflowPoll = 5000L
        fun delayMillis(attempt: Int): Long = listOf(1000L, 2000L, 4000L, 8000L).getOrElse(attempt) { 15_000L }
    }
}
