package local.jason.qwenpaw.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.content.MediaType
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.hasMediaType
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import local.jason.qwenpaw.BuildVariant
import local.jason.qwenpaw.model.Attachment
import local.jason.qwenpaw.net.*
import local.jason.qwenpaw.state.Conversation
import local.jason.qwenpaw.state.UploadPreparer
import local.jason.qwenpaw.state.VoiceInput
import java.io.File
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** 平时是一行胶囊；点开后变成两行：上面输入，下面是附件、模型与思考强度、语音、发送。 */
@Composable
fun Composer(c: Conversation, onSend: () -> Unit) {
    val shape = RoundedCornerShape(27.dp)
    if (!c.isWritable) {
        Row(Modifier.floating(shape).padding(horizontal = 18.dp, vertical = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Icon(Icons.Lock, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(if (c.chat?.archived == true) "已归档的会话只能查看" else "来自 ${c.chat?.channel ?: "其他渠道"} 的会话只能查看", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }

    val w = LocalWorkspace.current
    val app = LocalApp.current
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val voice = remember { VoiceInput(w.scope) }
    var focused by remember { mutableStateOf(false) }
    var addMenu by remember { mutableStateOf(false) }
    var models by remember { mutableStateOf(false) }
    var voiceSetup by remember { mutableStateOf(false) }
    var serverTranscribes by remember { mutableStateOf(false) }
    val empty by remember(c) { derivedStateOf { c.input.text.isEmpty() } }
    val expanded = focused || addMenu || models || voice.isActive || !empty || c.uploads.isNotEmpty()

    fun attach(uri: Uri, fallback: String) {
        val resolver = context.contentResolver
        w.scope.launch {
            try {
                val source = withContext(Dispatchers.IO) { UploadPreparer.describe(resolver, uri, fallback) }
                c.attach(source.name, UploadPreparer.kind(source.mime)) { UploadPreparer.load(resolver, uri, source) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { c.alert = e.userMessage }
        }
    }
    fun stamp() = LocalTime.now().format(DateTimeFormatter.ofPattern("HHmmss"))

    var photoPath by rememberSaveable { mutableStateOf<String?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        photoPath?.let { path -> if (ok) attach(Media.uri(context, File(path)), "拍照-${stamp()}") else File(path).delete() }
        photoPath = null
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(9)) { list -> list.forEach { attach(it, "图片-${stamp()}") } }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { list -> list.forEach { attach(it, "文件-${stamp()}") } }

    fun record() = voice.start(
        transcribe = { wav ->
            val key = app.secrets.load(Transcriber.HOST)
            if (key != null) Transcriber.transcribe(wav, app.prefs.asrModel ?: Transcriber.MODELS[0].id, key) else w.api.transcribe(wav)
        },
        deliver = { c.draft = Transcriber.append(it, c.draft); c.saveDraft() }, onError = { c.alert = it })
    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) record() else c.alert = "没有麦克风权限，请在系统设置的 QwenPaw 里允许使用麦克风"
    }
    fun startVoice() {
        scope.launch {
            if (app.secrets.load(Transcriber.HOST) == null && !serverTranscribes) {
                try { serverTranscribes = w.api.transcriptionEnabled() } catch (e: ApiError) { c.alert = e.userMessage; return@launch }
                if (!serverTranscribes) { voiceSetup = true; return@launch }
            }
            if (BuildVariant.voiceSample || context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) record()
            else microphone.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    LaunchedEffect(voice.phase == VoiceInput.Phase.Recording) { if (voice.phase == VoiceInput.Phase.Recording) haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) voice.finish() }
        lifecycle.addObserver(o)
        onDispose { lifecycle.removeObserver(o); voice.cancel() }
    }
    // 收起键盘即结束输入，没有内容时缩回一行。
    val ime = WindowInsets.isImeVisible
    var hadIme by remember { mutableStateOf(false) }
    LaunchedEffect(ime) { if (hadIme && !ime && !addMenu) focusManager.clearFocus(); hadIme = ime }
    LaunchedEffect(expanded, models, c.chat?.id, w.model(c)) { if (expanded && !models) c.reloadThinking() }

    val progress by animateFloatAsState(if (expanded) 1f else 0f, if (LocalReduceMotion.current) snap() else spring(1f, 700f), label = "composer")
    Column(Modifier.floating(shape).contentReceiver { content ->
        if (!content.hasMediaType(MediaType.Image)) content
        else content.consume { item -> item.uri?.let { attach(it, "粘贴-${stamp()}"); true } ?: false }
    }) {
        if (c.uploads.isNotEmpty()) Uploads(c)
        Layout({
            Box(Modifier.layoutId("add")) {
                RoundButton(Icons.Plus, "添加附件", size = 38.dp, iconSize = 20.dp, container = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)) { addMenu = true }
                DropdownMenu(addMenu, { addMenu = false }, shape = RoundedCornerShape(18.dp)) {
                    MenuItem("拍照", Icons.Camera) {
                        addMenu = false
                        val file = Media.temp(context, "拍照-${stamp()}.jpg")
                        photoPath = file.path
                        try { camera.launch(Media.uri(context, file)) } catch (_: android.content.ActivityNotFoundException) { photoPath = null; c.alert = "没有可用的相机 App" }
                    }
                    MenuItem("照片或视频", Icons.Photo) { addMenu = false; gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }
                    MenuItem("文件", Icons.File) { addMenu = false; try { files.launch(arrayOf("*/*")) } catch (_: android.content.ActivityNotFoundException) { c.alert = "没有可用的文件管理器" } }
                }
            }
            BasicTextField(c.input, Modifier.layoutId("input").testTag("composer.text").onFocusChanged { focused = it.isFocused },
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface), lineLimits = TextFieldLineLimits.MultiLine(1, 6),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), decorator = { inner ->
                    Box(Modifier.padding(vertical = 13.dp)) {
                        if (empty) Text("发消息", color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        inner()
                    }
                })
            Box(Modifier.layoutId("middle").alpha(progress)) { if (voice.isActive) VoiceBar(voice) else if (expanded) CapFont { ModelPill(c) { models = true } } }
            Box(Modifier.layoutId("mic")) { if (!voice.isActive) RoundButton(Icons.Mic, "语音输入", Modifier.testTag("composer.mic"), 38.dp, 20.dp, onClick = ::startVoice) }
            Box(Modifier.layoutId("action")) {
                if (!voice.isActive) {
                    Swap(c.isBusy) { busy -> if (busy) ActionButton(Icons.Stop, "停止生成", MaterialTheme.colorScheme.onSurface, c.phase != Conversation.Phase.Stopping && c.chat != null) { w.scope.launch { c.stop() } }
                    else ActionButton(Icons.ArrowUp, "发送", MaterialTheme.colorScheme.primary, c.canSend) { c.send(); onSend() } }
                }
            }
        }) { parts, k ->
            // 两种状态用同一组控件，只改变位置，输入焦点和菜单不会因展开而丢失。
            val all = parts.associateBy { it.layoutId }
            val pad = 8.dp.roundToPx()
            val button = 38.dp.roundToPx()
            val loose = Constraints()
            val add = all.getValue("add").measure(loose)
            val mic = all.getValue("mic").measure(loose)
            val action = all.getValue("action").measure(loose)
            val right = k.maxWidth - pad - button
            val inputWidth = if (expanded) k.maxWidth - pad * 4 else right - pad - button - pad - (pad + button + pad)
            val input = all.getValue("input").measure(Constraints.fixedWidth(maxOf(0, inputWidth)))
            val middleWidth = if (voice.isActive) k.maxWidth - pad * 2 else right - pad * 2 - button - (pad * 2 + button)
            val middle = all.getValue("middle").measure(Constraints(maxWidth = maxOf(0, middleWidth)))
            val row = maxOf(button, middle.height)
            val one = maxOf(button + pad * 2, input.height)
            val height = lerp(one, input.height + row + pad, progress)
            layout(k.maxWidth, height) {
                val bottom = height - pad
                input.place(lerp(pad + button + pad, pad * 2, progress), lerp((one - input.height) / 2, 0, progress))
                if (!voice.isActive) {
                    add.place(pad, bottom - button)
                    mic.place(right - pad - button, bottom - button)
                    action.place(right, bottom - button)
                }
                if (middle.width > 0) middle.place(if (voice.isActive) pad else pad * 2 + button, bottom - (row + middle.height) / 2)
            }
        }
    }
    if (models) ModelSheet(c) { models = false }
    if (voiceSetup) FullScreen({ voiceSetup = false }) { VoiceSettings({ voiceSetup = false }) { voiceSetup = false } }
}

@Composable
private fun ActionButton(icon: ImageVector, label: String, color: Color, enabled: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val alpha by animateFloatAsState(if (enabled) 1f else 0.35f, tween(150), label = "enabled")
    Box(Modifier.size(38.dp).pressable(source).alpha(alpha).clip(CircleShape).background(color).clickable(source, LocalIndication.current, enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = label }, Alignment.Center) {
        Icon(icon, null, Modifier.size(19.dp), tint = MaterialTheme.colorScheme.canvas)
    }
}

@Composable
private fun ModelPill(c: Conversation, onClick: () -> Unit) {
    val slot = LocalWorkspace.current.model(c)
    val effort = c.effort
    Row(Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)).clickable(role = Role.Button, onClick = onClick)
        .semantics { contentDescription = "模型与思考强度"; stateDescription = listOfNotNull(slot?.model, effort).joinToString("，") }.heightIn(min = 38.dp).padding(horizontal = 14.dp),
        Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Text(slot?.model?.substringAfterLast('/') ?: "选择模型", Modifier.weight(1f, false), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        if (effort != null) Text(effort, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

/** 录音、转写和失败时替换底部按钮行，已输入的文字仍然可见。 */
@Composable
private fun VoiceBar(voice: VoiceInput) = CapFont {
    val reduce = LocalReduceMotion.current
    Row(Modifier.fillMaxWidth().testTag("voice"), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        RoundButton(Icons.Close, "取消语音输入", size = 38.dp, iconSize = 18.dp, container = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f), onClick = voice::cancel)
        val style = MaterialTheme.typography.bodyMedium
        when (val p = voice.phase) {
            VoiceInput.Phase.Recording -> {
                val size by animateFloatAsState(1f + if (reduce) 0f else voice.level * 0.9f, label = "level")
                Box(Modifier.size(10.dp).scale(size).background(MaterialTheme.colorScheme.error, CircleShape))
                Text("正在录音 %d:%02d".format(voice.elapsed / 60, voice.elapsed % 60), Modifier.weight(1f), style = style.copy(fontFeatureSettings = "tnum"))
                ActionButton(Icons.Check, "完成录音", MaterialTheme.colorScheme.primary, true, voice::finish)
            }
            VoiceInput.Phase.Starting -> { Spinner(); Text("正在打开麦克风…", style = style) }
            VoiceInput.Phase.Transcribing -> { Paw(22.dp, animated = true); Text("正在转写…", style = style) }
            is VoiceInput.Phase.Failed -> {
                Text(p.why, Modifier.weight(1f), style = style, color = MaterialTheme.colorScheme.error, maxLines = 3, overflow = TextOverflow.Ellipsis)
                TextButton(voice::retry) { Text("重试") }
            }
            VoiceInput.Phase.Idle -> Unit
        }
    }
}

@Composable
private fun Uploads(c: Conversation) = CapFont(1.5f) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, top = 10.dp), Arrangement.spacedBy(8.dp)) {
        c.uploads.forEach { u ->
            key(u.id) {
                Row(Modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)).padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    val image = remember(u.preview) { u.preview?.let { UploadPreparer.decode(it, 160) } }
                    if (image != null) Image(image.asImageBitmap(), null, Modifier.padding(vertical = 5.dp).size(40.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
                    else Box(Modifier.size(36.dp, 50.dp), Alignment.Center) { Icon(if (u.kind == Attachment.Kind.VIDEO) Icons.Film else Icons.File, null, Modifier.size(20.dp)) }
                    Column(Modifier.padding(start = 8.dp).widthIn(max = 150.dp)) {
                        Text(u.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        val state = u.state
                        Text(when (state) { Conversation.Upload.State.Uploading -> "上传中…"; is Conversation.Upload.State.Ready -> "已就绪"; is Conversation.Upload.State.Failed -> state.why }, style = MaterialTheme.typography.labelSmall,
                            maxLines = 2, overflow = TextOverflow.Ellipsis, color = if (state is Conversation.Upload.State.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    RoundButton(Icons.Close, "移除 ${u.name}", size = 38.dp, iconSize = 15.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant) { c.removeUpload(u.id) }
                }
            }
        }
    }
}
