package cc.catsuki.nekoplay

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * 装扮自带的画，全部用代码画：不带图片素材，横竖屏各按自己的比例排，不用裁。
 * 坐标按「竖屏宽 412 / 横屏高 800」写，出图时整体缩放
 */
internal object OutfitArt {
    /** [calm]：放在文字后面用的一版。月亮、太阳、灯塔收淡，不然亮的一小块会逼着整行压很厚的底色，画就看不见了 */
    fun render(id: String, w: Int, h: Int, dark: Boolean, calm: Boolean = false): ImageBitmap {
        val out = ImageBitmap(w, h)
        val u = if (w > h) h / 800f else w / 412f
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(out), Size(w.toFloat(), h.toFloat())) {
            scale(u, u, Offset.Zero) { paint(id, w / u, h / u, dark, calm) }
        }
        return out
    }

    private fun DrawScope.paint(id: String, w: Float, h: Float, dark: Boolean, calm: Boolean) = when (id) {
        "night" -> night(w, h, dark, calm)
        "sunset" -> sunset(w, h, dark, calm)
        "pine" -> pines(w, h, dark, calm)
        else -> plain(w, h, dark)
    }

    private fun hex(v: Long) = Color(0xFF000000 or v)

    // ---------- 夜航：月亮、星星、灯塔、海浪 ----------
    private fun DrawScope.night(w: Float, h: Float, dark: Boolean, calm: Boolean) {
        val r = Random(7)
        if (dark) sky(w, h, 0f to hex(0x0F1824), .3f to hex(0x26384B), .58f to hex(0x556B80), .72f to hex(0x5E7488), 1f to hex(0x1B2A3A))
        else sky(w, h, 0f to hex(0x8FA9BC), .32f to hex(0xBCCFD9), .62f to hex(0xDCE6E9), 1f to hex(0xA9BFCB))
        if (dark) {
            repeat((70 * w / 412).toInt()) { drawCircle(hex(0xE8F0F8), .4f + r.nextFloat() * .9f, Offset(r.nextFloat() * w, r.nextFloat() * h * .42f), .2f + r.nextFloat() * .55f) }
            listOf(Triple(.12f, .1f, 7f), Triple(.4f, .07f, 5f), Triple(.9f, .33f, 6f), Triple(.27f, .23f, 4.5f), Triple(.56f, .27f, 4f))
                .forEach { (x, y, s) -> star(w * x, h * y, s, hex(0xEAF2FA).copy(alpha = .8f)) }
        }
        val moon = Offset(w * .72f, h * .17f)
        glow(moon, 150f, if (dark) hex(0xDCE9F5).copy(alpha = if (calm) .22f else .38f) else Color.White.copy(alpha = .7f))
        drawCircle(if (dark) hex(0xE6EDF3) else Color.White, 37f, moon, if (calm && dark) .16f else 1f)
        if (dark && !calm) listOf(Triple(-10f, -8f, 7f), Triple(12f, 4f, 5f), Triple(-2f, 14f, 4f), Triple(9f, -15f, 3f))
            .forEach { (dx, dy, s) -> drawCircle(hex(0xC3CFDA), s, moon + Offset(dx, dy), .7f) }
        val mist = if (dark) hex(0x9DB2C5) else Color.White
        cloud(w * .2f, h * .27f, 34f, mist, if (dark) .13f else .5f)
        cloud(w * .88f, h * .24f, 26f, mist, if (dark) .16f else .55f)
        cloud(w * .55f, h * .4f, 44f, mist, if (dark) .09f else .4f)
        ridge(w, h, h * .62f, 20f, 3, (if (dark) hex(0x465C70) else hex(0xA7BAC6)).copy(alpha = .8f), .3f)
        fog(w, h * .52f, h * .2f, (if (dark) hex(0xA9BCCB) else Color.White).copy(alpha = .35f))
        val lx = w * (if (w > h) .2f else .17f); val ly = h * .8f
        drawPath(Path().apply {
            moveTo(-20f, h * .86f); lineTo(lx - 60, ly + 6); quadraticTo(lx, ly - 22, lx + 56, ly + 10); lineTo(lx + 130, h * .87f); close()
        }, if (dark) hex(0x1C2A38) else hex(0x6F8798))
        if (calm) glow(Offset(lx, ly - 130), 90f, hex(0xF4E3B4).copy(alpha = if (dark) .16f else .3f))
        else if (dark) lighthouse(lx, ly - 4, 42f, hex(0xD7DFE6), hex(0x30455A), hex(0xF4E3B4), true)
        else lighthouse(lx, ly - 4, 42f, Color.White, hex(0x7D95A6), hex(0xFFF6DC), false)
        val sea = if (dark) listOf(0x34495CL, 0x2A3D50L, 0x203142L, 0x172533L) else listOf(0x93ABB9L, 0x85A0B0L, 0x7793A5L, 0x6A8799L)
        sea.forEachIndexed { i, v -> wave(w, h, h * (.835f + i * .042f), 9f - i, 58f + i * 14, hex(v), -(i * 23 % 40).toFloat()) }
        listOf(Triple(.62f, .33f, 8f), Triple(.7f, .3f, 6f), Triple(.48f, .35f, 6f)).forEach { (x, y, s) -> bird(w * x, h * y, s, (if (dark) hex(0xDDE7F0) else hex(0x55707F)).copy(alpha = .75f)) }
    }

    // ---------- 晚霞：落日、远山、归鸟 ----------
    private fun DrawScope.sunset(w: Float, h: Float, dark: Boolean, calm: Boolean) {
        val r = Random(11)
        if (dark) sky(w, h, 0f to hex(0x2B1D2A), .3f to hex(0x5A3543), .52f to hex(0xA8605A), .62f to hex(0xC98667), 1f to hex(0x241820))
        else sky(w, h, 0f to hex(0xE3C4B4), .35f to hex(0xF0DCCB), .7f to hex(0xF5E9DD), 1f to hex(0xD9B7A4))
        val sun = Offset(w * .5f, h * .36f)
        glow(sun, 210f, hex(0xF5C79A).copy(alpha = if (calm && dark) .25f else .55f)); drawCircle(if (dark) hex(0xF3CDA2) else hex(0xE8A884), 58f, sun, if (calm) .35f else 1f)
        if (!calm) repeat(4) { i -> drawRect((if (dark) hex(0xA8605A) else hex(0xF0DCCB)).copy(alpha = .85f), Offset(sun.x - 70, sun.y + 14 + i * 11), Size(140f, 2.6f + i * 1.1f)) }
        listOf(.14f to .18f, .2f to .14f, .27f to .2f).forEach { (y, a) -> cloud(w * (y * 7 % 1f), h * y, 30f, if (dark) hex(0xE3A48C) else Color.White, if (dark) a else a * 2.4f) }
        val hill = if (dark) listOf(0x8E5558L, 0x70434EL, 0x523344L, 0x392536L, 0x221722L) else listOf(0xE0B9A6L, 0xD2A28FL, 0xC08B7CL, 0xAB7669L, 0x94635AL)
        listOf(.5f, .58f, .67f, .76f, .86f).forEachIndexed { i, b -> ridge(w, h, h * b, 30f - i * 2, 11 + i * 5, hex(hill[i]), .6f) }
        listOf(Triple(.24f, .2f, 9f), Triple(.31f, .18f, 7f), Triple(.36f, .215f, 6f), Triple(.78f, .24f, 8f))
            .forEach { (x, y, s) -> bird(w * x, h * y, s, (if (dark) hex(0xF0D2BE) else hex(0x8A5A50)).copy(alpha = .85f)) }
        repeat((26 * w / 412).toInt()) {
            val x = r.nextFloat() * w
            drawLine(if (dark) hex(0x150E16) else hex(0x7C5049), Offset(x, h), Offset(x + r.nextFloat() * 16 - 8, h - 14 - r.nextFloat() * 32), 1.6f)
        }
    }

    // ---------- 松雾：一层层松林和雾 ----------
    private fun DrawScope.pines(w: Float, h: Float, dark: Boolean, calm: Boolean) {
        val r = Random(5)
        if (dark) sky(w, h, 0f to hex(0x111A18), .35f to hex(0x2C403A), .6f to hex(0x5C746A), 1f to hex(0x101816))
        else sky(w, h, 0f to hex(0xC3CFC4), .4f to hex(0xDCE4DA), 1f to hex(0xA8B9AB))
        val sun = Offset(w * .3f, h * .2f)
        glow(sun, 170f, hex(0xE4EFE2).copy(alpha = if (!dark) .8f else if (calm) .2f else .4f)); drawCircle(if (dark) hex(0xDDE8DC) else Color.White, 30f, sun, if (calm && dark) .14f else .9f)
        val tint = if (dark) listOf(0x6B8379L, 0x4C635AL, 0x2F443CL, 0x182420L) else listOf(0xB7C6BAL, 0xA0B3A5L, 0x869C8DL, 0x6C8475L)
        val base = listOf(.5f, .6f, .72f, .9f); val count = listOf(26, 20, 15, 10); val tall = listOf(52f, 78f, 112f, 160f)
        for (i in 0..3) {
            val m = (count[i] * w / 412).toInt(); val col = hex(tint[i])
            repeat(m) { j -> pine((j + .5f) * w / m + r.nextFloat() * 20 - 10, h * base[i] + r.nextFloat() * 24 - 10, tall[i] * (.75f + r.nextFloat() * .45f), col) }
            drawRect(col, Offset(0f, h * base[i] - tall[i] * .2f), Size(w, h))
            fog(w, h * base[i] - 20, 120f, (if (dark) hex(0xC9D8CC) else Color.White).copy(alpha = .26f))
        }
    }

    // ---------- 素色：只有一层很淡的光 ----------
    private fun DrawScope.plain(w: Float, h: Float, dark: Boolean) {
        if (dark) sky(w, h, 0f to hex(0x22303F), .5f to hex(0x1B2733), 1f to hex(0x17212B)) else sky(w, h, 0f to hex(0xCFDCE6), .5f to hex(0xE3EBF0), 1f to hex(0xD5E0E8))
        glow(Offset(w * .85f, h * .05f), 260f, (if (dark) hex(0x5D86B5) else Color.White).copy(alpha = .35f))
    }

    // ---------- 零件 ----------
    private fun DrawScope.sky(w: Float, h: Float, vararg stops: Pair<Float, Color>) = drawRect(Brush.verticalGradient(*stops, startY = 0f, endY = h), size = Size(w, h))
    private fun DrawScope.glow(at: Offset, r: Float, col: Color) = drawCircle(Brush.radialGradient(listOf(col, col.copy(alpha = 0f)), at, r), r, at)
    private fun DrawScope.fog(w: Float, y: Float, hh: Float, col: Color) {
        val clear = col.copy(alpha = 0f)
        drawRect(Brush.verticalGradient(listOf(clear, col, clear), y, y + hh), Offset(0f, y), Size(w, hh))
    }

    private fun DrawScope.ridge(w: Float, h: Float, base: Float, amp: Float, seed: Int, col: Color, rough: Float) {
        val r = Random(seed); val ph = List(4) { r.nextFloat() * 6.28f to .6f + r.nextFloat() * .8f }
        val p = Path().apply { moveTo(0f, h) }
        var x = 0f
        while (x <= w + 4) {
            val t = x / 412f
            fun s(i: Int, f: Float) = sin(t * f * ph[i].second + ph[i].first)
            p.lineTo(x, base + amp * (s(0, 2.1f) * .55f + s(1, 4.7f) * .28f + rough * (s(2, 11f) * .1f + s(3, 23f) * .05f)))
            x += 4f
        }
        p.lineTo(w + 5, h); p.close(); drawPath(p, col)
    }

    private fun DrawScope.wave(w: Float, h: Float, y: Float, amp: Float, len: Float, col: Color, shift: Float) {
        val p = Path().apply { moveTo(-10f, h); lineTo(-10f, y) }
        var x = -10f; var k = 0
        while (x < w + 60) { p.quadraticTo(x + len / 2, y - amp * (if (k % 2 == 0) 1f else -.55f), x + len, y); x += len; k++ }
        p.lineTo(w + 60, h); p.close(); translate(shift) { drawPath(p, col) }
    }

    /** 几个圆叠成一朵云：先合在一层里再整体透明，叠着的地方不会变深 */
    private fun DrawScope.cloud(x: Float, y: Float, s: Float, col: Color, a: Float) {
        val cv = drawContext.canvas
        cv.saveLayer(Rect(x - 3 * s, y - 2 * s, x + 3 * s, y + 2 * s), Paint().apply { alpha = a })
        listOf(Triple(-1.6f, .12f, .42f), Triple(-.9f, -.1f, .62f), Triple(0f, -.25f, .8f), Triple(.95f, -.05f, .6f), Triple(1.6f, .15f, .4f))
            .forEach { (dx, dy, r) -> drawCircle(col, r * s, Offset(x + dx * s, y + dy * s)) }
        drawRect(col, Offset(x - 1.8f * s, y + .1f * s), Size(3.6f * s, .45f * s))
        cv.restore()
    }

    private fun DrawScope.star(x: Float, y: Float, r: Float, col: Color) {
        val p = Path()
        for (i in 0 until 8) {
            val q = if (i % 2 == 0) r else r * .22f; val a = (i * PI / 4).toFloat()
            if (i == 0) p.moveTo(x + sin(a) * q, y - cos(a) * q) else p.lineTo(x + sin(a) * q, y - cos(a) * q)
        }
        p.close(); drawPath(p, col)
    }

    private fun DrawScope.bird(x: Float, y: Float, s: Float, col: Color) = drawPath(Path().apply {
        moveTo(x - s, y - s * .25f); quadraticTo(x - s * .45f, y - s * .6f, x, y); quadraticTo(x + s * .45f, y - s * .6f, x + s, y - s * .25f)
    }, col, style = Stroke(1.6f))

    private fun DrawScope.pine(x: Float, y: Float, s: Float, col: Color) {
        drawRect(col, Offset(x - s * .04f, y - s * .2f), Size(s * .08f, s * .25f))
        for (i in 0 until 5) {
            val k = 1 - i * .17f; val yy = y - s * .12f - i * s * .2f
            drawPath(Path().apply {
                moveTo(x - s * .34f * k, yy); lineTo(x, yy - s * .36f); lineTo(x + s * .34f * k, yy); quadraticTo(x, yy - s * .07f, x - s * .34f * k, yy); close()
            }, col)
        }
    }

    private fun DrawScope.lighthouse(x: Float, y: Float, s: Float, body: Color, trim: Color, lamp: Color, beam: Boolean) {
        val ly = y - s * 3.02f
        if (beam) listOf(Triple(-1f, .44f, 420f), Triple(1f, .29f, 300f)).forEach { (d, a, len) ->
            val p = Path().apply { moveTo(x, ly); lineTo(x + d * len, ly - len * .32f); lineTo(x + d * len, ly - len * .02f); close() }
            val from = lamp.copy(alpha = a); val to = lamp.copy(alpha = 0f)
            val lo = minOf(x, x + d * len); val hi = maxOf(x, x + d * len)
            drawPath(p, Brush.horizontalGradient(if (d > 0) listOf(from, to) else listOf(to, from), lo, hi))
        }
        val tower = Path().apply { moveTo(x - s * .5f, y); lineTo(x - s * .32f, y - s * 2.7f); lineTo(x + s * .32f, y - s * 2.7f); lineTo(x + s * .5f, y); close() }
        drawPath(tower, body)
        clipPath(tower) { repeat(3) { i -> drawRect(trim, Offset(x - s, y - s * (.75f + i * .86f)), Size(s * 2, s * .36f)) } }
        drawRect(trim, Offset(x - s * .5f, y - s * 2.8f), Size(s, s * .12f)); drawRect(lamp, Offset(x - s * .24f, y - s * 3.24f), Size(s * .48f, s * .46f))
        drawPath(Path().apply { moveTo(x - s * .36f, y - s * 3.22f); lineTo(x, y - s * 3.68f); lineTo(x + s * .36f, y - s * 3.22f); close() }, trim)
        if (beam) glow(Offset(x, ly), s * 1.4f, lamp.copy(alpha = .55f))
    }
}
