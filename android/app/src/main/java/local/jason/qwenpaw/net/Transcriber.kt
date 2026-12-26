package local.jason.qwenpaw.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import local.jason.qwenpaw.BuildVariant
import local.jason.qwenpaw.core.Json
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

/** 语音转文字。默认由 QwenPaw 服务器转写；在本机填了硅基流动的 Key 时直接调用硅基流动。 */
object Transcriber {
    class Model(val id: String, val note: String)
    val MODELS = listOf(
        Model("FunAudioLLM/SenseVoiceSmall", "免费"),
        Model("TeleAI/TeleSpeechASR", "价格以官网为准"),
        Model("Qwen/Qwen3-ASR-1.7B", "按时长计费，官方接口文档未列出，可能不可用"),
    )
    /** 也是 Key 在加密存储里的名字。 */
    const val HOST = "https://api.siliconflow.cn"
    private val client = Http.once.newBuilder().readTimeout(90, TimeUnit.SECONDS).build()

    suspend fun transcribe(wav: ByteArray, model: String, key: String): String = withContext(Dispatchers.IO) {
        val boundary = "qwenpaw-" + UUID.randomUUID()
        val body = multipart(boundary, "voice.wav", "audio/wav", wav, "model" to model)
        val request = Request.Builder().url((BuildVariant.asrBase ?: HOST) + "/v1/audio/transcriptions").header("Authorization", "Bearer $key")
            .post(body.toRequestBody("multipart/form-data; boundary=$boundary".toMediaTypeOrNull())).build()
        try {
            with(Http) { client.newCall(request).await() }.use { parse(it.body.string(), it.code) }
        } catch (e: IOException) { throw ApiError.of(e) }
    }

    fun parse(data: String, status: Int): String {
        if (status == 200) return text(data)
        val json = Json.parseOrNull(data)
        val detail = json?.get("message")?.string ?: json?.string
        throw ApiError.Message(when (status) {
            401 -> "硅基流动的 API Key 无效，请在“设置 → 语音输入”里检查"
            429 -> "转写请求过于频繁，请稍后重试"
            else -> "转写失败（$status）" + (detail?.let { "：" + it.take(120) } ?: "")
        })
    }

    fun text(data: String): String {
        val raw = Json.parseOrNull(data)?.get("text")?.string ?: throw ApiError.BadResponse()
        return clean(raw).ifEmpty { throw ApiError.Message("没有识别到说话内容") }
    }

    /** SenseVoice 会在文字里附带情绪、背景音等标签和表情，语音输入不需要。 */
    fun clean(raw: String): String {
        val s = raw.replace(Regex("<\\|[^|>]*\\|>"), "")
        return buildString { s.codePoints().forEach { if (!isEmoji(it)) appendCodePoint(it) } }.trim()
    }

    private fun isEmoji(c: Int) = c in 0x1F000..0x1FAFF || c in 0x2600..0x27BF || c == 0xFE0F || c == 0x200D

    /** 接在已有文字后面；只有两边都是英文或数字时才补空格。 */
    fun append(text: String, draft: String): String {
        val l = draft.lastOrNull() ?: return text
        val f = text.firstOrNull() ?: return draft
        fun word(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9'
        return draft + (if (word(f) && (word(l) || l in ".,!?;:")) " " else "") + text
    }
}
