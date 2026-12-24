package cc.catsuki.nekoplay

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf

// ======================= 返回：一次只退一层 =======================
// 安卓返回键、电脑 Esc、手机左边缘右滑、页面左上角的箭头都走这里，「现在能不能退」和「退哪一层」由同一段代码回答。
// 顺序跟着画面上的遮挡走：弹窗和面板 → 播放页里的歌词 / 队列 → 播放页 → 右侧栏 → 页面里的层 → 页内搜索 → 上一页 → 主页。

/** 按一次返回要做的事；没有可退的返回 null */
internal fun Nav.backStep(): (() -> Unit)? = dialogStep() ?: playerStep() ?: sideStep() ?: pageStep()

/** 盖在所有页面上面的弹窗和面板，画在最上面的先关 */
internal fun Nav.dialogStep(): (() -> Unit)? {
    if (Updater.dialog != null) return { Updater.dialog = null }
    // 插件的两种弹窗要给等着回答的那一边一个「取消」，不能只把界面藏掉
    HostAsk.queue.firstOrNull()?.let { r -> return { HostAsk.cancel(r) } }
    if (PluginConsent.req != null) return { PluginConsent.cancel() }
    if (input != null) return { input = null }
    if (devices) return { devices = false }
    if (sheet != null) return { sheet = null }
    if (menu) return { menu = false }
    // 楼层回复的面板盖在评论区上面，先关它，评论区留着
    if (floor != null && comments != null) return { floor = null }
    // 宽屏的评论摆在播放页右边，Spotify 样式的分享面板盖住整页，先关它
    if (Screen.wide && player && SpPanel.share) return { SpPanel.dismiss() }
    if (comments != null) return { comments = null }
    if (queue) return { queue = false }
    return null
}

/** 播放页：先退盖在封面上的歌词或队列，再收起播放页 */
internal fun Nav.playerStep(): (() -> Unit)? {
    if (!player) return null
    // 没有歌时播放页只剩一句 NO TRACK，歌词和侧栏都没画出来
    val song = Now.state.value.current != null
    val over: (() -> Unit)? = when {
        // 宽屏的歌词一直摆在右边，后来打开的只有队列，和 Spotify 样式里从卡片展开的歌词（见 wideView）
        Screen.wide -> when {
            !song -> null
            side == 2 -> ({ side = 0 })
            lyrics && PlayerLayout.spotify -> ({ lyrics = false })
            else -> null
        }
        song && lyrics -> ({ lyrics = false })
        SpPanel.share || SpPanel.queue -> ({ SpPanel.dismiss() })
        PlayerLayout.ytm && YtmPanel.open -> ({ YtmPanel.open = false })
        else -> null
    }
    return over ?: { player = false }
}

/** 宽屏右边的歌词 / 队列栏；没有歌时它本来就不显示（见 WideSidePanel），不能白吃掉一次返回 */
private fun Nav.sideStep(): (() -> Unit)? =
    if (Screen.wide && side != 0 && Now.state.value.current != null) ({ side = 0 }) else null

/** 当前这一页里的返回：页面里的层 → 页内搜索 → 上一页 → 主页 */
internal fun Nav.pageStep(): (() -> Unit)? {
    val top = stack.lastOrNull()
    topLayer()?.let { return it.onBack }
    return when {
        pageFilterOn && top.supportsPageSearch() -> ({ clearPageFilter() })
        top != null -> ({ pop() })
        tab != 0 -> ({ tab = 0 })
        else -> null
    }
}

/** 下一次返回是不是真的离开这一页（边缘滑返据此决定要不要让整页跟着手指走） */
internal fun Nav.leavesPage(): Boolean =
    stack.isNotEmpty() && topLayer() == null && !(pageFilterOn && stack.lastOrNull().supportsPageSearch())

/** 页面里盖在内容上、返回时要先收起来的一层。[page] 是它所在的页面，[ownBar] 表示它自己画了顶上那条返回栏 */
internal class NavLayer(val page: Page?, val ownBar: Boolean, val onBack: () -> Unit)

/** 当前页最上面的那一层；正在退场的页面还没注销的层不算 */
internal fun Nav.topLayer(): NavLayer? = stack.lastOrNull().let { top -> layers.lastOrNull { it.page == top } }

/** 正在显示的是哪一页（PageContent 提供）；主页、曲库这些标签页里是 null */
internal val LocalPage = staticCompositionLocalOf<Page?> { null }

/**
 * 登记页面里的一层：多选、编辑、进了子文件夹、翻开的 CD 盒……按返回时先调 [onBack]，页面留着。
 * 不用平台的 BackHandler：那样谁后注册谁先收到，播放页或面板盖在上面时会误关下面的编辑页。
 */
@Composable internal fun PageLayer(open: Boolean = true, ownBar: Boolean = false, onBack: () -> Unit) {
    val nav = LocalNav.current
    val page = LocalPage.current
    val back by rememberUpdatedState(onBack)
    if (open) DisposableEffect(nav, page, ownBar) {
        val layer = NavLayer(page, ownBar) { back() }
        nav.layers += layer
        onDispose { nav.layers -= layer }
    }
}
