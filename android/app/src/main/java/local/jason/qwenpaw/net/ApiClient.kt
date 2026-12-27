package local.jason.qwenpaw.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import local.jason.qwenpaw.core.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSource
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** 已确认 HTTP 2xx 的 SSE 流。关闭会立即中断正在进行的读取。 */
class EventStream(private val call: Call, private val response: Response) : Closeable {
    val source: BufferedSource = response.body.source()
    override fun close() { call.cancel() }
}

object Http {
    /** 只跟随同源重定向，避免 Token 或消息被带到别的站点。 */
    private val sameOriginRedirects = Interceptor { chain ->
        var response = chain.proceed(chain.request())
        repeat(3) {
            if (response.code !in setOf(301, 302, 307, 308)) return@Interceptor response
            val next = response.header("Location")?.let { response.request.url.resolve(it) } ?: return@Interceptor response
            if (!PathCoding.sameOrigin(next, response.request.url)) return@Interceptor response
            if (response.code < 307 && response.request.method != "GET") return@Interceptor response
            val request = response.request.newBuilder().url(next).build()
            response.close()
            response = chain.proceed(request)
        }
        response
    }

    /** 默认使用系统证书校验，不做任何放宽；不留缓存、不存 Cookie、不记日志。 */
    val client: OkHttpClient = OkHttpClient.Builder()
        .dispatcher(Dispatcher().apply { maxRequests = 64; maxRequestsPerHost = 32 })
        .followRedirects(false).followSslRedirects(false).addInterceptor(sameOriginRedirects)
        .connectTimeout(15, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
        .build()

    /** 会改变服务端状态的请求：每次用新连接且从不自动重试，保证不会重复提交。 */
    val once: OkHttpClient = client.newBuilder().retryOnConnectionFailure(false).connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS)).build()

    suspend fun Call.await(): Response = suspendCancellableCoroutine { c ->
        c.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { if (c.isActive) c.resumeWithException(e) }
            override fun onResponse(call: Call, response: Response) {
                if (c.isActive) c.resume(response) else response.close()
            }
        })
    }
}

/** 登录后与一台服务器通信。Token 只进请求头，不进地址、日志和错误文字。 */
class ApiClient(val server: HttpUrl, @Volatile private var token: String?, private val onUnauthorized: () -> Unit) {
    fun setToken(value: String?) { token = value }

    /** [path] 必须已完成百分号编码。 */
    fun request(method: String, path: String, query: Map<String, String?> = emptyMap(), body: RequestBody? = null): Request {
        val url = server.newBuilder().encodedPath(path)
        val q = query.filterValues { it != null }.toSortedMap()
        if (q.isNotEmpty()) url.encodedQuery(q.entries.joinToString("&") { PathCoding.segment(it.key) + "=" + PathCoding.segment(it.value!!) })
        return Request.Builder().url(url.build()).method(method, body ?: if (method in setOf("POST", "PUT", "PATCH")) EMPTY else null)
            .apply { token?.let { header("Authorization", "Bearer $it") } }.build()
    }

    private fun check(response: Response, body: String) {
        if (response.isSuccessful) return
        val json = Json.parseOrNull(body)
        val detail = json?.get("detail")?.string ?: json?.get("message")?.string ?: json?.get("error")?.string
        throw when (response.code) {
            401 -> {
                // 旧 Token 的迟到 401 不应把新登录踢下线。
                val sent = response.request.header("Authorization")
                if (sent != null && sent == token?.let { "Bearer $it" }) onUnauthorized()
                ApiError.Unauthorized()
            }
            404 -> ApiError.NotFound()
            409 -> ApiError.Conflict(detail)
            423 -> ApiError.Locked()
            429 -> ApiError.RateLimited()
            else -> ApiError.Http(response.code, detail)
        }
    }

    suspend fun bytes(request: Request, timeout: Long = 30): ByteArray = withContext(Dispatchers.IO) {
        val base = if (request.method == "GET") Http.client else Http.once
        val client = if (timeout == 30L) base else base.newBuilder().readTimeout(timeout, TimeUnit.SECONDS).build()
        try {
            with(Http) { client.newCall(request).await() }.use { r ->
                val data = r.body.bytes()
                if (!r.isSuccessful) check(r, String(data))
                data
            }
        } catch (e: IOException) { throw ApiError.of(e) }
    }

    suspend fun send(method: String, path: String, query: Map<String, String?> = emptyMap(), body: Json? = null, timeout: Long = 30): Json {
        val data = bytes(request(method, path, query, body?.encode()?.toRequestBody(JSON)), timeout)
        if (data.isEmpty()) return Json.Null
        // 模型列表可能超过 1 MB，解析不能占用界面线程。
        return withContext(Dispatchers.Default) { Json.parseOrNull(String(data)) } ?: throw ApiError.BadResponse()
    }

    /** 打开 SSE 流。返回前已确认 HTTP 状态为 2xx。服务器每 25 秒有心跳，90 秒没有任何数据就视为断线。 */
    suspend fun openStream(path: String, query: Map<String, String?> = emptyMap(), body: Json): EventStream = withContext(Dispatchers.IO) {
        val request = request("POST", path, query, body.encode().toRequestBody(JSON)).newBuilder().header("Accept", "text/event-stream").build()
        val call = STREAM.newCall(request)
        try {
            val r = with(Http) { call.await() }
            if (!r.isSuccessful) r.use { check(it, it.peekBody(65536).string()) }
            EventStream(call, r)
        } catch (e: IOException) { throw ApiError.of(e) }
    }

    companion object {
        val JSON = "application/json".toMediaType()
        private val EMPTY = ByteArray(0).toRequestBody()
        private val STREAM = Http.once.newBuilder().readTimeout(90, TimeUnit.SECONDS).build()
    }
}
