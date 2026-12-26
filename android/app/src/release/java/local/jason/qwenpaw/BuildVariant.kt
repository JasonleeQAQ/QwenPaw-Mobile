package local.jason.qwenpaw

import android.content.Intent

object BuildVariant {
    val cleartextHosts = emptySet<String>()
    val asrBase: String? = null
    const val voiceSample = false
    val testServer: String? = null
    @Suppress("UNUSED_PARAMETER") fun configure(intent: Intent) = Unit
}
