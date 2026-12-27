package local.jason.qwenpaw.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import local.jason.qwenpaw.model.ModelOption
import local.jason.qwenpaw.model.ModelSlot
import local.jason.qwenpaw.model.ThinkingInfo
import local.jason.qwenpaw.net.*
import local.jason.qwenpaw.state.Conversation

/** 本会话的模型与思考强度。 */
@Composable
fun ModelSheet(c: Conversation, onDismiss: () -> Unit) {
    val w = LocalWorkspace.current
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }

    suspend fun reload() {
        try { c.thinking = w.api.thinking(c.agentID, c.chat?.id, c.pendingModel); error = null } catch (e: ApiError) { error = e.userMessage }
    }
    suspend fun choose(slot: ModelSlot): String? {
        val chat = c.chat
        if (chat != null) try { w.api.setChatModel(c.agentID, chat.id, slot); w.refreshChats() } catch (e: ApiError) { return e.userMessage }
        else { c.pendingModel = slot; c.pendingThinking = null }
        reload()
        return null
    }
    fun setThinking(level: String) {
        val chat = c.chat ?: run { c.pendingThinking = level.takeIf { it != "inherit" }; return }
        scope.launch { try { c.thinking = w.api.setThinking(c.agentID, chat.id, level); error = null } catch (e: ApiError) { error = e.userMessage } }
    }
    LaunchedEffect(Unit) { reload() }

    ModalBottomSheet(onDismiss, containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        // 高度从一开始就固定。随内容变高的话，列表到达时面板会先冲到顶再缩回半屏。
        Column(Modifier.fillMaxHeight()) {
            Row(Modifier.padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("本会话的模型", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                TextButton(onDismiss) { Text("完成") }
            }
            ModelPicker(w.model(c), ::choose) {
                val t = c.thinking
                if (t != null && t.options.isNotEmpty()) Group(footer = error, footerError = true) {
                    val level = c.pendingThinking ?: t.level
                    val options = listOf("inherit" to "默认（${ThinkingInfo.title(t.effective)}）") + t.options.map { it to ThinkingInfo.title(it) } + if (t.level == "budget") listOf("budget" to ThinkingInfo.title("budget")) else emptyList()
                    Choice("思考强度", options, level, ::setThinking)
                } else error?.let { Text(it, Modifier.padding(24.dp, 8.dp), color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

/** 一行“标签 + 当前值”，点开选择。 */
@Composable
fun <T> Choice(label: String, options: List<Pair<T, String>>, value: T, onChange: (T) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        Item(label, options.firstOrNull { it.first == value }?.second ?: "未设置", onClick = { menu = true }, trailing = { Icon(Icons.Down, null, Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) })
        Box(Modifier.align(Alignment.BottomEnd)) {
            DropdownMenu(menu, { menu = false }, Modifier.heightIn(max = 420.dp), shape = RoundedCornerShape(18.dp)) {
                options.forEach { (v, title) -> MenuItem(title, checked = v == value) { menu = false; if (v != value) onChange(v) } }
            }
        }
    }
}

/** 模型按“在线 / 本地”分开，供应商默认收起，点开才列出模型。[choose] 返回错误文字，null 表示成功。 */
@Composable
fun ModelPicker(selected: ModelSlot?, choose: suspend (ModelSlot) -> String?, header: @Composable () -> Unit = {}) {
    val w = LocalWorkspace.current
    val scope = rememberCoroutineScope()
    var models by remember { mutableStateOf<List<ModelOption>?>(null) }
    var local by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf(emptySet<String>()) }
    var search by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<ModelSlot?>(null) }
    LaunchedEffect(Unit) {
        try { val list = w.api.models(); local = list.firstOrNull { it.slot == selected }?.isLocal ?: false; models = list } catch (e: ApiError) { error = e.userMessage }
    }

    val key = search.trim()
    val all = models.orEmpty()
    val both = all.map { it.isLocal }.toSet().size == 2
    // 搜索时跨在线和本地一起找。
    val providers = all.filter { m -> if (key.isNotEmpty()) listOf(m.name, m.slot.model, m.providerName).any { it.contains(key, true) } else !both || m.isLocal == local }.groupBy { it.slot.provider }

    LazyColumn(Modifier.fillMaxWidth().testTag("models"), contentPadding = PaddingValues(bottom = PageBottom), horizontalAlignment = Alignment.CenterHorizontally) {
        item { header() }
        item { SearchField(search, { search = it }, "搜索模型", Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f))) }
        error?.let { item { Text(it, Modifier.padding(24.dp, 8.dp), color = MaterialTheme.colorScheme.error) } }
        if (both && key.isEmpty()) item {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                listOf("在线" to false, "本地" to true).forEachIndexed { i, (title, v) -> SegmentedButton(local == v, { local = v }, SegmentedButtonDefaults.itemShape(i, 2)) { Text(title) } }
            }
        }
        if (models == null && error == null) item { Box(Modifier.padding(32.dp)) { Paw(32.dp, animated = true) } }
        else if (providers.isEmpty() && error == null) item { Text(if (key.isEmpty()) "没有可用模型" else "没有找到“$key”", Modifier.padding(32.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        providers.forEach { (id, list) ->
            val shown = key.isNotEmpty() || id in open
            val count = if (shown) list.size + 1 else 1
            // 每个模型单独一行懒加载；有的供应商有上百个模型。
            item("p-$id") {
                val name = list.first().providerName
                Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 5.dp, bottom = if (shown) 0.dp else 5.dp).clip(corners(0, count)).background(MaterialTheme.colorScheme.floating)
                    .semantics(mergeDescendants = true) { contentDescription = "$name，${list.size} 个模型"; stateDescription = if (shown) "已展开" else "已折叠" }) {
                    Item(name, detail = selected?.takeIf { it.provider == id }?.model, onClick = { open = if (id in open) open - id else open + id }, trailing = {
                        Text("${list.size}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Icon(Icons.Right, null, Modifier.size(14.dp).rotate(if (shown) 90f else 0f), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    })
                }
            }
            if (shown) itemsIndexed(list, { _, m -> "m-$id/${m.slot.model}" }) { i, m ->
                Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = if (i == list.lastIndex) 5.dp else 0.dp).clip(corners(i + 1, count)).background(MaterialTheme.colorScheme.floating)
                    .semantics(mergeDescendants = true) { this.selected = m.slot == selected }) {
                    Line()
                    Item(m.name, detail = m.slot.model.takeIf { it != m.name }, enabled = busy == null, onClick = {
                        busy = m.slot
                        scope.launch { try { error = choose(m.slot) } finally { busy = null } }
                    }, trailing = { if (busy == m.slot) Spinner() else if (m.slot == selected) Icon(Icons.Check, "已选", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary) })
                }
            }
        }
    }
}
