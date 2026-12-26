package local.jason.qwenpaw.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import local.jason.qwenpaw.BuildVariant
import local.jason.qwenpaw.core.ApprovalLevel
import local.jason.qwenpaw.core.Json
import local.jason.qwenpaw.model.*
import local.jason.qwenpaw.net.*
import java.text.NumberFormat
import java.time.ZoneId

private const val EMAIL = "admin@jzy.qzz.io"

private sealed interface Route {
    data object Home : Route
    data class Model(val agent: Boolean) : Route
    data object Running : Route
    data class Toggles(val kind: Toggleable.Kind) : Route
    data object Cron : Route
    data class CronEdit(val job: CronJob) : Route
    data object Archived : Route
    data object Voice : Route
    data object Usage : Route
}

@Composable
fun Settings(close: () -> Unit) {
    val w = LocalWorkspace.current
    val agent = w.agent
    val stack = remember { mutableStateListOf<Route>(Route.Home) }
    var depth by remember { mutableIntStateOf(1) }
    val reduce = LocalReduceMotion.current
    fun push(r: Route) { stack += r }
    fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) else close() }

    suspend fun setModel(slot: ModelSlot, id: String?): String? {
        try { w.api.setActiveModel(slot, id) } catch (e: ApiError) { return e.userMessage }
        w.refreshAgents()
        return null
    }

    AnimatedContent(stack.last(), transitionSpec = {
        val forward = stack.size >= depth
        depth = stack.size
        if (reduce) EnterTransition.None togetherWith ExitTransition.None
        else (slideInHorizontally { if (forward) it / 4 else -it / 4 } + fadeIn()) togetherWith (slideOutHorizontally { if (forward) -it / 4 else it / 4 } + fadeOut())
    }, label = "settings") { r ->
        when (r) {
            Route.Home -> Home(::back, ::push)
            is Route.Model -> Page("选择模型", ::back) {
                if (r.agent) ModelPicker(agent?.activeModel, { setModel(it, agent?.id) }) else ModelPicker(w.globalModel, { setModel(it, null) })
            }
            Route.Running -> if (agent != null) RunningConfigPage(agent.id, ::back)
            is Route.Toggles -> if (agent != null) TogglesPage(agent.id, r.kind, ::back)
            Route.Cron -> if (agent != null) CronPage(agent.id, ::back) { push(Route.CronEdit(it)) }
            is Route.CronEdit -> if (agent != null) CronEditor(agent.id, r.job, ::back)
            Route.Archived -> if (agent != null) ArchivedPage(agent.id, ::back)
            Route.Voice -> VoiceSettings(::back) {}
            Route.Usage -> UsagePage(::back)
        }
    }
}

@Composable
fun Scrolling(content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxHeight().widthIn(max = 680.dp).verticalScroll(rememberScrollState()).padding(bottom = PageBottom), content = content)

@Composable
private fun Home(back: () -> Unit, push: (Route) -> Unit) {
    val w = LocalWorkspace.current
    val app = LocalApp.current
    var version by remember { mutableStateOf<String?>(null) }
    var logout by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val appVersion = remember { context.packageManager.getPackageInfo(context.packageName, 0).let { "${it.versionName} (${it.longVersionCode})" } }
    fun open(action: String, uri: String) {
        try { context.startActivity(Intent(action, uri.toUri())) }
        catch (_: ActivityNotFoundException) { Toast.makeText(context, "没有可以打开的应用", Toast.LENGTH_SHORT).show() }
    }
    LaunchedEffect(Unit) {
        version = try { w.api.version() } catch (_: ApiError) { null } ?: "未知"
        w.refreshAgents()
    }
    Page("设置", back) {
        Scrolling {
            Group("服务器") {
                Item("地址", w.api.server.host); Line()
                Item("版本", version ?: "…"); Line()
                Item("用户", app.username)
            }
            Group("模型") {
                Item("全局默认模型", w.globalModel?.model ?: "未设置", chevron = true, onClick = { push(Route.Model(false)) })
                w.agent?.let { a -> Line(); Item("“${a.name}”的模型", a.activeModel?.model ?: "跟随全局", chevron = true, onClick = { push(Route.Model(true)) }) }
            }
            w.agent?.let { a ->
                Group("智能体：${a.name}") {
                    listOf(Triple("运行参数", Icons.Sliders, Route.Running), Triple("技能", Icons.Spark, Route.Toggles(Toggleable.Kind.SKILL)), Triple("工具", Icons.Wrench, Route.Toggles(Toggleable.Kind.TOOL)),
                        Triple("MCP", Icons.Nodes, Route.Toggles(Toggleable.Kind.MCP)), Triple("定时任务", Icons.Clock, Route.Cron), Triple("已归档的会话", Icons.Archive, Route.Archived)).forEachIndexed { i, (title, icon, route) ->
                        if (i > 0) Line(49.dp)
                        Item(title, icon = icon, chevron = true, onClick = { push(route) })
                    }
                }
            }
            Group { Item("语音输入", icon = Icons.Mic, chevron = true, onClick = { push(Route.Voice) }); Line(49.dp); Item("用量", icon = Icons.Chart, chevron = true, onClick = { push(Route.Usage) }) }
            Group(footer = "更换服务器地址需要先退出登录。") { Item("退出登录", color = MaterialTheme.colorScheme.error, onClick = { logout = true }) }
            Group("关于") {
                Item("App 版本", appVersion); Line()
                Item("作者", "酷安 @开高达的少女"); Line()
                Item("邮箱", EMAIL, chevron = true, onClick = { open(Intent.ACTION_SENDTO, "mailto:$EMAIL") }); Line()
                Item("源代码", "GitHub", chevron = true, onClick = { open(Intent.ACTION_VIEW, "https://github.com/JasonleeQAQ/QwenPaw-Mobile") })
            }
        }
    }
    if (logout) Confirm("退出当前设备的登录？", null, "退出登录", onDismiss = { logout = false }) { app.logout() }
}

/** 加载 / 失败 / 内容三态。 */
@Composable
fun <T : Any> Loadable(value: T?, onValue: (T) -> Unit, load: suspend () -> T, content: @Composable (T) -> Unit) {
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) {
        error = null
        try { onValue(load()) } catch (e: ApiError) { if (value == null) error = e.userMessage }
    }
    val failed = error
    if (value != null) content(value)
    else if (failed != null) Notice(Icons.Alert, "加载失败", failed) { Button({ attempt++ }) { Text("重试") } }
    else Box(Modifier.fillMaxSize(), Alignment.Center) { Paw(36.dp, animated = true) }
}

@Composable
private fun RunningConfigPage(agent: String, back: () -> Unit) {
    val api = LocalWorkspace.current.api
    val scope = rememberCoroutineScope()
    var config by remember { mutableStateOf<RunningConfig?>(null) }
    var iters by remember { mutableStateOf("") }
    var timeout by remember { mutableStateOf("") }
    var level by remember { mutableStateOf<ApprovalLevel?>(null) }
    var saving by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var confirmOff by remember { mutableStateOf(false) }

    fun show(c: RunningConfig) {
        config = c
        iters = c.maxIters.toString()
        timeout = c.shellTimeout.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() }
        level = c.approvalLevel
    }
    val n = iters.toIntOrNull()?.takeIf { it >= 1 }
    val t = timeout.toDoubleOrNull()?.takeIf { it >= 1 && it.isFinite() }
    val changes = config?.let { c ->
        buildMap {
            if (n != null && n != c.maxIters) put("max_iters", Json.of(n))
            if (t != null && t != c.shellTimeout) put("shell_command_timeout", Json.of(t))
            level?.let { if (it != c.approvalLevel) put("approval_level", Json.of(it.name)) }
        }
    }.orEmpty()
    fun save() {
        saving = true
        message = null
        scope.launch {
            try { show(api.updateRunningConfig(agent, changes)); failed = false; message = "已保存，其余参数核对无变化" } catch (e: ApiError) {
                failed = true
                message = e.userMessage
                try { show(api.runningConfig(agent)) } catch (_: ApiError) {}
            } finally { saving = false }
        }
    }

    Page("运行参数", back) {
        Loadable(config, ::show, { api.runningConfig(agent) }) { c ->
            Scrolling {
                Group("可修改") {
                    Row(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) { Text("最大迭代次数", Modifier.weight(1f)); Field(iters, { iters = it }, "100", Modifier.width(110.dp).testTag("config.max_iters"), KeyboardOptions(keyboardType = KeyboardType.Number), align = TextAlign.End) }
                    Line()
                    Row(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) { Text("命令超时（秒）", Modifier.weight(1f)); Field(timeout, { timeout = it }, "60", Modifier.width(110.dp), KeyboardOptions(keyboardType = KeyboardType.Decimal), align = TextAlign.End) }
                    Line()
                    Choice("工具审批", ApprovalLevel.entries.map { it to it.title }, level) { level = it }
                }
                val bad = n == null || t == null
                Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    Button({ if (level == ApprovalLevel.OFF && c.approvalLevel != ApprovalLevel.OFF) confirmOff = true else save() }, Modifier.fillMaxWidth(), enabled = changes.isNotEmpty() && !saving && !bad) { if (saving) Spinner() else Text("保存") }
                    val note = message ?: if (bad) "请填写不小于 1 的数值" else null
                    if (note != null) Text(note, Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall, color = if (message == null || failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Group("其他参数（只读）") {
                    c.raw.obj.orEmpty().filterKeys { it !in RunningConfig.EDITABLE }.toSortedMap().entries.forEachIndexed { i, (key, v) ->
                        if (i > 0) Line()
                        // 嵌套配置可能含密钥，只显示项数。
                        Item(key, when (v) { is Json.Obj -> "${v.obj.orEmpty().size} 项"; is Json.Arr -> "${v.array.orEmpty().size} 项"; Json.Null -> "未设置"; is Json.Bool -> if (v.bool == true) "开" else "关"; else -> v.displayText.take(120) })
                    }
                }
            }
        }
    }
    if (confirmOff) Confirm("关闭工具防护？", "智能体将不经审批直接执行所有工具，包括删除文件和运行命令。", "关闭防护并保存", onDismiss = { confirmOff = false }) { save() }
}

@Composable
private fun TogglesPage(agent: String, kind: Toggleable.Kind, back: () -> Unit) {
    val api = LocalWorkspace.current.api
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<Toggleable>?>(null) }
    var busy by remember { mutableStateOf(emptySet<String>()) }
    var error by remember { mutableStateOf<String?>(null) }
    var search by remember { mutableStateOf("") }
    fun change(id: String, on: Boolean) { items = items?.map { if (it.id == id) it.copy(enabled = on) else it } }
    fun set(item: Toggleable, on: Boolean) {
        change(item.id, on)
        busy = busy + item.id
        scope.launch { try { api.setEnabled(agent, item, on) } catch (e: ApiError) { change(item.id, !on); error = e.userMessage } finally { busy = busy - item.id } }
    }
    Page(kind.title, back) {
        Loadable(items, { items = it }, { api.toggles(agent, kind) }) { list ->
            if (list.isEmpty()) Notice(Icons.Folder, "没有内容")
            else LazyColumn(Modifier.widthIn(max = 680.dp), contentPadding = ListPadding) {
                item { SearchField(search, { search = it }, "搜索", Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f))) }
                val shown = list.filter { it.name.contains(search, true) }
                itemsIndexed(shown, { _, it -> it.id }) { i, item ->
                    Column(Modifier.clip(corners(i, shown.size)).background(MaterialTheme.colorScheme.floating)) {
                        if (i > 0) Line()
                        val enabled = item.id !in busy
                        Row(Modifier.fillMaxWidth().toggleable(item.enabled, enabled, Role.Switch) { set(item, it) }.padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(item.name)
                                if (item.detail.isNotEmpty()) Text(item.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            }
                            Switch(item.enabled, null, enabled = enabled)
                        }
                    }
                }
            }
        }
    }
    error?.let { Message("操作失败", it) { error = null } }
}

/** 懒加载列表里拼成一张圆角卡片。 */
@Composable
fun corners(i: Int, n: Int) = RoundedCornerShape(if (i == 0) 20.dp else 0.dp, if (i == 0) 20.dp else 0.dp, if (i == n - 1) 20.dp else 0.dp, if (i == n - 1) 20.dp else 0.dp)

@Composable
private fun ArchivedPage(agent: String, back: () -> Unit) {
    val w = LocalWorkspace.current
    val scope = rememberCoroutineScope()
    var chats by remember { mutableStateOf<List<Chat>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    Page("已归档的会话", back) {
        Loadable(chats, { chats = it }, { w.api.chats(agent, true).sortedByDescending { it.updatedAt } }) { list ->
            if (list.isEmpty()) Notice(Icons.Archive, "没有已归档的会话")
            else LazyColumn(Modifier.widthIn(max = 680.dp), contentPadding = ListPadding) {
                itemsIndexed(list, { _, it -> it.id }) { i, chat ->
                    Column(Modifier.clip(corners(i, list.size)).background(MaterialTheme.colorScheme.floating)) {
                        if (i > 0) Line()
                        val d = chat.updatedAt.atZone(ZoneId.systemDefault())
                        Item(chat.name, detail = "${d.year}年${d.monthValue}月${d.dayOfMonth}日", trailing = {
                            OutlinedButton({
                                scope.launch { try { w.api.setArchived(agent, chat.id, false); chats = chats?.filter { it.id != chat.id }; w.refreshChats() } catch (e: ApiError) { error = e.userMessage } }
                            }) { Text("恢复") }
                        })
                    }
                }
            }
        }
    }
    error?.let { Message("操作失败", it) { error = null } }
}

@Composable
private fun UsagePage(back: () -> Unit) {
    val api = LocalWorkspace.current.api
    var usage by remember { mutableStateOf<TokenUsage?>(null) }
    val f = remember { NumberFormat.getIntegerInstance() }
    Page("用量", back) {
        Loadable(usage, { usage = it }, { api.tokenUsage() }) { u ->
            Scrolling {
                Group("最近 30 天") { Item("输入", f.format(u.input)); Line(); Item("输出", f.format(u.output)); Line(); Item("调用次数", f.format(u.calls)) }
                if (u.byDate.size > 1) Group("每日用量（token）") { Bars(u.byDate) }
                if (u.byModel.isNotEmpty()) Group("按模型") { u.byModel.forEachIndexed { i, r -> if (i > 0) Line(); Item(r.id, f.format(r.total), detail = "${f.format(r.calls)} 次调用") } }
            }
        }
    }
}

fun compact(v: Long): String = when {
    v >= 100_000_000 -> "%.1f亿".format(v / 1e8)
    v >= 10_000 -> (v / 1e4).let { if (it >= 100) "%.0f万" else "%.1f万" }.format(v / 1e4)
    else -> v.toString()
}.replace(".0", "")

@Composable
private fun Bars(rows: List<TokenUsage.Row>) {
    val color = MaterialTheme.colorScheme.primary
    val line = MaterialTheme.colorScheme.outlineVariant
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val peak = maxOf(1, rows.maxOf { it.total })
    CapFont {
        Canvas(Modifier.fillMaxWidth().height(200.dp).padding(16.dp).semantics { contentDescription = "每日用量柱状图，最高一天 ${compact(peak)}" }) {
            val left = measurer.measure(compact(peak), style).size.width + 8.dp.toPx()
            val base = size.height - measurer.measure("0", style).size.height - 6.dp.toPx()
            val top = 8.dp.toPx()
            for (i in 0..2) {
                val y = base - (base - top) * i / 2
                drawLine(line, Offset(left, y), Offset(size.width, y), 1f)
                val label = measurer.measure(compact(peak * i / 2), style)
                drawText(label, topLeft = Offset(left - 8.dp.toPx() - label.size.width, y - label.size.height / 2))
            }
            val slot = (size.width - left) / rows.size
            val bar = minOf(slot * 0.68f, 26.dp.toPx())
            val step = (rows.size + 4) / 5
            rows.forEachIndexed { i, r ->
                val x = left + slot * i + (slot - bar) / 2
                val h = (base - top) * r.total / peak
                if (h > 0) drawRoundRect(color, Offset(x, base - h), Size(bar, h), CornerRadius(minOf(3.dp.toPx(), h / 2)))
                if (i % step == 0) { val t = measurer.measure(r.id.takeLast(5), style); drawText(t, topLeft = Offset((x + bar / 2 - t.size.width / 2).coerceIn(left, size.width - t.size.width), base + 6.dp.toPx())) }
            }
        }
    }
}

@Composable
fun VoiceSettings(back: () -> Unit, saved: () -> Unit) {
    val w = LocalWorkspace.current
    val app = LocalApp.current
    var server by remember { mutableStateOf<String?>(null) }
    var hasKey by remember { mutableStateOf(app.secrets.load(Transcriber.HOST) != null) }
    var key by remember { mutableStateOf("") }
    var model by remember { mutableStateOf(app.prefs.asrModel ?: Transcriber.MODELS[0].id) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { server = try { if (w.api.transcriptionEnabled()) "已开启" else "未开启" } catch (_: ApiError) { "读取失败" } }
    Page("语音输入", back) {
        Scrolling {
            Group(footer = if (hasKey) "已填写下面的 API Key，优先直连硅基流动。" else "由 QwenPaw 服务器转写，手机不需要密钥。没有开启时，请在网页端的“语音转写”里设置。") { Item("服务器转写", server ?: "…") }
            Group("直连硅基流动（可选）", error ?: "不想经过服务器时，可以填自己的 API Key，只加密保存在本机。录音会直接发给硅基流动。", error != null) {
                if (hasKey) {
                    Item("API Key", "已保存")
                    Line()
                    Item("清除 API Key", color = MaterialTheme.colorScheme.error, onClick = { app.secrets.delete(Transcriber.HOST); hasKey = false })
                } else {
                    Field(key, { key = it }, "硅基流动 API Key", Modifier.fillMaxWidth().testTag("voice.key").padding(16.dp), KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password), secret = true)
                    Line()
                    Item("保存", color = if (key.isBlank()) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary, enabled = key.isNotBlank(), onClick = {
                        if (app.secrets.save(Transcriber.HOST, key.trim())) { key = ""; error = null; hasKey = true; saved() } else error = "系统密钥库不可用，请重试"
                    })
                }
            }
            if (hasKey) Group("转写模型") {
                Transcriber.MODELS.forEachIndexed { i, m ->
                    if (i > 0) Line()
                    Item(m.id.substringAfterLast('/'), detail = m.note, onClick = { model = m.id; app.prefs.asrModel = m.id }, trailing = { if (model == m.id) Icon(Icons.Check, "已选", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary) })
                }
            }
        }
    }
}
