package cc.catsuki.nekoplay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 装扮给主页、曲库、私人 FM 各画了图标，侧栏和手机底栏用同一套 */
private fun sideIcon(plain: String, id: String) = if (Outfit.on) NavItems.icon(id, Outfit.id) else plain

@Composable internal fun Sidebar() {
    val nav = LocalNav.current
    val p = c
    val pls by Store.playlists.collectAsState()
    val prof by Store.profile.collectAsState()
    val rec by Store.recents.collectAsState()
    val liked = pls.firstOrNull { it.liked }
    val top = nav.stack.lastOrNull()
    val skinShell = SkinStore.active()?.shell
    val sideW = (skinShell?.sidebarWidthDp ?: 232f).dp
    val sideMod = if (skinShell != null) {
        Modifier.width(sideW).fillMaxHeight().skinSurface(null, skinShell.sidebarBorder, null, p, fallbackBg = barBg())
    } else {
        Modifier.width(sideW).fillMaxHeight().background(barBg()).drawBehind {
            if (!Look.flat) drawRect(p.k, Offset(size.width - 3.dp.toPx(), 0f), Size(3.dp.toPx(), size.height))
        }.padding(end = 3.dp)
    }
    Column(sideMod) {
        // 桌面版的名字在标题栏里，侧边栏就不重复了
        if (!Plat.isDesktop) Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            T("NEKOPLAY", Fs.HEAD, w = 900, ls = .02f, modifier = Modifier.press { nav.player = false; nav.stack.clear(); nav.tab = 0 })
        } else Spacer(Modifier.height(room.s(10.dp)))
        val allPlugs by Plugins.list.collectAsState()
        val cfOn = remember(allPlugs, Plugins.off) { Plugins.hasFeature("coverflow") }
        val navIdx = when {
            nav.stack.isEmpty() && nav.tab == 0 -> 0
            nav.stack.isEmpty() && nav.tab == 1 -> 1
            top is Page.Search -> 2
            top is Page.Fm -> 3
            top is Page.Playlists && top.kind == "top" -> 4
            cfOn && top is Page.CoverFlow -> 5
            else -> -1
        }
        val sliding = !AnimStyle.off
        val sideH = room.side
        var lastNavIdx by remember { mutableIntStateOf(0) }
        if (navIdx >= 0) lastNavIdx = navIdx
        val indY = animateFloatAsState(lastNavIdx.toFloat(), Motion.standard(), label = "sby")
        val indA = animateFloatAsState(if (navIdx >= 0) 1f else 0f, Motion.quick(), label = "sba")
        Box(Modifier.fillMaxWidth()) {
            // 连贯滑动的选中高亮块：切菜单时蓝色底块顺滑滑到新位置，由统一 Motion 令牌驱动
            // Spotify / YT Music 主题：选中项是圆角浅底块、文字不反白
            if (sliding) Box(Modifier.fillMaxWidth().height(room.side).graphicsLayer {
                translationY = indY.value * sideH.toPx()
                alpha = indA.value
            }.then(if (AppTheme.custom) Modifier.padding(horizontal = 8.dp).clip(RoundedCornerShape(8.dp)) else Modifier).background(sideHighlight(p)))
            Column(Modifier.fillMaxWidth()) {
                SideItem(sideIcon(NIcons.home, "home"), tr("主页"), navIdx == 0, sliding) { nav.player = false; nav.stack.clear(); nav.tab = 0 }
                SideItem(sideIcon(NIcons.library, "library"), tr("曲库"), navIdx == 1, sliding) { nav.player = false; nav.stack.clear(); nav.tab = 1 }
                SideItem(NIcons.search, tr("搜索"), navIdx == 2, sliding) { nav.player = false; nav.stack.clear(); nav.push(Page.Search) }
                SideItem(sideIcon(NIcons.radio, "fm"), tr("私人 FM"), navIdx == 3, sliding) { nav.player = false; nav.stack.clear(); nav.push(Page.Fm) }
                SideItem(NIcons.chart, tr("发现 · 排行榜"), navIdx == 4, sliding) { nav.player = false; nav.stack.clear(); nav.push(Page.Playlists("top", "", "排行榜")) }
                if (cfOn) SideItem(NIcons.disc, tr("封面墙"), navIdx == 5, sliding) { nav.player = false; nav.stack.clear(); nav.push(Page.CoverFlow) }
                // 插件入口（Plugin API v3 entries，where 含 nav）
                PluginBridge.entries("nav").forEach { e ->
                    val pg = Page.PluginPage(e.pid, e.route)
                    SideItem(pluginIcon(e.icon), e.title, nav.stack.lastOrNull() == pg && !nav.player, false) { nav.player = false; nav.stack.clear(); nav.push(pg) }
                }
            }
        }
        Spacer(Modifier.height(room.sideGap))
        // 歌单列表一直显示（不再和曲库联动）
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.padding(horizontal = room.sidePad)) { TagRow("PLAYLISTS", 0.dp) }
                Spacer(Modifier.height(room.s(6.dp)))
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    if (liked != null) item {
                        SideList(
                            tr("我喜欢"),
                            (top as? Page.Detail)?.id == liked.id,
                            { LikedCover(liked.cover, 32.dp, Modifier.heroAnchor("pl:${liked.id}", liked.cover, "我喜欢", tag = "side")) },
                            onLong = { playlistActions(nav, liked, tr("我喜欢")) },
                        ) {
                            SharedHero.capture("pl:${liked.id}", liked.cover, "我喜欢", tag = "side")
                            nav.stack.clear()
                            nav.push(Page.Detail("liked", liked.id, "我喜欢", liked.cover))
                        }
                    }
                    item {
                        SideList(
                            tr("最近播放"),
                            (top as? Page.Detail)?.kind == "recent",
                            { RecentCover(rec.firstOrNull()?.cover, 32.dp, Modifier.heroAnchor("pl:recent", rec.firstOrNull()?.cover, "最近播放", tag = "side")) },
                        ) {
                            SharedHero.capture("pl:recent", rec.firstOrNull()?.cover, "最近播放", tag = "side")
                            nav.stack.clear()
                            nav.push(Page.Detail("recent", "recent", "最近播放"))
                        }
                    }
                    // 本地下载并进本地音乐（进去分「全部 / 下载 / 本机」）
                    if (Features.on("local") || Features.on("dl")) item {
                        SideList(tr("本地音乐"), top == Page.Local || top == Page.DlList, { IconCover(NIcons.disc, 32.dp, iconSize = 16.dp) }) { nav.stack.clear(); nav.push(Page.Local) }
                    }
                    if (Labs.on(Messages.LAB)) item(key = "inbox") {
                        rememberUnread()?.let { (src, n) ->
                            SideList(
                                tr("私信") + if (n > 0) " · $n" else "",
                                top is Page.Inbox || top is Page.Chat,
                                { IconCover(NIcons.comment, 32.dp, iconSize = 16.dp) },
                            ) { nav.stack.clear(); openInbox(nav, src) }
                        }
                    }
                    // 电脑有光驱时才有 CD 入口；放进音乐 CD 后显示专辑封面
                    if (CdLib.available) item {
                        val cdDrives by CdLib.drives.collectAsState()
                        val cdDiscs by CdLib.discs.collectAsState()
                        val cd = cdDiscs.values.firstOrNull()
                        if (cdDrives.isNotEmpty()) SideList(cd?.album?.title?.ifBlank { null } ?: tr("CD"), top == Page.Cd, {
                            if (cd?.cover != null) Cover(cd.cover, 32.dp, cd.title, decodeSize = 64.dp) else IconCover(NIcons.disc, 32.dp, iconSize = 16.dp)
                        }) { nav.stack.clear(); nav.push(Page.Cd) }
                    }
                    items(pls.filter { !it.liked }, key = { "sp" + it.id }, contentType = { "pl" }) { pl ->
                        SideList(
                            pl.name,
                            (top as? Page.Detail)?.id == pl.id,
                            { Cover(pl.cover, 32.dp, pl.name, decodeSize = 64.dp, modifier = Modifier.heroAnchor("pl:${pl.id}", pl.cover, pl.name, tag = "side")) },
                            onLong = { playlistActions(nav, pl) },
                        ) {
                            SharedHero.capture("pl:${pl.id}", pl.cover, pl.name, tag = "side")
                            nav.stack.clear()
                            nav.push(Page.Detail("pl", pl.id, pl.name, pl.cover))
                        }
                    }
                }
            }
        }
        // 账号（桌面版在右上角标题栏里，这里不重复）
        if (!Plat.isDesktop) Row(
            Modifier.fillMaxWidth().height(64.dp)
                .press { nav.stack.clear(); nav.push(if (prof != null) Page.User(prof!!.uid, prof!!.name) else Page.Login) }
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(36.dp, 16); Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                T(prof?.name ?: tr("本地用户"), 14, w = 700)
                T(if (prof == null) tr("点击登录") else (Plugins.main()?.name ?: "ACCOUNT").uppercase(), 11, p.s, mono = true)
            }
            Box(Modifier.size(36.dp).press { nav.stack.clear(); nav.push(Page.Settings) }, contentAlignment = Alignment.Center) { NIcon(NIcons.gear, 18.dp, p.s) }
        }
    }
}

@Composable private fun SideItem(icon: String, label: String, on: Boolean, slidingBg: Boolean = false, onClick: () -> Unit) {
    val p = c
    val selAnim = animateFloatAsState(if (on) 1f else 0f, Motion.standard(), label = "siSel")
    val deskHover = Plat.isDesktop && !AnimStyle.off && (MotionEffects.hoverTint || MotionEffects.hoverShiftDp > 0.1f)
    val src = remember { MutableInteractionSource() }
    val hov = if (deskHover) remember(src) { Animatable(0f) } else null
    if (deskHover && hov != null) {
        LaunchedEffect(src) {
            var j: Job? = null
            src.interactions.collect { ev ->
                when (ev) {
                    is HoverInteraction.Enter -> { j?.cancel(); j = launch { hov.animateTo(1f, Motion.quick()) } }
                    is HoverInteraction.Exit -> { j?.cancel(); j = launch { hov.animateTo(0f, Motion.standard()) } }
                }
            }
        }
    }
    val shiftDp = if (deskHover) MotionEffects.hoverShiftDp else 0f
    val showTint = deskHover && MotionEffects.hoverTint
    val cGain = (MotionEffects.selectCoverScale - 1f).coerceAtLeast(0f)
    val fGain = (MotionEffects.selectFontScale - 1f).coerceAtLeast(0f)
    val shiftMod = if (hov != null && shiftDp > 0.1f && !on) {
        Modifier.graphicsLayer { val v = hov.value; if (v > 0.001f) translationX = (v * shiftDp).dp.toPx() }
    } else Modifier
    Row(
        Modifier.fillMaxWidth().height(room.side).originRippleItem()
            .then(if (deskHover) Modifier.hoverable(src) else Modifier)
            .press(interactionSource = src, hover = Hov.OFF, onClick = onClick)
            .drawBehind {
                if (on && !slidingBg) drawRect(sideHighlight(p))
                else if (showTint && !on && hov != null && hov.value > 0.01f) drawRect(p.k.copy(alpha = .06f * hov.value))
            }
            .padding(horizontal = room.sidePad),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(shiftMod, verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.graphicsLayer { val s = 1f + cGain * selAnim.value; scaleX = s; scaleY = s }) { NIcon(icon, 18.dp, if (on) sideOnFg(p) else p.k) }
            Spacer(Modifier.width(12.dp))
            Box(Modifier.graphicsLayer {
                val sa = selAnim.value; val s = 1f + fGain * sa
                scaleX = s; scaleY = s; transformOrigin = TransformOrigin(0f, 0.5f); translationX = 1.5.dp.toPx() * sa
            }) { T(label, 15, if (on) sideOnFg(p) else p.k, 700) }
        }
    }
}

@Composable private fun SideList(label: String, on: Boolean, cover: @Composable () -> Unit, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    val p = c
    val selAnim = animateFloatAsState(if (on) 1f else 0f, Motion.standard(), label = "slSel")
    val deskHover = Plat.isDesktop && !AnimStyle.off && (MotionEffects.hoverTint || MotionEffects.hoverShiftDp > 0.1f)
    val src = remember { MutableInteractionSource() }
    val hov = if (deskHover) remember(src) { Animatable(0f) } else null
    if (deskHover && hov != null) {
        LaunchedEffect(src) {
            var j: Job? = null
            src.interactions.collect { ev ->
                when (ev) {
                    is HoverInteraction.Enter -> { j?.cancel(); j = launch { hov.animateTo(1f, Motion.quick()) } }
                    is HoverInteraction.Exit -> { j?.cancel(); j = launch { hov.animateTo(0f, Motion.standard()) } }
                }
            }
        }
    }
    val shiftDp = if (deskHover) MotionEffects.hoverShiftDp * .85f else 0f
    val showTint = deskHover && MotionEffects.hoverTint
    val cGain = (MotionEffects.selectCoverScale - 1f).coerceAtLeast(0f)
    val fGain = (MotionEffects.selectFontScale - 1f).coerceAtLeast(0f)
    val shiftMod = if (hov != null && shiftDp > 0.1f) {
        Modifier.graphicsLayer { val v = hov.value; if (v > 0.001f) translationX = (v * shiftDp).dp.toPx() }
    } else Modifier
    Row(
        Modifier.fillMaxWidth().height(room.side).originRippleItem()
            .then(if (deskHover) Modifier.hoverable(src) else Modifier)
            .press(onLong = onLong, interactionSource = src, hover = Hov.OFF, onClick = onClick)
            .drawBehind {
                val sa = selAnim.value
                if (sa > 0.01f) {
                    drawRect(p.hl.copy(alpha = p.hl.alpha * sa))
                    val bh = size.height * sa
                    drawRect(p.p.copy(alpha = sa), Offset(0f, (size.height - bh) / 2f), Size(3.dp.toPx(), bh))
                } else if (showTint && hov != null && hov.value > 0.01f) drawRect(p.k.copy(alpha = .05f * hov.value))
            }
            .padding(horizontal = room.sidePad - 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(shiftMod, verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.graphicsLayer { val s = 1f + cGain * selAnim.value; scaleX = s; scaleY = s }) { cover() }
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f).graphicsLayer {
                val sa = selAnim.value; val s = 1f + fGain * sa
                scaleX = s; scaleY = s; transformOrigin = TransformOrigin(0f, 0.5f); translationX = 2.5.dp.toPx() * sa
            }) { T(label, 14, if (on) p.p else p.k, if (on) 700 else 500) }
        }
    }
}
