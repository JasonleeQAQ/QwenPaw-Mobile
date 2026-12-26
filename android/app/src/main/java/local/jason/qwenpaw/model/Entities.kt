package local.jason.qwenpaw.model

import local.jason.qwenpaw.core.ApprovalLevel
import local.jason.qwenpaw.core.Json
import local.jason.qwenpaw.core.ServerDate
import java.time.Instant

data class ModelSlot(val provider: String, val model: String) {
    val json: Json get() = Json.obj("provider_id" to provider, "model" to model)
    companion object {
        fun of(j: Json?): ModelSlot? {
            val p = j?.get("provider_id")?.string ?: return null
            val m = j["model"]?.string?.ifEmpty { null } ?: return null
            return ModelSlot(p, m)
        }
    }
}

data class Agent(val id: String, val name: String, val summary: String, val pinned: Boolean, val activeModel: ModelSlot?, val selectable: Boolean) {
    companion object {
        fun of(j: Json): Agent? = j["id"]?.string?.let { id ->
            Agent(id, j["name"]?.string ?: id, j["description"]?.string ?: "", j["pinned"]?.bool ?: false, ModelSlot.of(j["active_model"]),
                (j["enabled"]?.bool ?: false) && (j["available_in_chat"]?.bool ?: true))
        }
    }
}

data class Chat(
    val id: String, val sessionID: String, val userID: String, val channel: String, val name: String, val pinned: Boolean,
    val groupID: String?, val running: Boolean, val archived: Boolean, val updatedAt: Instant, val model: ModelSlot?,
) {
    val isWritable: Boolean get() = channel == "console" && !archived
    companion object {
        fun of(j: Json): Chat? {
            return Chat(
                id = j["id"]?.string ?: return null,
                sessionID = j["session_id"]?.string ?: return null,
                userID = j["user_id"]?.string ?: "default",
                channel = j["channel"]?.string ?: "console",
                name = j["name"]?.string?.ifEmpty { null } ?: "新会话",
                pinned = j["pinned"]?.bool ?: false,
                groupID = j["group_id"]?.string,
                running = j["status"]?.string == "running",
                archived = j["archived_at"]?.string != null,
                updatedAt = ServerDate.parse(j["updated_at"]?.string) ?: ServerDate.parse(j["created_at"]?.string) ?: Instant.EPOCH,
                model = ModelSlot.of(j["meta"]?.get("runtime_context")?.get("model")),
            )
        }
    }
}

data class ChatGroup(val id: String, val name: String) {
    companion object {
        fun of(j: Json): ChatGroup? = j["id"]?.string?.let { id ->
            ChatGroup(id, when (j["kind"]?.string) {
                "default" -> "默认"
                "cron" -> "定时任务"
                "subagents" -> "子智能体"
                else -> j["name"]?.string ?: id
            })
        }
    }
}

data class ContextUsage(val used: Int, val limit: Int) {
    val ratio: Double get() = if (limit > 0) minOf(used.toDouble() / limit, 1.0) else 0.0
    companion object {
        fun of(j: Json?): ContextUsage? {
            val c = j?.get("context_usage") ?: return null
            val used = c["estimated_tokens"]?.int?.takeIf { it > 0 } ?: return null
            return ContextUsage(used, c["max_input_length"]?.int ?: 0)
        }
    }
}

data class PendingApproval(
    val id: String, val sessionID: String, val rootSessionID: String, val toolName: String, val severity: String, val summary: String,
    val params: String, val similarTarget: String?, val exactTarget: String?, val expiresAt: Instant?,
) {
    companion object {
        fun of(j: Json): PendingApproval? {
            val id = j["request_id"]?.string ?: return null
            val session = j["session_id"]?.string ?: ""
            val created = j["created_at"]?.double ?: ServerDate.parse(j["created_at"]?.string)?.let { it.toEpochMilli() / 1000.0 }
            val timeout = j["timeout_seconds"]?.double?.takeIf { it > 0 }
            return PendingApproval(
                id = id, sessionID = session,
                rootSessionID = j["root_session_id"]?.string?.ifEmpty { null } ?: session,
                toolName = j["tool_display_name"]?.string ?: j["tool_name"]?.string ?: "未知工具",
                severity = j["severity"]?.string ?: "",
                summary = j["findings_summary"]?.string ?: "",
                params = ChatItemBuilder.clip(j["tool_params"]?.displayText ?: ""),
                similarTarget = if (j["is_generalized"]?.bool == true) j["similar_target"]?.string else null,
                exactTarget = j["exact_target"]?.string?.ifEmpty { null },
                expiresAt = if (created != null && timeout != null) Instant.ofEpochMilli(((created + timeout) * 1000).toLong()) else null,
            )
        }
    }
}

/** 审批范围。服务端把漏传或拼错的值当作 exact，会留下长期规则，所以这里没有默认值，必须显式给出。 */
enum class ApprovalScope(val wire: String) { ONCE("once"), EXACT("exact"), SIMILAR("similar") }

data class SessionRef(val sessionID: String, val userID: String, val channel: String) {
    constructor(c: Chat) : this(c.sessionID, c.userID, c.channel)
}

data class ModelOption(val slot: ModelSlot, val name: String, val providerName: String, val isLocal: Boolean)

data class ThinkingInfo(val level: String, val effective: String, val options: List<String>) {
    companion object {
        fun of(j: Json): ThinkingInfo {
            val c = j["control"]
            val efforts = c?.get("efforts")?.array.orEmpty().mapNotNull { it.string }
            return ThinkingInfo(
                j["value"]?.get("level")?.string ?: "inherit", j["effective"]?.get("level")?.string ?: "inherit",
                (if (c?.get("supports_off")?.bool == true) listOf("off") else emptyList()) + efforts,
            )
        }
        fun title(level: String): String = when (level) {
            "inherit" -> "默认"; "off" -> "关闭"; "minimal" -> "极低"; "low" -> "低"; "medium" -> "中"; "high" -> "高"
            "xhigh" -> "很高"; "max" -> "最高"; "budget" -> "按预算"; else -> level
        }
    }
}

/** 可开关的条目（技能、工具、MCP）。刻意不携带 headers、env、url 等可能含密钥的字段。 */
data class Toggleable(val id: String, val kind: Kind, val name: String, val detail: String, val enabled: Boolean) {
    enum class Kind(val path: String, val title: String) { SKILL("/skills", "技能"), TOOL("/tools", "工具"), MCP("/mcp", "MCP") }
    companion object {
        fun of(j: Json, kind: Kind): Toggleable? {
            val id = (if (kind == Kind.MCP) j["key"] else j["name"])?.string ?: return null
            val text = j["description"]?.string ?: ""
            return Toggleable(id, kind, j["name"]?.string ?: id,
                if (text.isEmpty() && kind == Kind.MCP) j["transport"]?.string ?: "" else text, j["enabled"]?.bool ?: false)
        }
    }
}

data class CronJob(val id: String, val name: String, val enabled: Boolean, val schedule: String, val raw: Json) {
    companion object {
        fun of(j: Json): CronJob? = j["id"]?.string?.let { id ->
            val d = CronDraft.of(j)
            CronJob(id, j["name"]?.string ?: id, j["enabled"]?.bool ?: true, d.summary + " · " + d.timezone, j)
        }
    }
}

class TokenUsage(j: Json) {
    data class Row(val id: String, val input: Long, val output: Long, val calls: Long) { val total get() = input + output }
    val input = j["total_prompt_tokens"]?.long ?: 0
    val output = j["total_completion_tokens"]?.long ?: 0
    val calls = j["total_calls"]?.long ?: 0
    val byModel = rows(j["by_model"]).sortedByDescending { it.total }
    val byDate = rows(j["by_date"]).sortedBy { it.id }
    private fun rows(v: Json?) = v?.obj.orEmpty().map { (k, r) ->
        Row(k, r["prompt_tokens"]?.long ?: 0, r["completion_tokens"]?.long ?: 0, r["call_count"]?.long ?: 0)
    }
}

/** 运行参数。PUT 是整体覆盖，因此始终携带完整原文，只改动指定键。 */
data class RunningConfig(val raw: Json) {
    val maxIters: Int get() = raw["max_iters"]?.int ?: 100
    val shellTimeout: Double get() = raw["shell_command_timeout"]?.double ?: 60.0
    val approvalLevel: ApprovalLevel? get() = ApprovalLevel.of(raw["approval_level"]?.string)

    fun applying(changes: Map<String, Json>): RunningConfig =
        RunningConfig(Json.Obj(raw.obj.orEmpty() + changes.filterKeys { it in EDITABLE }))

    fun differences(other: RunningConfig, ignoring: Set<String> = emptySet()): List<String> {
        val a = raw.obj.orEmpty()
        val b = other.raw.obj.orEmpty()
        return (a.keys + b.keys - ignoring).filterNot { Json.same(a[it], b[it]) }.sorted()
    }

    companion object {
        val EDITABLE = setOf("max_iters", "shell_command_timeout", "approval_level")
        fun of(j: Json): RunningConfig? = if (j is Json.Obj) RunningConfig(j) else null
    }
}

/**
 * 正在执行的工具的计时，来自 `GET /api/tool-calls/{session_id}/{tool_call_id}`。
 * `kill_remaining` 是执行超时（到点终止），`offload_remaining` 是自动转入后台前的剩余时间；两者都可能为空。
 */
data class ToolTiming(val running: Boolean, val offloaded: Boolean, val killAt: Long?, val offloadAt: Long?) {
    /** 离超时终止还剩几秒；没有时限时为 null。 */
    fun secondsLeft(now: Long): Long? = if (running && killAt != null) maxOf(0, (killAt - now + 999) / 1000) else null
    /** 网络延迟造成的 1.5 秒以内的偏差不更新，避免秒数来回跳。 */
    fun steady(old: ToolTiming?): ToolTiming {
        fun keep(new: Long?, prev: Long?) = if (new != null && prev != null && kotlin.math.abs(new - prev) < 1500) prev else new
        return copy(killAt = keep(killAt, old?.killAt), offloadAt = keep(offloadAt, old?.offloadAt))
    }
    /** 界面文字；[now] 与构造时使用同一个单调时钟（毫秒）。 */
    fun label(now: Long): String? {
        fun left(at: Long): Long = maxOf(0, (at - now + 999) / 1000)
        fun clock(s: Long) = if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
        return when {
            offloaded -> "已转后台"
            !running -> null
            killAt != null -> if (left(killAt) == 0L) "即将超时" else "超时 " + clock(left(killAt))
            offloadAt != null && left(offloadAt) > 0 -> clock(left(offloadAt)) + " 后转后台"
            else -> null
        }
    }
    companion object {
        fun of(j: Json, now: Long): ToolTiming {
            fun at(key: String) = j[key]?.double?.takeIf { it.isFinite() && it >= 0 }?.let { now + (it * 1000).toLong() }
            val status = j["status"]?.string
            return ToolTiming(status == "running", status == "offloaded", at("kill_remaining"), at("offload_remaining"))
        }
    }
}
