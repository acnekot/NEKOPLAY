package cc.catsuki.nekoplay

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp

/**
 * 电脑宽屏的留白：主内容区、侧栏、底栏都从这一组数取，改一档只改这里。
 * 默认值就是手机和平板现在用的数，只有电脑宽屏布局会换成别的档，手机版拿到的永远是默认值。
 */
@Immutable data class Room(
    val page: Dp = 18.dp,
    val top: Dp = 20.dp,
    /** 分区间距的倍数，乘在各处原来的数上 */
    val sec: Float = 1f,
    val card: Dp = 14.dp,
    val track: Dp = 64.dp,
    val list: Dp = 76.dp,
    val side: Dp = 44.dp,
    val sidePad: Dp = 18.dp,
    val sideGap: Dp = 14.dp,
    val bar: Dp = 84.dp,
    val barPad: Dp = 14.dp,
    /** 子页面也和主页一样限宽居中 */
    val center: Boolean = false,
) {
    fun s(base: Dp): Dp = base * sec

    /** 小窗口用：走到一半 */
    fun half(o: Room = NOW) = Room(lerp(o.page, page, .5f), lerp(o.top, top, .5f), (o.sec + sec) / 2, lerp(o.card, card, .5f), lerp(o.track, track, .5f), lerp(o.list, list, .5f),
        lerp(o.side, side, .5f), lerp(o.sidePad, sidePad, .5f), lerp(o.sideGap, sideGap, .5f), lerp(o.bar, bar, .5f), lerp(o.barPad, barPad, .5f), center)

    companion object {
        val NOW = Room()
        val LEVELS = listOf(
            NOW,
            Room(28.dp, 26.dp, 1.25f, 18.dp, 68.dp, 82.dp, 46.dp, 20.dp, 20.dp, 88.dp, 20.dp, true),
            Room(40.dp, 32.dp, 1.5f, 22.dp, 72.dp, 88.dp, 48.dp, 22.dp, 26.dp, 92.dp, 24.dp, true),
            Room(56.dp, 40.dp, 1.9f, 28.dp, 80.dp, 96.dp, 52.dp, 26.dp, 34.dp, 100.dp, 32.dp, true),
        )
        var level by mutableIntStateOf(0)
    }
}

val LocalRoom = staticCompositionLocalOf { Room.NOW }
val room: Room @Composable @ReadOnlyComposable get() = LocalRoom.current
