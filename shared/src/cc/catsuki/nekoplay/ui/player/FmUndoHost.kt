package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * 在播放页、迷你播放条、电脑底栏点了「不喜欢」之后的撤销条（FM 页自己画了一条，那里不重复）。
 * 手机播放页放在顶栏下面，不挡底部的播放键，能接着点；平时浮在迷你播放条上面；宽屏贴右下角、在底栏上面。
 */
@Composable internal fun BoxScope.FmUndoHost(wide: Boolean, chrome: Boolean) {
    val nav = LocalNav.current
    if (nav.stack.lastOrNull() == Page.Fm && !nav.player) return
    // 播放页顶栏的底边：YT Music / Spotify 样式盖住整屏，其余几种上面还有应用顶栏
    val top = (if (YtmPanel.hidesTop() || Screen.short) 64.dp else 116.dp) + (if (chrome) 44.dp else 0.dp)
    FmUndo(when {
        wide -> Modifier.align(Alignment.BottomEnd).padding(end = 28.dp, bottom = 100.dp).width(380.dp)
        nav.player -> Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(start = Sz.PAGE, end = Sz.PAGE, top = top).widthIn(max = 560.dp).fillMaxWidth()
        else -> Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = Sz.PAGE, end = Sz.PAGE, bottom = 150.dp).widthIn(max = 560.dp).fillMaxWidth()
    })
}
