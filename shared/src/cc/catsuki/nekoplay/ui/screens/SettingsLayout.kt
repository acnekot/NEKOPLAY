package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** 设置 → 布局：所有和「东西摆在哪」有关的选项都在这一页，分主题布局、播放页布局、歌词布局、其他布局四组 */
internal fun LazyListScope.settingsLayoutSection(nav: Nav, p: Pal) {
    item { Group(tr("主题布局")) }
    item {
        SetLine("迷你播放条和底栏", "NEKOPLAY：三键播放条、色块底栏；唱片：一行歌名、转动的小唱片、圆环进度播放键，底栏只给选中项上色") {
            ChipRow(LayoutTheme.NAMES.map { tr(it) }, LayoutTheme.style) { LayoutTheme.set(it) }
        }
    }
    if (MeterBar.available && !Plat.isDesktop) item { SwitchRow("迷你播放条波形", "底部播放条上显示一条细波形", MeterBar.miniWave) { MeterBar.showMiniWave(it) } }

    item { Group(tr("播放页布局")) }
    item {
        SetLine("播放页样式", "手机竖屏的播放页：经典、封面沉浸、转动的黑胶唱片（点唱片切到歌词），或 YT Music 样式（往上拉看播放队列）") {
            ChipRow(PlayerLayout.STYLES.map { tr(it) }, PlayerLayout.style) { PlayerLayout.setStyle(it) }
        }
    }
    item { NavRow("播放页按钮", "每个按钮放在哪、什么顺序；手机和 PC 各一套", null) { nav.push(Page.BtnLayout) } }
    if (!Plat.isDesktop) item {
        SwitchRow("上滑打开评论区", "手机竖屏播放页在封面页往上划打开评论区；歌词页不响应，留给歌词滚动", UiPref.swipeComments) {
            UiPref.swipeComments = it; UiPref.save()
        }
    }
    if (MeterBar.available && !Plat.isDesktop) item { SwitchRow("播放页仪表带", "封面下面一条，左右滑切换仪表，点一下打开全屏仪表", MeterBar.strip) { MeterBar.showStrip(it) } }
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

    item { Group(tr("歌词布局")) }
    item {
        SetLine("当前句位置", "正在唱的那一句停在哪：顶部、第二行（上面保留上一句）、偏上或居中") {
            ChipRow(LyricPref.ANCHORS.map { tr(it) }, LyricPref.anchor) { LyricPref.changeAnchor(it) }
        }
    }
    item { SetLine("歌词对齐", "左对齐或居中排版") { ChipRow(LyricPref.ALIGNS.map { tr(it) }, LyricPref.align) { LyricPref.changeAlign(it) } } }
    item { SwitchRow("当前句指示条", "在当前演唱句左侧显示主题色竖条（Hydrogen 风格默认开启）", LyricPref.accentBar) { LyricPref.accentBar = it; LyricPref.save() } }

    item { Group(tr("其他布局")) }
    item { NavRow("首页布局", "调整首页模块的顺序，或关掉不需要的", "${HomeLayout.visible.size}/${HomeLayout.ALL.size}") { nav.push(Page.HomeLayout) } }
    if (HomeSrc.options.size > 1) item {
        val opts = HomeSrc.options
        SetLine("首页内容来源", "决定首页与默认搜索使用的音源插件；「混合」将自动聚合各已启用音源的推荐与排行榜") {
            ChipRow(opts.map { it.first }, opts.indexOfFirst { it.second == HomeSrc.current }.coerceAtLeast(0)) { HomeSrc.set(opts[it].second) }
        }
    }
}
