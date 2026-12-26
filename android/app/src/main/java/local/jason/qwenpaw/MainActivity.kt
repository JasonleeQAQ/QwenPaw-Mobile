package local.jason.qwenpaw

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import local.jason.qwenpaw.ui.Root

class MainActivity : ComponentActivity() {
    private val model get() = (application as QwenPawApp).model

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BuildVariant.configure(intent)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false
        setContent { Box(Modifier.semantics { testTagsAsResourceId = true }) { Root(model) } }
        model.start()
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); BuildVariant.configure(intent) }
    override fun onStart() { super.onStart(); model.workspace?.sceneChanged(true, SystemClock.elapsedRealtime()) }
    override fun onStop() { super.onStop(); model.workspace?.sceneChanged(false, SystemClock.elapsedRealtime()) }
}
