package local.jason.qwenpaw.net

import local.jason.qwenpaw.core.Json
import local.jason.qwenpaw.model.ContextUsage
import local.jason.qwenpaw.model.WireContent
import local.jason.qwenpaw.model.WireMessage
import java.io.ByteArrayOutputStream

/** 按字节切分 SSE。只认 \n / \r\n：U+2028 等字符可以合法出现在 JSON 字符串里，不能当换行。 */
class SseParser {
    private val line = ByteArrayOutputStream()
    private val event = ByteArrayOutputStream()

    /** 喂入一个字节；凑齐一个事件时返回其 data。 */
    fun feed(byte: Byte): String? {
        if (byte != LF) { line.write(byte.toInt()); return null }
        val raw = line.toByteArray()
        line.reset()
        val n = if (raw.isNotEmpty() && raw.last() == CR) raw.size - 1 else raw.size
        if (n == 0) return finish()
        if (n >= PREFIX.size && PREFIX.indices.all { raw[it] == PREFIX[it] }) {
            val from = PREFIX.size + if (n > PREFIX.size && raw[PREFIX.size] == SPACE) 1 else 0
            if (event.size() > 0) event.write(LF.toInt())
            event.write(raw, from, n - from)
        }
        return null
    }

    /** 流结束时取出没有空行收尾的最后一个事件。 */
    fun finish(): String? {
        if (event.size() == 0) return null
        return String(event.toByteArray(), Charsets.UTF_8).also { event.reset() }
    }

    private companion object {
        const val LF: Byte = 0x0A
        const val CR: Byte = 0x0D
        const val SPACE: Byte = 0x20
        val PREFIX = "data:".toByteArray()
    }
}

sealed interface StreamEvent {
    data class Response(val status: String, val turnID: String?, val error: String?, val output: List<WireMessage>) : StreamEvent
    data class Message(val message: WireMessage) : StreamEvent
    data class Content(val messageID: String?, val content: WireContent, val delta: Boolean) : StreamEvent
    data class Usage(val usage: ContextUsage?) : StreamEvent
    data object ReplayEnd : StreamEvent
    /** 服务端缓冲溢出：这条连接作废，需要重新接回。 */
    data object Overflow : StreamEvent
    data class StreamError(val text: String) : StreamEvent
    data object Ignored : StreamEvent

    companion object {
        fun decode(data: String): StreamEvent {
            val j = Json.parseOrNull(data) as? Json.Obj ?: return Ignored
            val type = j["type"]?.string
            return when (j["object"]?.string) {
                "response" -> Response(j["status"]?.string ?: "", j["metadata"]?.get("turn_id")?.string, errorText(j["error"]),
                    j["output"]?.array.orEmpty().mapNotNull(WireMessage::of))
                "message" -> if (type == "heartbeat") Ignored else WireMessage.of(j)?.let(::Message) ?: Ignored
                "content" -> WireContent.of(j)?.let { Content(j["msg_id"]?.string, it, j["delta"]?.bool ?: false) } ?: Ignored
                null -> when (type) {
                    "turn_usage" -> Usage(ContextUsage.of(j))
                    "replay_end" -> ReplayEnd
                    "reconnect_required" -> Overflow
                    null -> errorText(j["error"])?.let { if (it.startsWith(REPLAY_UNAVAILABLE)) Overflow else StreamError(it) } ?: Ignored
                    else -> Ignored
                }
                else -> Ignored
            }
        }

        /** 整轮输出超出回放容量时，服务端改发这条错误；任务仍在运行，结束后历史完整。 */
        private const val REPLAY_UNAVAILABLE = "Live replay exceeded its capacity"

        private fun errorText(e: Json?): String? =
            if (e == null) null else e.string ?: e["message"]?.string ?: e["code"]?.string ?: "未知错误"
    }
}
