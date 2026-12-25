package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 自定义背景总开关（背景色和背景图片一起）：关掉回到主题默认背景，设过的颜色和图片都留着 */
object CustomBg {
    var on by mutableStateOf(true)
    fun load() { on = Plat.prefs("ui").getBoolean("custom_bg_on", true) }
    fun set(v: Boolean) { on = v; Plat.prefs("ui").edit().putBoolean("custom_bg_on", v).apply() }
}

/**
 * 全局背景色：深色、浅色模式各存一个底色（null = 用默认配色）。
 * 在配色这一层换掉页面、栏位、卡片、弹窗、占位块，所以所有页面和各播放页样式都跟着变；
 * 封面取色的背景（封面沉浸、YT Music 播放页、评论区封面主色）照旧，开着动态取色时以莫奈为准。
 */
object BgColor {
    var light by mutableStateOf<Int?>(null)
    var dark by mutableStateOf<Int?>(null)

    val LIGHT_PRESETS = listOf("#FFFFFF", "#F5F5F7", "#F3EFE6", "#F6E9EE", "#E4ECE0", "#E8EBF5", "#FFF4D6")
    val DARK_PRESETS = listOf("#000000", "#141416", "#11141C", "#1F242B", "#171624", "#181C18", "#20171B")

    fun of(dark: Boolean): Int? = if (dark) this.dark else light
    /** 实际生效的底色：自定义背景总开关关着时不用（存的值留着，打开就回来） */
    fun active(dark: Boolean): Int? = if (CustomBg.on) of(dark) else null

    fun load() {
        CustomBg.load()
        val kv = Plat.prefs("ui")
        light = parse(kv.getString("bgLight", "") ?: "")
        dark = parse(kv.getString("bgDark", "") ?: "")
    }

    /** 改某个模式的底色；null = 恢复默认。立刻生效；拖滑条时 [persist] = false，松手再存 */
    fun set(forDark: Boolean, argb: Int?, persist: Boolean = true) {
        if (forDark) dark = argb else light = argb
        if (persist) save()
    }

    fun save() { Plat.prefs("ui").edit().putString("bgLight", light?.let(::hex) ?: "").putString("bgDark", dark?.let(::hex) ?: "").apply() }

    fun reset() { set(false, null); set(true, null) }

    /** 当前配色按对应模式的自定义底色改写；没设就原样返回 */
    fun apply(base: Pal): Pal = active(base.dark)?.let { derive(base, it) } ?: base

    /**
     * 纯计算：一个底色 → 页面、栏位、卡片、弹窗、占位块。
     * 每一层和页面的亮度差照搬当前配色（默认配色、主题、皮肤各有各的层次，比如 YT Music 的卡片比页面亮），色相和彩度跟底色走。
     * 底色太亮或太暗、亮度差放不下时按比例压进剩下的空间；实在没空间（接近纯白、纯黑）就反过来，层次还在
     */
    fun derive(base: Pal, argb: Int): Pal {
        val (l, ch, h) = ColorPick.lch(argb)
        val page = Color(argb or (0xFF shl 24))
        val l0 = lum(base.page)
        val layers = listOf(base.bar, base.sheet, base.pop, base.ph)
        val ds = layers.map { lum(it) - l0 }
        val up = ds.maxOf { it }.coerceAtLeast(0.0); val down = -ds.minOf { it }.coerceAtMost(0.0)
        fun fit(d: Double): Double {
            val (need, room) = if (d > 0) up to .995 - l else down to l
            val t = when {
                need <= room -> l + d
                room >= .02 -> l + d * room / need
                else -> l - d
            }
            // OKLab 在很暗的地方亮度差显示不出来（L 0.05 和纯黑在屏幕上是同一个色），纯黑、近黑底上比页面亮的层至少提到 L 0.18 往上
            return if (t > l && t < .18) .18 + (t - l) else t
        }
        fun layer(c: Color, d: Double): Color = if (c == base.page) page else Color(ColorPick.fromLch(fit(d).coerceIn(0.0, 1.0), ch, h))
        return base.copy(
            page = page, bar = layer(base.bar, ds[0]), sheet = layer(base.sheet, ds[1]), pop = layer(base.pop, ds[2]), ph = layer(base.ph, ds[3]),
            tagFg = if (base.tagFg == base.page) page else base.tagFg,
        )
    }

    private fun lum(c: Color): Double = ColorPick.lch(argb(c)).first

    /** 文字看不看得清：浅色模式用深色字，底色要够亮；深色模式用浅色字，底色要够暗 */
    fun readable(forDark: Boolean, argb: Int): Boolean = ColorPick.lch(argb).first.let { if (forDark) it <= .5 else it >= .62 }

    fun hex(argb: Int): String = "#" + (argb and 0xFFFFFF).toString(16).padStart(6, '0').uppercase()

    fun parse(s: String): Int? {
        val d = s.trim().removePrefix("#")
        if (d.length != 6 && d.length != 8) return null
        val v = d.toLongOrNull(16) ?: return null
        // 背景不要透明度：8 位的只取后 6 位颜色
        return (0xFF shl 24) or (v and 0xFFFFFFL).toInt()
    }

    /** HSL（色相 0~360、饱和度 0~1、亮度 0~1），给设置里的三根滑条用 */
    fun hsl(argb: Int): Triple<Float, Float, Float> {
        val (hh, s) = Monet.hueSat(argb)
        val r = argb shr 16 and 255; val g = argb shr 8 and 255; val b = argb and 255
        return Triple(hh, s, (maxOf(r, g, b) + minOf(r, g, b)) / 510f)
    }

    fun fromHsl(h: Float, s: Float, l: Float): Int = argb(Monet.hsl(h, s, l))

    /** 默认配色的页面底色（滑条从这里起步，色块预览也用它） */
    fun defaultOf(forDark: Boolean): Int = argb((if (forDark) Dark else Light).page)

    private fun argb(c: Color): Int =
        (0xFF shl 24) or ((c.red * 255 + .5f).toInt() shl 16) or ((c.green * 255 + .5f).toInt() shl 8) or (c.blue * 255 + .5f).toInt()
}

/** 现在用的是深色还是浅色底（皮肤自带配色时按皮肤的） */
@Composable internal fun nowDarkBase(): Boolean {
    val sysDark = isSystemInDarkTheme()
    return SkinStore.activePal()?.dark ?: when (ThemePref.mode) { 1 -> false; 2 -> true; else -> sysDark }
}

/** 设置 → 外观 → 背景色 里面：深色、浅色背景色。先选要改哪个模式，再点预设、拖滑条或输 Hex */
@Composable fun BgColorSettings() {
    val p = c
    val nowDark = nowDarkBase()
    var editDark by remember { mutableStateOf(nowDark) }
    LaunchedEffect(nowDark) { editDark = nowDark }
    val cur = BgColor.of(editDark)
    SetLine("背景色", "深色和浅色模式各用一个底色，所有页面和播放页都跟着变；开着动态取色时以莫奈为准") {
        ChipRow(listOf("浅色", "深色"), if (editDark) 1 else 0) { editDark = it == 1 }
        if (editDark != nowDark) {
            T(tr(if (editDark) "现在是浅色模式，切到深色后能看到效果" else "现在是深色模式，切到浅色后能看到效果"), 13, p.s, lines = 2, modifier = Modifier.padding(top = 8.dp))
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChipBtn("默认", cur == null) { BgColor.set(editDark, null) }
            (if (editDark) BgColor.DARK_PRESETS else BgColor.LIGHT_PRESETS).forEach { hx ->
                val v = BgColor.parse(hx)!!
                val sel = cur == v
                Box(Modifier.size(26.dp).press { BgColor.set(editDark, v) }.background(Color(v)).border(if (sel) 2.dp else 1.dp, if (sel) p.p else p.l2))
            }
        }
        BgColorSliders(editDark, cur)
        BgHexRow(editDark, cur)
        if (cur != null && !BgColor.readable(editDark, cur)) {
            T(tr(if (editDark) "这个颜色偏亮，深色模式的浅色文字可能看不清" else "这个颜色偏暗，浅色模式的深色文字可能看不清"), 13, p.bad, lines = 2, modifier = Modifier.padding(top = 8.dp))
        }
        if (BgColor.light != null || BgColor.dark != null) {
            Row(Modifier.padding(top = 10.dp)) { SmallBtn("恢复默认背景色") { BgColor.reset() } }
        }
    }
}

/** 色相、饱和度、亮度三根滑条；从默认开始拖时以默认底色为起点 */
@Composable private fun BgColorSliders(editDark: Boolean, cur: Int?) {
    val start = cur ?: BgColor.defaultOf(editDark)
    var hsl by remember(editDark) { mutableStateOf(BgColor.hsl(start)) }
    // 外面改了颜色（点预设、输 Hex、恢复默认）就同步；自己拖出来的颜色不回写，免得灰色时色相跳回 0
    LaunchedEffect(start) { if (BgColor.fromHsl(hsl.first, hsl.second, hsl.third) != start) hsl = BgColor.hsl(start) }
    fun push(h: Float = hsl.first, s: Float = hsl.second, l: Float = hsl.third) {
        hsl = Triple(h, s, l)
        BgColor.set(editDark, BgColor.fromHsl(h, s, l), persist = false)
    }
    Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SliderLine("色相", hsl.first, 0f..360f, "${hsl.first.toInt()}°") { push(h = it) }
        SliderLine("饱和度", hsl.second, 0f..1f, "${(hsl.second * 100).toInt()}%") { push(s = it) }
        SliderLine("亮度", hsl.third, 0f..1f, "${(hsl.third * 100).toInt()}%") { push(l = it) }
    }
}

@Composable private fun SliderLine(label: String, v: Float, range: ClosedFloatingPointRange<Float>, text: String, on: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        T(tr(label), 14, modifier = Modifier.width(80.dp))
        Box(Modifier.weight(1f)) { NSlider(v, range, onDone = { BgColor.save() }, onChange = on) }
        Spacer(Modifier.width(10.dp)); T(text, 13, c.s, mono = true, modifier = Modifier.width(44.dp))
    }
}

@Composable private fun BgHexRow(editDark: Boolean, cur: Int?) {
    val p = c
    var text by remember(editDark) { mutableStateOf(cur?.let(BgColor::hex) ?: "") }
    LaunchedEffect(cur) { if (BgColor.parse(text) != cur) text = cur?.let(BgColor::hex) ?: "" }
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        T("HEX", 11, p.s, 700, mono = true)
        Spacer(Modifier.width(8.dp))
        Box(Modifier.width(140.dp).height(32.dp).nbf(1.dp, p.l2).padding(horizontal = 8.dp), contentAlignment = Alignment.CenterStart) {
            BasicTextField(
                text,
                { v ->
                    text = v.take(9)
                    val d = text.trim().removePrefix("#")
                    when {
                        d.isEmpty() -> BgColor.set(editDark, null)
                        d.length == 6 || d.length == 8 -> BgColor.parse(text)?.let { BgColor.set(editDark, it) }
                    }
                },
                Modifier.fillMaxWidth(),
                singleLine = true,
                textStyle = TextStyle(color = p.k, fontSize = 13.sp, fontFamily = Mono),
                cursorBrush = SolidColor(p.p),
            )
            if (text.isEmpty()) T(tr("默认"), 13, p.s, mono = true)
        }
        Spacer(Modifier.width(10.dp))
        Box(Modifier.size(26.dp).background(Color(cur ?: BgColor.defaultOf(editDark))).border(1.dp, p.l2))
    }
}
