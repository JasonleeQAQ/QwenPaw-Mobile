package local.jason.qwenpaw.net

import local.jason.qwenpaw.core.ApprovalLevel
import local.jason.qwenpaw.core.Json
import local.jason.qwenpaw.model.*
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.UUID

private val BIN = "application/octet-stream"

fun agentPath(agent: String, rest: String) = "/api/agents/" + PathCoding.segment(agent) + rest
fun chatPath(agent: String, chat: String, rest: String = "") = agentPath(agent, "/chats/" + PathCoding.segment(chat) + rest)

// MARK: 登录

suspend fun ApiClient.version(): String? = send("GET", "/api/version", timeout = 15)["version"]?.string

suspend fun ApiClient.login(username: String, password: String): String {
    val r = send("POST", "/api/auth/login", body = Json.obj("username" to username, "password" to password, "expires_in" to 2_592_000))
    val token = r["token"]?.string ?: throw ApiError.BadResponse()
    setToken(token.ifEmpty { null })
    return token
}

suspend fun ApiClient.verify(): String = send("GET", "/api/auth/verify", timeout = 15)["username"]?.string ?: ""
suspend fun ApiClient.revokeToken() { send("POST", "/api/auth/revoke-token", body = Json.obj(), timeout = 10) }

// MARK: 会话

class HistoryPage(j: Json) {
    val messages = j["messages"]?.array.orEmpty().mapNotNull(WireMessage::of)
    val nextBefore = j["next_before"]?.string
    val hasMore = j["has_more"]?.bool == true && nextBefore != null
}

suspend fun ApiClient.agents(): List<Agent> = send("GET", "/api/agents")["agents"]?.array.orEmpty().mapNotNull(Agent::of).filter { it.selectable }

suspend fun ApiClient.chats(agent: String, archived: Boolean): List<Chat> =
    (send("GET", agentPath(agent, "/chats"), mapOf("archived" to archived.toString())).array ?: throw ApiError.BadResponse()).mapNotNull(Chat::of)

suspend fun ApiClient.groups(agent: String): List<ChatGroup> = send("GET", agentPath(agent, "/chats/groups")).array.orEmpty().mapNotNull(ChatGroup::of)

fun newChatBody(firstMessage: String, now: Long = System.currentTimeMillis()): Json {
    val name = firstMessage.trim().let { it.substring(0, it.offsetByCodePoints(0, minOf(10, it.codePointCount(0, it.length)))) }.ifEmpty { "新会话" }
    val suffix = (1..7).map { "abcdefghijklmnopqrstuvwxyz0123456789".random() }.joinToString("")
    return Json.obj("name" to name, "session_id" to "$now-$suffix", "user_id" to "default", "channel" to "console",
        "meta" to mapOf("console_placeholder_name" to name))
}

suspend fun ApiClient.createChat(agent: String, firstMessage: String): Chat =
    Chat.of(send("POST", agentPath(agent, "/chats"), body = newChatBody(firstMessage))) ?: throw ApiError.BadResponse()

/** [changes] 可含 name、pinned、group_id。 */
suspend fun ApiClient.updateChat(agent: String, chat: String, vararg changes: Pair<String, Any?>) {
    send("PUT", chatPath(agent, chat), body = Json.obj(*changes))
}

suspend fun ApiClient.setArchived(agent: String, chat: String, archived: Boolean) {
    send("POST", chatPath(agent, chat, if (archived) "/archive" else "/unarchive"))
}

suspend fun ApiClient.deleteChat(agent: String, chat: String) { send("DELETE", chatPath(agent, chat)) }

suspend fun ApiClient.isRunning(agent: String, chat: String): Boolean =
    send("GET", chatPath(agent, chat, "/status"), timeout = 15)["status"]?.string == "running"

suspend fun ApiClient.history(agent: String, chat: String, before: String? = null, limit: Int = 5): HistoryPage =
    HistoryPage(send("GET", chatPath(agent, chat, "/messages"), mapOf("limit" to limit.toString(), "before" to before), timeout = 60))

// MARK: 对话

fun chatBody(ref: SessionRef, text: String, attachments: List<Attachment>, clientID: String, approval: ApprovalLevel?): Json {
    val content = mutableListOf<Any>()
    if (text.isNotEmpty()) content += mapOf("type" to "text", "text" to text)
    attachments.mapTo(content) {
        when (it.kind) {
            Attachment.Kind.IMAGE -> mapOf("type" to "image", "image_url" to it.url)
            Attachment.Kind.VIDEO -> mapOf("type" to "video", "video_url" to it.url)
            Attachment.Kind.AUDIO -> mapOf("type" to "audio", "data" to it.url)
            Attachment.Kind.FILE -> mapOf("type" to "file", "file_url" to it.url, "file_name" to it.name)
        }
    }
    val body = Json.obj(
        "input" to listOf(mapOf("role" to "user", "type" to "message", "content" to content,
            "metadata" to mapOf("qwenpaw_client_message_id" to clientID))),
        "session_id" to ref.sessionID, "user_id" to ref.userID, "channel" to ref.channel, "stream" to true)
    return if (approval == null) body else body.with("request_context", mapOf("approval_level" to approval.name))
}

/** 接回请求不含任何用户消息，不会触发新任务。 */
fun reattachBody(ref: SessionRef): Json =
    Json.obj("reconnect" to true, "session_id" to ref.sessionID, "user_id" to ref.userID, "channel" to ref.channel)

suspend fun ApiClient.startTurn(agent: String, body: Json): EventStream = openStream(agentPath(agent, "/console/chat"), body = body)

suspend fun ApiClient.reattach(agent: String, ref: SessionRef): EventStream =
    openStream(agentPath(agent, "/console/chat"), mapOf("materialized_replay" to "1"), reattachBody(ref))

suspend fun ApiClient.stop(agent: String, chat: String) { send("POST", agentPath(agent, "/console/chat/stop"), mapOf("chat_id" to chat)) }

/** 工具不在服务端的协调器里（刚开始、已结束或不受管理）时返回 null。 */
suspend fun ApiClient.toolTiming(session: String, call: String, now: () -> Long): ToolTiming? = try {
    val j = send("GET", "/api/tool-calls/" + PathCoding.segment(session) + "/" + PathCoding.segment(call), timeout = 10)
    ToolTiming.of(j, now())
} catch (_: ApiError.NotFound) { null }

// MARK: 审批

suspend fun ApiClient.pendingApprovals(): List<PendingApproval> =
    // 不能带 session_id，否则会消费掉推送消息。
    send("GET", "/api/console/push-messages", timeout = 15)["pending_approvals"]?.array.orEmpty().mapNotNull(PendingApproval::of)

/** 始终显式带上 scope：服务端对漏传或无法识别的值按 exact 处理，会写入长期规则。 */
fun approvalBody(a: PendingApproval, scope: ApprovalScope): Json =
    Json.obj("request_id" to a.id, "session_id" to a.rootSessionID, "scope" to scope.wire)

suspend fun ApiClient.resolve(a: PendingApproval, approve: Boolean, scope: ApprovalScope) {
    send("POST", if (approve) "/api/approval/approve" else "/api/approval/deny", body = approvalBody(a, scope))
}

// MARK: 文件与语音

/** 自己拼 multipart，文件名按 UTF-8 原样发送。 */
fun multipart(boundary: String, name: String, mime: String, data: ByteArray, field: Pair<String, String>? = null): ByteArray {
    val safe = name.replace("\"", "_").filter { it != '\r' && it != '\n' }
    val head = buildString {
        if (field != null) append("--$boundary\r\nContent-Disposition: form-data; name=\"${field.first}\"\r\n\r\n${field.second}\r\n")
        append("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"$safe\"\r\nContent-Type: $mime\r\n\r\n")
    }
    return head.toByteArray() + data + "\r\n--$boundary--\r\n".toByteArray()
}

suspend fun ApiClient.upload(agent: String, data: ByteArray, fileName: String, mime: String): String {
    val boundary = "qwenpaw-" + UUID.randomUUID()
    val body = multipart(boundary, fileName, mime.ifEmpty { BIN }, data).toRequestBody("multipart/form-data; boundary=$boundary".toMediaTypeOrNull())
    val r = bytes(request("POST", agentPath(agent, "/console/upload"), body = body), 300)
    return Json.parseOrNull(String(r))?.get("url")?.string ?: throw ApiError.BadResponse()
}

/** 服务器是否开启了语音转写。旧版本没有这个接口，按未开启处理。 */
suspend fun ApiClient.transcriptionEnabled(): Boolean = try {
    val type = send("GET", "/api/workspace/transcription-provider-type", timeout = 10)["transcription_provider_type"]?.string
    type != null && type != "disabled"
} catch (_: ApiError.NotFound) { false }

/** 由服务器调用它配置的转写服务，密钥不经过手机。 */
suspend fun ApiClient.transcribe(wav: ByteArray): String {
    val boundary = "qwenpaw-" + UUID.randomUUID()
    val body = multipart(boundary, "voice.wav", "audio/wav", wav).toRequestBody("multipart/form-data; boundary=$boundary".toMediaTypeOrNull())
    try {
        return Transcriber.text(String(bytes(request("POST", "/api/workspace/transcribe", body = body), 90)))
    } catch (e: ApiError.Http) {
        throw when (e.code) {
            400 -> ApiError.Message("服务器没有开启语音转写")
            500 -> ApiError.Message("没有识别到说话内容，或服务器的转写服务出错")
            else -> e
        }
    }
}

suspend fun ApiClient.file(previewPath: String): ByteArray = bytes(request("GET", previewPath), 120)

// MARK: 模型

suspend fun ApiClient.models(): List<ModelOption> {
    // 必须带 view=selected，全量响应有 1.3 MB。
    val providers = send("GET", "/api/models", mapOf("view" to "selected")).array.orEmpty()
    return providers.filter { it["enabled"]?.bool ?: true }.flatMap { p ->
        val pid = p["id"]?.string ?: return@flatMap emptyList()
        (p["models"]?.array.orEmpty() + p["extra_models"]?.array.orEmpty()).mapNotNull { m ->
            val id = m["id"]?.string ?: return@mapNotNull null
            if ((m["model_type"]?.string ?: "chat") != "chat") return@mapNotNull null
            ModelOption(ModelSlot(pid, id), m["name"]?.string ?: id, p["name"]?.string ?: pid, p["is_local"]?.bool ?: false)
        }
    }.distinctBy { it.slot }
}

suspend fun ApiClient.activeModel(): ModelSlot? = ModelSlot.of(send("GET", "/api/models/active")["active_llm"])

suspend fun ApiClient.setActiveModel(slot: ModelSlot, agent: String?) {
    var body = slot.json.with("scope", if (agent == null) "global" else "agent")
    if (agent != null) body = body.with("agent_id", agent)
    send("PUT", "/api/models/active", body = body)
}

suspend fun ApiClient.setChatModel(agent: String, chat: String, slot: ModelSlot) { send("PUT", chatPath(agent, chat, "/model"), body = slot.json) }

suspend fun ApiClient.thinking(agent: String, chat: String?, model: ModelSlot?): ThinkingInfo = ThinkingInfo.of(
    if (chat != null) send("GET", chatPath(agent, chat, "/thinking"))
    else send("GET", agentPath(agent, "/chats/thinking-default"),
        if (model == null) emptyMap() else mapOf("provider_id" to model.provider, "model" to model.model)))

suspend fun ApiClient.setThinking(agent: String, chat: String, level: String): ThinkingInfo =
    ThinkingInfo.of(send("PUT", chatPath(agent, chat, "/thinking"), body = Json.obj("level" to level)))

// MARK: 设置

suspend fun ApiClient.runningConfig(agent: String): RunningConfig =
    RunningConfig.of(send("GET", agentPath(agent, "/workspace/running-config"))) ?: throw ApiError.BadResponse()

/** 读取最新配置 → 只改目标键 → 整体提交 → 重新读取核对。 */
suspend fun ApiClient.updateRunningConfig(agent: String, changes: Map<String, Json>): RunningConfig {
    val target = runningConfig(agent).applying(changes)
    send("PUT", agentPath(agent, "/workspace/running-config"), body = target.raw)
    val after = runningConfig(agent)
    val wrong = after.differences(target)
    if (wrong.isNotEmpty()) throw ApiError.Message("已提交，但核对时这些字段与预期不一致：" + wrong.joinToString("、"))
    return after
}

suspend fun ApiClient.toggles(agent: String, kind: Toggleable.Kind): List<Toggleable> =
    send("GET", agentPath(agent, kind.path)).array.orEmpty().mapNotNull { Toggleable.of(it, kind) }

suspend fun ApiClient.setEnabled(agent: String, item: Toggleable, enabled: Boolean) {
    val id = PathCoding.segment(item.id)
    if (item.kind == Toggleable.Kind.SKILL) {
        send("POST", agentPath(agent, "/skills/$id/" + if (enabled) "enable" else "disable"))
        return
    }
    // 服务端是“翻转”语义：用返回值核对，方向不对就再翻回来。
    val path = agentPath(agent, if (item.kind == Toggleable.Kind.TOOL) "/tools/$id/toggle" else "/mcp/toggle/$id")
    if (send("PATCH", path)["enabled"]?.bool == !enabled) send("PATCH", path)
}

suspend fun ApiClient.cronJobs(agent: String): List<CronJob> = send("GET", agentPath(agent, "/cron/jobs")).array.orEmpty().mapNotNull(CronJob::of)

/** PUT 是整体覆盖：先取最新原文，只写入用户改动的字段。 */
suspend fun ApiClient.updateCron(agent: String, job: String, old: CronDraft, new: CronDraft) {
    val path = agentPath(agent, "/cron/jobs")
    val latest = send("GET", path).array.orEmpty().firstOrNull { it["id"]?.string == job } ?: throw ApiError.Message("这个任务已不存在")
    send("PUT", path + "/" + PathCoding.segment(job), body = new.applied(latest, old))
}

suspend fun ApiClient.cron(agent: String, job: String, action: String) {
    send("POST", agentPath(agent, "/cron/jobs/" + PathCoding.segment(job) + "/" + action))
}

suspend fun ApiClient.tokenUsage(): TokenUsage = TokenUsage(send("GET", "/api/token-usage"))
