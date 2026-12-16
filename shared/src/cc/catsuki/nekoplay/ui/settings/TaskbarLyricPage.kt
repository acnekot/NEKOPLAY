package cc.catsuki.nekoplay.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cc.catsuki.nekoplay.Fs
import cc.catsuki.nekoplay.NSlider
import cc.catsuki.nekoplay.Rule
import cc.catsuki.nekoplay.SetLine
import cc.catsuki.nekoplay.SwitchRow
import cc.catsuki.nekoplay.T
import cc.catsuki.nekoplay.Tag
import cc.catsuki.nekoplay.TaskbarLyric
import cc.catsuki.nekoplay.UiPref
import cc.catsuki.nekoplay.c
import cc.catsuki.nekoplay.tr

@Composable
fun TaskbarLyricPage() {
    val p = c
    LaunchedEffect(Unit) { TaskbarLyric.ensureLoaded() }
    val heading = if (UiPref.isMac) "菜单栏歌词" else "任务栏歌词"
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp)) {
        item {
            Column {
                Tag("TASKBAR LYRIC")
                Spacer(Modifier.height(4.dp))
                T(tr(heading), Fs.HERO, w = 800, lh = 1.3f)
                Spacer(Modifier.height(10.dp))
                Rule()
            }
        }
        item {
            SwitchRow(
                "悬停显示播控按钮",
                if (UiPref.isMac) "鼠标在歌词上停一下，就在同一块位置换成上一首 / 播放暂停 / 下一首 / 喜欢，移开恢复歌词，宽度不变"
                else "鼠标移入歌词区域时就地切换为上一首 / 播放暂停 / 下一首 / 喜欢",
                TaskbarLyric.hoverControls,
            ) {
                TaskbarLyric.updateHoverControls(it)
            }
        }
        item {
            SwitchRow(
                "无歌词时显示歌名",
                "前奏或暂无歌词时显示「歌名 - 歌手」",
                TaskbarLyric.fallbackTitle,
            ) {
                TaskbarLyric.updateFallbackTitle(it)
            }
        }
        item {
            SwitchRow(
                "优先显示译文",
                "有翻译歌词时优先在单行中显示译文",
                TaskbarLyric.showTr,
            ) {
                TaskbarLyric.updateShowTr(it)
            }
        }
        item {
            SwitchRow(
                "超长句横向滚动",
                "歌词超出最大宽度时随播放进度平滑滚动",
                TaskbarLyric.marquee,
            ) {
                TaskbarLyric.updateMarquee(it)
            }
        }
        item {
            SetLine(
                if (UiPref.isMac) "歌词宽度" else "最大宽度",
                if (UiPref.isMac) "菜单栏歌词固定占用的宽度（160–480），不随歌词长短变化；超长歌词按上面的开关滚动或截断"
                else "菜单栏 / 任务栏歌词占用的最大水平宽度（160–480）",
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        NSlider(
                            TaskbarLyric.maxWidth.toFloat(),
                            TaskbarLyric.MIN_WIDTH.toFloat()..TaskbarLyric.MAX_WIDTH.toFloat(),
                            onDone = { TaskbarLyric.updateMaxWidth(TaskbarLyric.maxWidth) },
                        ) {
                            TaskbarLyric.updateMaxWidth(it.toInt())
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    T("${TaskbarLyric.maxWidth}", 14, p.p, 700, mono = true)
                }
            }
        }
    }
}
