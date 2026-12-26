package local.jason.qwenpaw.state

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import local.jason.qwenpaw.model.Attachment
import local.jason.qwenpaw.net.ApiError
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

object UploadPreparer {
    const val MAX_BYTES = 45L * 1024 * 1024
    /** 服务端能直接校验的图片格式；其余（HEIC 等）转成 JPEG。 */
    private val PASSTHROUGH = setOf("image/jpeg", "image/png", "image/gif", "image/webp")

    class Prepared(val data: ByteArray, val name: String, val kind: Attachment.Kind, val mime: String, val preview: ByteArray? = null)

    fun kind(mime: String?) = when {
        mime == null -> Attachment.Kind.FILE
        mime.startsWith("image/") && mime != "image/svg+xml" -> Attachment.Kind.IMAGE
        mime.startsWith("video/") -> Attachment.Kind.VIDEO
        mime.startsWith("audio/") -> Attachment.Kind.AUDIO
        else -> Attachment.Kind.FILE
    }

    fun checkSize(n: Long) {
        if (n > MAX_BYTES) throw ApiError.Message("超过 45 MB，无法上传")
        if (n == 0L) throw ApiError.Message("文件为空")
    }

    class Source(val name: String, val mime: String?, val size: Long?)

    /** 只读元数据，不读内容。[fallback] 用于没有文件名的来源（剪贴板、相机）。 */
    fun describe(resolver: ContentResolver, uri: Uri, fallback: String): Source {
        val mime = resolver.getType(uri)
        var name: String? = null
        var size: Long? = null
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst()) { name = it.getString(0); if (!it.isNull(1)) size = it.getLong(1).takeIf { n -> n > 0 } /* 有的来源用 0 表示未知 */ }
            }
        }
        val ext = mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
        val shown = name?.takeIf { it.isNotBlank() } ?: (fallback + (ext?.let { ".$it" } ?: ""))
        return Source(shown, mime, size)
    }

    fun load(resolver: ContentResolver, uri: Uri, source: Source): Prepared {
        // 原图可能超限但转码后变小，需要转码的图片放到转码后再检查。
        val convert = kind(source.mime) == Attachment.Kind.IMAGE && source.mime !in PASSTHROUGH
        if (!convert) source.size?.let(::checkSize)
        val limit = if (convert) MAX_BYTES * 3 else MAX_BYTES
        val data = resolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream(source.size?.coerceIn(0, limit)?.toInt() ?: 65536)
            val buffer = ByteArray(65536)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                if (out.size() > limit) throw ApiError.Message("超过 45 MB，无法上传")
            }
            out.toByteArray()
        } ?: throw ApiError.Message("无法读取所选内容")
        return prepare(data, source.name, source.mime)
    }

    fun prepare(data: ByteArray, name: String, mime: String?): Prepared {
        val kind = kind(mime)
        if (kind != Attachment.Kind.IMAGE) { checkSize(data.size.toLong()); return Prepared(data, name, kind, mime ?: "application/octet-stream") }
        checkSize(minOf(data.size.toLong(), 1)) // 空文件
        var actual = mime!!
        val preview = decode(data, 160) { actual = it }
        if (preview == null) { checkSize(data.size.toLong()); return Prepared(data, name, Attachment.Kind.FILE, mime) } // 认不出的图片按文件上传
        val thumb = ByteArrayOutputStream().also { preview.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        if (actual in PASSTHROUGH) {
            checkSize(data.size.toLong())
            return Prepared(data, rename(name, actual), Attachment.Kind.IMAGE, actual, thumb)
        }
        val full = decode(data, 4096) {} ?: throw ApiError.Message("无法转换该图片")
        val jpeg = ByteArrayOutputStream().also { full.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
        checkSize(jpeg.size.toLong())
        return Prepared(jpeg, rename(name, "image/jpeg"), Attachment.Kind.IMAGE, "image/jpeg", thumb)
    }

    /** 扩展名跟实际格式一致；`photo.jpeg` 这类等价写法不改。 */
    private fun rename(name: String, mime: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        val fits = when (mime) { "image/jpeg" -> ext in setOf("jpg", "jpeg"); else -> ext == mime.removePrefix("image/") }
        return if (fits) name else name.substringBeforeLast('.') + "." + if (mime == "image/jpeg") "jpg" else mime.removePrefix("image/")
    }

    /** 按长边缩小解码，已处理拍摄方向；失败返回 null。 */
    fun decode(data: ByteArray, maxPixel: Int, onType: (String) -> Unit = {}): Bitmap? = try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(data))) { d, info, _ ->
            onType(info.mimeType)
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val long = maxOf(info.size.width, info.size.height)
            if (long > maxPixel) d.setTargetSize(maxOf(1, info.size.width * maxPixel / long), maxOf(1, info.size.height * maxPixel / long))
        }
    } catch (_: Exception) { null }
}
