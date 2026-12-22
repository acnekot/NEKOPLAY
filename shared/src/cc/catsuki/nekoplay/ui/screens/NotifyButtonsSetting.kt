package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** 设置 → 歌词 / 播放里的「通知栏媒体按钮」（#113）：勾选要放进播放通知的按钮，用箭头调顺序 */
@Composable fun NotifyButtonsSetting() {
    val p = c
    val chosen by NotifyButtons.chosen.collectAsState()
    SetLine("通知栏媒体按钮", "选要放进播放通知的按钮和顺序，不选就保持原来的样子；能显示几个、锁屏上有没有由系统决定，放不下时先显示排在前面的") {
        Column(Modifier.fillMaxWidth()) {
            (chosen + (NotifyButtons.ALL - chosen.toSet())).forEach { id ->
                val on = id in chosen
                val i = chosen.indexOf(id)
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        T(NotifyButtons.label(id), 15, if (on) p.k else p.s, 700)
                        if (LocalRowSubs.current) T(NotifyButtons.desc(id), 12, p.s, lines = 2)
                    }
                    if (on) {
                        if (i > 0) IconHit(NIcons.up) { NotifyButtons.move(id, -1) } else Spacer(Modifier.width(44.dp))
                        if (i < chosen.lastIndex) IconHit(NIcons.chevronDown) { NotifyButtons.move(id, 1) } else Spacer(Modifier.width(44.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    SmallBtn(if (on) "移除" else "添加", on = on) { NotifyButtons.setOn(id, !on) }
                }
            }
        }
    }
}
