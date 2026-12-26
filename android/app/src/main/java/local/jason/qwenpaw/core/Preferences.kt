package local.jason.qwenpaw.core

import android.content.SharedPreferences
import androidx.core.content.edit

interface KeyValues {
    fun get(key: String): String?
    fun set(key: String, value: String?)
}

class SharedKeyValues(private val p: SharedPreferences) : KeyValues {
    override fun get(key: String): String? = p.getString(key, null)
    override fun set(key: String, value: String?) = p.edit { if (value == null) remove(key) else putString(key, value) }
}

class MemoryKeyValues : KeyValues {
    private val map = java.util.concurrent.ConcurrentHashMap<String, String>()
    override fun get(key: String): String? = map[key]
    override fun set(key: String, value: String?) { if (value == null) map.remove(key) else map[key] = value }
}

/** 普通偏好。这里不得存放密码或 Token。 */
class Preferences(private val d: KeyValues) {
    var serverAddress: String
        get() = d.get("server") ?: ""
        set(v) = d.set("server", v)
    var lastAgentID: String?
        get() = d.get("agent")
        set(v) = d.set("agent", v)
    var asrModel: String?
        get() = d.get("asr.model")
        set(v) = d.set("asr.model", v)

    fun draft(key: String): String = d.get("draft.$key") ?: ""
    fun setDraft(text: String, key: String) = d.set("draft.$key", text.ifEmpty { null })
    fun approvalLevel(chat: String): ApprovalLevel? = d.get("approval.$chat")?.let(ApprovalLevel::of)
    fun setApprovalLevel(level: ApprovalLevel?, chat: String) = d.set("approval.$chat", level?.name)
    fun forget(chat: String) { d.set("draft.$chat", null); d.set("approval.$chat", null) }
}

enum class ApprovalLevel(val title: String) {
    STRICT("全部审批"), SMART("低风险放行"), AUTO("仅受保护工具"), OFF("关闭防护");
    companion object { fun of(name: String?): ApprovalLevel? = entries.firstOrNull { it.name == name?.uppercase() } }
}
