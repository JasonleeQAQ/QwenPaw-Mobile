package local.jason.qwenpaw.model

import local.jason.qwenpaw.core.Json

/** 与服务端一致的消息内容块。历史与流式事件共用，保证两条路径渲染结果相同。 */
data class WireContent(
    val type: String, val text: String? = null, val data: Json? = null, val url: String? = null, val fileName: String? = null,
    /** 最近一次写入是否为增量；全文快照之后的新增量要另起一块。 */
    val open: Boolean = false,
) {
    companion object {
        fun text(s: String) = WireContent("text", text = s)
        fun of(j: Json): WireContent? {
            val type = j["type"]?.string ?: return null
            val open = j["delta"]?.bool ?: false
            return when (type) {
                "text" -> WireContent(type, text = j["text"]?.string ?: "", open = open)
                "refusal" -> WireContent(type, text = j["refusal"]?.string ?: "", open = open)
                "data" -> WireContent(type, data = j["data"], open = open)
                "image" -> WireContent(type, url = j["image_url"]?.string, open = open)
                "video" -> WireContent(type, url = j["video_url"]?.string, open = open)
                "audio" -> WireContent(type, url = j["data"]?.string ?: j["audio_url"]?.string, open = open)
                "file" -> WireContent(type, url = j["file_url"]?.string ?: j["file_id"]?.string,
                    fileName = j["file_name"]?.string ?: j["filename"]?.string, open = open)
                else -> WireContent(type, open = open)
            }
        }
    }
}

data class WireMessage(
    val id: String, val type: String = "message", val role: String, val content: List<WireContent>, val status: String = "completed",
    val turnID: String? = null, val clientID: String? = null, val usage: ContextUsage? = null,
) {
    val isToolCall get() = type in CALLS
    val isToolOutput get() = type in OUTPUTS
    val callID: String? get() = content.firstNotNullOfOrNull { it.data?.get("call_id")?.string }

    companion object {
        private val CALLS = setOf("plugin_call", "function_call", "mcp_tool_call")
        private val OUTPUTS = setOf("plugin_call_output", "function_call_output", "mcp_tool_call_output")
        fun of(j: Json): WireMessage? {
            val meta = j["metadata"]
            val layers = listOfNotNull(meta, meta?.get("metadata"))
            return WireMessage(
                id = j["id"]?.string ?: return null,
                type = j["type"]?.string ?: "message",
                role = j["role"]?.string ?: "assistant",
                content = j["content"]?.array.orEmpty().mapNotNull(WireContent::of),
                status = j["status"]?.string ?: "completed",
                turnID = layers.firstNotNullOfOrNull { it["qwenpaw_transcript_position"]?.get("turn_id")?.string },
                clientID = layers.firstNotNullOfOrNull { it["qwenpaw_client_message_id"]?.string },
                usage = layers.firstNotNullOfOrNull { ContextUsage.of(it["qwenpaw_turn_usage"]) },
            )
        }
    }
}
