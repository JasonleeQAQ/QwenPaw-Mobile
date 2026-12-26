package local.jason.qwenpaw.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/** 新内容出现时淡入上浮。只动透明度和位移，不影响布局，不会干扰贴底滚动。[active] 只看首次出现时的值。 */
@Composable
fun Modifier.appearUp(active: Boolean): Modifier {
    val reduce = LocalReduceMotion.current
    val shown = remember { Animatable(if (active) 0f else 1f) }
    LaunchedEffect(Unit) { if (shown.value < 1f) shown.animateTo(1f, tween(350, easing = FastOutSlowInEasing)) }
    return graphicsLayer { alpha = shown.value; translationY = if (reduce) 0f else (1f - shown.value) * 14.dp.toPx() }
}

/** 按下时轻微缩小，松手弹回。 */
@Composable
fun Modifier.pressable(source: InteractionSource): Modifier {
    val pressed by source.collectIsPressedAsState()
    val k by animateFloatAsState(if (pressed && !LocalReduceMotion.current) 0.9f else 1f, spring(0.7f, 900f), label = "press")
    return graphicsLayer { scaleX = k; scaleY = k }
}

/** 图标切换：旧的缩小淡出，新的放大淡入；移除动画时只淡入淡出。 */
@Composable
fun <T> Swap(state: T, scale: Float = 0.5f, content: @Composable (T) -> Unit) {
    val reduce = LocalReduceMotion.current
    AnimatedContent(state, transitionSpec = {
        if (reduce) fadeIn(tween(150)) togetherWith fadeOut(tween(150)) using null
        else (fadeIn(tween(200)) + scaleIn(tween(220), scale) togetherWith fadeOut(tween(150)) + scaleOut(tween(150), scale)) using null
    }, contentAlignment = Alignment.Center, label = "swap") { content(it) }
}

/** 展开与收起。 */
@Composable
fun Expand(visible: Boolean, content: @Composable () -> Unit) {
    val reduce = LocalReduceMotion.current
    AnimatedVisibility(visible, enter = if (reduce) EnterTransition.None else fadeIn(tween(220)) + expandVertically(tween(260)), exit = if (reduce) ExitTransition.None else fadeOut(tween(120)) + shrinkVertically(tween(220))) { Box { content() } }
}

/** 文字上缓慢扫过的一道亮光。 */
@Composable
fun Modifier.shimmer(): Modifier {
    if (LocalReduceMotion.current) return this
    val x = rememberInfiniteTransition(label = "shimmer").animateFloat(-0.5f, 1.5f, infiniteRepeatable(tween(1800, easing = LinearEasing)), label = "shimmer")
    return graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val dim = Color.Black.copy(alpha = 0.6f)
        drawRect(Brush.horizontalGradient(0f to dim, 0.5f to Color.Black, 1f to dim, startX = (x.value - 0.4f) * size.width, endX = (x.value + 0.4f) * size.width), Offset.Zero, size, blendMode = BlendMode.DstIn)
    }
}
