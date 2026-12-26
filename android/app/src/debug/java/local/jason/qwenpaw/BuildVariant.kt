package local.jason.qwenpaw

import android.content.Intent

/** 仅调试构建：允许连本机模拟服务器，并给界面测试留入口。 */
object BuildVariant {
    val cleartextHosts = setOf("10.0.2.2", "127.0.0.1", "localhost")
    var asrBase: String? = null
    /** 界面测试用示例录音代替麦克风，模拟器不一定能录音。 */
    var voiceSample = false
    var testServer: String? = null

    fun configure(intent: Intent) {
        intent.getStringExtra("asrBase")?.let { asrBase = it.ifEmpty { null } }
        if (intent.hasExtra("voiceSample")) voiceSample = intent.getBooleanExtra("voiceSample", false)
        intent.getStringExtra("server")?.let { testServer = it }
    }
}
