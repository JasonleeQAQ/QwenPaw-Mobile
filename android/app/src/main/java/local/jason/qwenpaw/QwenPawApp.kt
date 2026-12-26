package local.jason.qwenpaw

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import local.jason.qwenpaw.core.KeystoreSecrets
import local.jason.qwenpaw.core.Preferences
import local.jason.qwenpaw.core.SharedKeyValues
import local.jason.qwenpaw.state.AppModel
import java.io.File
import kotlin.concurrent.thread

class QwenPawApp : Application() {
    lateinit var model: AppModel; private set

    override fun onCreate() {
        super.onCreate()
        fun store(name: String) = SharedKeyValues(getSharedPreferences(name, Context.MODE_PRIVATE))
        model = AppModel(Preferences(store("preferences")), KeystoreSecrets(store("secrets")))
        // 上次打开附件、拍照留下的临时文件。
        thread { File(cacheDir, "shared").deleteRecursively() }

        val main = Handler(Looper.getMainLooper())
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { main.post { model.workspace?.networkChanged(true) } }
            override fun onLost(network: Network) { main.post { model.workspace?.networkChanged(false) } }
        })
    }
}
