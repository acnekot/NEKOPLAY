package cc.catsuki.nekoplay.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cc.catsuki.nekoplay.ActRow
import cc.catsuki.nekoplay.CrashLog
import cc.catsuki.nekoplay.Fs
import cc.catsuki.nekoplay.Group
import cc.catsuki.nekoplay.LocalNav
import cc.catsuki.nekoplay.LocalRowSubs
import cc.catsuki.nekoplay.Nav
import cc.catsuki.nekoplay.Page
import cc.catsuki.nekoplay.Plat
import cc.catsuki.nekoplay.Rule
import cc.catsuki.nekoplay.SheetItem
import cc.catsuki.nekoplay.SheetSpec
import cc.catsuki.nekoplay.StatusText
import cc.catsuki.nekoplay.T
import cc.catsuki.nekoplay.Tag
import cc.catsuki.nekoplay.bottomLine
import cc.catsuki.nekoplay.c
import cc.catsuki.nekoplay.confirmDanger
import cc.catsuki.nekoplay.pagePadding
import cc.catsuki.nekoplay.press
import cc.catsuki.nekoplay.rememberCopy
import cc.catsuki.nekoplay.tr

/**
 * 崩溃记录：闪退时 CrashLog 写在本机的出错信息（时间、版本、设备、线程、完整堆栈），可以展开、复制、导出、清空。
 * 开发者选项里有入口；上次闪退过的话，下次打开时也会弹提示直接带到这里
 */
@Composable fun CrashPage() {
    val nav = LocalNav.current
    val copy = rememberCopy()
    val saver = Plat.impl.fileSaver { where -> if (where != null) nav.toast = tr("已导出：") + where }
    val rev by CrashLog.rev.collectAsState()
    val entries = remember(rev) { CrashLog.list() }
    var open by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(Unit) { CrashLog.markSeen() }
    LazyColumn(Modifier.widthIn(max = 860.dp).fillMaxSize(), contentPadding = pagePadding()) {
        item {
            Column {
                Tag("CRASH LOG"); Spacer(Modifier.height(4.dp))
                T(tr("崩溃记录"), Fs.HERO, w = 800, lh = 1.3f)
                val intro = tr("闪退时记下的出错信息，最多保留 %d 条。点开看完整内容，长按复制；账号、Cookie 和 token 已经打码")
                if (LocalRowSubs.current) T(intro.replace("%d", "${CrashLog.KEEP}"), 13, c.s, lines = 3, lh = 1.4f)
                Spacer(Modifier.height(10.dp)); Rule()
            }
        }
        item { Group("TOOLS") }
        item { ActRow("复制全部崩溃记录", "复制成纯文字，方便贴到 issue 里", "${entries.size}", "复制") { copy(CrashLog.report(entries), tr("崩溃记录")) } }
        if (saver != null) item { ActRow("导出崩溃记录", "保存成文本文件", null, "导出") { saver("nekoplay-crash.txt", CrashLog.report(entries).encodeToByteArray()) } }
        if (entries.isNotEmpty()) item { ActRow("清空崩溃记录", "删掉本机保存的所有出错信息", null, "清空", danger = true) {
            confirmDanger(nav, "清空崩溃记录？", "清空") { CrashLog.clear(); nav.toast = tr("已清空崩溃记录") }
        } }

        item { Group("RECORDS") }
        if (entries.isEmpty()) item { StatusText("EMPTY", Modifier.padding(vertical = 10.dp)) }
        items(entries, key = { "crash" + it.at }) { e ->
            val expanded = open == e.at
            Column(Modifier.fillMaxWidth().press(onLong = { copy(e.text, tr("崩溃记录")) }) { open = if (expanded) null else e.at }.bottomLine().padding(vertical = 10.dp)) {
                T(CrashLog.stamp(e.at), 12, c.s, mono = true)
                T(e.head.ifEmpty { "-" }, 13, c.bad, 600, mono = true, lines = if (expanded) 6 else 2, lh = 1.4f, modifier = Modifier.padding(top = 3.dp))
                if (expanded) SelectionContainer { T(e.text, 11, c.k, mono = true, lines = Int.MAX_VALUE, lh = 1.4f, modifier = Modifier.padding(top = 6.dp)) }
            }
        }
    }
}

/** 启动时：上次闪退过（有还没看过的崩溃记录）就弹一次提示，可以直接去看 */
fun crashNotice(nav: Nav) {
    if (CrashLog.fresh() <= 0) return
    CrashLog.markSeen()
    nav.sheet = SheetSpec(tr("上次意外退出了"), tr("出错信息已经存在本机，可以查看、复制后发给开发者"), listOf(
        SheetItem(tr("查看崩溃记录")) { nav.push(Page.Crashes) },
        SheetItem(tr("知道了")) {},
    ))
}
