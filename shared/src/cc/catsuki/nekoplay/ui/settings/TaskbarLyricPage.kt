package cc.catsuki.nekoplay.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cc.catsuki.nekoplay.ChipBtn
import cc.catsuki.nekoplay.Fs
import cc.catsuki.nekoplay.Mono
import cc.catsuki.nekoplay.NSlider
import cc.catsuki.nekoplay.Rule
import cc.catsuki.nekoplay.SetLine
import cc.catsuki.nekoplay.SmallBtn
import cc.catsuki.nekoplay.SwitchRow
import cc.catsuki.nekoplay.T
import cc.catsuki.nekoplay.Tag
import cc.catsuki.nekoplay.TaskbarLyric
import cc.catsuki.nekoplay.ThemePack
import cc.catsuki.nekoplay.UiPref
import cc.catsuki.nekoplay.c
import cc.catsuki.nekoplay.nbf
import cc.catsuki.nekoplay.press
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
        // 自定义已唱 / 未唱颜色目前只有 macOS 菜单栏歌词在用（#212）
        if (UiPref.isMac) {
            item {
                SetLine(
                    "已唱颜色",
                    "当前句已经唱到的字；没有逐字时间轴的歌整句用这个颜色。默认跟随菜单栏深浅色",
                ) {
                    LyricColorPicker(TaskbarLyric.sungColor) { TaskbarLyric.updateSungColor(it) }
                }
            }
            item {
                SetLine(
                    "未唱颜色",
                    "当前句还没唱到的字。默认跟随菜单栏深浅色",
                ) {
                    LyricColorPicker(TaskbarLyric.unsungColor) { TaskbarLyric.updateUnsungColor(it) }
                }
            }
            item {
                Row(Modifier.padding(vertical = 10.dp)) {
                    SmallBtn("恢复默认颜色") { TaskbarLyric.resetColors() }
                }
            }
        }
    }
}

private val LYRIC_SWATCHES = listOf("#FFFFFF", "#1A1A1A", "#8E8E93", "#5580F7", "#FF5C8A", "#FFB703", "#2EC4B6")

/** 「默认」+ 几个常用色块 + Hex 输入；改动直接写进设置，菜单栏歌词下一帧就换色 */
@Composable
private fun LyricColorPicker(cur: String, onPick: (String) -> Unit) {
    val p = c
    var text by remember { mutableStateOf(cur) }
    // 点色块、恢复默认等外部改动时同步输入框；自己正在输入时不打断
    LaunchedEffect(cur) { if (TaskbarLyric.normalizeHex(text) != cur.ifEmpty { null }) text = cur }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChipBtn("默认", cur.isEmpty()) { onPick("") }
            LYRIC_SWATCHES.forEach { hex ->
                val sel = cur.equals(hex, ignoreCase = true)
                Box(
                    Modifier.size(24.dp)
                        .press { onPick(hex) }
                        .background(ThemePack.parseHex(hex, p.k))
                        .border(if (sel) 2.dp else 1.dp, if (sel) p.p else p.l2),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            T("HEX", 11, p.s, 700, mono = true)
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.width(140.dp).height(32.dp).nbf(1.dp, p.l2).padding(horizontal = 8.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                BasicTextField(
                    text,
                    { v ->
                        text = v.take(9)
                        val digits = text.trim().removePrefix("#")
                        when {
                            digits.isEmpty() -> onPick("")
                            digits.length == 6 || digits.length == 8 -> TaskbarLyric.normalizeHex(text)?.let(onPick)
                        }
                    },
                    Modifier.fillMaxWidth(),
                    singleLine = true,
                    textStyle = TextStyle(color = p.k, fontSize = 13.sp, fontFamily = Mono),
                    cursorBrush = SolidColor(p.p),
                )
                if (text.isEmpty()) T(tr("默认"), 13, p.s, mono = true)
            }
            if (cur.isNotEmpty()) {
                Spacer(Modifier.width(10.dp))
                Box(Modifier.size(24.dp).background(ThemePack.parseHex(cur, p.k)).border(1.dp, p.l2))
            }
        }
    }
}
