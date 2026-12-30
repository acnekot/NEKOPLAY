package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * 设置 → 首页与曲库、播放页。东西在哪一页看到，它的设置就放在哪一类，相近的放一起，不按「是颜色还是摆位置」拆：
 * 歌词停在哪、怎么对齐在 设置 → 歌词；手机的仪表带、迷你条波形跟音频仪表一起在 设置 → 播放；
 * 迷你播放条和底栏的样子跟着 设置 → 外观 → 外观主题 一起换，不单独选；底栏放哪些入口在 首页与曲库
 */
internal fun LazyListScope.settingsHomeSection(nav: Nav) {
    item { Group(tr("首页")) }
    if (HomeSrc.options.size > 1) item {
        val opts = HomeSrc.options
        SetLine("首页内容来源", "决定首页与默认搜索使用的音源插件；「混合」将自动聚合各已启用音源的推荐与排行榜") {
            ChipRow(opts.map { it.first }, opts.indexOfFirst { it.second == HomeSrc.current }.coerceAtLeast(0)) { HomeSrc.set(opts[it].second) }
        }
    }
    item { NavRow("首页布局", "调整首页模块的顺序，或关掉不需要的", "${HomeLayout.visible.size}/${HomeLayout.ALL.size}") { nav.push(Page.HomeLayout) } }
    // 宽屏用侧栏，没有底栏
    if (!Screen.wide) item { NavRow("底栏", null, tr("%d 个").format(NavItems.shown.size)) { nav.push(Page.NavBar) } }
    // 电脑版顶上是自绘标题栏（带窗口按钮），不受这个开关影响
    if (!Plat.isDesktop) item {
        SwitchRow("显示顶栏", "手机竖屏最上面的 NEKOPLAY 顶栏（搜索和设置）；关掉后到曲库最下面进设置和搜索", UiPref.showTopBar) {
            UiPref.showTopBar = it; UiPref.save()
        }
    }
    item {
        SetLine("顶栏头像", null) {
            ChipRow(listOf("头像", "菜单").map { tr(it) }, if (UiPref.cornerMenu) 1 else 0) { UiPref.cornerMenu = it == 1; UiPref.save() }
        }
    }

    item { Group(tr("曲库")) }
    item {
        SwitchRow("曲库显示个人资料", null, UiPref.libProfile) { UiPref.libProfile = it; UiPref.save() }
    }
    item { NavRow("个人封面", null, PROFILE_BG_MODES[UiPref.libProfileBg.coerceIn(0, 2)]) { nav.push(Page.ProfileBg) } }
    item {
        SetLine("横幅边缘", null) {
            ChipRow(BANNER_EDGES.map { tr(it) }, UiPref.bannerEdge) { UiPref.bannerEdge = it; UiPref.save() }
        }
    }

    item { Group(tr("歌曲列表")) }
    item {
        SetLine("VIP 标识位置", null) {
            ChipRow(listOf("歌名后", "歌手前", "行尾", "不显示").map { tr(it) }, UiPref.vipPos) { UiPref.vipPos = it; UiPref.save() }
        }
    }
    item { SwitchRow("歌单显示序号", null, UiPref.trackNum) { UiPref.trackNum = it; UiPref.save() } }
}

/** 设置 → 播放页（连评论区）。分类 id 沿用以前「布局」的 layout：插件挂在 layout 的设置项和 settings:layout 跳转都落到这里 */
internal fun LazyListScope.settingsPlayerSection(nav: Nav, p: Pal) {
    item { Group(tr("样式")) }
    item { NavRow("播放页样式", null, PlayerLayout.STYLES[PlayerLayout.style]) { nav.push(Page.StylePick("player")) } }
    // 只换上一首 / 播放 / 下一首这三个键的样子，手机和宽屏共用；跟随时各播放页用自己那套
    item { NavRow("播放控件样式", null, PlayerLayout.CTRL_STYLES[PlayerLayout.ctrl + 1]) { nav.push(Page.StylePick("ctrl")) } }
    if (Features.on("motion")) item {
        val hint = if (AnimStyle.off) "已关闭界面动效，播放页将直接切换" else "点播放条展开、点箭头或下拉收起时生效"
        SetLine("封面过渡", hint) {
            ChipRow(CoverTransition.entries.map { tr(it.label) }, MotionEffects.coverTransition.ordinal) {
                MotionEffects.coverTransition = CoverTransition.entries[it]
                MotionEffects.save()
            }
        }
    }
    item {
        SetLine("宽屏封面大小", "宽屏播放页左边封面占可用空间的比例") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { NSlider(UiPref.coverPct.toFloat(), 50f..100f, onDone = { UiPref.save() }) { UiPref.coverPct = it.toInt() } }
                Spacer(Modifier.width(10.dp)); T("${UiPref.coverPct}%", 14, p.p, 700, mono = true)
            }
        }
    }

    item { Group(tr("按钮与进度条")) }
    item { NavRow("播放页按钮", "每个按钮放在哪、什么顺序；手机和 PC 各一套", null) { nav.push(Page.BtnLayout) } }
    item {
        SetLine("播放页顶栏头像", null) {
            ChipRow(listOf("分享", "隐藏").map { tr(it) }, UiPref.playerCorner) { UiPref.playerCorner = it; UiPref.save() }
        }
    }
    item {
        val hint = if (Plat.isDesktop) "歌词旁的按钮平时隐藏，鼠标靠近才显示" else "平板宽屏播放页歌词旁的按钮平时隐藏，点一下或划过那块才显示"
        SwitchRow("按钮竖栏自动隐藏", hint, if (Plat.isDesktop) UiPref.autoHideSide else UiPref.autoHideSideTouch) {
            if (Plat.isDesktop) UiPref.autoHideSide = it else UiPref.autoHideSideTouch = it
            UiPref.save()
        }
    }
    item { SwitchRow("进度条显示缓存", "进度条上用深一点的颜色标出已经下载好的部分", UiPref.showBuffer) { UiPref.showBuffer = it; UiPref.save() } }

    item { Group(tr("评论区")) }
    if (!Plat.isDesktop) item {
        SwitchRow("上滑打开评论区", "手机竖屏播放页在封面页往上划打开评论区；歌词页不响应，留给歌词滚动", UiPref.swipeComments) {
            UiPref.swipeComments = it; UiPref.save()
        }
    }
    item { CommentBgSettings() }
    item { CommentLayoutSettings() }
    item { CommentReplySettings() }
    item { CommentEnterSettings() }
}
