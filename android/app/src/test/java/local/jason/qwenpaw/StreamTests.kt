package local.jason.qwenpaw

import local.jason.qwenpaw.core.Json
import local.jason.qwenpaw.model.*
import local.jason.qwenpaw.net.*
import org.junit.Assert.*
import org.junit.Test

private fun reduce(lines: List<String>, r: TurnReducer = TurnReducer()) = r.apply { lines.forEach { apply(StreamEvent.decode(it)) } }

class StreamTests {
    private val start = """{"object":"message","id":"m1","type":"message","role":"assistant","status":"in_progress","content":[]}"""
    private fun delta(t: String) = """{"object":"content","type":"text","delta":true,"msg_id":"m1","text":"$t"}"""
    private fun texts(r: TurnReducer) = r.messages[0].content.mapNotNull { it.text }

    @Test fun deltasAppend() = assertEquals(listOf("你好"), texts(reduce(listOf(start, delta("你"), delta("好")))))

    @Test fun snapshotReplacesInsteadOfAppending() {
        val r = reduce(listOf(start, delta("你"), delta("好"),
            """{"object":"content","type":"text","delta":false,"msg_id":"m1","text":"你好！"}""",
            """{"object":"message","id":"m1","type":"message","role":"assistant","status":"completed","content":[{"type":"text","text":"你好！"}]}"""))
        assertEquals(1, r.messages.size)
        assertEquals(listOf("你好！"), texts(r))
        assertEquals("completed", r.messages[0].status)
    }

    @Test fun emptyCompletionKeepsText() =
        assertEquals(listOf("正文"), texts(reduce(listOf(start, delta("正文"), """{"object":"message","id":"m1","type":"message","status":"completed","content":[]}"""))))

    @Test fun replayContinuesWithLiveDeltas() {
        val r = reduce(listOf(start, delta("甲"), delta("乙"), """{"type":"replay_end"}""", delta("丙")))
        assertEquals(1, r.messages.size)
        assertEquals(listOf("甲乙丙"), texts(r))
    }

    @Test fun outcomes() {
        assertEquals(TurnReducer.Outcome.Failed("额度不足"), reduce(listOf("""{"object":"response","status":"failed","error":{"code":"x","message":"额度不足"}}""")).outcome)
        assertEquals(TurnReducer.Outcome.Cancelled, reduce(listOf("""{"object":"response","status":"cancelled"}""")).outcome)
        assertEquals(TurnReducer.Outcome.Failed("boom"), reduce(listOf("""{"error":"boom"}""")).outcome)
    }

    @Test fun overflowEvents() {
        assertEquals(StreamEvent.Overflow, StreamEvent.decode("""{"type":"reconnect_required","reason":"buffer_overflow"}"""))
        assertEquals(StreamEvent.Overflow, StreamEvent.decode("""{"error":"Live replay exceeded its capacity. Persisted history remains available after the run finishes."}"""))
    }

    @Test fun unknownEventsAreIgnored() {
        val r = reduce(listOf(start, delta("a"), """{"object":"hologram","x":1}""", """{"object":"message","type":"heartbeat"}""",
            """{"type":"future_event"}""", "not json", "[1]", """{"object":"content","type":"smell","msg_id":"m1","delta":true}"""))
        assertNull(r.outcome)
        assertEquals(1, r.messages.size)
        assertEquals(1, ChatItemBuilder.build(r.messages, true).size)
    }

    @Test fun toolCallAndOutputMergeIntoOneCard() {
        val r = reduce(listOf(
            """{"object":"message","id":"c1","type":"plugin_call","role":"assistant","status":"in_progress","content":[]}""",
            """{"object":"content","type":"data","delta":true,"msg_id":"c1","data":{"call_id":"k1","name":"shell","arguments":""}}""",
            """{"object":"content","type":"data","delta":true,"msg_id":"c1","data":{"arguments":"{\"cmd\":"}}""",
            """{"object":"content","type":"data","delta":true,"msg_id":"c1","data":{"arguments":"\"ls\"}"}}""",
            // 服务端的收尾快照不带 msg_id
            """{"object":"content","type":"data","delta":false,"msg_id":null,"data":{"call_id":"k1","name":"shell","arguments":"{\"cmd\":\"ls\"}"}}""",
            """{"object":"message","id":"o1","type":"plugin_call_output","role":"tool","status":"in_progress","content":[]}""",
            """{"object":"content","type":"data","delta":false,"msg_id":"o1","data":{"call_id":"k1","name":"shell","output":"a"}}""",
            """{"object":"content","type":"data","delta":false,"msg_id":"o1","data":{"call_id":"k1","name":"shell","output":"a\nb"}}"""))
        val card = (ChatItemBuilder.build(r.messages, true).single().body as ChatItem.Body.Tool).card
        assertEquals("shell", card.name)
        assertEquals("ls", card.detail)
        assertTrue(card.arguments.contains("\"cmd\": \"ls\""))
        assertEquals("a\nb", card.output)
        assertEquals(ToolCard.State.RUNNING, card.state)
    }

    /** 服务端历史里，被用户停止的工具状态是 cancelled，消息本身仍是 completed。 */
    @Test fun toolStateFromHistory() {
        for ((state, expected) in listOf("cancelled" to ToolCard.State.STOPPED, "interrupted" to ToolCard.State.STOPPED, "denied" to ToolCard.State.FAILED, "success" to ToolCard.State.DONE)) {
            val r = reduce(listOf("""{"object":"message","id":"o1","type":"plugin_call_output","role":"tool","status":"completed","content":[{"type":"data","data":{"call_id":"k","name":"sh","output":"","state":"$state"}}]}"""))
            assertEquals(expected, (ChatItemBuilder.build(r.messages, false).single().body as ChatItem.Body.Tool).card.state)
        }
    }

    @Test fun usageEvent() =
        assertEquals(0.25, reduce(listOf("""{"type":"turn_usage","context_usage":{"estimated_tokens":50,"max_input_length":200}}""")).usage!!.ratio, 0.0)

    @Test fun parserHandlesCrlfUnicodeSeparatorsAndMissingTail() {
        val p = SseParser()
        val raw = "data: {\"a\":\"x\u2028y\u0085z\"}\r\n\r\n: comment\n\ndata: 2\n\ndata:a\ndata: b\n\ndata: 尾"
        val out = raw.toByteArray().toList().mapNotNull { p.feed(it) }
        // 流在事件中途结束时，未换行的残行不算完整事件。
        assertNull(p.finish())
        assertEquals(listOf("{\"a\":\"x\u2028y\u0085z\"}", "2", "a\nb"), out)
    }

    @Test fun internalHeadlinesAreHidden() {
        val f = ChatItemBuilder::stripHeadlines
        assertEquals("答案", f("答案\n\n⟦ 内部摘要 | 已完成 ⟧"))
        assertEquals("答案\n\n后文", f("答案\n<!-- ⟦ 摘要 ⟧ -->\n后文"))
        assertEquals("答案", f("答案\n⟦ 还没写"))
        assertEquals("", f("⟦ 只有摘要 ⟧"))
        assertEquals("行内 ⟦x⟧ 保留  ", f("行内 ⟦x⟧ 保留  "))
    }

    /** 只含换行的回复不显示，否则界面上只剩一个复制按钮。 */
    @Test fun blankRepliesAreHidden() {
        val call = WireContent.of(Json.obj("type" to "data", "data" to mapOf("call_id" to "c", "name" to "execute_shell_command", "arguments" to "{\"command\":\"cd /tmp\\n  ls\"}")))!!
        val items = ChatItemBuilder.build(listOf(
            WireMessage("a", role = "assistant", content = listOf(WireContent.text("\n\n"))),
            WireMessage("r", "reasoning", "assistant", listOf(WireContent.text(" \n"))),
            WireMessage("b", "plugin_call", "assistant", listOf(call))), false)
        assertEquals("cd /tmp ls", (items.single().body as ChatItem.Body.Tool).card.detail)
    }

    @Test fun toolTimingIgnoresJitter() {
        val old = ToolTiming(true, false, 60_000, null)
        assertEquals(60_000L, ToolTiming(true, false, 61_400, null).steady(old).killAt)
        assertEquals(62_000L, ToolTiming(true, false, 62_000, null).steady(old).killAt)
        assertEquals(10L, old.secondsLeft(50_000))
        assertNull(ToolTiming(true, false, null, 9000).secondsLeft(0))
    }

    @Test fun toolTimingLabels() {
        fun timing(json: String) = ToolTiming.of(Json.parse(json), 1000)
        val both = timing("""{"status":"running","kill_remaining":65.2,"offload_remaining":30}""")
        assertEquals("超时 1:06", both.label(1000))
        assertEquals("超时 0:56", both.label(11_000))
        assertEquals("即将超时", both.label(90_000))
        assertEquals("0:30 后转后台", timing("""{"status":"running","kill_remaining":null,"offload_remaining":30}""").label(1000))
        assertNull(timing("""{"status":"running","kill_remaining":null,"offload_remaining":null}""").label(1000))
        assertNull(timing("""{"status":"completed","kill_remaining":10}""").label(1000))
        assertEquals("已转后台", timing("""{"status":"offloaded","kill_remaining":10}""").label(1000))
    }
}
