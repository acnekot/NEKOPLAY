package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** 设置 → 歌词 / 播放里的「通知栏媒体按钮」（#113）：勾选要放进播放通知的按钮，按住三横线上下拖调顺序 */
@Composable fun NotifyButtonsSetting() {
    val p = c
    val chosen by NotifyButtons.chosen.collectAsState()
    val ls = rememberLazyListState()
    val sort = rememberDragSort(ls, chosen) { a, b -> NotifyButtons.move(chosen[a], b - a); true }
    SetLine("通知栏媒体按钮", "选要放进播放通知的按钮和顺序，不选就保持原来的样子；能显示几个、锁屏上有没有由系统决定，放不下时先显示排在前面的") {
        Column(Modifier.fillMaxWidth()) {
            // 选了的几个自成一个小列表（总共就几行，全部排开、自己不滚），这样能和别的列表用同一套拖动
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 600.dp).dragSort(sort), ls, userScrollEnabled = false) {
                sortItems(sort, chosen, bg = p.page) { _, i -> ButtonRow(chosen[i], true) { SortHandle(sort, i) } }
            }
            (NotifyButtons.ALL - chosen.toSet()).forEach { id -> ButtonRow(id, false) }
        }
    }
}

@Composable private fun ButtonRow(id: String, on: Boolean, handle: @Composable () -> Unit = {}) {
    val p = c
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            T(NotifyButtons.label(id), 15, if (on) p.k else p.s, 700)
            if (LocalRowSubs.current) T(NotifyButtons.desc(id), 12, p.s, lines = 2)
        }
        handle()
        Spacer(Modifier.width(6.dp))
        SmallBtn(if (on) "移除" else "添加", on = on) { NotifyButtons.setOn(id, !on) }
    }
}
