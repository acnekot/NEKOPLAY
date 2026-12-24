package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** 这首歌的歌词有没有译文；译文开关只在有译文时出现 */
@Composable internal fun hasLyricTr(id: String): Boolean {
    val lines by rememberLyricLines(id)
    return lines?.any { it.tr != null } == true
}

/** 译文开关：几种播放页用同一个地球图标，开着时是前景色、关掉是灰色 */
@Composable internal fun LyricTrBtn(on: Boolean, onClick: () -> Unit) =
    Box(Modifier.size(44.dp).press(.9f, true, onClick = onClick), contentAlignment = Alignment.Center) {
        NIcon(NIcons.globe, 20.dp, if (on) c.k else c.s)
    }
