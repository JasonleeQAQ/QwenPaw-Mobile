package local.jason.qwenpaw

import local.jason.qwenpaw.core.Json
import local.jason.qwenpaw.core.ServerDate
import local.jason.qwenpaw.model.*
import local.jason.qwenpaw.net.*
import local.jason.qwenpaw.state.Conversation
import local.jason.qwenpaw.state.wav
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalTime

class CodingTests {
    @Test fun previewPathEncoding() {
        assertEquals("/api/files/preview/data/%E6%88%91%E7%9A%84%20%E5%9B%BE%231%3F.png", PathCoding.previewPath("/data/我的 图#1?.png"))
        // 服务端解码两次：磁盘路径里的 % 需要多编码一层。
        assertEquals("/api/files/preview/a/100%252541.txt", PathCoding.previewPath("/a/100%41.txt"))
        assertEquals("/api/files/preview/a/b%2520c.txt", PathCoding.previewPath("file:///a/b%20c.txt"))
        assertNull(PathCoding.previewPath("https://x.com/a.png"))
        assertNull(PathCoding.previewPath("//x.com/a.png"))
        // 经过 OkHttp 后仍保持原样。
        val api = ApiClient(PathCoding.normalizeServer("https://example.com")!!, null) {}
        assertEquals("https://example.com/api/files/preview/a/100%252541.txt", api.request("GET", PathCoding.previewPath("/a/100%41.txt")!!).url.toString())
    }

    @Test fun serverAddress() {
        fun f(s: String) = PathCoding.normalizeServer(s)?.origin
        assertEquals("https://co.example.com", f("co.example.com/"))
        assertEquals("https://co.example.com:8443", f(" https://CO.example.com:8443/path?q=1 "))
        assertNull(f("http://example.com"))
        assertNull(f("https://user:pw@example.com"))
        assertNull(f("ftp://example.com"))
        assertNull(f(""))
    }

    @Test fun requestKeepsEncodingAndHidesToken() {
        val api = ApiClient(PathCoding.normalizeServer("https://example.com")!!, "secret") {}
        val r = api.request("GET", chatPath("a/b", "c d"), mapOf("before" to "x+y=/&", "none" to null))
        assertEquals("https://example.com/api/agents/a%2Fb/chats/c%20d?before=x%2By%3D%2F%26", r.url.toString())
        assertEquals("Bearer secret", r.header("Authorization"))
        assertFalse(r.toString().contains("secret"))
    }

    @Test fun runningConfigKeepsUnknownFields() {
        val raw = """{"max_iters":100,"shell_command_timeout":60.0,"approval_level":"AUTO","future":{"a":[1,2.5,null,true],"s":"x/y"},"nothing":null,"big":9007199254740993}"""
        val before = RunningConfig.of(Json.parse(raw))!!
        assertEquals(raw, before.raw.encode())
        val changed = before.applying(mapOf("max_iters" to Json.of(50), "future" to Json.of("黑客")))
        val round = RunningConfig.of(Json.parse(changed.raw.encode()))!!
        assertEquals(50, round.maxIters)
        assertEquals(emptyList<String>(), round.differences(before, setOf("max_iters")))
        assertEquals(emptyList<String>(), before.differences(RunningConfig(before.raw.with("shell_command_timeout", 60))))
        assertEquals(listOf("nothing"), before.differences(RunningConfig(before.raw.with("nothing", 1))))
    }

    @Test fun jsonRoundTrip() {
        val s = "引号\" 反斜杠\\ 换行\n\u0001 \uD83D\uDE00"
        assertEquals(s, Json.parse(Json.of(s).encode()).string)
        assertEquals("a/b\u00e9", Json.parse("\"a\\/b\\u00e9\"").string)
        for (bad in listOf("", "{", "[1,]x", "{\"a\"}", "\"\\x\"", "tru", "1 2", "[".repeat(5000))) assertNull(bad.take(9), Json.parseOrNull(bad))
    }

    @Test fun newChatBodyShape() {
        val b = newChatBody("  一二三四五六七八九十十一  ", 1500)
        assertEquals("一二三四五六七八九十", b["name"]?.string)
        assertEquals(b["name"], b["meta"]?.get("console_placeholder_name"))
        assertTrue(b["session_id"]!!.string!!.matches(Regex("1500-[a-z0-9]{7}")))
        assertEquals("新会话", newChatBody(" ")["name"]?.string)
    }

    @Test fun serverDates() {
        val expected = Instant.ofEpochSecond(1_766_484_000)
        for (s in listOf("2025-12-23T10:00:00Z", "2025-12-23T18:00:00+08:00", "2025-12-23T10:00:00", "2025-12-23 10:00:00")) assertEquals(expected, ServerDate.parse(s))
        assertEquals(expected.plusNanos(123_456_000), ServerDate.parse("2025-12-23T10:00:00.123456+00:00"))
        assertNull(ServerDate.parse("昨天"))
    }

    private fun approval() = PendingApproval.of(Json.parse(
        """{"request_id":"r","session_id":"child","root_session_id":"root","tool_name":"sh","created_at":100.5,"timeout_seconds":300,"tool_params":{"cmd":"ls"}}"""))!!

    @Test fun approvalUsesRootSessionAndDeadline() {
        assertEquals("root", approval().rootSessionID)
        assertEquals(Instant.ofEpochMilli(400_500), approval().expiresAt)
    }

    /** 漏传或拼错 scope 会在服务器上留下长期规则。 */
    @Test fun approvalScopeIsAlwaysExplicit() {
        assertEquals("""{"request_id":"r","session_id":"root","scope":"once"}""", approvalBody(approval(), ApprovalScope.ONCE).encode())
        assertEquals(listOf("once", "exact", "similar"), ApprovalScope.entries.map { it.wire })
    }

    @Test fun mcpNeverExposesSecrets() {
        val t = Toggleable.of(Json.parse("""{"key":"k","name":"n","enabled":true,"transport":"sse","url":"https://x?key=SECRET","headers":{"Authorization":"SECRET"},"env":{"K":"SECRET"}}"""), Toggleable.Kind.MCP)
        assertFalse(t.toString().contains("SECRET"))
        assertEquals("sse", t?.detail)
    }

    @Test fun backoffSchedule() = assertEquals(listOf(1000L, 2000L, 4000L, 8000L, 15000L, 15000L), (0..5).map(Conversation::delayMillis))

    @Test fun reattachBodyHasNoUserInput() {
        val ref = SessionRef(Chat.of(Json.obj("id" to "c", "session_id" to "s", "channel" to "console"))!!)
        assertNull(reattachBody(ref)["input"])
        assertEquals(true, reattachBody(ref)["reconnect"]?.bool)
        val body = chatBody(ref, "hi", emptyList(), "x", null)
        assertNull(body["request_context"])
        assertNull(body["reconnect"])
    }

    @Test fun uploadedNamesLoseServerPrefix() {
        assertEquals("a_b.png", Attachment.of(Attachment.Kind.IMAGE, "/data/0123456789abcdef0123456789abcdef_a_b.png").name)
        assertEquals("a_b.png", Attachment.of(Attachment.Kind.IMAGE, "/data/a_b.png").name)
    }

    @Test fun wavHeader() {
        val w = wav(ByteArray(32000))
        assertEquals(44 + 32000, w.size)
        assertEquals("RIFF", String(w, 0, 4))
        assertEquals("WAVE", String(w, 8, 4))
        assertEquals(0x3E80, (w[24].toInt() and 0xFF) or ((w[25].toInt() and 0xFF) shl 8))
    }

    @Test fun transcriberCleansAndAppends() {
        assertEquals("打开 README 第 3 行。", Transcriber.parse("""{"text":"<|zh|><|HAPPY|>打开 README 第 3 行。😊"}""", 200))
        assertEquals("hello world", Transcriber.append("world", "hello"))
        assertEquals("你好，世界", Transcriber.append("世界", "你好，"))
        assertEquals("好", Transcriber.append("好", ""))
        fun fails(body: String, status: Int) = assertThrows(ApiError::class.java) { Transcriber.parse(body, status) }.message!!
        assertEquals("没有识别到说话内容", fails("""{"text":" 🎼 "}""", 200))
        assertEquals("转写失败（400）：bad", fails("""{"code":1,"message":"bad"}""", 400))
        assertTrue(fails("\"Invalid token\"", 401).contains("API Key 无效"))
    }
}

class MarkdownTests {
    @Test fun blocks() {
        val b = MarkdownParser.parse("# 标题\n\n正文 **粗** `码`\n\n```swift\nlet a = 1\n```\n\n- [x] 完成\n- 普通\n\n| a | b |\n|---|--:|\n| 1 | 2 |\n\n![图](/data/a.png)")
        assertEquals(6, b.size)
        val p = (b[1] as MDBlock.Paragraph).text
        assertEquals("正文 粗 码", p.text)
        assertEquals(listOf(Rich.Span(3, 4, Rich.BOLD), Rich.Span(5, 6, Rich.CODE)), p.spans)
        assertEquals(MDBlock.Code("swift", "let a = 1"), b[2])
        assertEquals(listOf(true, null), (b[3] as MDBlock.Items).items.map { it.checked })
        val t = b[4] as MDBlock.Table
        assertEquals(2 to 1, t.header.size to t.rows.size)
        assertEquals(MDBlock.Align.TRAILING, t.align[1])
        assertEquals(MDBlock.Image("/data/a.png", "图"), b[5])
    }

    @Test fun unsafeLinksAreDropped() {
        val p = MarkdownParser.parse("[x](javascript:alert(1)) [y](https://a.com)").single() as MDBlock.Paragraph
        assertEquals(listOf("https://a.com"), p.text.spans.mapNotNull { it.link })
    }

    @Test fun adjacentTextMerges() {
        val segments = MarkdownText.segments(MarkdownParser.parse("# 标题\n\n一\n二\n\n1. 甲\n2. 乙\n   - 丙\n\n```\ncode\n```\n\n尾"))
        assertEquals(3, segments.size)
        assertEquals(3, (segments[0] as MarkdownText.Segment.Text).blocks.size)
    }

    @Test fun unfinishedFenceWhileStreaming() = assertEquals(MDBlock.Code("py", "print(1)"), MarkdownParser.parse("```py\nprint(1)").single())
}

class CronDraftTests {
    private fun job(schedule: Json, input: Json = Json.parse("""[{"role":"user","content":[{"type":"text","text":"原文"}]}]""")) =
        Json.obj("id" to "a", "name" to "任务", "task_type" to "agent", "schedule" to schedule, "request" to mapOf("input" to input, "keep" to 1), "dispatch" to mapOf("mode" to "stream"))

    @Test fun parsesAndRoundTrips() {
        for ((cron, summary) in listOf("0 9 * * *" to "每天 09:00", "30 8 * * mon,wed" to "周一、周三 08:30", "0 9 * * 1-5" to "周一、周二、周三、周四、周五 09:00",
            "*/15 * * * *" to "每 15 分钟", "0 * * * *" to "每小时", "5 7 3 * *" to "每月 3 日 07:05", "0 9 1 1 *" to "0 9 1 1 *",
            "0 9 * * mon#2" to "0 9 * * mon#2", "7 * * * *" to "7 * * * *", "0 9-17 * * *" to "0 9-17 * * *")) {
            val raw = job(Json.obj("type" to "cron", "cron" to cron, "timezone" to "Europe/London"))
            val d = CronDraft.of(raw)
            assertEquals(summary, d.summary)
            assertEquals(raw, d.applied(raw, d))
        }
    }

    @Test fun editsOnlyTouchChangedFields() {
        val raw = job(Json.obj("type" to "cron", "cron" to "0 9 * * *", "timezone" to "Europe/London", "future" to 1))
        val old = CronDraft.of(raw)
        val out = old.copy(content = "新内容", time = LocalTime.of(21, 5)).applied(raw, old)
        assertEquals("5 21 * * *", out["schedule"]?.get("cron")?.string)
        assertEquals(1, out["schedule"]?.get("future")?.int)
        assertEquals(1, out["request"]?.get("keep")?.int)
        assertEquals(raw["dispatch"], out["dispatch"])
        assertEquals("新内容", CronDraft.of(out).content)
    }

    /** 单次任务按任务时区的钟面时间编辑，夏令时与改时区都不能偏移。 */
    @Test fun onceKeepsWallClock() {
        val raw = job(Json.obj("type" to "once", "run_at" to "2026-07-01T09:00:00+01:00", "timezone" to "Europe/London"))
        val old = CronDraft.of(raw)
        assertEquals("2026-7-1 09:00", old.summary)
        assertEquals(raw, old.applied(raw, old))
        assertEquals("2026-07-01T09:00:00+08:00", old.copy(timezone = "Asia/Shanghai").applied(raw, old)["schedule"]?.get("run_at")?.string)
        assertEquals("2026-7-1 09:00", CronDraft.of(job(Json.obj("type" to "once", "run_at" to "2026-07-01T09:00:00", "timezone" to "Asia/Shanghai"))).summary)
    }

    @Test fun complexContentIsReadOnly() {
        val d = CronDraft.of(job(Json.obj("type" to "cron", "cron" to "0 9 * * *"), Json.parse("""[{"role":"user","content":[{"type":"image","image_url":"x"}]}]""")))
        assertNull(d.content)
        assertNull(d.problem)
    }
}
