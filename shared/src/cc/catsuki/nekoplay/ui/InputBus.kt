package cc.catsuki.nekoplay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key

/** 全局键盘快捷键与媒体键调度（与动效令牌解耦） */
object Keys {
    var nav: Nav? = null
    val HELP = listOf(
        "空格" to "播放 / 暂停", "Ctrl + →" to "下一首", "Ctrl + ←" to "上一首", "→ / ←" to "快进 / 快退 5 秒",
        "Ctrl + ↑ / ↓" to "音量 + / −", "M" to "静音 / 取消静音", "Ctrl + L" to "喜欢 / 取消喜欢", "Ctrl + P" to "打开 / 收起播放页",
        "Ctrl + F / K / /" to "搜索", "Ctrl + Q" to "播放队列", "Ctrl + D" to "歌词栏", "Ctrl + Z" to "撤销操作", "Ctrl + ," to "设置",
        "Alt + ← / →" to "后退 / 前进", "Esc" to "返回 / 收起面板", "F11" to "全屏", "鼠标侧键" to "后退 / 前进",
        "媒体键" to "播放 / 暂停、上一首、下一首（窗口在前台时）",
    )

    /** Ctrl + 方向键（切歌、音量）与 Ctrl + Z：输入框要拿它按词移动光标或撤销文字，所以要等输入框没用掉才轮到这里 */
    fun yieldsToText(key: Key) = key == Key.DirectionLeft || key == Key.DirectionRight || key == Key.DirectionUp || key == Key.DirectionDown || key == Key.Z

    /** 带 Ctrl 的组合键和媒体键：除了 [yieldsToText] 的几个，输入框里也生效 */
    fun handleCtrl(key: Key, ctrl: Boolean): Boolean {
        val n = nav ?: return false
        when (key) {
            Key.MediaPlayPause -> { Ctl.toggle(); return true }
            Key.MediaNext -> { Ctl.next(); return true }
            Key.MediaPrevious -> { Ctl.prev(); return true }
        }
        if (!ctrl) return false
        when (key) {
            Key.DirectionRight -> Ctl.next()
            Key.DirectionLeft -> Ctl.prev()
            Key.DirectionUp -> DeviceVolume.step(.05f)
            Key.DirectionDown -> DeviceVolume.step(-.05f)
            Key.Spacebar -> Ctl.toggle()
            Key.L -> Now.state.value.current?.let { t ->
                val wasLiked = t.id in Store.likedIds.value
                Store.toggleLike(t) { n.toast = it }
                n.toast = if (wasLiked) "已取消喜欢" else "已喜欢"
            }
            Key.Z -> if (Undo.pending.value != null) { Undo.undo(); return true } else return false
            Key.P -> { if (Now.state.value.current != null) { n.share = null; n.lyrics = false; n.player = !n.player } }
            Key.F, Key.K -> n.openSearch()
            Key.Q -> toggleQueue(n)
            Key.D -> toggleLyrics(n)
            Key.Comma -> n.openSettings()
            else -> return false
        }
        return true
    }

    /** 播放队列开 / 关。Spotify 和 YT Music 样式的播放页各有自己的队列面板，开的是那一个 */
    private fun toggleQueue(n: Nav) {
        if (Screen.wide) return toggleSide(n, 2)
        // 分享面板盖住整页：先让开，下面本来开着的队列露出来就好
        val hidden = n.share != null
        n.share = null
        when {
            // 这两种样式的歌词页盖在队列上面，先让开
            n.player && PlayerLayout.spotify -> { val open = SpPanel.queue && !n.lyrics && !hidden; SpPanel.dismiss(); n.lyrics = false; SpPanel.queue = !open }
            n.player && PlayerLayout.ytm -> { val open = YtmPanel.open && !n.lyrics && !hidden; n.lyrics = false; YtmPanel.open = !open }
            else -> n.queue = !n.queue || hidden
        }
    }

    /** 歌词：宽窗口开关右边的歌词栏；窄窗口没有那一栏，打开播放页的歌词，再按一次回封面 */
    private fun toggleLyrics(n: Nav) {
        if (Now.state.value.current == null) return
        if (!Screen.wide) { n.lyrics = !(n.player && n.lyrics) || n.share != null; n.share = null; n.player = true; return }
        // Spotify 样式的播放页右边平时放的是卡片，开关的是展开的那一整块歌词；盖在它上面的先让开
        if (!(n.player && PlayerLayout.spotify)) return toggleSide(n, 1)
        val open = n.share == null && n.wideView() == WideView.LYRICS
        n.share = null; SpPanel.dismiss(); n.comments = null; if (n.side == 2) n.side = 0
        n.lyrics = !open
    }

    /** 没有歌时右侧栏不显示，不改，免得一放歌突然冒出来 */
    private fun toggleSide(n: Nav, which: Int) { if (Now.state.value.current != null) n.flipSide(which) }

    /** 不带修饰键的：输入框没用掉才会到这里 */
    fun handlePlain(key: Key): Boolean {
        when (key) {
            Key.Spacebar -> Ctl.toggle()
            Key.DirectionRight -> Ctl.seek(Now.position.value + 5000)
            Key.DirectionLeft -> Ctl.seek((Now.position.value - 5000).coerceAtLeast(0))
            Key.M -> Vol.toggleMute()
            Key.Slash -> { nav?.openSearch() ?: return false }
            else -> return false
        }
        return true
    }
}

/** 宽屏右侧栏切到 [which]（1 歌词 / 2 队列），已经看着这一栏就收起 */
internal fun Nav.flipSide(which: Int) {
    // 评论和歌词、队列共用这一栏并且盖在上面，分享面板盖住整页，都先让开；
    // 只有经典和唱片样式的播放页评论在中间、队列另有一栏，不挡
    val under = comments != null && (!player || PlayerLayout.tinted)
    val hidden = under || share != null
    if (under) { SpPanel.dismiss(); comments = null }
    share = null
    side = if (side == which && !hidden) 0 else which
}

/** 标题栏搜索框 → 搜索页：把要搜的词交给搜索页 */
object SearchBus {
    var query by mutableStateOf<String?>(null)
}

/** 外部入口（系统通知栏 / 锁屏 / 桌面组件）→ 直接拉起播放页 */
object PlayerBus {
    val openSeq = kotlinx.coroutines.flow.MutableStateFlow(0)
    fun open() { openSeq.value += 1 }
}

/** 从外部（安卓桌面图标的快捷方式）打开听歌识曲并直接开始听（#44） */
object RecognizeBus {
    val openSeq = kotlinx.coroutines.flow.MutableStateFlow(0)
    /** 识曲页已经处理到第几次请求 */
    @Volatile var handled = 0
    fun open() { openSeq.value += 1 }
}

/** 移动端陀螺仪 / 重力倾斜总线（仅在封面墙开启时按需订阅传感器，零常驻耗电） */
object TiltBus {
    val x = kotlinx.coroutines.flow.MutableStateFlow(0f)
    val y = kotlinx.coroutines.flow.MutableStateFlow(0f)
    var onObserve: ((Boolean) -> Unit)? = null
}
