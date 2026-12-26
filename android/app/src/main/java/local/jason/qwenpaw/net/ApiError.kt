package local.jason.qwenpaw.net

import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

sealed class ApiError(override val message: String) : Exception(message) {
    data object InvalidServer : ApiError("服务器地址无效，请填写 https 地址") { private fun readResolve(): Any = InvalidServer }
    class Unauthorized : ApiError("登录已失效，请重新登录")
    class Locked : ApiError("账号或当前网络已被临时锁定，请稍后再试")
    class RateLimited : ApiError("请求过于频繁，请稍后再试")
    class Conflict(detail: String?) : ApiError(detail ?: "操作冲突，请刷新后重试")
    class NotFound : ApiError("内容不存在或已被删除")
    class Http(val code: Int, detail: String?) :
        ApiError(if (code == 413) "文件超过服务器允许的大小" else detail?.let { "$it（$code）" } ?: "服务器返回错误 $code")
    class BadResponse : ApiError("服务器返回了无法识别的内容")
    /** [sent] 表示请求可能已经送达。 */
    class Network(message: String, val sent: Boolean) : ApiError(message)
    class Message(message: String) : ApiError(message)

    /** 请求是否可能已送达服务端但客户端没收到结果。 */
    val isAmbiguous: Boolean get() = when (this) {
        is Network -> sent
        is Http -> code >= 500
        is BadResponse -> true
        else -> false
    }

    companion object {
        fun of(e: IOException): ApiError = when (e) {
            is UnknownHostException, is ConnectException, is NoRouteToHostException -> Network("无法连接到服务器", false)
            is SSLPeerUnverifiedException -> Network("服务器证书校验失败", false)
            is SSLHandshakeException ->
                Network(if (generateSequence<Throwable>(e) { it.cause }.any { it is CertificateException }) "服务器证书校验失败" else "无法建立安全连接", false)
            is SocketTimeoutException -> Network("连接超时", true)
            else -> Network("网络连接中断", true)
        }
    }
}

val Throwable.userMessage: String get() = when (this) {
    is ApiError -> message
    is IOException -> ApiError.of(this).message
    is SecurityException -> "没有权限读取所选内容"
    is OutOfMemoryError -> "内容过大，手机内存不足"
    else -> "操作失败，请重试"
}
