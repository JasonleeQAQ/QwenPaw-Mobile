package local.jason.qwenpaw.ui

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.util.TypedValue
import android.widget.ScrollView
import android.widget.TextView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import local.jason.qwenpaw.model.Attachment
import local.jason.qwenpaw.model.MDBlock
import local.jason.qwenpaw.model.MarkdownText
import local.jason.qwenpaw.model.Rich
import local.jason.qwenpaw.net.PathCoding

@Composable
fun MarkdownView(blocks: List<MDBlock>, color: Color = Color.Unspecified) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    MarkdownText.segments(blocks).forEach { s ->
        when (s) {
            is MarkdownText.Segment.Text -> {
                val accent = MaterialTheme.colorScheme.primary
                val chip = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f)
                val text = remember(s.blocks, accent, chip) { RichText.styled(s.blocks, accent, chip) }
                Text(text, color = color, style = MaterialTheme.typography.bodyLarge)
            }
            is MarkdownText.Segment.Block -> Block(s.block, color)
        }
    }
}

/** 相邻文字块拼成一段 AnnotatedString，长按后可以跨段落选择。 */
object RichText {
    private const val BODY = 16f
    private const val LINE = 25f

    fun styled(blocks: List<MDBlock>, accent: Color, chip: Color): AnnotatedString = buildAnnotatedString {
        var first = true
        fun paragraph(gap: Float, size: Float, indent: TextIndent, body: AnnotatedString.Builder.() -> Unit) {
            // 段间距是一个很矮的空行，复制出来正好是换行。
            if (!first) withStyle(ParagraphStyle(lineHeight = (gap / 2).sp, lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None))) {
                withStyle(SpanStyle(fontSize = 1.sp)) { append("\n") }
            }
            first = false
            withStyle(ParagraphStyle(lineHeight = (LINE * size).sp, textIndent = indent)) { body() }
        }
        fun walk(list: List<MDBlock>, depth: Int) {
            for (b in list) when (b) {
                is MDBlock.Paragraph -> paragraph(12f, 1f, TextIndent.None) { rich(b.text, accent, chip) }
                is MDBlock.Heading -> {
                    val size = when (b.level) { 1 -> 1.4f; 2 -> 1.25f; 3 -> 1.12f; else -> 1f }
                    paragraph(18f, size, TextIndent.None) { withStyle(SpanStyle(fontSize = (BODY * size).sp, fontWeight = FontWeight.Bold)) { rich(b.text, accent, chip) } }
                }
                is MDBlock.Items -> b.items.forEachIndexed { i, item ->
                    val marker = MarkdownText.marker(b, i)
                    val pad = "  ".repeat(depth)
                    val left = depth * 0.55f * BODY
                    val hang = left + pad.length * 0.26f * BODY + (if (marker.length > 1) marker.length * 0.56f + 0.02f else 0.62f) * BODY
                    var started = false
                    fun start(size: Float = 1f, body: AnnotatedString.Builder.() -> Unit) {
                        val lead = !started
                        started = true
                        paragraph(if (lead && i == 0 && depth == 0) 10f else 6f, size, TextIndent((if (lead) left else hang).sp, hang.sp)) { if (lead) { append(pad); append(marker); append(" ") }; body() }
                    }
                    for (inner in item.blocks) when (inner) {
                        is MDBlock.Paragraph -> start { rich(inner.text, accent, chip) }
                        is MDBlock.Heading -> start { withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { rich(inner.text, accent, chip) } }
                        else -> { if (!started) start {}; walk(listOf(inner), depth + 1) }
                    }
                    if (!started) start {}
                }
                else -> Unit
            }
        }
        walk(blocks, 0)
    }

    fun AnnotatedString.Builder.rich(r: Rich, accent: Color, chip: Color) {
        val base = length
        append(r.text)
        for (s in r.spans) {
            val code = s.style and Rich.CODE != 0
            addStyle(SpanStyle(
                fontWeight = if (s.style and Rich.BOLD != 0) FontWeight.Bold else null, fontStyle = if (s.style and Rich.ITALIC != 0) FontStyle.Italic else null,
                fontFamily = if (code) FontFamily.Monospace else null, fontSize = if (code) 0.9f.em else androidx.compose.ui.unit.TextUnit.Unspecified,
                background = if (code) chip else Color.Unspecified, textDecoration = if (s.style and Rich.STRIKE != 0) TextDecoration.LineThrough else null,
            ), base + s.start, base + s.end)
            s.link?.let { addLink(LinkAnnotation.Url(it, TextLinkStyles(SpanStyle(color = accent))), base + s.start, base + s.end) }
        }
    }
    private val Float.em get() = androidx.compose.ui.unit.TextUnit(this, androidx.compose.ui.unit.TextUnitType.Em)

    /** “选择文字”页的内容：连代码块和表格也放进同一段文字。 */
    fun spannable(blocks: List<MDBlock>, accent: Int): CharSequence {
        val out = SpannableStringBuilder()
        fun span(from: Int, what: Any) = out.setSpan(what, from, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        fun rich(r: Rich) {
            val base = out.length
            out.append(r.text)
            for (s in r.spans) {
                fun on(what: Any) = out.setSpan(what, base + s.start, base + s.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (s.style and Rich.BOLD != 0) on(StyleSpan(Typeface.BOLD))
                if (s.style and Rich.ITALIC != 0) on(StyleSpan(Typeface.ITALIC))
                if (s.style and Rich.CODE != 0) on(TypefaceSpan("monospace"))
                if (s.style and Rich.STRIKE != 0) on(StrikethroughSpan())
                if (s.link != null) on(ForegroundColorSpan(accent))
            }
        }
        fun mono(text: String) { val at = out.length; out.append(text); span(at, TypefaceSpan("monospace")); span(at, RelativeSizeSpan(0.88f)) }
        fun walk(list: List<MDBlock>, prefix: String) {
            for (b in list) {
                if (b !is MDBlock.Items) { if (out.isNotEmpty()) out.append(if (prefix.isEmpty()) "\n\n" else "\n"); out.append(prefix) }
                when (b) {
                    is MDBlock.Paragraph -> rich(b.text)
                    is MDBlock.Heading -> { val at = out.length; rich(b.text); span(at, StyleSpan(Typeface.BOLD)); span(at, RelativeSizeSpan(when (b.level) { 1 -> 1.4f; 2 -> 1.25f; 3 -> 1.12f; else -> 1f })) }
                    is MDBlock.Code -> mono(b.text)
                    is MDBlock.Quote -> { val at = out.length; val inner = spannable(b.blocks, accent); out.append(inner); span(at, StyleSpan(Typeface.ITALIC)) }
                    is MDBlock.Table -> (listOf(b.header) + b.rows).forEachIndexed { i, row -> if (i > 0) out.append("\n"); row.forEachIndexed { k, c -> if (k > 0) out.append(" | "); rich(c) } }
                    is MDBlock.Image -> out.append(b.alt.ifEmpty { "[图片]" })
                    MDBlock.Rule -> out.append("———")
                    is MDBlock.Items -> b.items.forEachIndexed { i, item ->
                        if (out.isNotEmpty()) out.append(if (i == 0 && prefix.isEmpty()) "\n\n" else "\n")
                        out.append(prefix).append(MarkdownText.marker(b, i)).append(" ")
                        val head = item.blocks.firstOrNull() as? MDBlock.Paragraph
                        if (head != null) rich(head.text)
                        walk(if (head != null) item.blocks.drop(1) else item.blocks, "$prefix  ")
                    }
                }
            }
        }
        walk(blocks, "")
        return out
    }
}

@Composable
private fun Block(b: MDBlock, color: Color) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    when (b) {
        is MDBlock.Paragraph, is MDBlock.Heading -> MarkdownView(listOf(b), color)
        is MDBlock.Code -> CodeBlock(b)
        is MDBlock.Quote -> {
            val bar = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
            Box(Modifier.drawBehind { drawRoundRect(bar, Offset.Zero, Size(3.dp.toPx(), size.height), androidx.compose.ui.geometry.CornerRadius(2.dp.toPx())) }.padding(start = 14.dp)) { MarkdownView(b.blocks, quiet) }
        }
        is MDBlock.Items -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            b.items.forEachIndexed { i, item ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(MarkdownText.marker(b, i), color = quiet, style = MaterialTheme.typography.bodyLarge)
                    Box(Modifier.weight(1f)) { MarkdownView(item.blocks, color) }
                }
            }
        }
        is MDBlock.Table -> Table(b)
        is MDBlock.Image -> if (PathCoding.previewPath(b.url) != null || b.url.startsWith("data:image/")) Attachments(listOf(Attachment(Attachment.Kind.IMAGE, b.url, b.alt.ifEmpty { "图片" })))
        else {
            // 外部图片不自动加载，避免模型输出借图片地址向第三方泄露信息。
            val host = runCatching { java.net.URI(b.url).takeIf { it.scheme in listOf("http", "https") }?.host }.getOrNull()
            val accent = MaterialTheme.colorScheme.primary
            if (host == null) Text(b.alt.ifEmpty { "[图片]" }) else Text(remember(b, accent) {
                buildAnnotatedString { withLink(LinkAnnotation.Url(b.url, TextLinkStyles(SpanStyle(color = accent)))) { append("外部图片：" + b.alt.ifEmpty { host }) } }
            })
        }
        MDBlock.Rule -> HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun CodeBlock(b: MDBlock.Code) = Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainer)) {
    Row(Modifier.fillMaxWidth().padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.foundation.text.selection.DisableSelection { Text(b.language.ifEmpty { "代码" }, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        CopyIcon(b.text, "复制代码")
    }
    Text(b.text, Modifier.horizontalScroll(rememberScrollState()).padding(start = 14.dp, end = 14.dp, bottom = 12.dp), softWrap = false, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
}

/** 列宽取内容宽度，最宽 260dp，整表可横向滚动。 */
@Composable
private fun Table(t: MDBlock.Table) {
    val n = t.header.size
    if (n == 0) return
    val rows = listOf(t.header) + t.rows
    val line = MaterialTheme.colorScheme.outlineVariant
    val head = MaterialTheme.colorScheme.surfaceContainer
    val accent = MaterialTheme.colorScheme.primary
    val chip = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f)
    val tops = remember(t) { mutableStateOf(listOf<Int>()) }
    val shape = RoundedCornerShape(12.dp)
    Box(Modifier.horizontalScroll(rememberScrollState())) {
        Layout({
            rows.forEachIndexed { r, row ->
                for (i in 0 until n) Text(remember(row) { buildAnnotatedString { row.getOrNull(i)?.let { with(RichText) { rich(it, accent, chip) } } } }, Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodyMedium, fontWeight = if (r == 0) Bold else null,
                    textAlign = when (t.align.getOrNull(i)) { MDBlock.Align.CENTER -> TextAlign.Center; MDBlock.Align.TRAILING -> TextAlign.End; else -> TextAlign.Start })
            }
        }, Modifier.clip(shape).border(0.8.dp, line, shape).drawBehind {
            tops.value.getOrNull(1)?.let { drawRect(head, size = Size(size.width, it.toFloat())) }
            tops.value.drop(1).forEach { drawLine(line, Offset(0f, it.toFloat()), Offset(size.width, it.toFloat()), 0.8.dp.toPx()) }
        }) { cells, _ ->
            val max = 260.dp.roundToPx()
            val widths = IntArray(n) { i -> rows.indices.maxOf { cells[it * n + i].maxIntrinsicWidth(Constraints.Infinity) }.coerceAtMost(max) }
            val placed = cells.mapIndexed { k, c -> c.measure(Constraints.fixedWidth(widths[k % n])) }
            val heights = rows.indices.map { r -> (0 until n).maxOf { placed[r * n + it].height } }
            val y = heights.runningFold(0, Int::plus)
            if (tops.value != y.dropLast(1)) tops.value = y.dropLast(1)
            layout(widths.sum(), y.last()) {
                rows.indices.forEach { r -> var x = 0; for (i in 0 until n) { placed[r * n + i].place(x, y[r]); x += widths[i] } }
            }
        }
    }
}

/** 整条回复放进一个原生文本视图，能跨段落、代码块和表格选择。 */
@Composable
fun SelectText(blocks: List<MDBlock>, onDismiss: () -> Unit) = FullScreen(onDismiss) {
    val color = MaterialTheme.colorScheme.onSurface.toArgb()
    val accent = MaterialTheme.colorScheme.primary
    val inset = with(androidx.compose.ui.platform.LocalDensity.current) { 20.dp.roundToPx() }
    val bottom = with(androidx.compose.ui.platform.LocalDensity.current) { PageBottom.roundToPx() }
    Page("选择文字", onDismiss, { TextButton(onDismiss) { Text("完成") } }) {
        AndroidView({ context ->
            ScrollView(context).apply {
                clipToPadding = false
                addView(TextView(context).apply {
                    setTextIsSelectable(true)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
                    setLineSpacing(0f, 1.25f)
                    setPadding(inset, inset / 2, inset, bottom)
                    highlightColor = accent.copy(alpha = 0.3f).toArgb()
                })
            }
        }, Modifier.fillMaxSize().testTag("select.text")) { v -> (v.getChildAt(0) as TextView).apply { setTextColor(color); if (text.isEmpty()) text = RichText.spannable(blocks, accent.toArgb()) } }
    }
}

/** 对话框是独立窗口，状态栏图标的深浅要自己设，否则浅色背景上是白图标。 */
@Composable
fun FullScreen(onDismiss: () -> Unit, dark: Boolean = androidx.compose.foundation.isSystemInDarkTheme(), content: @Composable () -> Unit) =
    androidx.compose.ui.window.Dialog(onDismiss, androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val view = androidx.compose.ui.platform.LocalView.current
        SideEffect {
            (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window?.let {
                val bars = androidx.core.view.WindowCompat.getInsetsController(it, view)
                bars.isAppearanceLightStatusBars = !dark
                bars.isAppearanceLightNavigationBars = !dark
            }
        }
        content()
    }
