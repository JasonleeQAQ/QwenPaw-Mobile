package local.jason.qwenpaw.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import local.jason.qwenpaw.model.Chat

@Composable
fun Sidebar(close: () -> Unit, openSettings: () -> Unit) {
    val w = LocalWorkspace.current
    val canvas = MaterialTheme.colorScheme.canvas
    var search by remember { mutableStateOf("") }
    var pinnedOpen by remember { mutableStateOf(true) }
    var renaming by remember { mutableStateOf<Chat?>(null) }
    var deleting by remember { mutableStateOf<Chat?>(null) }
    var refreshing by remember { mutableStateOf(false) }

    val shown = w.chats.filter { (search.isEmpty() || it.name.contains(search, true)) && (w.groupFilter == null || it.groupID == w.groupFilter) }
    val (pinned, recent) = shown.partition { it.pinned }
    val filterName = w.groups.firstOrNull { it.id == w.groupFilter }?.name

    val insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical)
    Box(Modifier.fillMaxSize().background(canvas).windowInsetsPadding(insets)) {
        Column(Modifier.fillMaxSize()) {
            AgentHeader { search = "" }
            PullToRefreshBox(refreshing, { refreshing = true; w.scope.launch { try { w.refreshChats() } finally { refreshing = false } } }, Modifier.weight(1f)) {
                // 改名、置顶、删除后平滑归位；切换智能体是整表更换，不做动画。
                val still = LocalReduceMotion.current
                key(w.agentID) { LazyColumn(Modifier.fillMaxSize().testTag("chats"), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 96.dp)) {
                    if (w.otherApprovals.isNotEmpty()) {
                        item("approvals") { SectionTitle("其他会话待审批") }
                        items(w.otherApprovals, { "a-" + it.id }) { Box(Modifier.padding(bottom = 8.dp)) { ApprovalCard(it) } }
                    }
                    if (pinned.isNotEmpty()) {
                        item("pinned") {
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button) { pinnedOpen = !pinnedOpen }
                                .semantics { stateDescription = if (pinnedOpen) "已展开" else "已收起" }, verticalAlignment = Alignment.CenterVertically) {
                                SectionTitle("已置顶")
                                Spacer(Modifier.weight(1f))
                                Icon(Icons.Down, null, Modifier.padding(end = 14.dp).size(15.dp).rotate(if (pinnedOpen) 180f else 0f), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (pinnedOpen) items(pinned, { it.id }) { ChatRow(it, if (still) Modifier else Modifier.animateItem(), close, { renaming = it }, { deleting = it }) }
                    }
                    item("recent") {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) { SectionTitle(if (filterName == null) "最近" else "最近 · $filterName") }
                            if (w.groups.size > 1) FilterMenu(filterName)
                        }
                    }
                    items(recent, { it.id }) { ChatRow(it, if (still) Modifier else Modifier.animateItem(), close, { renaming = it }, { deleting = it }) }
                    // 说清楚是真的没有，还是被搜索或分组筛掉了。
                    if (shown.isEmpty() && w.listLoaded) item("empty") {
                        Column(Modifier.fillMaxWidth().padding(top = 60.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
                            Text(if (search.isNotEmpty()) "没有找到“$search”" else if (filterName != null) "“$filterName”分组里没有会话" else "还没有会话", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (search.isEmpty() && filterName != null) OutlinedButton({ w.groupFilter = null }) { Text("显示全部会话") }
                        }
                    }
                } }
                val error = w.listError
                if (error != null && w.chats.isEmpty()) Notice(Icons.Alert, "会话加载失败", error) { Button({ w.scope.launch { w.refreshChats() } }) { Text("重试") } }
                else if (!w.listLoaded) Box(Modifier.fillMaxSize(), Alignment.Center) { Spinner(28.dp) }
            }
        }
        CapFont {
            Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().drawBehind {
                val rise = 36.dp.toPx()
                val extra = 200.dp.toPx() // 盖住手势条下方
                drawRect(verticalFade(canvas.copy(alpha = 0f), canvas, -rise, 12.dp.toPx()), Offset(0f, -rise), Size(size.width, size.height + rise + extra))
            }.padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                RoundButton(Icons.Settings, "设置", Modifier.floating(CircleShape), 48.dp, onClick = openSettings)
                SearchField(search, { search = it }, "搜索", Modifier.weight(1f).floating(CircleShape), "搜索会话")
                RoundButton(Icons.Edit, "新会话", size = 48.dp, container = MaterialTheme.colorScheme.onSurface, tint = canvas) { w.newChat(); close() }
            }
        }
    }

    renaming?.let { chat ->
        var name by remember(chat.id) { mutableStateOf(TextFieldValue(chat.name, TextRange(chat.name.length))) }
        AlertDialog({ renaming = null }, title = { Text("重命名会话") },
            text = { OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth().testTag("rename"), label = { Text("会话名称") }, singleLine = true) },
            confirmButton = { TextButton({ renaming = null; w.scope.launch { w.rename(chat, name.text) } }, enabled = name.text.isNotBlank()) { Text("保存") } },
            dismissButton = { TextButton({ renaming = null }) { Text("取消") } })
    }
    deleting?.let { chat -> Confirm("删除“${chat.name}”？", "服务器上的聊天记录会一并删除，无法恢复。", "删除会话", onDismiss = { deleting = null }) { w.scope.launch { w.delete(chat) } } }
}

/** 左上角的智能体名字就是切换入口。 */
@Composable
private fun AgentHeader(onSwitch: () -> Unit) {
    val w = LocalWorkspace.current
    var menu by remember { mutableStateOf(false) }
    Box(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
        CapFont(1.5f) {
            Row(Modifier.clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button) { menu = true }.semantics { contentDescription = "切换智能体"; stateDescription = w.agent?.name ?: "" }
                .padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Text(w.agent?.name ?: "智能体", Modifier.weight(1f, false), style = MaterialTheme.typography.headlineMedium, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(Icons.Down, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        DropdownMenu(menu, { menu = false }, shape = RoundedCornerShape(18.dp)) {
            w.agents.forEach { a -> MenuItem(a.name, checked = a.id == w.agentID, detail = a.summary) { menu = false; onSwitch(); w.scope.launch { w.selectAgent(a.id) } } }
        }
    }
}

@Composable
private fun SectionTitle(text: String) = Text(text, Modifier.padding(horizontal = 12.dp, vertical = 12.dp).semantics { heading() },
    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun FilterMenu(name: String?) {
    val w = LocalWorkspace.current
    var menu by remember { mutableStateOf(false) }
    Box {
        RoundButton(Icons.Filter, "按分组筛选", Modifier.semantics { stateDescription = name ?: "全部会话" }, iconSize = 19.dp,
            tint = if (name == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary) { menu = true }
        DropdownMenu(menu, { menu = false }, shape = RoundedCornerShape(18.dp)) {
            MenuItem("全部会话", checked = name == null) { w.groupFilter = null; menu = false }
            w.groups.forEach { g -> MenuItem(g.name, checked = g.id == w.groupFilter) { w.groupFilter = g.id; menu = false } }
        }
    }
}

@Composable
private fun ChatRow(chat: Chat, modifier: Modifier, close: () -> Unit, rename: () -> Unit, delete: () -> Unit) {
    val w = LocalWorkspace.current
    val haptic = LocalHapticFeedback.current
    val current = w.current?.chat?.id == chat.id
    val running = w.isRunning(chat)
    val waiting = w.approvals.any { it.rootSessionID == chat.sessionID }
    var menu by remember { mutableStateOf(false) }
    var groups by remember { mutableStateOf(false) }
    fun act(block: suspend () -> Unit) { menu = false; w.scope.launch { block() } }
    Box(modifier) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (current) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f) else Color.Transparent)
            .combinedClickable(role = Role.Button, onLongClickLabel = "会话操作", onLongClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); groups = false; menu = true }) { w.select(chat); close() }
            .semantics { selected = current }.heightIn(min = 50.dp).padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(chat.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (current) Bold else null)
                if (chat.channel != "console") Text(chat.channel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (waiting) Icon(Icons.Hand, "待审批", Modifier.size(18.dp), tint = Orange)
            else if (running) Paw(20.dp, Modifier.semantics { contentDescription = "运行中" }, animated = true)
        }
        DropdownMenu(menu, { menu = false }, Modifier.animateContentSize(), shape = RoundedCornerShape(18.dp)) {
            if (groups) {
                MenuItem("移到分组", Icons.Back) { groups = false }
                HorizontalDivider()
                w.groups.forEach { g -> MenuItem(g.name, checked = g.id == chat.groupID) { act { w.move(chat, g) } } }
            } else {
                MenuItem("重命名", Icons.Pencil) { menu = false; rename() }
                MenuItem(if (chat.pinned) "取消置顶" else "置顶", Icons.Pin) { act { w.setPinned(chat, !chat.pinned) } }
                if (w.groups.size > 1) MenuItem("移到分组", Icons.Folder) { groups = true }
                MenuItem("归档", Icons.Archive, enabled = !running) { act { w.archive(chat) } }
                HorizontalDivider()
                MenuItem("删除", Icons.Trash, danger = true) { menu = false; delete() }
            }
        }
    }
}
