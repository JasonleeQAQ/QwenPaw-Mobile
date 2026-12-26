package local.jason.qwenpaw.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import local.jason.qwenpaw.core.Preferences
import local.jason.qwenpaw.model.*
import local.jason.qwenpaw.net.*

/** 登录后的全部业务状态：智能体、会话列表、打开过的会话、审批。只在主线程访问。 */
class Workspace(val api: ApiClient, val prefs: Preferences, val scope: CoroutineScope) : ConversationHost {
    var agents by mutableStateOf(emptyList<Agent>()); private set
    var agentID by mutableStateOf<String?>(null); private set
    var chats by mutableStateOf(emptyList<Chat>()); private set
    var groups by mutableStateOf(emptyList<ChatGroup>()); private set
    var listError by mutableStateOf<String?>(null); private set
    var listLoaded by mutableStateOf(false); private set
    var current by mutableStateOf<Conversation?>(null); private set
    var approvals by mutableStateOf(emptyList<PendingApproval>()); private set
    var online by mutableStateOf(true); private set
    var globalModel by mutableStateOf<ModelSlot?>(null); private set
    /** 侧边栏的分组筛选。分组属于各个智能体，切换智能体后必须清空，否则列表会被筛成空的。 */
    var groupFilter by mutableStateOf<String?>(null)
    var alert by mutableStateOf<String?>(null)

    private var open by mutableStateOf(emptyList<Conversation>())
    private var pollJob: Job? = null
    private var active = true
    private var backgroundedAt: Long? = null
    /** 用户点过、但服务端列表里可能还没消失的审批。 */
    private val resolved = HashSet<String>()

    fun shutdown() {
        open.forEach { it.close() }
        open = emptyList()
        current = null
        scope.cancel()
    }

    val agent: Agent? get() = agents.firstOrNull { it.id == agentID }

    /** 会话实际使用的模型：未发送的选择 → 会话自己的 → 智能体默认 → 全局默认。 */
    fun model(c: Conversation): ModelSlot? =
        c.pendingModel ?: c.chat?.model ?: agents.firstOrNull { it.id == c.agentID }?.activeModel ?: globalModel

    // MARK: 智能体

    suspend fun load() {
        try {
            agents = api.agents()
            globalModel = try { api.activeModel() } catch (_: ApiError) { null }
            val id = listOfNotNull(agentID, prefs.lastAgentID).firstOrNull { id -> agents.any { it.id == id } }
                ?: agents.firstOrNull { it.pinned }?.id ?: agents.firstOrNull()?.id
            if (id == null) { listError = "没有可用于聊天的智能体"; return }
            if (agentID != id || current == null) selectAgent(id) else refreshChats()
        } catch (e: ApiError) { listError = e.userMessage }
    }

    suspend fun selectAgent(id: String) {
        if (agentID == id && current != null) return
        agentID = id
        prefs.lastAgentID = id
        chats = emptyList()
        groups = emptyList()
        groupFilter = null
        listLoaded = false
        newChat()
        refreshChats()
    }

    suspend fun refreshAgents() {
        try { agents = api.agents(); api.activeModel()?.let { globalModel = it } } catch (_: ApiError) {}
    }

    // MARK: 会话列表

    suspend fun refreshChats() {
        val agent = agentID ?: return
        try {
            val (list, newGroups) = coroutineScope {
                val g = async { try { api.groups(agent) } catch (_: ApiError) { null } }
                api.chats(agent, false) to g.await()
            }
            if (agent != agentID) return
            chats = list.sortedByDescending { it.updatedAt }
            for (c in open) list.firstOrNull { it.id == c.chat?.id }?.let(c::update)
            if (newGroups != null) {
                groups = newGroups
                if (groupFilter != null && newGroups.none { it.id == groupFilter }) groupFilter = null
            }
            listError = null
            listLoaded = true
            updatePolling()
        } catch (e: ApiError) { if (agent == agentID) listError = e.userMessage }
    }

    fun isRunning(chat: Chat): Boolean {
        val c = open.firstOrNull { it.chat?.id == chat.id } ?: return chat.running
        return c.isBusy || (c !== current && chat.running)
    }

    fun newChat() {
        val agent = agentID ?: return
        if (current?.let { it.agentID == agent && it.chat == null } == true) return
        show(open.firstOrNull { it.agentID == agent && it.chat == null } ?: conversation(agent, null))
    }

    fun select(chat: Chat) {
        val agent = agentID ?: return
        show(open.firstOrNull { it.chat?.id == chat.id } ?: conversation(agent, chat))
    }

    private fun conversation(agent: String, chat: Chat?) = Conversation(api, this, prefs, agent, chat, scope)

    private fun show(c: Conversation) {
        current = c
        var list = open.filter { it !== c } + c
        // 只回收空闲会话；运行中的保留，切回时内容不丢。
        while (list.size > 8) list = list - (list.firstOrNull { !it.isBusy && it !== current } ?: break)
        open = list
        scope.launch { c.open() }
    }

    suspend fun rename(chat: Chat, to: String) {
        val name = to.trim()
        if (name.isNotEmpty() && name != chat.name) mutate(chat, chat.copy(name = name), "name" to name)
    }
    suspend fun setPinned(chat: Chat, pinned: Boolean) = mutate(chat, chat.copy(pinned = pinned), "pinned" to pinned)
    suspend fun move(chat: Chat, group: ChatGroup) = mutate(chat, chat.copy(groupID = group.id), "group_id" to group.id)

    private suspend fun mutate(old: Chat, new: Chat, change: Pair<String, Any?>) {
        val agent = agentID ?: return
        fun put(c: Chat) {
            chats = chats.map { if (it.id == c.id) c else it }
            open.firstOrNull { it.chat?.id == c.id }?.update(c)
        }
        put(new)
        try { api.updateChat(agent, old.id, change) } catch (e: ApiError) { put(old); alert = e.userMessage }
        refreshChats()
    }

    suspend fun archive(chat: Chat) = remove(chat, false) { api.setArchived(it, chat.id, true) }
    suspend fun delete(chat: Chat) = remove(chat, true) { api.deleteChat(it, chat.id) }

    private suspend fun remove(chat: Chat, erase: Boolean, call: suspend (String) -> Unit) {
        val agent = agentID ?: return
        try {
            call(agent)
            chats = chats.filter { it.id != chat.id }
            open.firstOrNull { it.chat?.id == chat.id }?.let { c ->
                c.close()
                open = open - c
                if (current === c) { current = null; newChat() }
            }
            if (erase) prefs.forget(chat.id)
        } catch (e: ApiError) { alert = e.userMessage }
        refreshChats()
    }

    // MARK: 会话回调

    override fun conversationCreated(c: Conversation, chat: Chat) {
        if (c.agentID == agentID && chats.none { it.id == chat.id }) chats = listOf(chat) + chats
    }

    override fun conversationStarted(c: Conversation) = updatePolling()

    override fun conversationSettled(c: Conversation) {
        scope.launch {
            refreshChats()
            // 标题由服务端异步生成，稍后再取一次。
            delay(6000)
            refreshChats()
        }
    }

    // MARK: 前后台与网络

    fun sceneChanged(now: Boolean, clock: Long) {
        if (active == now) return
        active = now
        if (now) {
            val away = backgroundedAt?.let { clock - it } ?: 0
            backgroundedAt = null
            if (away > 3000) open.filter { it.isBusy }.forEach { it.nudge() }
            scope.launch {
                if (agents.isEmpty()) load() else refreshChats()
                current?.let { if (!it.isBusy && away > 3000) it.open() }
            }
        } else {
            backgroundedAt = clock
            open.forEach { it.saveDraft() }
        }
        updatePolling()
    }

    fun networkChanged(ok: Boolean) {
        val recovered = ok && !online
        online = ok
        if (!recovered || !active) return
        open.filter { it.isBusy }.forEach { it.nudge() }
        scope.launch { if (agents.isEmpty()) load() else refreshChats() }
    }

    // MARK: 审批

    fun approvals(c: Conversation): List<PendingApproval> = c.chat?.sessionID?.let { s -> approvals.filter { it.rootSessionID == s } }.orEmpty()
    val otherApprovals: List<PendingApproval> get() = approvals.filter { it.rootSessionID != current?.chat?.sessionID }

    private val hasRunning get() = open.any { it.isBusy } || chats.any { it.running }

    /** 仅在前台且有会话运行时轮询，间隔 2 秒。 */
    private fun updatePolling() {
        if (!active || (!hasRunning && approvals.isEmpty())) { pollJob?.cancel(); pollJob = null; return }
        if (pollJob != null) return
        pollJob = scope.launch {
            var tick = 0
            while (true) {
                try {
                    val list = api.pendingApprovals()
                    resolved.retainAll(list.map { it.id }.toSet())
                    approvals = list.filter { it.id !in resolved }
                } catch (_: ApiError) {}
                // 其他会话在服务端结束后要更新运行标记，否则轮询停不下来。
                if (++tick % 5 == 0) refreshChats()
                if (!hasRunning && approvals.isEmpty()) { pollJob = null; return@launch }
                delay(2000)
            }
        }
    }

    suspend fun resolve(a: PendingApproval, approve: Boolean, scope: ApprovalScope) {
        try { api.resolve(a, approve, scope) } catch (_: ApiError.NotFound) {} catch (_: ApiError.Conflict) {
        } catch (e: ApiError) { alert = e.userMessage; return }
        resolved += a.id
        approvals = approvals.filter { it.id != a.id }
    }
}
