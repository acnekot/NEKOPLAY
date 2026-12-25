package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp

/**
 * 外观主题：一套主题同时决定配色、主页布局、底栏、迷你播放条、交互方式和对应的播放页样式。
 * 0 NEKOPLAY（默认：原来的主页，播放页经典 / 封面沉浸）/ 1 唱片 / 2 Spotify / 3 YT Music / 4 像素（NEKOPLAY 的底子，大图边缘用像素点消失）。
 * 存的是下标，新主题只往后加。
 * 播放页样式仍可以在 设置 → 布局 单独改；选主题时会换成这套主题配的播放页。
 */
object AppTheme {
    val NAMES = listOf("NEKOPLAY", "唱片", "Spotify", "YT Music", "像素")
    /** 每套主题配的播放页样式（PlayerLayout.STYLES 的下标） */
    private val PLAYER = intArrayOf(0, 2, 4, 3, 0)
    var id by mutableIntStateOf(0)
    val disc get() = id == 1
    val spotify get() = id == 2
    val ytm get() = id == 3
    /** 主页封面铺成头图、横幅下缘，都用像素点消失进底色（见 PixelFade）；其余和 NEKOPLAY 一样 */
    val pixel get() = id == 4
    /** 用 NEKOPLAY 播放页的主题：经典和封面沉浸都算配套，来回换主题时不动用户选的那个 */
    private val nekoPlayer get() = id == 0 || pixel
    /** 主页、底栏、迷你条、顶栏整套换掉的主题 */
    val custom get() = spotify || ytm
    /** 底栏有第三个标签：Spotify 是「搜索」，YT Music 是「探索」 */
    val thirdTab get() = custom

    fun playerFor(theme: Int) = PLAYER[theme.coerceIn(0, PLAYER.lastIndex)]

    /**
     * 读设置。没存过主题的老用户按旧设置推出来：用着 YT Music 皮肤的进 YT Music 主题（皮肤卸掉，配色由主题给），
     * 迷你条用唱片布局的进唱片主题，其余是 NEKOPLAY；原来选的播放页样式保留不动
     */
    fun load() {
        val pr = Plat.prefs("ui")
        val saved = pr.getInt("app_theme", -1)
        id = if (saved in NAMES.indices) saved else migrate().also { pr.edit().putInt("app_theme", it).apply() }
        if (LayoutTheme.disc != disc) LayoutTheme.set(if (disc) 1 else 0)
    }

    internal fun migrate(): Int = when {
        SkinStore.activeId == "skin_ytmusic" -> { SkinStore.select(""); 3 }
        LayoutTheme.disc -> 1
        else -> 0
    }

    fun set(v: Int) {
        id = v.coerceIn(0, NAMES.lastIndex)
        Plat.prefs("ui").edit().putInt("app_theme", id).apply()
        LayoutTheme.set(if (disc) 1 else 0)
        // NEKOPLAY、像素主题下原来选的封面沉浸留着，其它主题换成配套的播放页
        if (!(nekoPlayer && PlayerLayout.cover)) PlayerLayout.setStyle(playerFor(id))
        // Spotify / YT Music 自带配色和形状，完整皮肤会把它们盖掉，选主题时卸掉
        if (custom && SkinStore.activeId.isNotEmpty()) SkinStore.select("")
    }

    /** 播放页没在用主题配的样式（用户在布局里单独换过） */
    val playerFollows get() = PlayerLayout.style == playerFor(id) || (nekoPlayer && PlayerLayout.cover)

    /** 主题自带的配色；NEKOPLAY 和唱片用原来的配色返回 null */
    fun pal(dark: Boolean): Pal? = palOf(id, dark)
    fun palOf(theme: Int, dark: Boolean): Pal? = when (theme) {
        2 -> if (dark) SP_DARK else SP_LIGHT
        3 -> if (dark) YT_DARK else YT_LIGHT
        else -> null
    }

    private fun mk(t: ThemePack): Pal = t.toPal().let { p -> p.copy(ph = p.sheet, pop = p.sheet, hl = Color.White.copy(alpha = if (t.dark) .06f else .4f)) }
    private val SP_DARK by lazy { mk(ThemePack("app_sp_d", "Spotify", dark = true, page = "#121212", sheet = "#242424", bar = "#121212", accent = "#1ED760", ink = "#FFFFFF", muted = "#B3B3B3")) }
    private val SP_LIGHT by lazy { mk(ThemePack("app_sp_l", "Spotify", dark = false, page = "#FFFFFF", sheet = "#EFEFEF", bar = "#FFFFFF", accent = "#13893E", ink = "#121212", muted = "#6A6A6A")) }
    private val YT_DARK by lazy { mk(ThemePack("app_yt_d", "YT Music", dark = true, page = "#030303", sheet = "#212121", bar = "#0F0F0F", accent = "#FF1F4B", ink = "#FFFFFF", muted = "#AAAAAA")) }
    private val YT_LIGHT by lazy { mk(ThemePack("app_yt_l", "YT Music", dark = false, page = "#FFFFFF", sheet = "#F2F2F2", bar = "#FFFFFF", accent = "#D9002B", ink = "#0F0F0F", muted = "#606060")) }
}

/** 设置页 / 向导里选主题的卡片：每张卡画一个缩小的主页轮廓，点一下整套换掉 */
@Composable fun AppThemePicker() {
    val p = c
    LazyRow(Modifier.fillMaxWidth().layoutNoPad(18.dp), contentPadding = PaddingValues(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        itemsIndexed(AppTheme.NAMES) { i, name ->
            val on = AppTheme.id == i
            Column(Modifier.width(104.dp).press(.96f) { if (!on) AppTheme.set(i) }, horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(104.dp, 150.dp).clip(RoundedCornerShape(10.dp)).border(if (on) 2.dp else 1.dp, if (on) p.p else p.l2, RoundedCornerShape(10.dp))) { ThemeThumb(i, p.dark) }
                Spacer(Modifier.height(6.dp))
                T((if (on) "✓ " else "") + tr(name), 13, if (on) p.p else p.k, 700, lines = 1)
            }
        }
    }
}

/** 主题缩略图：用色块画出这套主题的主页结构 */
@Composable private fun ThemeThumb(i: Int, dark: Boolean) {
    val pal = AppTheme.palOf(i, dark) ?: if (dark) Dark else Light
    val bg = pal.page; val card = pal.sheet; val ink = pal.k.copy(alpha = .75f); val dim = pal.k.copy(alpha = .22f)
    Column(Modifier.fillMaxSize().background(bg).padding(7.dp)) {
        when (i) {
            2 -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(9.dp).clip(CircleShape).background(pal.p)); Spacer(Modifier.width(4.dp))
                    Box(Modifier.size(16.dp, 7.dp).clip(RoundedCornerShape(4.dp)).background(pal.p)); Spacer(Modifier.width(3.dp))
                    Box(Modifier.size(16.dp, 7.dp).clip(RoundedCornerShape(4.dp)).background(card))
                }
                Spacer(Modifier.height(5.dp))
                repeat(3) { Row { repeat(2) { Box(Modifier.weight(1f).height(10.dp).padding(1.dp).background(card)) } } }
                Spacer(Modifier.height(5.dp)); Box(Modifier.size(36.dp, 5.dp).background(ink)); Spacer(Modifier.height(3.dp))
                Row { repeat(3) { Box(Modifier.size(24.dp).padding(end = 3.dp).background(dim)) } }
                Spacer(Modifier.weight(1f))
                Box(Modifier.fillMaxWidth().height(11.dp).clip(RoundedCornerShape(3.dp)).background(card))
            }
            3 -> {
                Box(Modifier.size(30.dp, 5.dp).background(ink)); Spacer(Modifier.height(5.dp))
                Row { repeat(3) { Box(Modifier.size(20.dp, 7.dp).padding(end = 3.dp).clip(RoundedCornerShape(3.dp)).background(card)) } }
                Spacer(Modifier.height(5.dp))
                repeat(4) {
                    Row(Modifier.padding(bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(9.dp).background(dim)); Spacer(Modifier.width(4.dp)); Box(Modifier.size(34.dp, 4.dp).background(ink))
                    }
                }
                Row { repeat(3) { Box(Modifier.size(24.dp).padding(end = 3.dp).background(dim)) } }
                Spacer(Modifier.weight(1f))
                Box(Modifier.fillMaxWidth().height(1.dp).background(pal.k)); Box(Modifier.fillMaxWidth().height(10.dp).background(card))
            }
            4 -> {
                Box(Modifier.fillMaxWidth().height(62.dp).pixelFade(PixelFade.Edges(down = .7f), bg) { _, v, _, _, _ -> lerp(pal.p, pal.k, v * .45f).toArgb() }
                    .background(Brush.verticalGradient(listOf(pal.p, lerp(pal.p, pal.k, .45f)))))
                Box(Modifier.size(44.dp, 6.dp).background(ink)); Spacer(Modifier.height(4.dp)); Box(Modifier.size(28.dp, 4.dp).background(dim))
                Spacer(Modifier.height(6.dp)); Box(Modifier.fillMaxWidth().height(8.dp).background(pal.p))
                Spacer(Modifier.weight(1f))
                Row(Modifier.fillMaxWidth().height(12.dp)) {
                    Box(Modifier.weight(1f).fillMaxHeight().background(pal.p)); Box(Modifier.weight(1f).fillMaxHeight().background(card))
                }
            }
            else -> {
                Box(Modifier.size(40.dp, 6.dp).background(ink)); Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Box(Modifier.size(30.dp).background(if (i == 1) Color.Black else dim, if (i == 1) CircleShape else RoundedCornerShape(0.dp)))
                    Spacer(Modifier.width(4.dp)); Column { Box(Modifier.size(40.dp, 5.dp).background(ink)); Spacer(Modifier.height(3.dp)); Box(Modifier.size(28.dp, 4.dp).background(dim)) }
                }
                Spacer(Modifier.height(6.dp)); Box(Modifier.fillMaxWidth().height(8.dp).background(pal.p))
                Spacer(Modifier.height(6.dp)); repeat(3) { Box(Modifier.fillMaxWidth().height(5.dp).padding(bottom = 2.dp).background(dim)) }
                Spacer(Modifier.weight(1f))
                Row(Modifier.fillMaxWidth().height(12.dp)) {
                    Box(Modifier.weight(1f).fillMaxHeight().background(if (i == 1) card else pal.p))
                    Box(Modifier.weight(1f).fillMaxHeight().background(card))
                }
            }
        }
    }
}

/** 设置 → 外观 → 字体：Inter / 系统字体 / 导入的字体，下面是导入和恢复默认 */
@Composable fun FontSettings() {
    val nav = LocalNav.current
    val pick = Plat.impl.filePicker { bytes -> nav.toast = tr(CustomFont.import(bytes) ?: "已换成导入的字体") }
    val custom = CustomFont.family != null
    val opts = listOfNotNull("Inter", tr("系统字体"), if (custom) CustomFont.name.ifEmpty { tr("导入的字体") } else null)
    val sel = when (Typo.sans) { 1 -> 0; 0 -> 1; else -> if (custom) 2 else 0 }
    SetLine("字体", "") {
        ChipRow(opts, sel) { Typo.set(when (it) { 0 -> 1; 1 -> 0; else -> 2 }) }
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (pick != null) SmallBtn("导入字体文件") { pick() }
            if (custom) SmallBtn("恢复默认字体") { CustomFont.clear(); nav.toast = tr("已恢复默认字体") }
        }
    }
}
