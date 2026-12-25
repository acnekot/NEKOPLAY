package cc.catsuki.nekoplay

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.ScaleFactor
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 曲库最顶上的个人中心：头像、昵称、会员（名字、等级）、签名，下面一格格资料：
 * 关注、粉丝、账号等级、累计听歌（音源给的首数）、本机听歌（本机统计的时长）、村龄。
 * 拿不到的项不显示。点整行进「我的主页」，在那里改资料。没登录时显示本地用户和登录按钮。
 * 能登录的音源不止一个时，一次显示一个，左右滑或点上面的音源按钮切换。
 */
/** 打开时停在第几个音源（主音源是 0；测试出图时换） */
internal var libProfileStartPage = 0

/**
 * 个人封面：曲库顶上自己资料的横幅图。设置 → 首页与曲库「个人封面」选主页图（音源给的主页背景）、自定义（自己选的一张）或关闭。
 * 只管曲库顶上这一块：「我的主页」和别人的主页一直画账号自己的主页图；整个应用的底图是另一套（[Bg]），两边各存各的。
 * 自定义图存在本机 profile_bg.jpg（长边 1600 以内），和全局自定义背景图一样不进配置文件，导入别处的配置后没有这张图时退回主页图。
 */
object ProfileBg {
    private val file get() = File(Plat.impl.filesDir, "profile_bg.jpg")
    private var loaded = false
    var image by mutableStateOf<ImageBitmap?>(null)
        internal set

    fun load() {
        if (loaded || image != null) return
        loaded = true
        image = runCatching { if (file.isFile) Plat.impl.decodeImage(file.path, 1600) else null }.getOrNull()
    }

    suspend fun set(bytes: ByteArray) = withContext(Dispatchers.IO) {
        val bm = Plat.impl.decodeImage(bytes, 1600) ?: throw IllegalArgumentException("读不了这张图片")
        Plat.impl.saveJpeg(bm, file)
        withContext(Dispatchers.Main) { image = bm; loaded = true; synchronized(blurCache) { blurCache.clear() } }
    }

    fun clear() { runCatching { file.delete() }; image = null; loaded = true; blurCache.clear() }

    /** 测试用：当作刚启动，下次 [load] 重新从磁盘读 */
    internal fun forget() { image = null; loaded = false; synchronized(blurCache) { blurCache.clear() } }

    /**
     * 模糊好的横幅图：按（图、模糊值）缓存，滑列表、来回切音源都直接拿缓存，不每帧重算。
     * 模糊在 CPU 上做（和全局自定义背景同一套盒式模糊，边缘取最近的像素，不会露出透明或黑边），
     * 安卓旧版本、电脑和 iOS 都一样能用。模糊值为 0 或还没算好时返回 null，横幅先显示原图。
     */
    @Composable fun blurredOf(b: Any, blur: Int): ImageBitmap? {
        if (blur <= 0) return null
        val key = (if (b is ImageBitmap) "custom@" + b.hashCode() else b.toString()) + "#" + blur
        var out by remember(b) { mutableStateOf(synchronized(blurCache) { blurCache[key] }) }
        LaunchedEffect(key) {
            synchronized(blurCache) { blurCache[key] }?.let { out = it; return@LaunchedEffect }
            kotlinx.coroutines.delay(80)   // 拖滑块时停手再算
            val src = withContext(Dispatchers.IO) { if (b is ImageBitmap) b else fetch(b as String) } ?: return@LaunchedEffect
            val r = withContext(Dispatchers.Default) { Bg.blurred(src, blur.toFloat()) }
            synchronized(blurCache) { blurCache[key] = r; while (blurCache.size > 8) blurCache.remove(blurCache.keys.first()) }
            out = r
        }
        return out
    }

    private val blurCache = LinkedHashMap<String, ImageBitmap>()

    /** 主页图原图（模糊用，720 宽就够了） */
    private fun fetch(url: String): ImageBitmap? = runCatching {
        val u = MediaHeaders.resize(url, 720)
        val req = okhttp3.Request.Builder().url(u).apply { MediaHeaders.forUrl(u).forEach { (k, v) -> header(k, v) } }.build()
        SourceApi.http.newCall(req).execute().use { if (it.isSuccessful) it.body?.bytes() else null }
            ?.let { Plat.impl.decodeImage(it, 720) }
    }.getOrNull()

    /** 按设置决定显示什么：主页图地址、自定义图，或什么都不显示 */
    @Composable fun pick(homeUrl: String?): Any? {
        val mode = UiPref.libProfileBg
        if (mode == 2) return null
        if (mode == 1) {
            LaunchedEffect(Unit) { withContext(Dispatchers.IO) { load() } }
            image?.let { return it }
        }
        return homeUrl
    }
}

@Composable internal fun LibraryProfileCard(main: JsSource?, prof: Profile?) {
    val acc by PluginStore.accounts.collectAsState()
    // 每个能登录的音源一页，主音源在最前；一个都没有时只有本机这一页
    val pids = remember(main?.id, acc, Plugins.rev) {
        val all = Plugins.enabledSources.filter { it.canLogin || acc.containsKey(it.id) }.map { it.id }
        (listOfNotNull(main?.id?.takeIf { it in all }) + all.filter { it != main?.id }).ifEmpty { listOf("") }
    }
    // 各页报上来的主页背景图；切音源时背景跟着当前页换
    val bgs = remember { mutableStateMapOf<String, String>() }
    val report = { pid: String, url: String? -> if (url == null) bgs.remove(pid) else bgs[pid] = url }
    if (pids.size == 1) {
        ProfileBgBox(bgs[pids[0]]) { SourceProfile(pids[0], main, prof) { report(pids[0], it) } }
        return
    }
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState(libProfileStartPage.coerceIn(0, pids.size - 1)) { pids.size }
    ProfileBgBox(bgs[pids[pager.currentPage.coerceIn(0, pids.size - 1)]]) {
        Column(Modifier.fillMaxWidth()) {
            // 音源切换按钮：和左右滑同步，电脑上靠它切；只换这块显示的资料，不改正在用的音源
            Row(Modifier.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pids.forEachIndexed { i, pid -> ChipBtn(Plugins.nameOf(pid), pager.currentPage == i) { scope.launch { pager.animateScrollToPage(i) } } }
            }
            // 一次只显示一个音源；各页格子数不同时高度平滑过渡
            HorizontalPager(pager, Modifier.fillMaxWidth().animateContentSize(Motion.standard()), verticalAlignment = Alignment.Top, key = { pids[it] }) { i ->
                SourceProfile(pids[i], main, prof) { report(pids[i], it) }
            }
        }
    }
}

/** 曲库列表四周留了 18dp，背景要贴满左右和顶上：往外扩出去画 */
private fun Modifier.bleed(px: Int, top: Int) = layout { m, c ->
    val pl = m.measure(Constraints.fixed(c.maxWidth + px * 2, c.maxHeight + top))
    layout(c.maxWidth, c.maxHeight) { pl.place(-px, -top) }
}

/**
 * 资料块的背景：顶上一条横幅（主页图或自定义图），下缘渐隐，没有硬边；资料整体往下挪，头像压在横幅下缘。
 * 没图（音源不给、没登录、加载失败、设置里关了）就是原来的纯色样子。换图时淡入淡出。
 */
@Composable private fun ProfileBgBox(url: String?, content: @Composable () -> Unit) {
    val topPad = room.top - 2.dp
    val bleed = with(LocalDensity.current) { room.page.roundToPx() }
    val bleedTop = with(LocalDensity.current) { topPad.roundToPx() }
    val bg = ProfileBg.pick(url)
    Box(Modifier.fillMaxWidth()) {
        Crossfade(bg, Modifier.matchParentSize().bleed(bleed, bleedTop), animationSpec = Motion.standard(), label = "profileBg") { b ->
            if (b != null) ProfileBanner(b, Modifier.fillMaxWidth().height(bannerH + topPad), BannerLook.cover)
        }
        Column(Modifier.fillMaxWidth()) {
            Spacer(Modifier.height(if (bg == null) 0.dp else bannerH - 40.dp))
            content()
        }
    }
}

/**
 * 横幅的画法：模糊、渐变区域（占横幅高度的百分比）、缩放、位置，[pixel] 时下缘用像素点消失、不用渐变。不填就是原样：不模糊、不放大、居中、渐变。
 * 下缘用哪种（渐变还是像素）曲库和个人主页共用一个设置；其余「我的主页」和别人的主页用原样，曲库顶上和设置页预览用 [cover]，也就是设置里为个人封面调的那一套。
 */
internal data class BannerLook(
    val blur: Int = 0, val fade: Int = PROFILE_FADE_DEFAULT, val zoom: Int = 100, val x: Int = 0, val y: Int = 0, val pixel: Boolean = false,
) {
    companion object {
        val cover get() = BannerLook(UiPref.libProfileBlur, UiPref.libProfileFade, UiPref.libProfileZoom, UiPref.libProfileX, UiPref.libProfileY, UiPref.bannerEdge == 1)
    }
}

/**
 * 横幅本身（曲库和用户主页共用）：图片裁切铺满，下缘自己渐隐到透明，后面是底色就露底色、是全局背景图就露背景图。
 * [b] 是图片地址或自定义图，[look] 是画法。
 * 位置按相对比例对齐（-1 … 1），图片按裁切再乘缩放铺开，总比横幅大，换哪张图都不会露出空边。
 */
@Composable internal fun ProfileBanner(b: Any, modifier: Modifier, look: BannerLook) {
    val blurred = ProfileBg.blurredOf(b, look.blur)
    val scale = remember(look.zoom) { ZoomCrop(look.zoom / 100f) }
    val align = BiasAlignment(look.x / 100f, look.y / 100f)
    val edge = if (!look.pixel) Modifier.fadeBottom(look.fade)
    else Modifier.pixelFade(blurred ?: b, PixelFade.Edges(down = look.fade.coerceIn(10, 100) / 100f), look.zoom / 100f, look.x / 100f, look.y / 100f)
    Box(modifier.clipToBounds().then(edge)) {
        when {
            blurred != null -> Image(remember(blurred) { BitmapPainter(blurred) }, null, Modifier.matchParentSize(), alignment = align, contentScale = scale)
            b is ImageBitmap -> Image(remember(b) { BitmapPainter(b) }, null, Modifier.matchParentSize(), alignment = align, contentScale = scale)
            else -> AsyncImage(img(b as String, 1080), null, Modifier.matchParentSize(), alignment = align, contentScale = scale)
        }
    }
}

/** 裁切铺满后再放大 [z] 倍 */
private class ZoomCrop(val z: Float) : ContentScale {
    override fun computeScaleFactor(srcSize: Size, dstSize: Size): ScaleFactor {
        val s = maxOf(dstSize.width / srcSize.width, dstSize.height / srcSize.height) * z
        return ScaleFactor(s, s)
    }
}

/**
 * 渐变区域：下面 [pct]% 从不透明过渡到全透明。擦的是这一层自己的像素，不往上盖颜色，
 * 所以开着全局背景图、浅色渐变底时，横幅下缘也不会多出一块底色。
 */
private fun Modifier.fadeBottom(pct: Int) = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
    val mask = Brush.verticalGradient(*profileFadeStops(pct))
    onDrawWithContent { drawContent(); drawRect(mask, blendMode = BlendMode.DstIn) }
}

/** 渐隐遮罩的分段：透明度按 smootherstep 缓动分 12 段，两头都是平的，中间看不出一条线或色带 */
internal fun profileFadeStops(pct: Int): Array<Pair<Float, Color>> {
    val f = pct.coerceIn(10, 100) / 100f
    val s = 1f - f
    val n = 12
    val stops = ArrayList<Pair<Float, Color>>(n + 2)
    if (s > 0f) stops += 0f to Color.Black
    for (i in 0..n) {
        val t = i / n.toFloat()
        val a = t * t * t * (t * (t * 6f - 15f) + 10f)
        stops += (s + f * t) to Color.Black.copy(alpha = 1f - a)
    }
    return stops.toTypedArray()
}

/** 横幅高度（设置里能调，下面的资料跟着下移） */
internal val bannerH: Dp get() = UiPref.libProfileH.dp

/** 一个音源的资料：主音源用当前账号，其它音源问它自己的 account()（缓存在 PageMemo，来回切不再转圈） */
@Composable private fun SourceProfile(pid: String, main: JsSource?, mainProf: Profile?, onBg: (String?) -> Unit) {
    val acc by PluginStore.accounts.collectAsState()
    val isMain = pid.isNotEmpty() && pid == main?.id
    val other by produceState(PageMemo.peek<Profile>("acct:$pid"), pid, acc[pid], ProfileEdit.rev) {
        if (isMain || pid.isEmpty() || !acc.containsKey(pid)) { value = null; return@produceState }
        runCatching { SourceApi.accountOf(pid) }.getOrNull()?.let { PageMemo.put("acct:$pid", it); value = it }
    }
    val prof = if (isMain) mainProf else if (pid.isNotEmpty() && acc.containsKey(pid)) other else null
    val src = if (pid.isEmpty()) null else Plugins.get(pid)
    if (prof == null) {
        LaunchedEffect(pid) { onBg(null) }
        GuestProfile(src)
    } else AccountProfile(prof, onBg)
}

@Composable private fun localCell(): Cell? {
    val days by Stats.days.collectAsState()
    val localSec = remember(days) { if (Features.on("stats")) days.values.sum() else 0L }
    if (localSec <= 0) return null
    return Cell("本机听歌", if (localSec >= 3600) "${localSec / 3600}" else if (localSec >= 60) "${localSec / 60}" else "$localSec", if (localSec >= 3600) "小时" else if (localSec >= 60) "分钟" else "秒")
}

/** 没登录：本地用户，能登录的音源给登录按钮 */
@Composable private fun GuestProfile(src: JsSource?) {
    val nav = LocalNav.current
    val p = c
    val local = localCell()
    val canLogin = src?.canLogin == true
    if (!canLogin && local == null) return
    Column(Modifier.fillMaxWidth().padding(bottom = room.s(18.dp))) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProfileFace(null)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                T(tr("本地用户"), 20, w = 800, lines = 1)
                T(tr("未登录"), 12, p.s, mono = true, ls = .04f)
            }
            if (canLogin && src != null) { val m = src; OutlineBtn("${tr("登录")} ${m.name}", Btn.M) { nav.push(Page.PluginLogin(m.id)) } }
        }
        if (local != null) CellGrid(listOf(local))
    }
}

@Composable private fun AccountProfile(prof: Profile, onBg: (String?) -> Unit) {
    val nav = LocalNav.current
    val p = c
    val localCell = localCell()
    val src = remember(prof.uid, Plugins.rev) { Plugins.ofOrNull(prof.uid) }
    val canUser = src != null && (src.caps.isEmpty() || src.has("user"))
    // 和「我的主页」共用缓存：进出主页、改完资料、左右切音源都不用重新等
    val u by rememberPageData<User>("user:${prof.uid}:$canUser", refresh = ProfileEdit.rev) {
        if (canUser) userPageFetch(prof.uid) else User(prof.uid, prof.name, prof.avatar.ifEmpty { null }, null, "", 0, 0, 0, 0)
    }
    val vipKey = "vip:${prof.uid}"
    val vip by produceState(PageMemo.peek<VipBox>(vipKey)?.v, prof.uid, src?.caps, ProfileEdit.rev) {
        if (src?.has("vipInfo") == true) runCatching { SourceApi.vipInfo(prof.uid) }.onSuccess { PageMemo.put(vipKey, VipBox(it)); value = it }
    }
    LaunchedEffect(u?.bg) { onBg(u?.bg) }
    val openMe = { nav.push(Page.User(prof.uid, prof.name)) }
    Column(Modifier.fillMaxWidth().padding(bottom = room.s(18.dp))) {
        // 整行点进「我的主页」，改资料在主页里
        Row(Modifier.fillMaxWidth().press(onClick = openMe), verticalAlignment = Alignment.CenterVertically) {
            ProfileFace(prof.avatar.ifEmpty { null } ?: u?.avatar)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                T(prof.name, 20, w = 800, lines = 1)
                val v = vip
                if (v != null) {
                    Spacer(Modifier.height(4.dp))
                    Box(Modifier.background(p.p).padding(horizontal = 6.dp, vertical = 1.dp)) {
                        T(v.name + if (v.level > 0) " Lv.${v.level}" else "", 11, Color.White, 800, lines = 1)
                    }
                } else if (!canUser) T(Plugins.sourceName(prof.uid) ?: tr("已登录"), 12, p.s, mono = true, ls = .04f, lines = 1)
                val sign = u?.signature
                if (!sign.isNullOrBlank()) T(sign, 13, p.s, lines = 1, modifier = Modifier.padding(top = 4.dp))
            }
            Spacer(Modifier.width(10.dp))
            NIcon(NIcons.chevronRight, 16.dp, p.s)
        }
        val uu = u
        val (canFollows, canFans) = followListCaps(prof.uid)
        val cells = buildList {
            if (canUser && uu != null) {
                add(Cell("关注", two(uu.follows), onClick = if (canFollows) ({ nav.push(Page.Follows(prof.uid, prof.name, false, uu.follows)) }) else null))
                add(Cell("粉丝", two(uu.fans), onClick = if (canFans) ({ nav.push(Page.Follows(prof.uid, prof.name, true, uu.fans)) }) else null))
                if (uu.level > 0) add(Cell("等级", "LV.${uu.level}"))
                if (uu.listened > 0) add(Cell(uu.listenedLabel.ifEmpty { "累计听歌" }, "${uu.listened}", uu.listenedUnit.ifEmpty { "首" }))
            }
            localCell?.let { add(it) }
            if (uu != null && uu.createDays > 0) add(Cell("村龄", "${uu.createDays}", "天"))
        }
        if (cells.isNotEmpty()) CellGrid(cells)
    }
}

/** 缓存里放「问过了、不是会员」也要能放 null */
private class VipBox(val v: VipInfo?)

private class Cell(val k: String, val v: String, val unit: String = "", val onClick: (() -> Unit)? = null)

/** 资料格子：手机一行三格，宽屏一行放下 */
@Composable private fun CellGrid(cells: List<Cell>) {
    val p = c
    val per = if (Screen.wide) cells.size.coerceAtLeast(1) else cells.size.coerceIn(1, 3)
    Column(Modifier.padding(top = 16.dp)) {
        cells.chunked(per).forEachIndexed { r, row ->
            Row(Modifier.fillMaxWidth()) {
                for (i in 0 until per) {
                    val cell = row.getOrNull(i)
                    val left = i > 0
                    Column(
                        Modifier.weight(1f).drawBehind {
                            if (cell == null) return@drawBehind
                            val col = p.l2
                            drawRect(col, size = androidx.compose.ui.geometry.Size(size.width, 1.dp.toPx()))
                            if (left) drawRect(col, size = androidx.compose.ui.geometry.Size(1.dp.toPx(), size.height))
                        }.then(if (cell?.onClick != null) Modifier.press(onClick = cell.onClick) else Modifier)
                            .padding(start = if (left) 14.dp else 0.dp, top = 12.dp, bottom = if (r == (cells.size - 1) / per) 4.dp else 12.dp),
                    ) {
                        if (cell != null) {
                            Row(Modifier.height(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                T(tr(cell.k), 11, p.s, mono = true, ls = .08f, lines = 1)
                                if (cell.onClick != null) { Spacer(Modifier.width(2.dp)); NIcon(NIcons.chevronRight, 12.dp, p.s) }
                            }
                            // 数字用等宽字体、单位用正文字体，按基线对齐；行高固定，格子一样高
                            Row(Modifier.height(30.dp), verticalAlignment = Alignment.Bottom) {
                                T(cell.v, 20, mono = true, lines = 1, lh = 1.2f, modifier = Modifier.alignByBaseline())
                                if (cell.unit.isNotEmpty()) { Spacer(Modifier.width(4.dp)); T(tr(cell.unit), 13, p.s, lines = 1, lh = 1.2f, modifier = Modifier.alignByBaseline()) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun ProfileFace(url: String?) {
    val p = c
    Box(Modifier.size(72.dp).background(p.p).nb(1.dp, p.k), contentAlignment = Alignment.Center) {
        T(tr("猫"), 28, Color.White, 900)
        if (url != null) AsyncImage(img(url, 192), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
    }
}
