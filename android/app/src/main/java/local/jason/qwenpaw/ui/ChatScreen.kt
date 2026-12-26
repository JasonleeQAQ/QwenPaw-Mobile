package local.jason.qwenpaw.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import local.jason.qwenpaw.core.ApprovalLevel
import local.jason.qwenpaw.model.ChatItem
import local.jason.qwenpaw.model.ToolCard
import local.jason.qwenpaw.state.Conversation
import java.text.NumberFormat
import java.time.LocalTime

/** 聊天记录的滚动位置：没有上翻时始终贴底，加载更早的消息时画面不动。 */
class Follower(val scroll: ScrollState) {
    var following by mutableStateOf(true)
    var near by mutableStateOf(true)
    /** 正在执行“回到底部”的动画。 */
    var jumping = false
    private var firstID: String? = null
    private var max = 0

    /** 在内容测量之后、摆放之前调整位置，同一帧内生效，不会闪。 */
    fun settle(first: String?) = Snapshot.withoutReadObservation {
        val target = scroll.maxValue
        if (following && !jumping) { if (scroll.value != target) scroll.dispatchRawDelta((target - scroll.value).toFloat()) }
        else if (firstID != null && first != firstID && target != max) scroll.dispatchRawDelta((target - max).toFloat())
        firstID = first
        max = target
    }

    suspend fun jump(animate: Boolean) {
        following = true
        if (!animate) { scroll.scrollTo(scroll.maxValue); return }
        jumping = true
        try { scroll.animateScrollTo(scroll.maxValue, tween(320)) } finally { jumping = false; following = true; scroll.scrollTo(scroll.maxValue) }
    }
}

@Composable
fun ChatScreen(c: Conversation, openDrawer: () -> Unit) {
    val w = LocalWorkspace.current
    val scope = rememberCoroutineScope()
    val reduce = LocalReduceMotion.current
    val canvas = MaterialTheme.colorScheme.canvas
    val scroll = rememberScrollState()
    val follower = remember { Follower(scroll) }
    val slack = with(LocalDensity.current) { 80.dp.roundToPx() }

    LaunchedEffect(c) { snapshotFlow { c.input.text.toString() }.drop(1).debounce(400).collect { c.saveDraft() } }
    DisposableEffect(c) { onDispose { c.saveDraft() } }
    LaunchedEffect(scroll) {
        launch { snapshotFlow { scroll.maxValue - scroll.value < slack }.collect { follower.near = it } }
        snapshotFlow { scroll.isScrollInProgress }.drop(1).collectLatest { moving ->
            if (!follower.jumping) { if (moving) follower.following = false else if (scroll.maxValue - scroll.value < slack) follower.following = true }
        }
    }

    CompositionLocalProvider(LocalSession provides c.chat?.sessionID) {
        Scaffold(containerColor = canvas, contentWindowInsets = WindowInsets(0), topBar = { TopBar(c, openDrawer) }, bottomBar = {
            Box(Modifier.fillMaxWidth().drawBehind {
                // 内容到输入框之前已完全淡成底色，不会透出文字。
                val rise = 36.dp.toPx()
                drawRect(verticalFade(canvas.copy(alpha = 0f), canvas, -rise, 10.dp.toPx()), Offset(0f, -rise), Size(size.width, size.height + rise))
            }.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)).padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), Alignment.Center) {
                Box(Modifier.widthIn(max = 780.dp)) { Composer(c) { scope.launch { follower.jump(false) } } }
            }
        }) { padding ->
            Box(Modifier.fillMaxSize()) {
                when (val loading = c.loading) {
                    is Conversation.Loading.Failed -> Notice(Icons.Alert, "加载失败", loading.reason) { Button({ scope.launch { c.open() } }) { Text("重试") } }
                    else -> if (loading == Conversation.Loading.Busy && c.isEmpty) Centered { Paw(36.dp, animated = true); Text("正在加载聊天记录…", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    else if (c.isEmpty && !c.isBusy) Empty(padding)
                    else Transcript(c, follower, padding)
                }
                val waiting = w.approvals(c).isNotEmpty()
                val still = snap<Float>()
                val move = tween<Float>(180)
                AnimatedVisibility(!follower.following && !follower.near && !c.isEmpty, Modifier.align(Alignment.BottomCenter).padding(bottom = padding.calculateBottomPadding() + 10.dp),
                    fadeIn(if (reduce) still else move) + scaleIn(if (reduce) still else move, 0.8f), fadeOut(if (reduce) still else move) + scaleOut(if (reduce) still else move, 0.8f)) {
                    val jump: () -> Unit = { scope.launch { follower.jump(!reduce) } }
                    if (waiting) CapFont {
                        Row(Modifier.floating(CircleShape).clickable(role = Role.Button, onClick = jump).semantics { contentDescription = "有工具等待审批，回到底部" }.padding(horizontal = 16.dp, vertical = 10.dp),
                            Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { Icon(Icons.Hand, null, Modifier.size(18.dp), tint = Orange); Text("待审批", color = Orange) }
                    } else RoundButton(Icons.ArrowDown, "回到底部", Modifier.floating(CircleShape), 42.dp, 19.dp, onClick = jump)
                }
            }
        }
    }
    c.alert?.let { Message("提示", it) { c.alert = null } }
}

@Composable
private fun Empty(padding: PaddingValues) = Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(32.dp), Arrangement.spacedBy(20.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
    Paw(52.dp)
    Text(Greeting.text(LocalTime.now().hour, LocalApp.current.username), style = MaterialTheme.typography.headlineMedium, fontFamily = FontFamily.Serif, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
}

@Composable
private fun Transcript(c: Conversation, follower: Follower, padding: PaddingValues) {
    val w = LocalWorkspace.current
    val scope = rememberCoroutineScope()
    val first = c.historyItems.firstOrNull()?.id
    // 不用 LazyColumn：它估算的总高度不准，贴底时会跳。历史分页加载，条数有限。
    Box(Modifier.fillMaxSize().testTag("transcript").layout { m, constraints ->
        val p = m.measure(constraints)
        follower.settle(first)
        layout(p.width, p.height) { p.place(0, 0) }
    }.verticalScroll(follower.scroll), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 780.dp).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .padding(top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 24.dp, start = 16.dp, end = 16.dp)) {
            if (c.hasMore) Box(Modifier.fillMaxWidth().padding(bottom = 14.dp), Alignment.Center) {
                FilledTonalButton({ follower.following = false; scope.launch { c.loadOlder() } }, enabled = !c.isBusy && !c.loadingOlder) {
                    if (c.loadingOlder) Spinner(15.dp) else Icon(Icons.Clock, null, Modifier.size(15.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (c.loadingOlder) "正在加载…" else "加载更早的消息")
                }
            }
            Rows(c.historyItems, null, c.liveItems.firstOrNull(), live = false, sending = c.phase == Conversation.Phase.Sending)
            Rows(c.liveItems, c.historyItems.lastOrNull(), null, live = true, sending = false)
            // 放在可滚动内容里：大字号、横屏或键盘弹出时也不会盖住顶栏和输入框。
            w.approvals(c).forEach { key(it.id) { Spacer(Modifier.height(18.dp)); Box(Modifier.appearUp(true)) { ApprovalCard(it) } } }
            Status(c)
        }
    }
}

/** 刚发出的消息和流式内容才有出场动画；历史和归位后的内容直接显示。 */
@Composable
private fun Rows(items: List<ChatItem>, before: ChatItem?, after: ChatItem?, live: Boolean, sending: Boolean) = items.forEachIndexed { i, item ->
    key(item.id) {
        val next = items.getOrNull(i + 1) ?: after
        Box(Modifier.appearUp(live || (sending && i == items.lastIndex)).padding(top = ChatItem.gap(if (i > 0) items[i - 1] else before, item).dp)) { ChatItemView(item, next?.isProcess != true) }
    }
}

@Composable
private fun Status(c: Conversation) {
    val online = LocalWorkspace.current.online
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val small = MaterialTheme.typography.bodyMedium
    @Composable fun row(content: @Composable RowScope.() -> Unit) = Row(Modifier.padding(top = 14.dp).testTag("status"), Arrangement.spacedBy(8.dp), Alignment.CenterVertically, content)
    when (val phase = c.phase) {
        is Conversation.Phase.Reconnecting -> row {
            Paw(22.dp, animated = true)
            Text(if (!online) "网络已断开，任务仍在服务器上继续" else if (phase.attempt < 2) "正在接回任务…" else "连接中断，正在重试…", style = small, color = quiet)
        }
        Conversation.Phase.Overflowed -> row {
            Paw(22.dp, animated = true)
            Text("输出太多，服务器无法继续实时传送。任务仍在运行，结束后会自动显示完整结果。", style = small, color = quiet)
        }
        Conversation.Phase.Sending, Conversation.Phase.Streaming -> {
            // 正在思考或执行工具时，那一行自己就有动画。
            val busy = when (val b = c.liveItems.lastOrNull()?.body) { is ChatItem.Body.Reasoning -> b.active; is ChatItem.Body.Tool -> b.card.state == ToolCard.State.RUNNING; else -> false }
            if (!busy) Box(Modifier.appearUp(true).padding(top = 10.dp)) { Thinking() }
        }
        Conversation.Phase.Stopping -> row { Text("正在停止…", style = small, color = quiet) }
        Conversation.Phase.Idle -> c.notice?.let { notice ->
            val stopped = notice == Conversation.STOPPED
            val color = if (stopped) quiet else MaterialTheme.colorScheme.error
            row {
                Icon(if (stopped) Icons.StopCircle else Icons.Alert, null, Modifier.size(17.dp), tint = color)
                SelectionContainer { Text(notice, style = small, color = color) }
            }
        }
    }
}

@Composable
private fun TopBar(c: Conversation, openDrawer: () -> Unit) {
    val w = LocalWorkspace.current
    val app = LocalApp.current
    val canvas = MaterialTheme.colorScheme.canvas
    var menu by remember { mutableStateOf(false) }
    var levels by remember { mutableStateOf(false) }
    var confirmOff by remember { mutableStateOf(false) }
    val chat = c.chat
    var level by remember(chat?.id) { mutableStateOf(chat?.let { app.prefs.approvalLevel(it.id) }) }
    fun set(l: ApprovalLevel?) { chat?.let { app.prefs.setApprovalLevel(l, it.id); level = l } }

    CapFont {
        Row(Modifier.fillMaxWidth().drawBehind {
            val fall = 18.dp.toPx()
            drawRect(verticalFade(canvas, canvas.copy(alpha = 0f), size.height - 14.dp.toPx(), size.height + fall), Offset.Zero, Size(size.width, size.height + fall))
        }.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)).padding(horizontal = 12.dp, vertical = 6.dp), Arrangement.spacedBy(8.dp)) {
            val others = w.otherApprovals.size
            BadgedBox({ if (others > 0) Badge { Text("$others") } }) {
                RoundButton(Icons.Menu, if (others == 0) "会话列表" else "会话列表，$others 项待审批", Modifier.floating(CircleShape), onClick = openDrawer)
            }
            Spacer(Modifier.weight(1f))
            if (chat != null) {
                RoundButton(Icons.Edit, "新会话", Modifier.floating(CircleShape), iconSize = 19.dp) { w.newChat() }
                Box {
                    RoundButton(Icons.More, "会话选项", Modifier.floating(CircleShape)) { levels = false; menu = true }
                    DropdownMenu(menu, { menu = false }, shape = RoundedCornerShape(18.dp)) {
                        if (levels) {
                            MenuItem("本会话审批级别", Icons.Back) { levels = false }
                            HorizontalDivider()
                            MenuItem("跟随智能体", checked = level == null) { set(null); menu = false }
                            ApprovalLevel.entries.forEach { l -> MenuItem(l.title, checked = level == l) { menu = false; if (l == ApprovalLevel.OFF) confirmOff = true else set(l) } }
                        } else {
                            c.usage?.let { u ->
                                val n = NumberFormat.getIntegerInstance()
                                Text("上下文 ${n.format(u.used)} / ${n.format(u.limit)}（${Math.round(u.ratio * 100)}%）", Modifier.padding(horizontal = 16.dp, vertical = 10.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                HorizontalDivider()
                            }
                            MenuItem("本会话审批级别", Icons.Shield, detail = level?.title ?: "跟随智能体") { levels = true }
                        }
                    }
                }
            }
        }
    }
    if (confirmOff) Confirm("关闭本会话的工具防护？", "智能体将不经审批直接执行所有工具，包括删除文件和运行命令。", "关闭防护", onDismiss = { confirmOff = false }) { set(ApprovalLevel.OFF) }
}
