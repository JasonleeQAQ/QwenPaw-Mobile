package local.jason.qwenpaw.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import local.jason.qwenpaw.model.CronDraft
import local.jason.qwenpaw.model.CronJob
import local.jason.qwenpaw.net.*
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

@Composable
fun CronPage(agent: String, back: () -> Unit, edit: (CronJob) -> Unit) {
    val api = LocalWorkspace.current.api
    val scope = rememberCoroutineScope()
    var jobs by remember { mutableStateOf<List<CronJob>?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var running by remember { mutableStateOf<CronJob?>(null) }
    fun act(job: CronJob, action: String, done: String) {
        scope.launch { try { api.cron(agent, job.id, action); message = done; jobs = api.cronJobs(agent) } catch (e: ApiError) { message = e.userMessage } }
    }
    Page("定时任务", back) {
        Loadable(jobs, { jobs = it }, { api.cronJobs(agent) }) { list ->
            if (list.isEmpty()) Notice(Icons.Clock, "没有定时任务")
            else LazyColumn(Modifier.widthIn(max = 680.dp), contentPadding = ListPadding) {
                itemsIndexed(list, { _, it -> it.id }) { i, job ->
                    var menu by remember { mutableStateOf(false) }
                    Column(Modifier.clip(corners(i, list.size)).background(MaterialTheme.colorScheme.floating)) {
                        if (i > 0) Line()
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).clickable(role = Role.Button, onClickLabel = "编辑任务") { edit(job) }.padding(16.dp, 11.dp)) {
                                Text(job.name)
                                Text(job.schedule, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (!job.enabled) Text("已暂停", style = MaterialTheme.typography.bodySmall, color = Orange)
                            }
                            Box {
                                RoundButton(Icons.More, "${job.name} 的操作") { menu = true }
                                DropdownMenu(menu, { menu = false }, shape = RoundedCornerShape(18.dp)) {
                                    MenuItem("编辑", Icons.Pencil) { menu = false; edit(job) }
                                    MenuItem("立即运行", Icons.Play) { menu = false; running = job }
                                    if (job.enabled) MenuItem("暂停", Icons.Pause) { menu = false; act(job, "pause", "已暂停") } else MenuItem("恢复", Icons.Refresh) { menu = false; act(job, "resume", "已恢复") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    running?.let { job -> Confirm("立即运行“${job.name}”？", null, "运行", danger = false, onDismiss = { running = null }) { act(job, "run", "已开始运行") } }
    message?.let { Message(it, null) { message = null } }
}

@Composable
fun CronEditor(agent: String, job: CronJob, back: () -> Unit) {
    val api = LocalWorkspace.current.api
    val scope = rememberCoroutineScope()
    val original = remember { CronDraft.of(job.raw) }
    var d by remember { mutableStateOf(original) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var pickTime by remember { mutableStateOf(false) }
    var pickDate by remember { mutableStateOf(false) }
    var pickZone by remember { mutableStateOf(false) }
    if (pickZone) { ZonePicker(d.timezone, { pickZone = false }) { d = d.copy(timezone = it); pickZone = false }; return }

    fun save() {
        saving = true
        scope.launch { try { api.updateCron(agent, job.id, original, d); back() } catch (e: ApiError) { error = e.userMessage } finally { saving = false } }
    }
    fun clock(t: LocalTime) = "%02d:%02d".format(t.hour, t.minute)

    Page("编辑任务", back, { if (saving) Box(Modifier.padding(16.dp)) { Spinner() } else TextButton(::save, enabled = d != original && d.problem == null) { Text("保存") } }) {
        Scrolling {
            Group("名称") { Field(d.name, { d = d.copy(name = it) }, "任务名称", Modifier.fillMaxWidth().testTag("cron.name").padding(16.dp)) }
            Group(if (job.raw["task_type"]?.string == "text") "发送的文字" else "交给智能体的内容") {
                val content = d.content
                if (content == null) Text("这个任务的内容包含附件或多条消息，请在网页端修改。", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                else Field(content, { d = d.copy(content = it) }, "要智能体做什么", Modifier.fillMaxWidth().testTag("cron.content").padding(16.dp), minLines = 3, maxLines = 14)
            }
            Group("执行时间", d.problem ?: "${d.summary}（${d.timezone}）", d.problem != null) {
                Choice("频率", CronDraft.Mode.entries.map { it to it.title }, d.mode) { d = d.copy(mode = it) }
                Line()
                @Composable fun time() { Item("时间", clock(d.time), onClick = { pickTime = true }); Line() }
                when (d.mode) {
                    CronDraft.Mode.MINUTES -> { Choice("间隔", CronDraft.INTERVALS.map { it to "$it 分钟" }, d.interval) { d = d.copy(interval = it) }; Line() }
                    CronDraft.Mode.HOURLY -> Unit
                    CronDraft.Mode.DAILY -> time()
                    CronDraft.Mode.WEEKLY -> { Weekdays(d.weekdays) { d = d.copy(weekdays = it) }; Line(); time() }
                    CronDraft.Mode.MONTHLY -> { Choice("日期", (1..31).map { it to "$it 日" }, d.monthDay) { d = d.copy(monthDay = it) }; Line(); time() }
                    CronDraft.Mode.ONCE -> {
                        Item("日期", "${d.runAt.year}-${d.runAt.monthValue}-${d.runAt.dayOfMonth}", onClick = { pickDate = true }); Line()
                        Item("时间", clock(d.runAt.toLocalTime()), onClick = { pickTime = true }); Line()
                    }
                    CronDraft.Mode.CUSTOM -> { Field(d.cron, { d = d.copy(cron = it) }, "分 时 日 月 周", Modifier.fillMaxWidth().testTag("cron.expression").padding(16.dp), KeyboardOptions(autoCorrectEnabled = false), mono = true); Line() }
                }
                Item("时区", d.timezone, chevron = true, onClick = { pickZone = true })
            }
        }
    }

    if (pickTime) {
        val once = d.mode == CronDraft.Mode.ONCE
        val from = if (once) d.runAt.toLocalTime() else d.time
        val state = rememberTimePickerState(from.hour, from.minute, true)
        AlertDialog({ pickTime = false }, confirmButton = {
            TextButton({ d = if (once) d.copy(runAt = d.runAt.withHour(state.hour).withMinute(state.minute)) else d.copy(time = LocalTime.of(state.hour, state.minute)); pickTime = false }) { Text("确定") }
        }, dismissButton = { TextButton({ pickTime = false }) { Text("取消") } }, text = { CapFont { TimeInput(state) } })
    }
    if (pickDate) {
        val state = rememberDatePickerState(d.runAt.toLocalDate().atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
        DatePickerDialog({ pickDate = false }, confirmButton = {
            TextButton({ state.selectedDateMillis?.let { d = d.copy(runAt = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().atTime(d.runAt.toLocalTime())) }; pickDate = false }) { Text("确定") }
        }, dismissButton = { TextButton({ pickDate = false }) { Text("取消") } }) { DatePicker(state) }
    }
    error?.let { Message("保存失败", it) { error = null } }
}

@Composable
private fun Weekdays(on: Set<String>, change: (Set<String>) -> Unit) = CapFont {
    Row(Modifier.fillMaxWidth().padding(12.dp), Arrangement.SpaceBetween) {
        CronDraft.DAYS.forEach { (id, title) ->
            val active = id in on
            Box(Modifier.size(38.dp).clip(CircleShape).background(if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                .toggleable(active, role = Role.Checkbox) { change(if (active) on - id else on + id) }.semantics { contentDescription = title }, Alignment.Center) {
                Text(title.drop(1), color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
private fun ZonePicker(selected: String, back: () -> Unit, choose: (String) -> Unit) {
    var search by remember { mutableStateOf("") }
    val all = remember { (listOf(selected, ZoneId.systemDefault().id, "UTC") + ZoneId.getAvailableZoneIds().filter { '/' in it && !it.startsWith("Etc/") && !it.startsWith("SystemV/") }.sorted()).distinct() }
    val shown = all.filter { it.contains(search.trim().replace(' ', '_'), true) }
    Page("时区", back) {
        LazyColumn(Modifier.widthIn(max = 680.dp), contentPadding = ListPadding) {
            item { SearchField(search, { search = it }, "搜索时区，如 London", Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f))) }
            itemsIndexed(shown, { _, it -> it }) { i, z ->
                Column(Modifier.clip(corners(i, shown.size)).background(MaterialTheme.colorScheme.floating)) {
                    if (i > 0) Line()
                    Item(z, onClick = { choose(z) }, trailing = { if (z == selected) Icon(Icons.Check, "已选", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary) })
                }
            }
        }
    }
}
