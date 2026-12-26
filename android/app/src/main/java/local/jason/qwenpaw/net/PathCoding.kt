package local.jason.qwenpaw.net

import local.jason.qwenpaw.BuildVariant
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object PathCoding {
    fun segment(s: String): String = buildString {
        for (b in s.toByteArray()) {
            val c = (b.toInt() and 0xFF).toChar()
            if (c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c in "-._~") append(c) else append("%%%02X".format(c.code))
        }
    }

    /**
     * 服务端文件地址 → `/api/files/preview/...` 的编码路径；不是服务器文件时返回 null。
     * 预览接口在框架解码之后又 `unquote` 一次，所以磁盘路径里的 `%` 要多编码一层；
     * `file://` 地址本身已编码过一层，不再追加。
     */
    fun previewPath(raw: String): String? {
        val isFileURL = raw.startsWith("file://")
        val path = if (isFileURL) raw.removePrefix("file://") else raw
        if (!path.startsWith("/") || path.startsWith("//") || path.length < 2) return null
        val once = if (isFileURL) path.drop(1) else path.drop(1).replace("%", "%25")
        return "/api/files/preview/" + once.split("/").joinToString("/", transform = ::segment)
    }

    /** 只接受 https；调试构建额外允许模拟器访问本机的明文地址。 */
    fun normalizeServer(text: String): HttpUrl? {
        val s = text.trim().let { if ("://" in it) it else "https://$it" }
        val u = s.toHttpUrlOrNull() ?: return null
        if (u.username.isNotEmpty() || u.password.isNotEmpty()) return null
        if (!u.isHttps && u.host !in BuildVariant.cleartextHosts) return null
        return HttpUrl.Builder().scheme(u.scheme).host(u.host).port(u.port).build()
    }

    fun sameOrigin(a: HttpUrl, b: HttpUrl) = a.scheme == b.scheme && a.host == b.host && a.port == b.port
}

/** 不带末尾斜杠的来源地址，用作保存和密钥索引。 */
val HttpUrl.origin: String get() = toString().removeSuffix("/")
