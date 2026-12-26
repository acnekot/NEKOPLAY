package cc.catsuki.nekoplay

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp

/**
 * 电脑宽屏的留白（设置 → 外观 → 留白）：主内容区、侧栏、底栏都从这一组数取，新页面用 [room] 就跟着档位走。
 * [TIGHT] 是手机和平板一直在用的数，也是默认档；只有电脑的宽屏布局会换成别的档，
 * 手机、平板、播放页、右栏、弹层拿到的永远是 [TIGHT]。
 */
@Immutable data class Room(
    /** 页面左右、上边距 */
    val page: Dp = Sz.PAGE,
    val top: Dp = Sz.PAGE_TOP,
    /** 分区间距的倍数，乘在各处原来的数上，见 [s] */
    val sec: Float = 1f,
    /** 横排卡片之间 */
    val card: Dp = 14.dp,
    /** 歌曲行、带大封面的列表行 */
    val track: Dp = 64.dp,
    val list: Dp = 76.dp,
    /** 侧栏一项的高度、左右、导航和歌单之间 */
    val side: Dp = 44.dp,
    val sidePad: Dp = 18.dp,
    val sideGap: Dp = 14.dp,
    /** 底栏高度、左右 */
    val bar: Dp = 84.dp,
    val barPad: Dp = 14.dp,
) {
    fun s(base: Dp): Dp = base * sec

    /** 小窗口：左右和分区间距只加一半，行高、底栏不加，免得一屏装不下几行 */
    fun small() = TIGHT.copy(
        page = lerp(TIGHT.page, page, .5f), sec = (TIGHT.sec + sec) / 2, card = lerp(TIGHT.card, card, .5f),
        sidePad = lerp(TIGHT.sidePad, sidePad, .5f), barPad = lerp(TIGHT.barPad, barPad, .5f),
    )

    companion object {
        val TIGHT = Room()
        private val LEVELS = listOf(
            TIGHT,
            Room(28.dp, 26.dp, 1.25f, 18.dp, 68.dp, 82.dp, 46.dp, 20.dp, 20.dp, 88.dp, 20.dp),
            Room(40.dp, 32.dp, 1.5f, 22.dp, 72.dp, 88.dp, 48.dp, 22.dp, 26.dp, 92.dp, 24.dp),
            Room(56.dp, 40.dp, 1.9f, 28.dp, 80.dp, 96.dp, 52.dp, 26.dp, 34.dp, 100.dp, 32.dp),
        )
        /** 设置里的档位名，顺序和 [LEVELS] 一样 */
        val NAMES = listOf("紧凑", "稍松", "适中", "宽松")

        /** 内容区限宽：主页、曲库和 [forPage] 里的子页面都按这个宽度居中 */
        val MAX_W = 980.dp

        /** 内容区（侧栏以外）现在多宽，单位像素；宽屏布局量好写进来 */
        internal var contentPx by mutableIntStateOf(0)

        fun of(level: Int, desktop: Boolean, roomy: Boolean): Room = when {
            !desktop || level <= 0 -> TIGHT
            roomy -> LEVELS[level.coerceAtMost(LEVELS.lastIndex)]
            else -> LEVELS[level.coerceAtMost(LEVELS.lastIndex)].small()
        }

        /**
         * 子页面的留白：歌单、专辑、歌手这些内容页跟着档位走，并且和主页一样限宽居中。
         * 居中算进左右边距里，列表本身还是铺满，鼠标停在两边的空白上也能滚。设置、私人 FM、封面墙这些有自己的排版，不跟。
         */
        internal fun forPage(page: Page, base: Room, contentW: Dp): Room = when {
            base == TIGHT -> TIGHT
            page.follows() -> base.copy(page = base.page + ((contentW - MAX_W) / 2).coerceAtLeast(0.dp))
            else -> TIGHT
        }

        private fun Page.follows() = when (this) {
            is Page.Detail, is Page.Inbox, is Page.Chat, Page.CloudUp,
            is Page.Artist, is Page.Album, is Page.User, is Page.Follows, is Page.Playlists, is Page.Subs, is Page.Rank, is Page.ArtistAlbums, is Page.SongWiki,
            Page.Search, Page.Square, Page.NewAlbums, Page.History, Page.DailyStyle, Page.Mvs, Page.Radios, Page.DlList, Page.Local, Page.Dav, Page.Cd, Page.Stats, Page.Recognize -> true
            else -> false
        }
    }
}

val LocalRoom = compositionLocalOf { Room.TIGHT }
val room: Room @Composable get() = LocalRoom.current

@Composable internal fun roomOf(page: Page): Room =
    room.let { if (it == Room.TIGHT) it else Room.forPage(page, it, with(LocalDensity.current) { Room.contentPx.toDp() }) }
