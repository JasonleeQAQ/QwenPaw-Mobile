package local.jason.qwenpaw

import android.content.Intent
import android.graphics.Point
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import local.jason.qwenpaw.core.Json
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.URL
import java.util.regex.Pattern

/** 针对 tools/mock_server.py（端口 8100，--cut 5）的端到端流程。测试账号只对模拟服务器有效。 */
@RunWith(AndroidJUnit4::class)
class FlowTests {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val context = instrumentation.targetContext
    private val server = "http://10.0.2.2:8100"
    private val pkg = "local.jason.qwenpaw"

    private fun http(path: String) = URL(server + path).openConnection().apply { connectTimeout = 5000; readTimeout = 10_000 }.getInputStream().use { it.readBytes().decodeToString() }
    private fun stats() = Json.parse(http("/mock/stats"))
    private fun shell(c: String) = device.executeShellCommand(c)

    @Before fun setUp() {
        // 安卓 17 起没有这个权限连不上模拟后端，必须先授权。
        shell("pm grant $pkg android.permission.ACCESS_LOCAL_NETWORK")
        http("/mock/reset")
        launch()
    }

    @After fun tearDown() {
        device.setOrientationNatural(); device.unfreezeRotation()
        shell("cmd uimode night no"); shell("settings put system font_scale 1.0")
    }

    private fun launch(vararg extras: Pair<String, Any>) {
        context.startActivity(Intent().setClassName(pkg, "$pkg.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK).putExtra("server", server).putExtra("asrBase", "").putExtra("voiceSample", false).apply {
            extras.forEach { (k, v) -> if (v is Boolean) putExtra(k, v) else putExtra(k, v as String) }
        })
        assertTrue("没有出现登录页或聊天页", device.wait(Until.hasObject(By.res(Pattern.compile("login.username|composer.text|transcript"))), 20_000))
        if (device.hasObject(By.res("login.username"))) {
            type("login.username", "tester")
            type("login.password", "tester-pass")
            tap(By.text("登录"))
        }
        find(By.descStartsWith("会话列表"))
        // 上一条用例可能停在旧会话（只读会话没有输入框）或留下草稿，从空白新会话开始。
        device.findObject(By.desc("新会话"))?.let { it.click(); gone(By.desc("会话选项")) }
        composer().text = ""
        device.pressBackIfIme()
    }

    private fun UiDevice.pressBackIfIme() { if (shell("dumpsys input_method").contains("mInputShown=true")) pressBack(); waitForIdle(1000) }
    private fun find(s: BySelector, ms: Long = 10_000): UiObject2 = device.wait(Until.findObject(s), ms) ?: throw AssertionError("没有出现：$s")
    private fun tap(s: BySelector, ms: Long = 10_000) = find(s, ms).click()
    private fun gone(s: BySelector, ms: Long = 10_000) = assertTrue("没有消失：$s", device.wait(Until.gone(s), ms))
    private fun see(text: String, ms: Long = 15_000) = find(By.textContains(text), ms)
    private fun desc(text: String, ms: Long = 15_000) = find(By.descContains(text), ms)
    private fun type(res: String, text: String) { find(By.res(res)).text = text }
    private fun composer() = find(By.res("composer.text"))
    /** 键盘升起时按钮在移动，停稳再点。 */
    private fun send(text: String) { composer().click(); pause(900); composer().text = text; tap(By.desc("发送").enabled(true)) }
    /** 复制后系统的剪贴板浮层会盖住输入框左侧几秒，等它消失再点。 */
    private fun paste() { pause(7500); composer().click(); pause(800); shell("input keycombination 113 50") }
    private fun idle(ms: Long = 60_000) = find(By.desc("发送"), ms)
    private fun count(text: String) = device.findObjects(By.text(text)).size
    private fun pause(ms: Long) = SystemClock.sleep(ms)

    private fun shot(name: String) {
        device.waitForIdle(1500)
        val dir = File(context.getExternalFilesDir(null), "shots").apply { mkdirs() }
        device.takeScreenshot(File(dir, "$name.png"))
    }

    private fun openDrawer() { tap(By.descStartsWith("会话列表")); find(By.desc("设置")); pause(500) }
    private fun openChat(name: String) { openDrawer(); tap(By.text(name)); gone(By.desc("设置")) }

    @Test fun approveOnceLeavesNoRule() {
        val before = stats()["rules"]
        send("测试审批")
        find(By.text("仅本次批准"), 15_000)
        shot("approval")
        tap(By.text("仅本次批准"))
        see("审批流程结束")
        gone(By.text("仅本次批准"))
        desc("execute_shell_command，完成")
        assertEquals(before, stats()["rules"])
    }

    @Test fun deny() {
        send("测试审批")
        tap(By.text("拒绝"), 15_000)
        see("审批流程结束")
        desc("execute_shell_command，失败")
    }

    @Test fun stopReachesIdle() {
        send("很长的停止测试")
        see("第 3 段")
        tap(By.desc("停止生成"))
        see("已停止")
        idle(5000)
        assertTrue(stats()["chats"]!!.array!!.mapNotNull { it.string }.filter { "很长的停止" in it }.all { it.endsWith(":idle") })
    }

    @Test fun failureIsShown() { send("失败示例"); see("模型额度不足") }

    /** 切到后台再回来：接回同一任务，不重发，内容不重复。 */
    @Test fun backgroundDuringTask() {
        val before = stats()["user_turns"]!!.int!!
        send("后台长任务")
        see("开始执行长任务")
        device.pressHome()
        pause(16_000)
        context.startActivity(context.packageManager.getLaunchIntentForPackage(pkg)!!)
        see("长任务已完成")
        idle()
        assertEquals(1, count("后台长任务"))
        assertEquals(1, count("开始执行长任务。"))
        assertEquals(before + 1, stats()["user_turns"]!!.int)
    }

    /** 思考动画、工具行和超时倒计时；流被代理切断后自动接回。 */
    @Test fun toolCountdown() {
        send("长任务倒计时")
        find(By.res("thinking"), 5000)
        shot("thinking")
        desc("execute_shell_command，运行中，超时 0:")
        val cuts = stats()["cuts"]!!.int!!
        pause(1500)
        shot("countdown")
        find(By.descContains("超时 0:07"), 15_000)
        shot("countdown-last")
        see("长任务已完成", 30_000)
        idle()
        assertTrue(stats()["cuts"]!!.int!! > cuts)
        assertFalse(device.hasObject(By.descContains("超时")))
    }

    /** 缓冲溢出：给出明确提示，不反复重连，结束后显示完整结果。 */
    @Test fun overflowIsExplained() {
        val before = stats()["reattach"]!!.int!!
        send("溢出测试")
        see("输出太多，服务器无法继续实时传送")
        shot("overflow")
        see("溢出任务已完成", 25_000)
        idle()
        assertTrue(stats()["reattach"]!!.int!! - before <= 3)
        assertEquals(1, count("溢出测试"))
    }

    @Test fun sendWithKeyboardStaysAtBottom() {
        send("很长的滚动测试")
        find(By.desc("停止生成"), 5000)
        idle()
        for (round in 1..2) {
            send("长任务，滚动测试第 $round 次。" + "这是一段会占好几行的文字，".repeat(5))
            desc("execute_shell_command，运行中")
            pause(1500)
            shot("scroll-$round")
            val gap = (composer().visibleBounds.top - find(By.descStartsWith("execute_shell_command，运行中")).visibleBounds.bottom) / context.resources.displayMetrics.density
            assertTrue("第 $round 次：工具行离输入框 $gap dp", gap > 0 && gap < 120)
            idle()
        }
        // 上翻后不再跟随，按钮带回底部。
        device.swipe(device.displayWidth / 2, device.displayHeight / 3, device.displayWidth / 2, device.displayHeight * 2 / 3, 10)
        device.swipe(device.displayWidth / 2, device.displayHeight / 3, device.displayWidth / 2, device.displayHeight * 2 / 3, 10)
        shot("swiped")
        find(By.desc("回到底部"))
        shot("scrolled-up")
        tap(By.desc("回到底部"))
        gone(By.desc("回到底部"))
    }

    @Test fun switchingChatsKeepsStreamsApart() {
        send("切换长任务")
        see("开始执行长任务")
        tap(By.desc("新会话"))
        gone(By.text("切换长任务"))
        send("图片")
        pause(2500)
        shot("image-sent")
        see("这是图片")
        assertEquals(0, count("开始执行长任务。"))
        desc("点按查看大图")
        shot("image")
        tap(By.descContains("点按查看大图"))
        find(By.desc("分享"))
        shot("viewer")
        tap(By.desc("关闭"))
        openDrawer()
        shot("drawer")
        tap(By.text(Pattern.compile("(标题：)?切换长任务")))
        see("长任务已完成", 20_000)
        assertEquals(1, count("切换长任务"))
        assertEquals(1, count("开始执行长任务。"))
    }

    @Test fun historyPagingAndReadOnlyChannel() {
        openChat("示例：历史分页")
        see("历史回答 12")
        for (i in 0 until 12) { if (device.hasObject(By.text("加载更早的消息"))) break; device.swipe(500, 700, 500, 1700, 12) }
        pause(1000) // 等顶部回弹结束，回弹中的点按只会停住列表。
        val anchor = find(By.textStartsWith("历史回答 8"))
        val y = anchor.visibleBounds.top
        shot("older-before")
        tap(By.text("加载更早的消息"))
        pause(1500)
        shot("older-after")
        // 加载后画面不动：原来那一行还在原处。
        assertTrue(kotlin.math.abs(find(By.textStartsWith("历史回答 8")).visibleBounds.top - y) < 12)
        device.swipe(500, 700, 500, 1700, 20)
        see("历史问题 7")
        openChat("来自钉钉")
        see("只能查看")
    }

    @Test fun renamePinArchiveDelete() {
        send("失败改名")
        see("模型额度不足")
        openDrawer()
        find(By.textContains("失败改名")).longClick()
        shot("chat-menu")
        tap(By.text("重命名"))
        find(By.clazz("android.widget.EditText").focusable(true).hasAncestor(By.hasDescendant(By.text("重命名会话")))).text = "新名字"
        tap(By.text("保存"))
        find(By.text("新名字")).longClick()
        tap(By.text("置顶"))
        find(By.text("已置顶"))
        find(By.text("新名字")).longClick()
        tap(By.text("移到分组"))
        tap(By.text("工作"))
        pause(500)
        find(By.text("新名字")).longClick()
        tap(By.text("删除"))
        find(By.text("删除会话"))
        shot("delete-confirm")
        tap(By.text("删除会话"))
        gone(By.text("新名字"))
        find(By.text("上个月的会话")).longClick()
        tap(By.text("归档"))
        gone(By.text("上个月的会话"))
        tap(By.desc("设置"))
        tap(By.text("已归档的会话"))
        find(By.text("上个月的会话"))
        tap(By.text("恢复"))
        find(By.text("没有已归档的会话"))
    }

    /** 在会话行上侧滑收起侧边栏，松手时手指仍在同一行，也不能切换会话。 */
    @Test fun swipingSidebarNeverSelects() {
        openDrawer()
        fun drag(from: Float, dx: Int) {
            val r = find(By.text("昨天的会话")).visibleBounds
            val x = (device.displayWidth * from).toInt()
            device.swipe(arrayOf(Point(x, r.centerY()), Point(x + dx, r.centerY() + 6), Point(x + dx, r.centerY() + 6)), 25)
            pause(1000)
        }
        drag(0.6f, -110)
        assertFalse("短滑误触了会话", device.hasObject(By.text("示例回复")))
        find(By.desc("设置"))
        drag(0.8f, -620)
        assertFalse("侧滑误触了会话", device.wait(Until.hasObject(By.text("示例回复")), 1500))
        gone(By.desc("设置"))
        // 从聊天页中间右滑打开，返回键收起，点按仍然有效。
        device.swipe(device.displayWidth / 3, device.displayHeight / 2, device.displayWidth - 60, device.displayHeight / 2, 20)
        find(By.desc("设置"))
        device.pressBack()
        gone(By.desc("设置"))
        openChat("昨天的会话")
        see("示例回复")
    }

    @Test fun switchingAgentsKeepsChatList() {
        openDrawer()
        find(By.text("昨天的会话"))
        tap(By.desc("按分组筛选"))
        tap(By.text("工作"))
        find(By.text("工作分组的会话"))
        gone(By.text("昨天的会话"))
        tap(By.desc("切换智能体"))
        shot("agents")
        tap(By.text("代码助手"))
        find(By.text("代码助手的会话"))
        tap(By.desc("切换智能体"))
        tap(By.text("默认助手"))
        find(By.text("昨天的会话"))
        assertFalse(device.hasObject(By.text("代码助手的会话")))
        type("search", "钉钉")
        find(By.text("来自钉钉"))
        gone(By.text("昨天的会话"))
        shot("search")
    }

    @Test fun modelPickerFromComposer() {
        assertFalse(device.hasObject(By.desc("模型与思考强度")))
        composer().click()
        find(By.desc("模型与思考强度"))
        shot("expanded")
        tap(By.desc("模型与思考强度"))
        find(By.desc("OpenRouter，1 个模型"))
        find(By.text("思考强度"))
        assertFalse(device.hasObject(By.text("Router 1")))
        assertFalse(device.hasObject(By.descStartsWith("Ollama")))
        shot("models")
        find(By.text("本会话的模型")).let { device.swipe(it.visibleCenter.x, it.visibleBounds.top, it.visibleCenter.x, 300, 20) }
        pause(600)
        tap(By.desc("OpenRouter，1 个模型"))
        find(By.text("Router 1"))
        shot("models-open")
        tap(By.text("本地"))
        find(By.desc("Ollama，1 个模型"))
        assertFalse(device.hasObject(By.descStartsWith("OpenRouter")))
        tap(By.text("在线"))
        tap(By.text("Router 1"))
        pause(800)
        tap(By.text("思考强度"))
        tap(By.text("高"))
        pause(500)
        tap(By.text("完成"))
        composer().click()
        find(By.text("router-1"))
        find(By.text("高"))
        shot("model-chosen")
        send("你好")
        see("示例回复")
        idle()
    }

    /** 模型列表比面板晚到时，面板不能先冲高再缩回。 */
    @Test fun modelSheetDoesNotJump() {
        http("/mock/models?providers=20&delay=1500")
        try {
            composer().click()
            tap(By.desc("模型与思考强度"))
            find(By.text("本会话的模型"))
            val tops = mutableListOf<Int>()
            val end = SystemClock.uptimeMillis() + 5000
            while (SystemClock.uptimeMillis() < end) try { device.findObject(By.text("本会话的模型"))?.let { tops += it.visibleBounds.top } } catch (_: androidx.test.uiautomator.StaleObjectException) {}
            find(By.desc("OpenRouter，1 个模型"))
            shot("sheet-settled")
            val log = tops.fold(listOf<Int>()) { l, y -> if (l.lastOrNull() == y) l else l + y }
            android.util.Log.i("SheetTops", "$log")
            assertTrue("面板位置：$log", tops.last() - tops.min() < 30)
            // 停稳之后，列表到达前后位置不变。
            assertTrue("面板位置：$log", tops.drop(tops.size / 5).let { it.max() - it.min() } < 30)
        } finally { http("/mock/reset") }
    }

    /** 供应商有上千个模型、列表有几 MB 时，打开模型面板不能卡住界面。 */
    @Test fun hugeModelListStaysResponsive() {
        http("/mock/models?extra=2000")
        try {
            composer().click()
            tap(By.descStartsWith("模型与思考强度"))
            find(By.text("本会话的模型"))
            // 主线程被占住时，回调要等它空闲才能执行。
            var worst = 0L
            repeat(30) {
                val t = SystemClock.uptimeMillis()
                instrumentation.runOnMainSync {}
                worst = maxOf(worst, SystemClock.uptimeMillis() - t)
                pause(100)
            }
            find(By.descStartsWith("Mock，"), 20_000)
            shot("huge-models")
            assertTrue("主线程卡了 $worst 毫秒", worst < 1000)
        } finally { http("/mock/reset") }
    }

    @Test fun runningConfigOnlyChangesTarget() {
        val before = stats()["config"]!!
        openDrawer()
        tap(By.desc("设置"))
        see("2.3.1-mock")
        shot("settings")
        tap(By.text("运行参数"))
        val new = if (before["max_iters"]?.int == 42) 43 else 42
        type("config.max_iters", "$new")
        tap(By.text("保存"))
        see("核对无变化")
        shot("running-config")
        assertEquals(before.with("max_iters", new), stats()["config"]!!)
        device.pressBackIfIme()
        tap(By.desc("返回"))
        find(By.text("技能"))
        pause(500)
        device.swipe(500, 1700, 500, 700, 20)
        tap(By.text("用量"))
        see("每日用量")
        shot("usage")
    }

    @Test fun editCronOnlyChangesTarget() {
        val before = stats()["cron"]!!.array!![0]
        openDrawer()
        tap(By.desc("设置"))
        tap(By.text("定时任务"))
        find(By.text("每日摘要"))
        shot("cron-list")
        tap(By.text("每日摘要"))
        find(By.res("cron.content")).text = "汇总今天的新闻改"
        device.pressBackIfIme()
        tap(By.text("频率"))
        tap(By.text("每小时"))
        shot("cron-edit")
        tap(By.text("保存"))
        find(By.textStartsWith("每小时 · Asia/Shanghai"))
        val after = stats()["cron"]!!.array!![0]
        assertEquals("0 * * * *", after["schedule"]!!["cron"]!!.string)
        assertEquals("Asia/Shanghai", after["schedule"]!!["timezone"]!!.string)
        assertTrue("future" in after["request"]!!.encode() && "新闻改" in after["request"]!!.encode())
        for (k in listOf("dispatch", "runtime", "name", "id", "enabled")) assertEquals(before[k], after[k])
    }

    @Test fun toolRowsAreGrouped() {
        openChat("连续工具")
        see("日志正常，没有报错")
        assertEquals(1, device.findObjects(By.desc("复制回复")).size)
        shot("tools")
        find(By.descStartsWith("execute_shell_command，失败")).click()
        find(By.textContains("No such file"))
        shot("tool-open")
    }

    @Test fun pasteImage() {
        val file = File(context.cacheDir, "shared/paste.png").apply { parentFile!!.mkdirs() }
        val bitmap = android.graphics.Bitmap.createBitmap(300, 200, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF5B54E0.toInt()) }
        file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        val uri = androidx.core.content.FileProvider.getUriForFile(context, "$pkg.files", file)
        instrumentation.runOnMainSync {
            context.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newUri(context.contentResolver, "图片", uri))
        }
        paste()
        pause(1500)
        shot("pasted")
        tap(By.desc("发送").enabled(true))
        find(By.res("user"))
        idle()
        shot("pasted-sent")
    }

    /** 一次选择能跨标题、列表和段落；“选择文字”页能跨代码块。 */
    @Test fun selectingAcrossParagraphs() {
        openChat("选择文字示例")
        val body = see("要注意两点")
        pause(500)
        val r = body.visibleBounds
        // 按住再拖：逐个注入触摸事件，长按时间才可靠。
        val x = r.left + 220
        shell("input motionevent DOWN $x ${r.top + 180}"); pause(900)
        for (y in listOf(r.top + 220, r.top + 500, r.centerY(), r.bottom - 60, r.bottom - 25)) shell("input motionevent MOVE ${r.right - 100} $y")
        shell("input motionevent UP ${r.right - 100} ${r.bottom - 25}")
        pause(600)
        shot("select")
        val menu = find(By.text(Pattern.compile("复制|Copy")), 5000)
        menu.click()
        pause(300)
        paste()
        pause(700)
        val copied = composer().text
        for (part in listOf("2. 搜得到不等于打得开", "\n我建议这样做\n", "• 已经好用的照旧", "  • 嵌套说明一行")) assertTrue("缺少“$part”：$copied", part in copied)
        composer().text = ""
        device.pressBackIfIme()
        tap(By.desc("选择文字"))
        find(By.textContains("echo code"))
        shot("select-page")
        tap(By.text("完成"))
    }

    @Test fun voiceThroughServer() {
        http("/mock/asr?mode=broken")
        launch("voiceSample" to true)
        clearVoiceKey()
        record()
        see("没有识别到说话内容，或服务器的转写服务出错")
        shot("voice-failed")
        http("/mock/asr?mode=on")
        tap(By.text("重试"))
        see("服务器转写的文字。")
        tap(By.desc("发送").enabled(true))
        idle()
    }

    @Test fun voiceWithOwnKey() {
        launch("asrBase" to server, "voiceSample" to true)
        clearVoiceKey()
        composer().text = "Hi."
        tap(By.desc("语音输入"))
        find(By.text("直连硅基流动（可选）"))
        shot("voice-settings")
        fun saveKey(k: String) { find(By.clazz("android.widget.EditText").hasAncestor(By.hasDescendant(By.text("直连硅基流动（可选）")))).text = k; device.pressBackIfIme(); tap(By.text("保存")) }
        saveKey("wrong-key")
        gone(By.text("直连硅基流动（可选）"))
        record()
        see("API Key 无效")
        tap(By.desc("取消语音输入"))
        assertEquals("Hi.", composer().text)
        clearVoiceKey { saveKey("mock-asr-key"); find(By.text("已保存")) }
        record()
        see("Hi.这是语音转写的文字。")
        clearVoiceKey()
    }

    private fun clearVoiceKey(then: () -> Unit = {}) {
        device.pressBackIfIme()
        openDrawer()
        tap(By.desc("设置"))
        tap(By.text("语音输入"))
        find(By.text("服务器转写"))
        pause(500)
        device.findObject(By.text("清除 API Key"))?.click()
        then()
        device.pressBackIfIme()
        tap(By.desc("返回")); find(By.text("定时任务")); pause(400); tap(By.desc("返回")); gone(By.text("定时任务"))
        device.pressBack(); gone(By.desc("设置"))
    }

    private fun record() {
        tap(By.desc("语音输入"))
        find(By.desc("完成录音"))
        pause(1000)
        shot("voice-recording")
        tap(By.desc("完成录音"))
    }

    /** 设置最下方显示 App 版本、作者、邮箱和源代码链接。 */
    @Test fun about() {
        openDrawer()
        tap(By.desc("设置"))
        find(By.textStartsWith("智能体："))
        repeat(4) { if (!device.hasObject(By.text("admin@jzy.qzz.io"))) { device.swipe(device.displayWidth / 2, device.displayHeight * 3 / 4, device.displayWidth / 2, device.displayHeight / 4, 20); pause(500) } }
        see("admin@jzy.qzz.io")
        see("App 版本")
        see("开高达的少女")
        shot("about")
    }

    @Test fun toggleRollbackAndSecrets() {
        openDrawer()
        tap(By.desc("设置"))
        tap(By.text("工具"))
        tap(By.text("browser"))
        find(By.text("操作失败"))
        tap(By.text("好"))
        assertTrue(find(By.checkable(true).hasDescendant(By.text("browser"))).isChecked)
        tap(By.desc("返回"))
        tap(By.text("MCP"))
        find(By.text("Demo MCP"))
        assertFalse(device.hasObject(By.textContains("MOCK-SECRET")))
    }

    @Test fun expiredTokenReturnsToLogin() {
        http("/mock/expire")
        tap(By.descStartsWith("会话列表"))
        find(By.res("login.username"))
        see("登录已失效")
    }

    // MARK: 适配

    @Test fun layoutLandscapeKeyboard() {
        openChat("昨天的会话")
        see("引用一段话")
        shot("portrait")
        device.swipe(500, 900, 500, 1500, 10)
        shot("portrait-up")
        composer().click()
        pause(1200)
        shot("keyboard")
        device.setOrientationLeft()
        pause(1500)
        shot("landscape-keyboard")
        device.pressBackIfIme()
        shot("landscape")
        openDrawer()
        shot("landscape-drawer")
    }

    @Test fun dark() {
        shell("cmd uimode night yes")
        pause(1000)
        openChat("昨天的会话")
        see("引用一段话")
        shot("dark-chat")
        openDrawer()
        shot("dark-drawer")
        tap(By.desc("设置"))
        pause(800)
        shot("dark-settings")
    }

    @Test fun largestText() {
        shell("settings put system font_scale 2.0")
        pause(1500)
        shot("large-home")
        openChat("连续工具")
        see("日志正常")
        shot("large-tools")
        openDrawer()
        shot("large-drawer")
        tap(By.desc("设置"))
        pause(800)
        shot("large-settings")
        device.pressBack()
        device.pressBack()
        tap(By.desc("新会话"))
        send("测试审批")
        pause(2500)
        shot("large-approval-keyboard")
        device.pressBackIfIme()
        find(By.text("仅本次批准"), 15_000)
        shot("large-approval")
        tap(By.text("拒绝"))
        idle()
    }
}
