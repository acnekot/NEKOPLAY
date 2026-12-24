package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * 设置 → 布局：主题布局、播放页布局、评论区、其他布局。
 * 选项按主题放在一起，不按「是不是摆位置」拆：歌词停在哪、怎么对齐在 设置 → 歌词；手机的仪表带、迷你条波形跟音频仪表一起在 设置 → 播放
 */
internal fun LazyListScope.settingsLayoutSection(nav: Nav, p: Pal) {
    item { Group(tr("主题布局")) }
    if (Plat.isDesktop) item {
        SwitchRow("始终使用手机布局", "开启后手机界面居中显示，关闭后按窗口宽度自动切换手机和电脑布局", UiPref.desktopPhoneLayout) {
            UiPref.desktopPhoneLayout = it
            UiPref.save()
        }
    }
    // 迷你播放条和底栏跟着 设置 → 外观 → 外观主题 一起换，这里不再单独选
    // 电脑版顶上是自绘标题栏（带窗口按钮），不受这个开关影响
    if (!Plat.isDesktop) item {
        SwitchRow("显示顶栏", "手机竖屏最上面的 NEKOPLAY 顶栏（搜索和头像菜单）；关掉后到曲库最下面进设置和搜索", UiPref.showTopBar) {
            UiPref.showTopBar = it; UiPref.save()
        }
    }
    item {
        SwitchRow("曲库显示个人资料", null, UiPref.libProfile) { UiPref.libProfile = it; UiPref.save() }
    }
    item { ProfileBgSetting(nav) }

    item { Group(tr("播放页布局")) }
    item {
        SetLine("播放页样式", "手机竖屏的播放页：经典、封面沉浸、转动的黑胶唱片（点唱片切到歌词）、YT Music 样式（往上拉看播放队列），或 Spotify 样式（往下滚看歌词、歌手和演职人员）") {
            ChipRow(PlayerLayout.STYLES.map { tr(it) }, PlayerLayout.style) { PlayerLayout.setStyle(it) }
        }
    }
    // 只换上一首 / 播放 / 下一首这三个键的样子，手机和宽屏共用；跟随时各播放页用自己那套（宽屏是经典）
    item {
        SetLine("播放控件样式", null) {
            ChipRow(PlayerLayout.CTRL_STYLES.map { tr(it) }, PlayerLayout.ctrl + 1) { PlayerLayout.setCtrl(it - 1) }
        }
    }
    item { NavRow("播放页按钮", "每个按钮放在哪、什么顺序；手机和 PC 各一套", null) { nav.push(Page.BtnLayout) } }
    item {
        if (Plat.isDesktop) SwitchRow("PC 按钮竖栏自动隐藏", "歌词旁的按钮平时隐藏，鼠标靠近才显示", UiPref.autoHideSide) { UiPref.autoHideSide = it; UiPref.save() }
        else SwitchRow("歌词旁竖栏自动隐藏", "平板宽屏播放页歌词旁的按钮平时隐藏，点一下或划过那块才显示", UiPref.autoHideSideTouch) {
            UiPref.autoHideSideTouch = it; UiPref.save()
        }
    }
    item {
        SetLine("PC 播放页封面大小", "宽屏播放页左边封面占可用空间的比例") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { NSlider(UiPref.coverPct.toFloat(), 50f..100f, onDone = { UiPref.save() }) { UiPref.coverPct = it.toInt() } }
                Spacer(Modifier.width(10.dp)); T("${UiPref.coverPct}%", 14, p.p, 700, mono = true)
            }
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
    item { CommentEnterSettings() }

    item { Group(tr("歌曲列表")) }
    item {
        SetLine("VIP 标识位置", null) {
            ChipRow(listOf("歌名后", "歌手前", "行尾", "不显示").map { tr(it) }, UiPref.vipPos) { UiPref.vipPos = it; UiPref.save() }
        }
    }
    item { SwitchRow("歌单显示序号", null, UiPref.trackNum) { UiPref.trackNum = it; UiPref.save() } }

    item { Group(tr("其他布局")) }
    item { NavRow("首页布局", "调整首页模块的顺序，或关掉不需要的", "${HomeLayout.visible.size}/${HomeLayout.ALL.size}") { nav.push(Page.HomeLayout) } }
    if (HomeSrc.options.size > 1) item {
        val opts = HomeSrc.options
        SetLine("首页内容来源", "决定首页与默认搜索使用的音源插件；「混合」将自动聚合各已启用音源的推荐与排行榜") {
            ChipRow(opts.map { it.first }, opts.indexOfFirst { it.second == HomeSrc.current }.coerceAtLeast(0)) { HomeSrc.set(opts[it].second) }
        }
    }
}

/** 个人资料背景：曲库顶上的资料和「我的主页」顶上的横幅用哪张图 */
@androidx.compose.runtime.Composable
private fun ProfileBgSetting(nav: Nav) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    androidx.compose.runtime.LaunchedEffect(Unit) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { ProfileBg.load() } }
    val pick = Plat.impl.imagePicker { bytes ->
        scope.launch {
            runCatching { ProfileBg.set(bytes) }
                .onSuccess { UiPref.libProfileBg = 1; UiPref.save() }
                .onFailure { nav.toast = "读不了这张图片" }
        }
    }
    SetLine("个人资料背景", null) {
        ChipRow(PROFILE_BG_MODES.map { tr(it) }, UiPref.libProfileBg) { i ->
            // 选自定义但还没有图：先去选一张，选好了才切过去
            if (i == 1 && ProfileBg.image == null) pick() else { UiPref.libProfileBg = i; UiPref.save() }
        }
        if (UiPref.libProfileBg == 1 && ProfileBg.image != null) {
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineBtn("换一张", Btn.M) { pick() }
                OutlineBtn("清除", Btn.M) { ProfileBg.clear(); UiPref.libProfileBg = 0; UiPref.save() }
            }
        }
        // 小预览：当前这张横幅，拖下面的滑块时跟着变；没有可显示的图（没登录、音源不给）时不放
        val me = Store.profile.value
        val home = me?.let { PageMemo.peek<User>("user:${it.uid}:true")?.bg ?: PageMemo.peek<User>("user:${it.uid}:false")?.bg }
        val shown = ProfileBg.pick(home)
        if (shown != null) {
            Spacer(Modifier.height(12.dp))
            ProfileBgPreview(shown, me?.avatar)
        }
    }
    if (UiPref.libProfileBg != 2) {
        SetLine("模糊", null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { NSlider(UiPref.libProfileBlur.toFloat(), 0f..30f, onDone = { UiPref.save() }) { UiPref.libProfileBlur = it.toInt() } }
                Spacer(Modifier.width(10.dp)); T("${UiPref.libProfileBlur}", 14, c.p, 700, mono = true)
            }
        }
        SetLine("渐变区域", null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { NSlider(UiPref.libProfileFade.toFloat(), 10f..100f, onDone = { UiPref.save() }) { UiPref.libProfileFade = it.toInt() } }
                Spacer(Modifier.width(10.dp)); T("${UiPref.libProfileFade}%", 14, c.p, 700, mono = true)
            }
        }
    }
}

/** 设置页里的横幅小样：和曲库顶上同一个横幅，左下角压一个头像，看字和头像在图上清不清楚 */
@androidx.compose.runtime.Composable
private fun ProfileBgPreview(b: Any, avatar: String?) {
    val p = c
    Box(Modifier.fillMaxWidth().height(132.dp).background(p.page).nb(1.dp, p.l2)) {
        ProfileBanner(b, Modifier.fillMaxWidth().height(104.dp))
        Row(Modifier.align(Alignment.BottomStart).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).background(p.p).nb(1.dp, p.k)) {
                if (!avatar.isNullOrEmpty()) coil3.compose.AsyncImage(img(avatar, 128), null, Modifier.matchParentSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
            }
            Spacer(Modifier.width(10.dp))
            T(Store.profile.value?.name ?: tr("本地用户"), 15, w = 800, lines = 1)
        }
    }
}

private val PROFILE_BG_MODES = listOf("主页图", "自定义", "关闭")
