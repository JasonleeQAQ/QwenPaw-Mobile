package local.jason.qwenpaw.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import local.jason.qwenpaw.BuildVariant
import local.jason.qwenpaw.net.PathCoding
import local.jason.qwenpaw.net.userMessage
import local.jason.qwenpaw.state.AppModel
import local.jason.qwenpaw.state.Workspace
import java.net.InetAddress

@Composable
fun Root(app: AppModel) = AppTheme {
    CompositionLocalProvider(LocalApp provides app) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.canvas)) {
            when (val phase = app.phase) {
                AppModel.Phase.Launching -> Centered { Paw(48.dp, animated = true); Text("正在连接…", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                AppModel.Phase.LoggedOut -> Login()
                is AppModel.Phase.Offline -> {
                    val allow = rememberLocalNetworkGate()
                    val scope = rememberCoroutineScope()
                    Notice(Icons.Alert, "连接不上服务器", phase.reason) {
                        Button({ scope.launch { allow(app.prefs.serverAddress); app.start() } }) { Text("重试") }
                        OutlinedButton(app::changeServer) { Text("更换服务器") }
                    }
                }
                is AppModel.Phase.LoggedIn -> CompositionLocalProvider(LocalWorkspace provides phase.workspace) { key(phase.workspace) { Main(phase.workspace) } }
            }
        }
    }
}

/** Android 17 起访问局域网要授权。只有服务器解析到局域网地址时才询问，拒绝后照常连接并显示错误。 */
@Composable
private fun rememberLocalNetworkGate(): suspend (String) -> Unit {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<CompletableDeferred<Unit>?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { pending?.complete(Unit); pending = null }
    return remember(context) {
        gate@{ address ->
            if (!needsLocalNetwork(context, address)) return@gate
            val wait = CompletableDeferred<Unit>()
            pending = wait
            launcher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
            wait.await()
        }
    }
}

private suspend fun needsLocalNetwork(context: Context, address: String): Boolean {
    if (Build.VERSION.SDK_INT < 37 || context.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED) return false
    val host = PathCoding.normalizeServer(address)?.host ?: return false
    return withContext(Dispatchers.IO) { runCatching { InetAddress.getAllByName(host).any { it.isSiteLocalAddress || it.isLinkLocalAddress } }.getOrDefault(false) }
}

@Composable
private fun Login() {
    val app = LocalApp.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val allow = rememberLocalNetworkGate()
    var server by remember { mutableStateOf(BuildVariant.testServer ?: app.prefs.serverAddress) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val ready = !busy && server.isNotBlank() && username.isNotEmpty() && password.isNotEmpty()

    fun submit() {
        if (!ready) return
        focus.clearFocus()
        busy = true
        error = null
        app.loginNotice = null
        scope.launch {
            try { allow(server); app.login(server, username, password); password = "" } catch (e: CancellationException) { throw e
            } catch (e: Exception) { error = e.userMessage } finally { busy = false }
        }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow).verticalScroll(rememberScrollState()).safeDrawingPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 480.dp), Arrangement.spacedBy(28.dp), Alignment.CenterHorizontally) {
            Column(Modifier.padding(top = 40.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                Paw(64.dp, animated = busy)
                Text("QwenPaw", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                Text("登录到你的服务器", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(Modifier.clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.floating)) {
                LoginRow("服务器") { Field(server, { server = it }, "https://example.com", Modifier.fillMaxWidth().testTag("login.server"), KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next)) }
                Line()
                LoginRow("用户名") { Field(username, { username = it }, "必填", Modifier.fillMaxWidth().testTag("login.username").semantics { contentType = ContentType.Username }, KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next)) }
                Line()
                LoginRow("密码") { Field(password, { password = it }, "必填", Modifier.fillMaxWidth().testTag("login.password").semantics { contentType = ContentType.Password },
                    KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Go), secret = true, actions = KeyboardActions(onGo = { submit() })) }
            }
            (error ?: app.loginNotice)?.let {
                Row(Modifier.testTag("login.error"), Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Alert, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.error)
                    Text(it, color = MaterialTheme.colorScheme.error)
                }
            }
            Button(::submit, Modifier.fillMaxWidth().heightIn(min = 54.dp), enabled = ready || busy) {
                if (busy) { Spinner(18.dp, MaterialTheme.colorScheme.onPrimary); Spacer(Modifier.width(10.dp)) }
                Text(if (busy) "正在登录" else "登录", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
private fun LoginRow(title: String, field: @Composable () -> Unit) {
    // 大字号下标签单独一行，输入框才有足够宽度。
    if (LocalDensity.current.fontScale > 1.4f) Column(Modifier.padding(16.dp, 12.dp)) { Text(title, style = MaterialTheme.typography.labelLarge); field() }
    else Row(Modifier.padding(16.dp, 16.dp), Arrangement.spacedBy(12.dp)) { Text(title, Modifier.widthIn(min = 60.dp)); field() }
}

@Composable
private fun Main(workspace: Workspace) {
    val density = LocalDensity.current
    val focus = LocalFocusManager.current
    val reduce = LocalReduceMotion.current
    val scope = rememberCoroutineScope()
    val offset = remember { Animatable(0f) }
    var open by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    LaunchedEffect(workspace) { workspace.load() }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        // 聊天页整体右移露出下层侧边栏；横屏时还要让过左侧安全区。
        val inset = WindowInsets.safeDrawing.getLeft(density, LocalLayoutDirection.current)
        val width = with(density) { minOf(maxWidth * 0.88f, 400.dp).roundToPx() } + inset
        val full = width.toFloat()

        fun set(target: Boolean, velocity: Float = 0f) {
            if (target && !open) workspace.scope.launch { workspace.refreshChats() }
            focus.clearFocus()
            open = target
            scope.launch {
                val to = if (target) full else 0f
                if (reduce) offset.snapTo(to) else offset.animateTo(to, spring(Spring.DampingRatioNoBouncy, 420f), velocity)
            }
        }
        // 旋转后宽度变了，停在新的开合位置。
        LaunchedEffect(full) { offset.updateBounds(0f, full); offset.snapTo(if (open) full else 0f) }

        PredictiveBackHandler(open) { events ->
            try { events.collect { offset.snapTo(full * (1 - it.progress * 0.3f)) }; set(false) } catch (e: CancellationException) { set(true); throw e }
        }

        // 拖动挂在最外层：手指移动超过阈值后由它接管，行上的点按随之取消，不会误触会话。
        Box(Modifier.fillMaxSize().draggable(rememberDraggableState { d -> scope.launch { offset.snapTo(offset.value + d) } }, Orientation.Horizontal, enabled = !settings, onDragStopped = { v ->
            // 甩动看方向，慢拖看是否过了三成。
            val fling = with(density) { 300.dp.toPx() }
            set(if (kotlin.math.abs(v) > fling) v > 0 else if (open) offset.value > full * 0.7f else offset.value > full * 0.3f, v)
        })) {
            Box(Modifier.width(with(density) { width.toDp() }).fillMaxHeight().layout { m, c ->
                val p = m.measure(c)
                // 完全收起时不放置，读屏和点按都碰不到它。
                layout(p.width, p.height) { if (open || offset.value > 0f) p.placeRelativeWithLayer(0, 0) { translationX = (offset.value - full) * 0.25f } }
            }) { Sidebar(close = { set(false) }, openSettings = { settings = true }) }

            val outline = MaterialTheme.colorScheme.outlineVariant
            Box(Modifier.fillMaxSize().graphicsLayer {
                translationX = offset.value
                if (offset.value > 0f) { shape = RoundedCornerShape(36.dp); clip = true }
            }.background(MaterialTheme.colorScheme.canvas)
                .drawWithContent { drawContent(); if (offset.value > 0f) drawRect(Color.Black, alpha = 0.18f * offset.value / full) }
                .then(if (open) Modifier.border(1.dp, outline, RoundedCornerShape(36.dp)) else Modifier)) {
                Box(if (open) Modifier.clearAndSetSemantics {} else Modifier) {
                    val c = workspace.current
                    val error = workspace.listError
                    if (c != null) key(c.key) { ChatScreen(c) { set(true) } }
                    else if (error != null) Notice(Icons.Alert, "加载失败", error) { Button({ scope.launch { workspace.load() } }) { Text("重试") } }
                    else Centered { Paw(40.dp, animated = true); Text("正在加载…", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                if (open) Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { set(false) } })
            }
        }
        AnimatedVisibility(settings, enter = if (reduce) EnterTransition.None else slideInVertically { it / 6 } + fadeIn(), exit = if (reduce) ExitTransition.None else slideOutVertically { it / 6 } + fadeOut()) {
            Settings { settings = false }
        }
    }
    workspace.alert?.let { Message("操作失败", it) { workspace.alert = null } }
}
