package local.jason.qwenpaw.model

import androidx.compose.runtime.Immutable
import local.jason.qwenpaw.core.Json

@Immutable
data class Attachment(val kind: Kind, val url: String, val name: String) {
    enum class Kind(val wire: String) {
        IMAGE("image"), VIDEO("video"), AUDIO("audio"), FILE("file");
        companion object { fun of(s: String?) = entries.firstOrNull { it.wire == s } }
    }
    companion object {
        fun of(kind: Kind, url: String, name: String? = null): Attachment {
            val base = name ?: if (url.startsWith("data:")) kind.wire else url.substringAfterLast('/').ifEmpty { kind.wire }
            // 上传后的文件名形如 <32 位十六进制>_原名。
            return Attachment(kind, url, base.replace(Regex("^[0-9a-fA-F]{32}_(?=.)"), ""))
        }
    }
}

@Immutable
data class ToolCard(
    val callID: String, val name: String, val arguments: String = "",
    /** 工具名后面的一行摘要，如实际命令。 */
    val detail: String = "", val output: String = "", val attachments: List<Attachment> = emptyList(), val state: State,
) { enum class State { RUNNING, DONE, FAILED, STOPPED } }

/** 界面上的一行。 */
@Immutable
data class ChatItem(val id: String, val body: Body) {
    @Immutable
    sealed interface Body {
        data class User(val text: String, val files: List<Attachment>) : Body
        data class Assistant(val source: String, val blocks: List<MDBlock>) : Body
        data class Files(val files: List<Attachment>) : Body
        data class Reasoning(val text: String, val active: Boolean) : Body
        data class Tool(val card: ToolCard) : Body
    }

    /** 思考和工具调用属于过程，连续出现时排成一组。 */
    val isProcess get() = body is Body.Reasoning || body is Body.Tool

    companion object {
        /** 与上一条的间距（dp）。 */
        fun gap(previous: ChatItem?, item: ChatItem): Int = when {
            previous == null -> 0
            previous.isProcess && item.isProcess -> 2
            previous.isProcess || item.isProcess -> 10
            else -> 18
        }
    }
}

object ChatItemBuilder {
    /** 工具输出可能有数 MB；界面只保留这一截。 */
    const val OUTPUT_LIMIT = 20_000

    /** 流式刷新每秒约 20 次，已定稿的消息不重复解析。 */
    class Cache {
        internal val markdown = HashMap<String, Pair<String, List<MDBlock>>>()
        internal val outputs = HashMap<String, Triple<Json?, String, List<Attachment>>>()
    }

    fun build(messages: List<WireMessage>, live: Boolean, cache: Cache = Cache()): List<ChatItem> {
        val items = ArrayList<ChatItem>()
        val toolIndex = HashMap<String, Int>()
        val used = HashSet<String>()

        fun append(id: String, body: ChatItem.Body) {
            var key = id
            var n = 1
            while (!used.add(key)) key = "$id#${++n}"
            items += ChatItem(key, body)
        }

        for (m in messages) {
            if (m.isToolCall || m.isToolOutput) {
                // 刚建立、还没有内容的工具消息无法归位，等带 call_id 的内容到达再显示。
                if (m.content.isEmpty()) continue
                val data = m.content.lastOrNull { it.data != null }?.data
                val callID = m.callID ?: m.id
                val index = toolIndex.getOrPut(callID) {
                    append("tool-$callID", ChatItem.Body.Tool(ToolCard(callID, "工具", state = if (live) ToolCard.State.RUNNING else ToolCard.State.STOPPED)))
                    items.size - 1
                }
                var card = (items[index].body as ChatItem.Body.Tool).card
                data?.get("name")?.string?.takeIf { it.isNotEmpty() }?.let { card = card.copy(name = it) }
                if (m.isToolCall) {
                    val (shown, parsed) = pretty(data?.get("arguments"))
                    card = card.copy(arguments = clip(shown), detail = detail(parsed))
                } else {
                    val raw = data?.get("output")
                    val hit = cache.outputs[m.id]?.takeIf { it.first == raw }
                        ?: output(raw).let { Triple(raw, it.first, it.second) }.also { cache.outputs[m.id] = it }
                    card = card.copy(output = hit.second, attachments = hit.third)
                    when (data?.get("state")?.string) {
                        "error", "failed", "denied" -> card = card.copy(state = ToolCard.State.FAILED)
                        "cancelled", "interrupted" -> card = card.copy(state = ToolCard.State.STOPPED)
                        else -> if (m.status == "completed" || !live) card = card.copy(state = ToolCard.State.DONE)
                    }
                }
                items[index] = items[index].copy(body = ChatItem.Body.Tool(card))
                continue
            }

            var text = m.content.mapNotNull { it.text }.filter { it.isNotEmpty() }.joinToString("\n\n")
            if (m.role != "user") {
                text = stripHeadlines(text)
                // 工具调用之间常有只含换行的消息，显示出来只剩一个复制按钮。
                if (text.isBlank()) text = ""
            }
            val files = m.content.mapNotNull(::attachment)
            when (m.type) {
                "message", "result" -> if (m.role == "user") {
                    if (text.isNotEmpty() || files.isNotEmpty()) append(m.id, ChatItem.Body.User(text, files))
                } else if (m.role != "system") {
                    if (text.isNotEmpty()) {
                        val hit = cache.markdown[m.id]?.takeIf { it.first == text }
                            ?: (text to MarkdownParser.parse(text)).also { cache.markdown[m.id] = it }
                        append(m.id, ChatItem.Body.Assistant(text, hit.second))
                    }
                    if (files.isNotEmpty()) append(m.id + "-files", ChatItem.Body.Files(files))
                }
                "reasoning" -> if (text.isNotEmpty()) append(m.id, ChatItem.Body.Reasoning(text, live && m.status == "in_progress"))
                else -> Unit // progress、heartbeat 及未来新增类型
            }
        }
        return items
    }

    private val HEADLINE = Regex("(?m)^[ \\t]*(?:<!--)?[ \\t]*[⟦〚][ \\t]*(.+?)[ \\t]*[⟧〛][ \\t]*(?:-->)?[ \\t]*$")
    private val OPEN_HEADLINE = Regex("(?:<!--[ \\t]*[⟦〚]|(?:^|\\n)[ \\t]*[⟦〚])[^\\r\\n]*\\z")

    /** 去掉智能体写给自己看的 `⟦ … ⟧` 摘要行，规则与官方网页端 headlineFilter.ts 一致。 */
    fun stripHeadlines(text: String): String {
        if (text.none { it == '⟦' || it == '〚' }) return text
        val s = text.replace(HEADLINE, "").replace(OPEN_HEADLINE, "")
        return if (s == text) text else s.replace(Regex("\\n{3,}"), "\n\n").trim()
    }

    private fun attachment(c: WireContent): Attachment? {
        val kind = Attachment.Kind.of(c.type) ?: return null
        return c.url?.takeIf { it.isNotEmpty() }?.let { Attachment.of(kind, it, c.fileName) }
    }

    private val DETAIL_KEYS = listOf("command", "cmd", "query", "pattern", "url", "file_path", "image_path", "video_path", "path", "to_agent", "action")

    /** 参数里最能说明在做什么的那一项，压成一行。 */
    fun detail(arguments: Json?): String {
        val text = DETAIL_KEYS.firstNotNullOfOrNull { arguments?.get(it)?.string?.ifEmpty { null } } ?: return ""
        return text.take(400).split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ").take(160)
    }

    private fun pretty(value: Json?): Pair<String, Json?> {
        if (value == null) return "" to null
        val s = value.string ?: return value.displayText to value
        // 参数是 JSON 字符串；流式过程中不完整，解析失败就原样显示。
        val j = if (s.length < 100_000) Json.parseOrNull(s) as? Json.Obj else null
        return if (j != null) j.displayText to j else s to null
    }

    private fun output(value: Json?): Pair<String, List<Attachment>> {
        if (value == null) return "" to emptyList()
        val blocks = value.array ?: value.string?.takeIf { it.startsWith("[{") }?.let { Json.parseOrNull(it)?.array }
            ?.takeIf { list -> list.all { it["type"]?.string != null } }
            ?: return clip(value.displayText) to emptyList()
        val texts = mutableListOf<String>()
        val files = mutableListOf<Attachment>()
        for (b in blocks) {
            val text = b["text"]?.string
            if (text != null) { texts += text; continue }
            val type = b["type"]?.string
            val source = b["source"]
            val url = source?.get("url")?.string ?: b["image_url"]?.string ?: b["file_url"]?.string
            if (url != null) files += Attachment.of(Attachment.Kind.of(type) ?: Attachment.Kind.FILE, url, b["name"]?.string)
            else if (type == "image") source?.get("data")?.string?.let {
                files += Attachment.of(Attachment.Kind.IMAGE, "data:${source["media_type"]?.string ?: "image/png"};base64,$it")
            }
        }
        return clip(texts.joinToString("\n")) to files
    }

    fun clip(s: String): String = if (s.length <= OUTPUT_LIMIT) s else s.take(OUTPUT_LIMIT) + "\n…（内容过长，已截断）"
}
