package local.jason.qwenpaw.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import local.jason.qwenpaw.model.ApprovalScope
import local.jason.qwenpaw.model.PendingApproval
import java.time.Instant

@Composable
fun ApprovalCard(a: PendingApproval) {
    val w = LocalWorkspace.current
    var busy by remember { mutableStateOf(false) }
    var params by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(20.dp)
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant

    fun act(approve: Boolean, scope: ApprovalScope) {
        more = false
        busy = true
        w.scope.launch { try { w.resolve(a, approve, scope) } finally { busy = false } }
    }

    Column(Modifier.fillMaxWidth().testTag("approval").clip(shape).background(MaterialTheme.colorScheme.surfaceContainer).border(1.dp, Orange.copy(alpha = 0.55f), shape).padding(14.dp), Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Icon(Icons.Hand, "工具审批", Modifier.size(19.dp), tint = Orange)
            Text(a.toolName, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            a.expiresAt?.let { Countdown(it) }
        }
        if (a.severity.isNotEmpty()) {
            val red = MaterialTheme.colorScheme.error
            val (text, color) = when (a.severity.uppercase()) {
                "CRITICAL" -> "严重" to red; "HIGH" -> "高" to red; "MEDIUM" -> "中" to Orange; "LOW" -> "低" to quiet; "INFO", "SAFE" -> "提示" to quiet; else -> a.severity to quiet
            }
            Text("风险：$text", style = MaterialTheme.typography.labelLarge, color = color)
        }
        if (a.summary.isNotEmpty()) Text(a.summary, style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
        if (a.params.isNotEmpty()) {
            TextButton({ params = !params }, contentPadding = PaddingValues(horizontal = 4.dp)) { Text(if (params) "收起参数" else "查看参数") }
            Expand(params) { SelectionContainer(Modifier.heightIn(max = 180.dp).verticalScroll(rememberScrollState())) { Text(a.params, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) } }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            OutlinedButton({ act(false, ApprovalScope.ONCE) }, enabled = !busy, colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("拒绝") }
            Button({ act(true, ApprovalScope.ONCE) }, enabled = !busy) { Text("仅本次批准") }
            Box {
                TextButton({ more = true }, enabled = !busy) { Text("更多") }
                DropdownMenu(more, { more = false }, shape = RoundedCornerShape(18.dp)) {
                    Text("会留下长期规则", Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.labelMedium, color = quiet)
                    MenuItem("始终允许此目标" + (a.exactTarget?.let { "：" + it.take(60) } ?: "")) { act(true, ApprovalScope.EXACT) }
                    a.similarTarget?.let { MenuItem("始终允许同类：" + it.take(60)) { act(true, ApprovalScope.SIMILAR) } }
                }
            }
        }
    }
}

@Composable
private fun Countdown(end: Instant) {
    val left by produceState(0L, end) {
        while (true) {
            val ms = end.toEpochMilli() - System.currentTimeMillis()
            value = maxOf(0, (ms + 999) / 1000)
            if (ms <= 0) break
            delay((ms - 1) % 1000 + 1)
        }
    }
    Text(if (left == 0L) "已过期" else "%d:%02d".format(left / 60, left % 60), Modifier.semantics { contentDescription = "剩余 $left 秒" }, style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
        color = if (left < 30) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
}
