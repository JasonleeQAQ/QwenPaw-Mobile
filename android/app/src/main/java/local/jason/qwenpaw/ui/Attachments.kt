package local.jason.qwenpaw.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.util.Base64
import android.util.LruCache
import android.webkit.MimeTypeMap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import local.jason.qwenpaw.model.Attachment
import local.jason.qwenpaw.net.*
import local.jason.qwenpaw.state.UploadPreparer
import java.io.File
import java.util.UUID

/** 带 Token 读取服务器文件。 */
object Media {
    private val cache = object : LruCache<String, Bitmap>(64 shl 20) { override fun sizeOf(key: String, value: Bitmap) = value.byteCount }

    suspend fun data(url: String, api: ApiClient): ByteArray {
        if (url.startsWith("data:")) return withContext(Dispatchers.Default) {
            try { Base64.decode(url.substringAfter(','), Base64.DEFAULT) } catch (_: IllegalArgumentException) { throw ApiError.BadResponse() }
        }
        return api.file(PathCoding.previewPath(url) ?: throw ApiError.Message("不支持的文件地址"))
    }

    suspend fun image(url: String, max: Int, api: ApiClient): Bitmap {
        // 键里带服务器对象，换账号后不会读到上一个账号的图片。
        val key = "${System.identityHashCode(api)}|$max|$url"
        cache.get(key)?.let { return it }
        val bytes = data(url, api)
        val image = withContext(Dispatchers.Default) { UploadPreparer.decode(bytes, max) } ?: throw ApiError.Message("图片无法显示")
        cache.put(key, image)
        return image
    }

    fun temp(context: Context, name: String): File {
        val dir = File(context.cacheDir, "shared/" + UUID.randomUUID()).apply { mkdirs() }
        val safe = name.replace('/', '_').take(120)
        return File(dir, if (safe.isEmpty() || safe.startsWith(".")) "文件$safe" else safe)
    }
    fun uri(context: Context, file: File) = FileProvider.getUriForFile(context, context.packageName + ".files", file)!!

    /** 交给系统里的其他 App 打开；没有合适的就改为分享。 */
    fun open(context: Context, file: File, share: Boolean = false) {
        val uri = uri(context, file)
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "application/octet-stream"
        val send = Intent.createChooser(Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)
        if (share) return context.startActivity(send)
        try { context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) } catch (_: ActivityNotFoundException) { context.startActivity(send) }
    }
}

@Composable
fun Attachments(files: List<Attachment>, alignment: Alignment.Horizontal = Alignment.Start) = Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = alignment) {
    files.forEach { if (it.kind == Attachment.Kind.IMAGE) ServerImage(it) else FileChip(it) }
}

@Composable
private fun ServerImage(a: Attachment) {
    val api = LocalWorkspace.current.api
    var image by remember(a.url) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(a.url) { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var viewer by remember { mutableStateOf(false) }
    LaunchedEffect(a.url, attempt) {
        if (image != null) return@LaunchedEffect
        try { image = Media.image(a.url, 1000, api) } catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true }
    }
    val shown = image
    val shape = RoundedCornerShape(14.dp)
    if (shown != null) Image(shown.asImageBitmap(), "图片 ${a.name}，点按查看大图", Modifier.clip(shape).clickable(role = Role.Button) { viewer = true }
        .sizeIn(maxWidth = 260.dp, maxHeight = 300.dp).aspectRatio(shown.width.toFloat() / shown.height, shown.height > shown.width))
    else if (failed) TextButton({ failed = false; attempt++ }) { Text("图片加载失败，点按重试") }
    else Box(Modifier.size(200.dp, 150.dp).clip(shape).background(MaterialTheme.colorScheme.surfaceContainer), Alignment.Center) { Spinner() }
    if (viewer) ImageViewer(a) { viewer = false }
}

@Composable
private fun FileChip(a: Attachment) {
    val api = LocalWorkspace.current.api
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Column {
        Row(Modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainer).clickable(!busy, role = Role.Button) {
            busy = true
            error = null
            scope.launch {
                try {
                    val data = Media.data(a.url, api)
                    val file = withContext(Dispatchers.IO) { Media.temp(context, a.name).apply { writeBytes(data) } }
                    Media.open(context, file)
                } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.userMessage } finally { busy = false }
            }
        }.semantics { contentDescription = "文件 ${a.name}，点按打开" }.padding(horizontal = 14.dp, vertical = 11.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            if (busy) Spinner() else Icon(when (a.kind) { Attachment.Kind.VIDEO -> Icons.Film; Attachment.Kind.AUDIO -> Icons.Wave; else -> Icons.File }, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Text(a.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        }
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
fun ImageViewer(a: Attachment, onDismiss: () -> Unit) = FullScreen(onDismiss, dark = true) {
    val api = LocalWorkspace.current.api
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var image by remember { mutableStateOf<Bitmap?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var scale by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(a) { try { image = Media.image(a.url, 4000, api) } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.userMessage } }

    Box(Modifier.fillMaxSize().background(Color.Black).testTag("viewer"), Alignment.Center) {
        val shown = image
        if (shown != null) Image(shown.asImageBitmap(), "图片 ${a.name}", Modifier.fillMaxSize()
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { p -> if (scale > 1f) { scale = 1f; pan = Offset.Zero } else { scale = 2.5f; pan = (Offset(size.width / 2f, size.height / 2f) - p) * 1.5f } }) }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(false)
                    do {
                        val event = awaitPointerEvent()
                        val center = event.calculateCentroid() - Offset(size.width / 2f, size.height / 2f)
                        val next = (scale * event.calculateZoom()).coerceIn(1f, 6f)
                        if (event.calculateCentroid() != Offset.Unspecified) {
                            val moved = event.calculatePan()
                            pan = if (next == 1f) Offset(0f, pan.y + moved.y) else {
                                val p = center - (center - pan) * (next / scale) + moved
                                val x = size.width * (next - 1) / 2; val y = size.height * (next - 1) / 2
                                Offset(p.x.coerceIn(-x, x), p.y.coerceIn(-y, y))
                            }
                            scale = next
                        }
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                    } while (event.changes.any { it.pressed })
                    // 没放大时下滑关闭。
                    if (scale == 1f) { if (pan.y > 110.dp.toPx()) onDismiss() else pan = Offset.Zero }
                }
            }.graphicsLayer { scaleX = scale; scaleY = scale; translationX = pan.x; translationY = pan.y }, contentScale = ContentScale.Fit)
        else if (error != null) Text(error!!, color = Color.White) else Spinner(28.dp, Color.White)
        Row(Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(12.dp), Arrangement.spacedBy(8.dp)) {
            val back = Color(0x99303030)
            if (shown != null) RoundButton(Icons.Share, "分享", container = back, tint = Color.White) {
                scope.launch {
                    try {
                        val data = Media.data(a.url, api)
                        val name = if (a.name.contains('.')) a.name else a.name + ".png"
                        Media.open(context, withContext(Dispatchers.IO) { Media.temp(context, name).apply { writeBytes(data) } }, share = true)
                    } catch (e: CancellationException) { throw e } catch (e: Exception) { android.widget.Toast.makeText(context, e.userMessage, android.widget.Toast.LENGTH_SHORT).show() }
                }
            }
            RoundButton(Icons.Close, "关闭", container = back, tint = Color.White, onClick = onDismiss)
        }
    }
}
