package local.jason.qwenpaw.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import local.jason.qwenpaw.core.Preferences
import local.jason.qwenpaw.core.SecretStore
import local.jason.qwenpaw.net.*

class AppModel(val prefs: Preferences, val secrets: SecretStore) {
    sealed interface Phase {
        data object Launching : Phase
        data object LoggedOut : Phase
        data class Offline(val reason: String) : Phase
        data class LoggedIn(val workspace: Workspace) : Phase
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    var phase by mutableStateOf<Phase>(Phase.Launching); private set
    var username by mutableStateOf(""); private set
    var loginNotice by mutableStateOf<String?>(null)
    val workspace: Workspace? get() = (phase as? Phase.LoggedIn)?.workspace
    private var starting = false

    fun start() {
        if (starting || (phase != Phase.Launching && phase !is Phase.Offline)) return
        starting = true
        phase = Phase.Launching
        scope.launch { try { resume() } finally { starting = false } }
    }

    private suspend fun resume() {
        val server = PathCoding.normalizeServer(prefs.serverAddress)
        val token = server?.let { secrets.load(it.origin) }
        if (token == null) { phase = Phase.LoggedOut; return }
        val api = client(server, token)
        try {
            username = api.verify()
            enter(api)
        } catch (_: ApiError.Unauthorized) {
            secrets.delete(server.origin)
            loginNotice = EXPIRED
            phase = Phase.LoggedOut
        } catch (e: ApiError) { phase = Phase.Offline(e.userMessage) }
    }

    /** 连不上时回到登录页改地址。旧 Token 仍加密保存，恢复后重开 App 仍可用。 */
    fun changeServer() { if (phase is Phase.Offline) phase = Phase.LoggedOut }

    suspend fun login(address: String, username: String, password: String) {
        val server = PathCoding.normalizeServer(address) ?: throw ApiError.InvalidServer
        val api = client(server, null)
        val token = try { api.login(username, password) } catch (_: ApiError.Unauthorized) { throw ApiError.Message("用户名或密码错误") }
        if (!secrets.save(server.origin, token)) throw ApiError.Message("系统密钥库不可用，无法安全保存登录状态")
        prefs.serverAddress = server.origin
        this.username = username
        loginNotice = null
        enter(api)
    }

    fun logout() {
        val api = workspace?.api ?: return
        scope.launch {
            // 先吊销；断网时也要保证本机退出。
            try { api.revokeToken() } catch (_: ApiError) {}
            if (workspace?.api === api) endSession(null)
        }
    }

    private fun client(server: okhttp3.HttpUrl, token: String?): ApiClient {
        lateinit var api: ApiClient
        api = ApiClient(server, token) { scope.launch { if (workspace?.api === api) endSession(EXPIRED) } }
        return api
    }

    private fun enter(api: ApiClient) {
        phase = Phase.LoggedIn(Workspace(api, prefs, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)))
    }

    private fun endSession(notice: String?) {
        val w = workspace ?: return
        secrets.delete(w.api.server.origin)
        w.api.setToken(null)
        username = ""
        loginNotice = notice
        phase = Phase.LoggedOut
        w.shutdown()
    }

    private companion object { const val EXPIRED = "登录已失效，请重新登录" }
}
