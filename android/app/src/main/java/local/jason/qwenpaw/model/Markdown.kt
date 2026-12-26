package local.jason.qwenpaw.model

import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.gfm.tables.TableBody
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.ext.gfm.tables.TableHead
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.ext.task.list.items.TaskListItemMarker
import org.commonmark.ext.task.list.items.TaskListItemsExtension
import org.commonmark.node.*
import org.commonmark.parser.Parser

/** 带样式的一段文字，与界面框架无关。 */
data class Rich(val text: String, val spans: List<Span> = emptyList()) {
    data class Span(val start: Int, val end: Int, val style: Int, val link: String? = null)
    companion object { const val BOLD = 1; const val ITALIC = 2; const val STRIKE = 4; const val CODE = 8 }
}

data class MDListItem(val checked: Boolean?, val blocks: List<MDBlock>)

sealed interface MDBlock {
    enum class Align { LEADING, CENTER, TRAILING }
    data class Paragraph(val text: Rich) : MDBlock
    data class Heading(val level: Int, val text: Rich) : MDBlock
    data class Code(val language: String, val text: String) : MDBlock
    data class Quote(val blocks: List<MDBlock>) : MDBlock
    data class Items(val start: Int?, val items: List<MDListItem>) : MDBlock
    data class Table(val header: List<Rich>, val rows: List<List<Rich>>, val align: List<Align>) : MDBlock
    data class Image(val url: String, val alt: String) : MDBlock
    data object Rule : MDBlock
}

object MarkdownParser {
    private val parser = Parser.builder()
        .extensions(listOf(TablesExtension.create(), StrikethroughExtension.create(), TaskListItemsExtension.create())).build()

    fun parse(source: String): List<MDBlock> = parser.parse(source).kids().flatMap(::block)

    private fun Node.kids(): List<Node> = generateSequence(firstChild) { it.next }.toList()

    private fun block(n: Node): List<MDBlock> = when (n) {
        is Paragraph -> paragraph(n)
        is Heading -> listOf(MDBlock.Heading(n.level, inline(n.kids())))
        is FencedCodeBlock -> listOf(MDBlock.Code(n.info.orEmpty().trim().substringBefore(' '), n.literal.removeSuffix("\n")))
        is IndentedCodeBlock -> listOf(MDBlock.Code("", n.literal.removeSuffix("\n")))
        is BlockQuote -> listOf(MDBlock.Quote(n.kids().flatMap(::block)))
        is BulletList -> listOf(MDBlock.Items(null, n.kids().map(::item)))
        is OrderedList -> listOf(MDBlock.Items(n.markerStartNumber ?: 1, n.kids().map(::item)))
        is TableBlock -> listOf(table(n))
        is ThematicBreak -> listOf(MDBlock.Rule)
        is HtmlBlock -> listOf(MDBlock.Paragraph(Rich(n.literal.trim('\n')))) // 不渲染 HTML，按原文显示
        is LinkReferenceDefinition -> emptyList()
        else -> n.kids().flatMap(::block)
    }

    private fun item(n: Node): MDListItem {
        val kids = n.kids()
        val marker = kids.firstOrNull() as? TaskListItemMarker
        return MDListItem(marker?.isChecked, (if (marker != null) kids.drop(1) else kids).flatMap(::block))
    }

    private fun table(t: TableBlock): MDBlock {
        val head = t.kids().filterIsInstance<TableHead>().flatMap { it.kids() }.firstOrNull()?.kids()?.filterIsInstance<TableCell>().orEmpty()
        val rows = t.kids().filterIsInstance<TableBody>().flatMap { it.kids() }.map { r -> r.kids().map { inline(it.kids()) } }
        return MDBlock.Table(head.map { inline(it.kids()) }, rows, head.map {
            when (it.alignment) {
                TableCell.Alignment.CENTER -> MDBlock.Align.CENTER
                TableCell.Alignment.RIGHT -> MDBlock.Align.TRAILING
                else -> MDBlock.Align.LEADING
            }
        })
    }

    /** 段落中的图片拆成独立块。 */
    private fun paragraph(p: Paragraph): List<MDBlock> {
        val out = mutableListOf<MDBlock>()
        val run = mutableListOf<Node>()
        fun flush() {
            val r = inline(run)
            if (r.text.isNotBlank()) out += MDBlock.Paragraph(r)
            run.clear()
        }
        for (k in p.kids()) {
            if (k is Image && k.destination.isNotEmpty()) { flush(); out += MDBlock.Image(k.destination, inline(k.kids()).text) } else run += k
        }
        flush()
        return out
    }

    private fun inline(nodes: List<Node>): Rich {
        val text = StringBuilder()
        val spans = mutableListOf<Rich.Span>()
        fun leaf(s: String, style: Int, link: String?) {
            val start = text.length
            text.append(s)
            if (s.isNotEmpty() && (style != 0 || link != null)) spans += Rich.Span(start, text.length, style, link)
        }
        fun walk(n: Node, style: Int, link: String?) {
            fun nested(s: Int, l: String? = link) = n.kids().forEach { walk(it, s, l) }
            when (n) {
                is Text -> leaf(n.literal, style, link)
                is Code -> leaf(n.literal, style or Rich.CODE, link)
                is StrongEmphasis -> nested(style or Rich.BOLD)
                is Emphasis -> nested(style or Rich.ITALIC)
                is Strikethrough -> nested(style or Rich.STRIKE)
                is Link -> nested(style, n.destination.takeIf { d -> listOf("http://", "https://", "mailto:").any { d.startsWith(it, true) } })
                is SoftLineBreak, is HardLineBreak -> leaf("\n", style, link)
                is HtmlInline -> leaf(if (n.literal.lowercase() in listOf("<br>", "<br/>", "<br />")) "\n" else n.literal, style, link)
                is Image -> leaf(inline(n.kids()).text.ifEmpty { "[图片]" }, style, link)
                else -> nested(style)
            }
        }
        nodes.forEach { walk(it, 0, null) }
        return Rich(text.toString(), spans)
    }
}

object MarkdownText {
    sealed interface Segment {
        data class Text(val blocks: List<MDBlock>) : Segment
        data class Block(val block: MDBlock) : Segment
    }

    /** 相邻的文字块合成一段，才能连续选择；代码、表格、图片等仍单独显示。 */
    fun segments(blocks: List<MDBlock>): List<Segment> {
        val out = mutableListOf<Segment>()
        var run = mutableListOf<MDBlock>()
        fun flush() { if (run.isNotEmpty()) { out += Segment.Text(run); run = mutableListOf() } }
        for (b in blocks) if (isText(b)) run += b else { flush(); out += Segment.Block(b) }
        flush()
        return out
    }

    private fun isText(b: MDBlock): Boolean = when (b) {
        is MDBlock.Paragraph, is MDBlock.Heading -> true
        is MDBlock.Items -> b.items.all { i -> i.blocks.all(::isText) }
        else -> false
    }

    fun marker(list: MDBlock.Items, index: Int): String = when (list.items[index].checked) {
        true -> "☑"
        false -> "☐"
        null -> list.start?.let { "${it + index}." } ?: "•"
    }
}
