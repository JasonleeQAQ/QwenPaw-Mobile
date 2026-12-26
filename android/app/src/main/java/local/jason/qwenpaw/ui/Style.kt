package local.jason.qwenpaw.ui

import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import local.jason.qwenpaw.state.AppModel
import local.jason.qwenpaw.state.Workspace
import kotlin.math.PI
import kotlin.math.sin

val LocalApp = staticCompositionLocalOf<AppModel> { error("no app") }
val LocalWorkspace = staticCompositionLocalOf<Workspace> { error("no workspace") }
/** 系统打开“移除动画”时为 true。 */
val LocalReduceMotion = staticCompositionLocalOf { false }

// MARK: 主题

private val Light = lightColorScheme(
    primary = Color(0xFF5A52E0), onPrimary = Color.White, primaryContainer = Color(0xFFE6E4FB), onPrimaryContainer = Color(0xFF1D1870),
    secondary = Color(0xFF5A52E0), onSecondary = Color.White, secondaryContainer = Color(0xFFE6E4FB), onSecondaryContainer = Color(0xFF1D1870),
    background = Color(0xFFFBFBFB), onBackground = Color(0xFF1B1B1F), surface = Color(0xFFFBFBFB), onSurface = Color(0xFF1B1B1F),
    surfaceVariant = Color(0xFFEDEDF1), onSurfaceVariant = Color(0xFF66666F),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF6F6F8), surfaceContainer = Color(0xFFF1F1F4),
    surfaceContainerHigh = Color(0xFFF3F3F6), surfaceContainerHighest = Color(0xFFE6E6EB),
    outline = Color(0xFF8A8A94), outlineVariant = Color(0xFFDDDDE2), error = Color(0xFFC62828), onError = Color.White, surfaceTint = Color.Transparent,
)
private val Dark = darkColorScheme(
    primary = Color(0xFF928CFF), onPrimary = Color(0xFF15131F), primaryContainer = Color(0xFF34315C), onPrimaryContainer = Color(0xFFE3E1FF),
    secondary = Color(0xFF928CFF), onSecondary = Color(0xFF15131F), secondaryContainer = Color(0xFF34315C), onSecondaryContainer = Color(0xFFE3E1FF),
    background = Color(0xFF191919), onBackground = Color(0xFFECECEE), surface = Color(0xFF191919), onSurface = Color(0xFFECECEE),
    surfaceVariant = Color(0xFF2E2E31), onSurfaceVariant = Color(0xFFA6A6AF),
    surfaceContainerLowest = Color(0xFF121212), surfaceContainerLow = Color(0xFF1F1F21), surfaceContainer = Color(0xFF262628),
    surfaceContainerHigh = Color(0xFF29292C), surfaceContainerHighest = Color(0xFF38383C),
    outline = Color(0xFF85858F), outlineVariant = Color(0xFF3A3A3F), error = Color(0xFFFF8A80), onError = Color(0xFF3A0808), surfaceTint = Color.Transparent,
)
val Orange: Color @Composable get() = if (isSystemInDarkTheme()) Color(0xFFFFB04D) else Color(0xFFB35C00)
val ColorScheme.canvas get() = background
/** 悬浮的输入框、按钮。 */
val ColorScheme.floating @Composable get() = if (isSystemInDarkTheme()) Color(0xFF2A2A2D) else Color.White

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val type = Typography().run { copy(bodyLarge = bodyLarge.copy(letterSpacing = 0.sp, lineHeight = 25.sp), bodyMedium = bodyMedium.copy(letterSpacing = 0.sp), bodySmall = bodySmall.copy(letterSpacing = 0.sp)) }
    MaterialTheme(if (isSystemInDarkTheme()) Dark else Light, typography = type) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground,
            LocalReduceMotion provides !ValueAnimator.areAnimatorsEnabled(), content = content)
    }
}

/** 底栏等空间有限的地方限制字号放大倍数；完整文字仍可由读屏读出。 */
@Composable
fun CapFont(max: Float = 1.3f, content: @Composable () -> Unit) {
    val d = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides if (d.fontScale > max) Density(d.density, max) else d, content = content)
}

// MARK: 小爪子

private val pad = Path().apply {
    moveTo(200f, 177f); cubicTo(250f, 177f, 285f, 226f, 285f, 268f); cubicTo(285f, 298f, 264f, 297f, 240f, 293f)
    cubicTo(222f, 290f, 212f, 287f, 200f, 287f); cubicTo(188f, 287f, 178f, 290f, 160f, 293f)
    cubicTo(136f, 297f, 115f, 298f, 115f, 268f); cubicTo(115f, 226f, 150f, 177f, 200f, 177f); close()
}
private class Toe(val x: Float, val y: Float, val rx: Float, val ry: Float, val angle: Float)
private val toes = listOf(Toe(97.5f, 181.5f, 26f, 35f, -25f), Toe(160f, 118.5f, 27f, 39f, -6f), Toe(240f, 118.5f, 27f, 39f, 6f), Toe(302.5f, 181.5f, 26f, 35f, 25f))

/** [t] 为秒，3 秒一循环：四个脚趾每 1.5 秒依次弹起，掌垫随后呼吸，整体轻轻摇摆；null 表示静止。节奏与 iOS 一致。 */
private fun DrawScope.paw(color: Color, t: Float?) {
    fun press(delay: Float): Float { val p = ((t!! - delay + 1.5f) % 1.5f) / 0.55f; return if (p < 1f) sin(p * PI).toFloat() else 0f }
    // 图形在 400 的画布里占 70..330 × 78..298，放大到铺满。
    val s = size.minDimension / 270f
    withTransform({
        translate((size.width - 270f * s) / 2, (size.height - 270f * s) / 2); scale(s, s, Offset.Zero); translate(-65f, -50f)
        if (t != null) rotate(sin(t * 2 * PI / 3).toFloat() * 5f, Offset(200f, 220f))
    }) {
        toes.forEachIndexed { i, toe ->
            val lift = if (t == null) 0f else press(i * 0.14f)
            rotate(toe.angle, Offset(toe.x, toe.y)) {
                val grow = 1f + 0.14f * lift
                drawOval(color, Offset(toe.x - toe.rx * grow, toe.y - toe.ry * grow - 28f * lift), Size(toe.rx * 2 * grow, toe.ry * 2 * grow), alpha = if (t == null) 1f else 0.7f + 0.3f * lift)
            }
        }
        val breath = if (t == null) 0f else press(0.62f)
        withTransform({ scale(1f + 0.07f * breath, 1f - 0.05f * breath, Offset(200f, 235f)) }) { drawPath(pad, color, alpha = if (t == null) 1f else 0.85f + 0.15f * breath) }
    }
}

@Composable
fun Paw(size: Dp, modifier: Modifier = Modifier, animated: Boolean = false, color: Color = MaterialTheme.colorScheme.primary) {
    if (animated && !LocalReduceMotion.current) {
        val t = rememberInfiniteTransition(label = "paw").animateFloat(0f, 3f, infiniteRepeatable(tween(3000, easing = LinearEasing)), label = "paw")
        Canvas(modifier.size(size)) { paw(color, t.value) }
    } else Canvas(modifier.size(size)) { paw(color, null) }
}

@Composable
fun Thinking(text: String = "思考中……") = Row(Modifier.heightIn(min = 32.dp).testTag("thinking"), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
    Paw(28.dp, animated = true)
    Text(text, Modifier.shimmer(), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
}

object Greeting {
    fun text(hour: Int, name: String): String {
        val hello = when (hour) { in 5..10 -> "早上好"; in 11..12 -> "中午好"; in 13..17 -> "下午好"; else -> "晚上好" }
        return if (name.isEmpty()) hello else "$hello，$name"
    }
}

// MARK: 公共控件

@Composable
fun RoundButton(icon: ImageVector, label: String, modifier: Modifier = Modifier, size: Dp = 44.dp, iconSize: Dp = 21.dp, container: Color = Color.Transparent,
                tint: Color = MaterialTheme.colorScheme.onSurface, enabled: Boolean = true, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Box(modifier.size(size).pressable(source).clip(CircleShape).background(container).clickable(source, LocalIndication.current, enabled, role = Role.Button, onClick = onClick)
        .semantics { contentDescription = label }, Alignment.Center) {
        Icon(icon, null, Modifier.size(iconSize), tint = if (enabled) tint else tint.copy(alpha = 0.38f))
    }
}

/** 半透明的浮动圆按钮底色与描边。 */
@Composable
fun Modifier.floating(shape: androidx.compose.ui.graphics.Shape): Modifier =
    clip(shape).background(MaterialTheme.colorScheme.floating).border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), shape)

@Composable
fun Spinner(size: Dp = 18.dp, color: Color = MaterialTheme.colorScheme.primary) = CircularProgressIndicator(Modifier.size(size), color, strokeWidth = maxOf(1.6.dp, size / 11))

@Composable
fun Centered(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize().padding(32.dp), Arrangement.spacedBy(12.dp, Alignment.CenterVertically), Alignment.CenterHorizontally, content)

@Composable
fun Notice(icon: ImageVector, title: String, text: String? = null, action: @Composable () -> Unit = {}) = Centered {
    Icon(icon, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    if (text != null) Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    action()
}

@Composable
fun Message(title: String, text: String?, onDismiss: () -> Unit) = AlertDialog(onDismiss, { TextButton(onDismiss) { Text("好") } },
    title = { Text(title) }, text = text?.let { { Text(it) } })

@Composable
fun Confirm(title: String, text: String?, confirm: String, danger: Boolean = true, onDismiss: () -> Unit, onConfirm: () -> Unit) = AlertDialog(onDismiss,
    confirmButton = { TextButton({ onDismiss(); onConfirm() }, colors = ButtonDefaults.textButtonColors(contentColor = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)) { Text(confirm) } },
    dismissButton = { TextButton(onDismiss) { Text("取消") } }, title = { Text(title) }, text = text?.let { { Text(it) } })

@Composable
fun MenuItem(text: String, icon: ImageVector? = null, checked: Boolean = false, detail: String? = null, danger: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    DropdownMenuItem({ Column { Text(text); if (!detail.isNullOrEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2) } },
        onClick, enabled = enabled, colors = MenuDefaults.itemColors(textColor = color, leadingIconColor = color),
        leadingIcon = icon?.let { { Icon(it, null, Modifier.size(19.dp)) } }, trailingIcon = if (checked) { { Icon(Icons.Check, "已选", Modifier.size(17.dp), tint = MaterialTheme.colorScheme.primary) } } else null)
}

fun copyText(context: Context, text: String) = context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("QwenPaw", text))

@Composable
fun CopyIcon(text: String, label: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(1500); copied = false } }
    DisableSelection {
        RoundButton(if (copied) Icons.Check else Icons.Copy, if (copied) "已复制" else label, modifier, 40.dp, 16.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant) {
            copyText(context, text); copied = true; haptic.performHapticFeedback(HapticFeedbackType.Confirm)
        }
    }
}

@Composable
fun SearchField(value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier, label: String = hint) {
    BasicTextField(value, onChange, modifier.testTag("search"), singleLine = true, textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search), decorationBox = { inner ->
            Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Search, null, Modifier.size(17.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Box(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 11.dp)) {
                    if (value.isEmpty()) Text(hint, Modifier.semantics { contentDescription = label }, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    inner()
                }
                if (value.isNotEmpty()) RoundButton(Icons.Close, "清除搜索", size = 40.dp, iconSize = 16.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant) { onChange("") }
            }
        })
}

// MARK: 设置类页面

@Composable
fun Page(title: String, onBack: () -> Unit, action: @Composable () -> Unit = {}, content: @Composable BoxScope.() -> Unit) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow)
        .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null, false) {}
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)).imePadding()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundButton(Icons.Back, "返回", onClick = onBack)
            CapFont(1.5f) { Text(title, Modifier.weight(1f).padding(horizontal = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
            action()
        }
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.TopCenter, content = content)
    }
}

/** 页面内容一直铺到屏幕底边，末尾再让出系统导航栏的高度。 */
val PageBottom: Dp @Composable get() = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 32.dp
val ListPadding: PaddingValues @Composable get() = PaddingValues(16.dp, 4.dp, 16.dp, PageBottom)

/** 一组圆角卡片行，可带标题和说明。 */
@Composable
fun Group(title: String? = null, footer: String? = null, footerError: Boolean = false, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp)) {
    if (title != null) Text(title, Modifier.padding(start = 14.dp, bottom = 7.dp).semantics { heading() }, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.floating), content = content)
    if (footer != null) Text(footer, Modifier.padding(horizontal = 14.dp, vertical = 7.dp), style = MaterialTheme.typography.bodySmall,
        color = if (footerError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun Item(label: String, value: String? = null, icon: ImageVector? = null, detail: String? = null, color: Color = Color.Unspecified, chevron: Boolean = false,
         enabled: Boolean = true, onClick: (() -> Unit)? = null, trailing: (@Composable () -> Unit)? = null) =
    Row((if (onClick != null) Modifier.clickable(enabled, role = Role.Button, onClick = onClick) else Modifier.semantics(mergeDescendants = true) {})
        .fillMaxWidth().heightIn(min = 54.dp).padding(horizontal = 16.dp, vertical = 9.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        if (icon != null) Icon(icon, null, Modifier.size(21.dp), tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(label, color = color)
            if (!detail.isNullOrEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        if (value != null) Text(value, Modifier.widthIn(max = 210.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End, style = MaterialTheme.typography.bodyMedium)
        trailing?.invoke()
        if (chevron) Icon(Icons.Right, null, Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }

@Composable
fun Line(start: Dp = 16.dp) = HorizontalDivider(Modifier.padding(start = start), 0.6.dp, MaterialTheme.colorScheme.outlineVariant)

@Composable
fun Field(value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier, options: KeyboardOptions = KeyboardOptions.Default, minLines: Int = 1, maxLines: Int = 1,
          align: TextAlign = TextAlign.Start, mono: Boolean = false, secret: Boolean = false, enabled: Boolean = true, actions: androidx.compose.foundation.text.KeyboardActions = androidx.compose.foundation.text.KeyboardActions.Default) {
    BasicTextField(value, onChange, modifier, enabled, singleLine = maxLines == 1, minLines = minLines, maxLines = maxLines, keyboardOptions = options, keyboardActions = actions,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface, textAlign = align, fontFamily = if (mono) androidx.compose.ui.text.font.FontFamily.Monospace else null),
        visualTransformation = if (secret) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), decorationBox = { inner ->
            Box(contentAlignment = if (align == TextAlign.End) Alignment.CenterEnd else Alignment.TopStart) {
                if (value.isEmpty()) Text(hint, color = MaterialTheme.colorScheme.outline)
                inner()
            }
        })
}

val Bold = FontWeight.SemiBold
fun verticalFade(from: Color, to: Color, a: Float, b: Float) = Brush.verticalGradient(0f to from, 1f to to, startY = a, endY = b)
