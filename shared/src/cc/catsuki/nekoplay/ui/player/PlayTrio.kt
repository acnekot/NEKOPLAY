package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// ======================= 播放键这一组：上一首 / 播放 / 下一首 =======================
// 五种播放页各有一套样子（经典的长条播放键、封面沉浸的大图标、唱片的描边圆、YT Music 的白色实心圆、Spotify 的前景色圆），
// 抽到这里后任何一种播放页都能换成别的那套（设置 → 播放页 → 播放控件样式，见 PlayerLayout.ctrlFor）。
// 只换中间这三个键；两边的按钮（播放模式、列表、定时关闭这些）还是播放页自己的，不会多出来也不会少。
// 颜色一律从当前配色里取，放在浅色经典页、深色封面主色页都看得清；放回自己那一页时和原来一模一样。

/** 每套播放键这一排要的高度（播放页按这个给控件区留位置） */
internal fun playTrioHeight(style: Int): Dp = when (style) { 1 -> 72.dp; 2 -> 68.dp; 3 -> 76.dp; 4 -> 68.dp; else -> 48.dp }

/** 实心圆播放键上图标的颜色：和圆本身反着来 */
private fun onFill(fill: Color) = if (fill.luminance() > .5f) Color.Black else Color.White

/**
 * 把三个键直接排进外面的 Row：外面的 Row 决定间距（SpaceBetween / SpaceEvenly），两边的按钮也由它摆。
 * 经典那套中间是撑满的长条，sides 为 true（两边还有按钮）时在两头各留 10dp。
 */
@Composable internal fun RowScope.PlayTrio(style: Int, st: PlayState, sides: Boolean = true) {
    val p = c
    val wait = st.loading && st.want && !st.playing
    val trash = { FmTrash.trashCurrent() }
    when (style) {
        1 -> { // 封面沉浸：没有底的大图标
            Box(Modifier.size(56.dp).holdScrub(-1, enabled = !st.fm, haptic = true, scale = .88f) { if (st.fm) trash() else Ctl.prev() }, contentAlignment = Alignment.Center) {
                NIcon(if (st.fm) NIcons.trash else NIcons.prevFill, if (st.fm) 26.dp else 30.dp, if (ScrubController.dir < 0) p.s else p.k)
            }
            Box(Modifier.size(72.dp).press(.92f, true) { Ctl.toggle() }, contentAlignment = Alignment.Center) {
                if (wait) LoadingDots(p.k) else NIcon(if (st.playing) NIcons.pauseFill else NIcons.play, 44.dp, p.k)
            }
            Box(Modifier.size(56.dp).holdScrub(1, haptic = true, scale = .88f) { Ctl.next() }, contentAlignment = Alignment.Center) {
                NIcon(NIcons.nextFill, 30.dp, if (ScrubController.dir > 0) p.s else p.k)
            }
        }
        2 -> { // 唱片：线条图标，播放键是描边圆
            Box(Modifier.size(48.dp).holdScrub(-1, enabled = !st.fm, haptic = true) { if (st.fm) trash() else Ctl.prev() },
                contentAlignment = Alignment.Center) { NIcon(if (st.fm) NIcons.trash else NIcons.prev, 26.dp, if (ScrubController.dir < 0) p.p else p.k) }
            Box(Modifier.size(60.dp).clip(CircleShape).border(1.5.dp, p.k, CircleShape).press(.92f, true) { Ctl.toggle() }, contentAlignment = Alignment.Center) {
                if (wait) LoadingDots(p.k) else NIcon(if (st.playing) NIcons.pause else NIcons.play, 24.dp)
            }
            Box(Modifier.size(48.dp).holdScrub(1, haptic = true) { Ctl.next() }, contentAlignment = Alignment.Center) {
                NIcon(NIcons.next, 26.dp, if (ScrubController.dir > 0) p.p else p.k)
            }
        }
        3, 4 -> { // YT Music（大一点的白色实心圆）/ Spotify（前景色实心圆）
            val ytm = style == 3
            val side = if (ytm) 56.dp else 52.dp
            if (st.fm) Box(Modifier.size(side).press(.88f, true) { trash() }, contentAlignment = Alignment.Center) { NIcon(NIcons.trash, 26.dp, p.k) }
            else Box(Modifier.size(side).holdScrub(-1, haptic = true, scale = .88f) { Ctl.prev() }, contentAlignment = Alignment.Center) {
                NIcon(NIcons.prevFill, 30.dp, if (ScrubController.dir < 0) p.s else p.k)
            }
            Box(Modifier.size(if (ytm) 76.dp else 68.dp).press(.92f, true) { Ctl.toggle() }.clip(CircleShape).background(p.k), contentAlignment = Alignment.Center) {
                Box(Modifier.graphicsLayer { alpha = if (wait) .35f else 1f }) {
                    NIcon(if (st.playing) NIcons.pauseFill else NIcons.play, if (ytm) 34.dp else 30.dp, onFill(p.k))
                }
            }
            Box(Modifier.size(side).holdScrub(1, haptic = true, scale = .88f) { Ctl.next() }, contentAlignment = Alignment.Center) {
                NIcon(NIcons.nextFill, 30.dp, if (ScrubController.dir > 0) p.s else p.k)
            }
        }
        else -> { // 经典：方块上一首 / 下一首，中间撑满的长条播放键
            if (sides) Spacer(Modifier.width(10.dp))
            if (st.fm) SquareBtn(NIcons.trash) { trash() } else SquareBtn(NIcons.prev, scrubDir = -1) { Ctl.prev() }
            Spacer(Modifier.width(10.dp))
            // 长条播放键跟随皮肤的 primary 按钮（圆角 / 渐变 / 阴影）；没开皮肤时仍是纯色直角
            val fg = if (c.p.luminance() > .6f) Color.Black else Color.White // 配色里主色很浅（Spotify 深色）时换黑字
            val wideSb = rememberSkinButton("btn.playwide", "primary", active = st.playing, defaultBg = c.p, defaultFg = fg)
            Row(Modifier.weight(1f).height(48.dp).press(.98f, true) { Ctl.toggle() }
                .then(if (SkinStore.active() != null) wideSb.modifier else Modifier.background(c.p)).padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically) {
                val lbl = when {
                    ScrubController.dir > 0 -> "快进 >> %.1f×".format(ScrubController.rate)
                    ScrubController.dir < 0 -> "快退 << %.1f×".format(ScrubController.rate)
                    wait -> tr("加载中")
                    st.playing -> tr("暂停")
                    else -> tr("播放")
                }
                T(lbl, 15, fg, 700, modifier = Modifier.weight(1f))
                if (wait) LoadingDots(fg) else NIcon(if (st.playing) NIcons.pause else NIcons.play, 20.dp, fg)
            }
            Spacer(Modifier.width(10.dp))
            SquareBtn(NIcons.next, scrubDir = 1) { Ctl.next() }
            if (sides) Spacer(Modifier.width(10.dp))
        }
    }
}
