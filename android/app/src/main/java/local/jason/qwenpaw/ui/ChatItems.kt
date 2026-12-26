package local.jason.qwenpaw.ui

import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import local.jason.qwenpaw.model.ChatItem
import local.jason.qwenpaw.model.ChatItemBuilder
import local.jason.qwenpaw.model.MDBlock
import local.jason.qwenpaw.model.ToolCard
import local.jason.qwenpaw.model.ToolTiming
import local.jason.qwenpaw.net.ApiError
import local.jason.qwenpaw.net.toolTiming

/** 当前会话的 session_id，工具行用它查询超时倒计时。 */
val LocalSession = staticCompositionLocalOf<String?> { null }

/** [showsCopy]：只有一段回复的末尾才放复制按钮。 */
@Composable
fun ChatItemView(item: ChatItem, showsCopy: Boolean) {
    when (val b = item.body) {
        is ChatItem.Body.User -> Column(Modifier.fillMaxWidth().padding(start = 48.dp).testTag("user"), Arrangement.spacedBy(8.dp), Alignment.End) {
            if (b.files.isNotEmpty()) Attachments(b.files, Alignment.End)
            if (b.text.isNotEmpty()) SelectionContainer {
                Text(b.text, Modifier.clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)).padding(horizontal = 16.dp, vertical = 10.dp))
            }
        }
        is ChatItem.Body.Assistant -> Column(Modifier.fillMaxWidth().testTag("assistant")) {
            SelectionContainer { MarkdownView(b.blocks) }
            if (showsCopy) Row(Modifier.offset(x = (-12).dp)) { CopyIcon(b.source, "复制回复"); SelectTextButton(b.blocks) }
        }
        is ChatItem.Body.Files -> Attachments(b.files)
        is ChatItem.Body.Reasoning -> Reasoning(b.text, b.active)
        is ChatItem.Body.Tool -> ToolRow(b.card)
    }
}

@Composable
private fun SelectTextButton(blocks: List<MDBlock>) {
    var shown by remember { mutableStateOf(false) }
    RoundButton(Icons.TextSelect, "选择文字", size = 40.dp, iconSize = 16.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant) { shown = true }
    if (shown) SelectText(blocks) { shown = false }
}

@Composable
private fun Chevron(expanded: Boolean) {
    val angle by animateFloatAsState(if (expanded) 90f else 0f, if (LocalReduceMotion.current) androidx.compose.animation.core.snap() else androidx.compose.animation.core.tween(180), label = "chevron")
    Icon(Icons.Right, null, Modifier.size(13.dp).rotate(angle), tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Reasoning(text: String, active: Boolean) {
    var expanded by remember { mutableStateOf(false) }
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val bar = MaterialTheme.colorScheme.outlineVariant
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button) { expanded = !expanded }.semantics { stateDescription = if (expanded) "已展开" else "已折叠" }
            .heightIn(min = 38.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            if (active) Paw(20.dp, animated = true) else Box(Modifier.width(20.dp), Alignment.Center) { Icon(Icons.Bulb, null, Modifier.size(15.dp), tint = quiet) }
            Text(if (active) "思考中……" else "思考过程", Modifier.weight(1f).then(if (active) Modifier.shimmer() else Modifier), style = MaterialTheme.typography.bodyMedium, color = quiet)
            Chevron(expanded)
        }
        Expand(expanded) { SelectionContainer(Modifier.padding(top = 4.dp, bottom = 6.dp).drawBehind { drawRoundRect(bar, Offset(8.5.dp.toPx(), 0f), Size(3.dp.toPx(), size.height), CornerRadius(2.dp.toPx())) }.padding(start = 30.dp)) {
            Text(ChatItemBuilder.clip(text), style = MaterialTheme.typography.bodyMedium, color = quiet)
        } }
    }
}

@Composable
private fun ToolRow(card: ToolCard) {
    var expanded by remember { mutableStateOf(false) }
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val failed = card.state == ToolCard.State.FAILED
    val state = when (card.state) { ToolCard.State.RUNNING -> "运行中"; ToolCard.State.DONE -> "完成"; ToolCard.State.FAILED -> "失败"; ToolCard.State.STOPPED -> "未完成" }
    val timing = if (card.state == ToolCard.State.RUNNING) toolTiming(card.callID) else null
    Column(Modifier.fillMaxWidth().then(if (expanded) Modifier.clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)).padding(horizontal = 12.dp, vertical = 6.dp) else Modifier)) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { expanded = !expanded }.clearAndSetSemantics {
            contentDescription = "${card.name}，$state" + (timing?.let { "，${it.first}" } ?: "")
            stateDescription = if (expanded) "已展开" else "已折叠"
            role = Role.Button
            onClick { expanded = !expanded; true }
        }.heightIn(min = 38.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Box(Modifier.width(20.dp), Alignment.Center) {
                Swap(card.state, 0.4f) { when (it) {
                    ToolCard.State.RUNNING -> Spinner(15.dp)
                    ToolCard.State.DONE -> Icon(Icons.Code, null, Modifier.size(15.dp), tint = quiet)
                    ToolCard.State.FAILED -> Icon(Icons.Close, null, Modifier.size(15.dp), tint = MaterialTheme.colorScheme.error)
                    ToolCard.State.STOPPED -> Icon(Icons.Minus, null, Modifier.size(15.dp), tint = quiet)
                } }
            }
            Row(Modifier.weight(1f), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Text(card.name, style = MaterialTheme.typography.bodyMedium, color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (card.detail.isNotEmpty()) Text(card.detail, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = quiet, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            }
            if (timing != null) CapFont {
                // 最后 10 秒变橙色。
                Text(timing.first, Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)).padding(horizontal = 8.dp, vertical = 3.dp),
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"), color = if (timing.second) Orange else quiet, maxLines = 1)
            }
            Chevron(expanded)
        }
        Expand(expanded) { Column {
            if (card.arguments.isNotEmpty()) Section("参数", card.arguments)
            if (card.output.isNotEmpty()) Section("输出", card.output)
            if (card.arguments.isEmpty() && card.output.isEmpty()) Text("没有更多内容", Modifier.padding(bottom = 6.dp), style = MaterialTheme.typography.bodySmall, color = quiet)
        } }
        if (card.attachments.isNotEmpty()) Box(Modifier.padding(vertical = 6.dp)) { Attachments(card.attachments) }
    }
}

@Composable
private fun Section(title: String, text: String) = Column(Modifier.padding(bottom = 8.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        CopyIcon(text, "复制$title")
    }
    SelectionContainer(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState())) {
        Text(text, softWrap = false, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
    }
}

/**
 * 正在执行的工具离超时还有多久。时间由服务器给出，之后在本机走秒，每 3 秒核对一次。返回文字，以及是否进入最后 10 秒。
 * 刚开始的几秒服务器可能还没登记这次调用，多试几次；一直查不到就不显示。
 */
@Composable
private fun toolTiming(callID: String): Pair<String, Boolean>? {
    val session = LocalSession.current ?: return null
    val api = LocalWorkspace.current.api
    var timing by remember(callID) { mutableStateOf<ToolTiming?>(null) }
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(session, callID) {
        var misses = 0
        while (misses < 20) {
            try {
                val fresh = api.toolTiming(session, callID, SystemClock::elapsedRealtime)
                if (fresh == null) misses++ else misses = 0
                timing = fresh?.steady(timing)
            } catch (_: ApiError) { misses++ }
            delay(if (timing == null) 500 else 3000)
        }
    }
    LaunchedEffect(timing) { while (timing != null) { now = SystemClock.elapsedRealtime(); delay(250) } }
    return timing?.let { t -> t.label(now)?.let { it to ((t.secondsLeft(now) ?: 99) <= 10) } }
}
