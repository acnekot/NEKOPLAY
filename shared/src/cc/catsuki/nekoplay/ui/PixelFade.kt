package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 图片边缘用像素点半虚化地消失进底色：先被细点碎开，再换成大一倍的粗点，越往外越稀、越淡，最后只剩底色。
 * 做法是在图上盖一张小图（一格一个像素，放大画）：图还在的格子透明，其余是「图的颜色混进底色」或底色本身。
 * 小图只在图片、尺寸、底色变了时算一次，之后就是普通的贴图，静止时不重绘，滚动时也没有离屏图层。
 */
internal object PixelFade {
    /** 细格边长（dp），粗格是它的两倍 */
    const val CELL_DP = 2.5f

    /** 从哪几条边开始消失，值是消失区占宽 / 高的比例，0 是这条边不动 */
    data class Edges(val down: Float = 0f, val left: Float = 0f)

    /** 4×4 Bayer 门限，0..1 */
    private val BAYER4 = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)
    fun threshold(x: Int, y: Int): Float = (BAYER4[(y and 3) * 4 + (x and 3)] + .5f) / 16f

    private fun ramp(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3f - 2f * t) }
    private fun lum(c: Int) = ((c shr 16 and 255) * .299f + (c shr 8 and 255) * .587f + (c and 255) * .114f) / 255f

    /** 这一点消失到哪一步：0 还没开始，1 完全是底色 */
    fun depth(u: Float, v: Float, e: Edges): Float = max(
        if (e.down > 0f) (v - (1f - e.down)) / e.down else 0f,
        if (e.left > 0f) (e.left - u) / e.left else 0f,
    ).coerceIn(0f, 1f)

    /** [a] 混进 [k] 份 [b]，不透明 */
    private fun mix(a: Int, b: Int, k: Float): Int {
        fun ch(s: Int) = ((a shr s and 255) + ((b shr s and 255) - (a shr s and 255)) * k).roundToInt()
        return (255 shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /**
     * 盖在图上的那张小图：[cols]×[rows] 个细格，[w]×[h] 是图片区域的像素、[cell] 是细格像素。
     * [sample] 给出图片某处（0..1，按显示出来的裁切算）的颜色。
     */
    fun plate(w: Float, h: Float, cell: Int, cols: Int, rows: Int, e: Edges, base: Int, sample: (Float, Float) -> Int): IntArray {
        val out = IntArray(cols * rows)
        val baseLum = lum(base); val solid = base or (255 shl 24)
        val cw = (cols + 1) / 2
        // 粗格的颜色：点亮时、没点亮时各一种
        val on = IntArray(cw); val off = IntArray(cw)
        for (y in 0 until rows) {
            val cy = y / 2
            if (y % 2 == 0) for (cx in 0 until cw) {
                val u = ((cx + .5f) * 2 * cell / w).coerceAtMost(1f); val v = ((cy + .5f) * 2 * cell / h).coerceAtMost(1f)
                val t = depth(u, v, e)
                if (t <= 0f) { on[cx] = 0; continue }
                val col = sample(u, v)
                // 和底色差得多的地方留得久一点，消失的边线会跟着画面走
                val keep = (1f - ramp(.18f, 1f, t)) * (.72f + .5f * (abs(lum(col) - baseLum) * 1.6f).coerceAtMost(1f))
                val g = (lum(col) * 255).roundToInt(); val soft = mix(col, (g shl 16) or (g shl 8) or g, .15f)
                off[cx] = mix(solid, soft, .85f * (1f - ramp(0f, .8f, t)))
                on[cx] = if (threshold(cx, cy) < keep) mix(soft, solid, .55f * ramp(.1f, 1f, t)) else off[cx]
            }
            for (x in 0 until cols) {
                val t = depth((x + .5f) * cell / w, (y + .5f) * cell / h, e)
                if (t <= 0f || threshold(x, y) > ramp(0f, .55f, t) * 1.02f) continue
                out[y * cols + x] = on[x / 2].takeIf { it != 0 } ?: solid
            }
        }
        return out
    }
}

/** 取色用的缩小图 */
internal class FadeSrc(val px: IntArray, val w: Int, val h: Int) {
    /** 取一小块的平均色，免得粗格挑到噪点 */
    fun at(x: Float, y: Float, r: Float): Int {
        var rr = 0; var gg = 0; var bb = 0
        for (j in -1..1) for (i in -1..1) {
            val c = px[(y + j * r).toInt().coerceIn(0, h - 1) * w + (x + i * r).toInt().coerceIn(0, w - 1)]
            rr += c shr 16 and 255; gg += c shr 8 and 255; bb += c and 255
        }
        return ((rr / 9) shl 16) or ((gg / 9) shl 8) or (bb / 9)
    }

    companion object {
        private const val SIDE = 256
        private val memo = LinkedHashMap<Any, FadeSrc>() // 只记按地址取的，本机图片不留引用
        fun peek(b: Any): FadeSrc? = synchronized(memo) { memo[b] }

        fun of(img: ImageBitmap): FadeSrc {
            val k = SIDE / max(img.width, img.height).toFloat()
            val s = if (k >= 1f) img else Plat.impl.scaled(img, (img.width * k).roundToInt().coerceAtLeast(1), (img.height * k).roundToInt().coerceAtLeast(1))
            return FadeSrc(Plat.impl.pixels(s), s.width, s.height)
        }

        /** [b] 是图片地址或图片本身；取不到返回 null，边缘就用普通渐隐 */
        suspend fun load(b: Any): FadeSrc? = peek(b) ?: try {
            val bmp = if (b is ImageBitmap) b else withContext(Dispatchers.IO) { fetchBitmap(b as String, SIDE) }
            bmp?.let { withContext(Dispatchers.Default) { of(it) } }?.also { s ->
                if (b is String) synchronized(memo) { memo[b] = s; while (memo.size > 12) memo.remove(memo.keys.first()) }
            }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }
}

/** 按图床的缩图参数取一张小图并解码（取色、模糊用） */
internal fun fetchBitmap(url: String, side: Int): ImageBitmap? = runCatching {
    val u = MediaHeaders.resize(url, side)
    val req = okhttp3.Request.Builder().url(u).apply { MediaHeaders.forUrl(u).forEach { (k, v) -> header(k, v) } }.build()
    SourceApi.http.newCall(req).execute().use { if (it.isSuccessful) it.body?.bytes() else null }?.let { Plat.impl.decodeImage(it, side) }
}.getOrNull()

/**
 * 盖在图片上面的像素边缘。[b] 是图片地址或图片，图片按「裁切铺满再放大 [zoom] 倍」、对齐 [bx] / [by]（-1..1）显示，和底下那张对得上。
 * 颜色还没取到时先画普通渐隐，取到后换成像素点。
 */
@Composable internal fun PixelFadeEdge(b: Any, edges: PixelFade.Edges, base: Color, modifier: Modifier, zoom: Float = 1f, bx: Float = 0f, by: Float = 0f) {
    var src by remember(b) { mutableStateOf(FadeSrc.peek(b)) }
    LaunchedEffect(b) { if (src == null) src = FadeSrc.load(b) }
    val s = src
    if (s == null) { Spacer(modifier.drawWithCache { val f = plainFade(edges, base, size.width, size.height); onDrawBehind { f.forEach { drawRect(it) } } }); return }
    Spacer(modifier.pixelPlate(edges, base, s) { u, v, w, h, block ->
        val k = max(w / s.w, h / s.h) * zoom
        s.at((u * w - (w - s.w * k) / 2f * (1f + bx)) / k, (v * h - (h - s.h * k) / 2f * (1f + by)) / k, block / 3f / k)
    })
}

/** 画那张小图。[sample] 的参数是位置（0..1）、区域宽高和粗格边长（像素）；[key] 变了重算 */
internal fun Modifier.pixelPlate(edges: PixelFade.Edges, base: Color, key: Any, sample: (Float, Float, Float, Float, Float) -> Int): Modifier =
    this.then(Modifier.drawWithCache {
        key.hashCode()
        val cell = (PixelFade.CELL_DP * density).roundToInt().coerceAtLeast(2)
        val w = size.width; val h = size.height
        val cols = (w / cell).toInt() + 1; val rows = (h / cell).toInt() + 1
        val img = Plat.impl.fromPixels(PixelFade.plate(w, h, cell, cols, rows, edges, base.toArgb()) { u, v -> sample(u, v, w, h, cell * 2f) }, cols, rows)
        onDrawBehind {
            // 最后一格可能伸出去一点，按区域裁掉
            drawContext.canvas.save(); drawContext.canvas.clipRect(0f, 0f, w, h)
            drawImage(img, dstOffset = IntOffset.Zero, dstSize = IntSize(cols * cell, rows * cell), filterQuality = FilterQuality.None)
            drawContext.canvas.restore()
        }
    })

/** 取不到颜色时的普通渐隐 */
private fun plainFade(e: PixelFade.Edges, base: Color, w: Float, h: Float): List<Brush> = buildList {
    if (e.down > 0f) add(Brush.verticalGradient(*profileFadeStops(base, (e.down * 100).roundToInt()), startY = 0f, endY = h))
    if (e.left > 0f) add(Brush.horizontalGradient(0f to base, 1f to base.copy(alpha = 0f), startX = 0f, endX = w * e.left))
}
