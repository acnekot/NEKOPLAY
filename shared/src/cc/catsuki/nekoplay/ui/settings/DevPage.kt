package cc.catsuki.nekoplay.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cc.catsuki.nekoplay.CrashLog
import cc.catsuki.nekoplay.Debug
import cc.catsuki.nekoplay.DevInfo
import cc.catsuki.nekoplay.Engine
import cc.catsuki.nekoplay.Fs
import cc.catsuki.nekoplay.Group
import cc.catsuki.nekoplay.LocalNav
import cc.catsuki.nekoplay.LocalRowSubs
import cc.catsuki.nekoplay.NavRow
import cc.catsuki.nekoplay.Page
import cc.catsuki.nekoplay.Plat
import cc.catsuki.nekoplay.Plugins
import cc.catsuki.nekoplay.Rule
import cc.catsuki.nekoplay.SwitchRow
import cc.catsuki.nekoplay.T
import cc.catsuki.nekoplay.Tag
import cc.catsuki.nekoplay.bottomLine
import cc.catsuki.nekoplay.c
import cc.catsuki.nekoplay.pagePadding
import cc.catsuki.nekoplay.press
import cc.catsuki.nekoplay.rememberCopy
import cc.catsuki.nekoplay.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 开发者选项：构建 / 设备 / 播放 / 插件信息，加上调试开关和几个排查用的小工具。
 * 入口藏起来（关于页连点版本号 7 下解锁，之后在 设置 → 高级 里），普通用户不会误入
 */
@Composable fun DevPage() {
    val nav = LocalNav.current
    val copy = rememberCopy()
    val scope = rememberCoroutineScope()
    val saver = Plat.impl.fileSaver { where -> if (where != null) nav.toast = tr("已导出：") + where }
    val reqs by Debug.reqs.collectAsState()
    val plugins by Plugins.list.collectAsState()
    val crashRev by CrashLog.rev.collectAsState()
    val crashes = remember(crashRev) { CrashLog.list() }
    val st by Engine.state.collectAsState()
    // 播放进度、缓冲每秒刷新一次；离开页面就停
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (isActive) { delay(1000); tick++ } }
    val build = remember { DevInfo.build() }
    val device = remember { DevInfo.device() }
    val player = remember(tick, st) { DevInfo.player() }
    val plugRows = remember(plugins, reqs, Plugins.rev, tick / 5) { DevInfo.plugins(reqs) }
    LazyColumn(Modifier.widthIn(max = 860.dp).fillMaxSize(), contentPadding = pagePadding()) {
        item {
            Column {
                Tag("DEVELOPER"); Spacer(Modifier.height(4.dp))
                T(tr("开发者选项"), Fs.HERO, w = 800, lh = 1.3f)
                if (LocalRowSubs.current) T(tr("排查问题用的信息和开关；长按任意一行复制。这里不显示账号、Cookie 和 token"), 13, c.s, lines = 3, lh = 1.4f)
                Spacer(Modifier.height(10.dp)); Rule()
            }
        }
        item { Group("TOOLS") }
        item { NavRow("复制诊断信息", "把这一页的内容复制成纯文字，方便贴到 issue 里", null) { copy(DevInfo.report(), tr("诊断信息")) } }
        if (saver != null) item { NavRow("导出诊断信息", "保存成文本文件", null) { saver("nekoplay-diag.txt", DevInfo.report().encodeToByteArray()) } }
        item {
            NavRow("重新加载插件", "关掉所有插件进程，重新读取插件目录", "${plugins.size}") {
                scope.launch {
                    val n = withContext(Dispatchers.IO) { Plugins.list.value.forEach { it.close() }; Plugins.load(); Plugins.list.value.size }
                    nav.toast = tr("已重新加载插件：") + n
                }
            }
        }
        item { NavRow("崩溃记录", "闪退时记下的出错信息，可以查看、复制和导出", "${crashes.size}") { nav.push(Page.Crashes) } }
        item { NavRow("存储空间管理", "查看缓存与下载占用的空间，一键清理", null) { nav.push(Page.StorageMgr) } }

        item { Group("SWITCHES") }
        item { SwitchRow("调试模式", "出错时显示接口的真实返回（状态码、内容开头），并记录最近的请求", Debug.on) { Debug.set(it) } }
        if (Debug.on) item { NavRow("请求记录", "最近的接口请求和返回内容", "${reqs.size}") { nav.push(Page.DebugLog) } }
        if (reqs.isNotEmpty()) item { NavRow("清空请求记录", "插件的出错次数也会跟着清零", null) { Debug.reqs.value = emptyList(); nav.toast = tr("已清空请求记录") } }

        infoGroup("BUILD", build, copy)
        infoGroup("DEVICE", device, copy)
        infoGroup("PLAYER", player, copy)

        item { Group("PLUGINS") }
        if (plugRows.isEmpty()) item { T(tr("没有安装插件"), 13, c.s, modifier = Modifier.padding(vertical = 10.dp)) }
        items(plugRows, key = { "plug" + it.id }) { r -> PluginLine(r, copy) }
        if (!Debug.on && plugRows.isNotEmpty()) item {
            if (LocalRowSubs.current) T(tr("打开调试模式后才会记录插件的出错次数"), 12, c.s, lines = 2, modifier = Modifier.padding(top = 8.dp))
        }

        item { Group("EXIT") }
        item {
            NavRow("关闭开发者选项", "收起这个入口；在关于页连点版本号可以再打开", null) {
                Debug.saveDev(false); nav.back(); nav.toast = tr("已关闭开发者选项")
            }
        }
    }
}

private fun LazyListScope.infoGroup(tag: String, rows: List<DevInfo.Row>, copy: (String, String) -> Unit) {
    item { Group(tag) }
    items(rows, key = { tag + it.key }) { r -> InfoLine(r, copy) }
}

/** 一行「名字 · 值」：值用等宽字，长按复制值 */
@Composable private fun InfoLine(r: DevInfo.Row, copy: (String, String) -> Unit) =
    Row(Modifier.fillMaxWidth().press(onLong = { copy(r.value, tr(r.key)) }) {}.bottomLine().padding(vertical = 9.dp), verticalAlignment = Alignment.Top) {
        T(tr(r.key), 13, c.s, modifier = Modifier.weight(.34f))
        Spacer(Modifier.width(10.dp))
        T(r.value, 13, c.k, mono = true, lines = 3, lh = 1.4f, modifier = Modifier.weight(.66f))
    }

@Composable private fun PluginLine(r: DevInfo.PluginRow, copy: (String, String) -> Unit) =
    Column(Modifier.fillMaxWidth().press(onLong = { copy(DevInfo.pluginLine(r) + (r.lastError?.let { "\n$it" } ?: ""), r.name) }) {}.bottomLine().padding(vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            T(r.name, 15, if (r.on) c.k else c.s, 600, lines = 1, modifier = Modifier.weight(1f))
            T(r.version, 12, c.s, mono = true)
        }
        val state = listOf(tr(if (r.on) "已启用" else "已停用"), if (r.running) tr("运行中") else null).filterNotNull().joinToString(" · ")
        T("${r.id} · api ${r.api} · ${r.kind} · $state", 11, c.s, mono = true, lines = 2, modifier = Modifier.padding(top = 3.dp))
        if (r.perms.isNotEmpty()) T(r.perms.sorted().joinToString(", "), 11, c.s, mono = true, lines = 2, modifier = Modifier.padding(top = 2.dp))
        if (r.errors > 0) T(tr("出错次数：") + r.errors, 12, c.bad, 600, modifier = Modifier.padding(top = 4.dp))
        r.lastError?.let { T(it, 11, c.bad, mono = true, lines = 3, lh = 1.4f, modifier = Modifier.padding(top = 2.dp)) }
    }
