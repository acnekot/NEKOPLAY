package cc.catsuki.nekoplay

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/**
 * 装扮（设置 → 尝鲜功能 → 新主题系统）：一张画铺在所有页面后面，整套颜色从画里来，深浅各一套。
 * 开着时接管配色和背景：旧皮肤、背景色、背景图和动态取色都不生效，存的值一个不动，关掉开关就回到原来的样子
 */
object Outfit {
    const val PHOTO = "photo"
    const val PLAIN = "plain"
    internal class Kit(val id: String, val name: String, val dark: OutfitSeed, val light: OutfitSeed)

    /** 自带的画和从画里取好的代表色（取色要先出图，启动第一帧等不起，所以写死） */
    internal val KITS = listOf(
        Kit("night", "夜航", OutfitSeed(.485, .041, 247.0), OutfitSeed(.796, .027, 234.7)),
        Kit("sunset", "晚霞", OutfitSeed(.541, .069, 23.1), OutfitSeed(.641, .070, 35.1)),
        Kit("pine", "松雾", OutfitSeed(.390, .026, 169.9), OutfitSeed(.901, .018, 141.7)),
        Kit(PLAIN, "素色", OutfitSeed(.260, .027, 248.8), OutfitSeed(.910, .015, 238.8)),
    )

    val on get() = Labs.on(Labs.OUTFIT)
    var id by mutableStateOf("night"); private set
    /** 正文后面的画虚化多少、至少压多厚的底色（0~1）。字看不清时会自己再压厚，调不到看不清 */
    var blur by mutableFloatStateOf(BLUR); private set
    var cover by mutableFloatStateOf(COVER); private set
    internal var photo by mutableStateOf<ImageBitmap?>(null); private set
    private var photoSeed by mutableStateOf<OutfitSeed?>(null)
    private var photoRev by mutableIntStateOf(0)
    /** 从备份恢复设置时照片不会跟着来，文件不在就当没选过 */
    val hasPhoto get() = photoSeed != null && file.isFile
    val name: String get() = if (id == PHOTO) "自己的照片" else kit(id).name
    /** 素色没有画，虚化和压底调了没变化 */
    val hasArt get() = id != PLAIN

    private const val BLUR = .35f
    private const val COVER = .3f
    private val file get() = File(Plat.impl.filesDir, "outfit.jpg")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private fun kit(id: String) = KITS.firstOrNull { it.id == id } ?: KITS.last()

    fun load() {
        val kv = Plat.prefs("ui")
        blur = kv.getFloat("outfitBlur", BLUR).coerceIn(0f, 1f); cover = kv.getFloat("outfitCover", COVER).coerceIn(0f, 1f)
        photoSeed = (kv.getString("outfitSeed", "") ?: "").split(',').mapNotNull { it.toDoubleOrNull() }.takeIf { it.size == 3 }?.let { OutfitSeed(it[0], it[1], it[2]) }
        id = kv.getString("outfit", "night").let { v -> if ((v == PHOTO && hasPhoto) || KITS.any { it.id == v }) v!! else "night" }
        if (id == PHOTO && photo == null) readPhoto()
    }

    private fun save() {
        Plat.prefs("ui").edit().putString("outfit", id).putFloat("outfitBlur", blur).putFloat("outfitCover", cover)
            .putString("outfitSeed", photoSeed?.let { "${it.l},${it.c},${it.h}" } ?: "").apply()
    }

    private fun readPhoto() {
        scope.launch {
            val img = withContext(Dispatchers.IO) { runCatching { file.takeIf { it.isFile }?.let { Plat.impl.decodeImage(it.path, PHOTO_SIDE) } }.getOrNull() }
            if (img != null) { photo = img; photoRev++ }
        }
    }

    fun pick(v: String) { id = v; if (v == PHOTO && photo == null) readPhoto(); save() }
    fun tune(blur: Float = this.blur, cover: Float = this.cover) { this.blur = blur; this.cover = cover }
    fun saveTune() = save()

    /** 换成自己的照片：存一份在应用里，取好色再整套换上 */
    suspend fun setPhoto(bytes: ByteArray) {
        val (img, seed) = withContext(Dispatchers.IO) {
            val img = Plat.impl.decodeImage(bytes, PHOTO_SIDE) ?: error("bad image")
            Plat.impl.saveJpeg(img, file)
            img to seedOf(img)
        }
        photo = img; photoSeed = seed; photoRev++; id = PHOTO; save()
    }

    internal fun seedOf(img: ImageBitmap): OutfitSeed {
        val px = Plat.impl.pixels(Plat.impl.scaled(img, 48, (48f * img.height / img.width).toInt().coerceIn(1, 200)))
        val (l, c, h) = ColorPick.lch(ColorPick.seed(px) ?: 0xFF2D333B.toInt())
        return OutfitSeed(l, c, h)
    }

    internal fun palOf(id: String, dark: Boolean): Pal {
        val own = photoSeed.takeIf { id == PHOTO }
        return OutfitTone.pal(own ?: kit(id).let { if (dark) it.dark else it.light }, dark)
    }
    fun pal(dark: Boolean): Pal = palOf(id, dark)

    // ---------- 出图：画、虚化、底色提前叠成一张，页面上每帧只画一次图 ----------
    internal data class Key(val id: String, val dark: Boolean, val w: Int, val h: Int, val blur: Float, val cover: Float, val rev: Int)
    /** [page] 给各个页面（哪里都可能有字），[player] 给手机播放页（中间是封面，画露得多一些） */
    internal class Baked(val key: Key, val page: ImageBitmap, val player: ImageBitmap)
    internal var baked by mutableStateOf<Baked?>(null)
    /** 整个窗口有多大：播放页比窗口矮一截（上面有顶栏），按窗口对齐才接得上 */
    internal var viewport by mutableStateOf(IntSize.Zero)

    internal fun key(size: IntSize, dark: Boolean) = Key(id, dark, size.width, size.height, blur, cover, if (id == PHOTO) photoRev else 0)

    internal suspend fun bake(size: IntSize, dark: Boolean) {
        if (size.width < 8 || size.height < 8) return
        val k = key(size, dark); val old = baked?.key
        if (k == old) return
        // 拖窗口、拖滑条时等停手；换一套、换深浅立刻出
        if (old != null && old.id == k.id && old.dark == k.dark) delay(140)
        val src = photo
        if (k.id == PHOTO && src == null) return
        val pal = palOf(k.id, k.dark)
        baked = withContext(Dispatchers.Default) { render(k, src, pal) }
    }

    /** 出图的长边上限：手机屏幕大多 2400 以上，画是平滑的大色块，缩一点看不出来，省一半多内存 */
    private val maxSide get() = if (UiPref.lowMem) 1000 else if (Plat.isDesktop) 2560 else 1600
    private const val PHOTO_SIDE = 1600

    internal fun render(k: Key, src: ImageBitmap?, pal: Pal): Baked {
        val f = minOf(1f, maxSide.toFloat() / maxOf(k.w, k.h))
        val w = (k.w * f).roundToInt().coerceAtLeast(8); val h = (k.h * f).roundToInt().coerceAtLeast(8)
        val art = if (k.id == PHOTO) photoArt(src!!, w, h, k.dark) else OutfitArt.render(k.id, w, h, k.dark)
        val calm = if (k.id == PHOTO || k.id == PLAIN) art else OutfitArt.render(k.id, w, h, k.dark, calm = true)
        val wide = w > h
        val sh = 150
        val pageNeed = needOf(calm, sh, pal); val artNeed = if (calm === art || wide) pageNeed else needOf(art, sh, pal)
        val flat = k.id == PLAIN
        val radius = 3f + k.blur * 27f
        val soft = if (flat) null else Bg.blurred(calm, radius)
        val body = if (flat) 0f else k.cover
        fun row(i: Int) = i / (ROWS - 1f)
        fun needAt(t: Float, n: FloatArray = pageNeed) = n[(t * (sh - 1)).roundToInt()]
        val page = compose(calm, soft, pal.page,
            mask = { OutfitTone.curve(row(it), .06f to 0f, .18f to 1f, .88f to 1f, .95f to 0f) },
            veil = { maxOf(needAt(row(it)), OutfitTone.curve(row(it), .06f to .08f, .18f to body, .88f to body, .95f to .08f)) })
        // 手机播放页中间是封面，画原样露出来；歌名往下才虚化。宽屏右半边一整列都是歌词，和页面一样处理，只是底色薄一些
        val player = if (UiPref.lowMem) page else if (wide) compose(calm, soft, pal.page, mask = { .5f }, veil = { maxOf(needAt(row(it)), body * .4f) })
        else compose(art, soft, pal.page,
            mask = { OutfitTone.curve(row(it), .50f to 0f, .62f to 1f) },
            veil = {
                val t = row(it)
                val edge = needAt(t, if (t < .5f) artNeed else pageNeed) * OutfitTone.curve(t, .10f to 1f, .17f to 0f, .46f to 0f, .56f to 1f)
                maxOf(edge, OutfitTone.curve(t, .50f to .06f, .62f to body * .7f))
            })
        return Baked(k, page, player)
    }

    private const val ROWS = 60

    /** 按一个笔画大小（6dp 见方）的小块算平均：比笔画还细的亮点不影响认字，不为它们压底 */
    private fun needOf(img: ImageBitmap, sh: Int, pal: Pal): FloatArray {
        val unit = if (img.width > img.height) img.height / 800f else img.width / 412f
        val n = (6 * unit).roundToInt().coerceAtLeast(2)
        val need = OutfitTone.need(OutfitTone.blocks(Plat.impl.pixels(img), img.width, img.height, n), img.width / n, img.height / n, pal, 6)
        return FloatArray(sh) { need[(it * need.size / sh).coerceAtMost(need.size - 1)] }
    }

    /** 照片铺满（多出来的裁掉）；深色模式先整张压暗，不然亮照片只能靠很厚的底色盖，画就看不见了 */
    private fun photoArt(src: ImageBitmap, w: Int, h: Int, dark: Boolean): ImageBitmap {
        val out = ImageBitmap(w, h); val k = maxOf(w.toFloat() / src.width, h.toFloat() / src.height)
        val dw = (src.width * k).roundToInt(); val dh = (src.height * k).roundToInt()
        val canvas = Canvas(out)
        canvas.drawImageRect(src, IntOffset.Zero, IntSize(src.width, src.height), IntOffset((w - dw) / 2, (h - dh) / 2), IntSize(dw, dh), Paint())
        if (dark) {
            val px = Plat.impl.pixels(Plat.impl.scaled(src, 24, 24))
            val mean = px.sumOf { ColorPick.lch(it).first } / px.size
            // 平均亮度压到 0.32 左右；本来就暗的照片不动
            val a = (1 - .32 / mean.coerceAtLeast(.32)).toFloat()
            canvas.drawRect(Rect(0f, 0f, w.toFloat(), h.toFloat()), Paint().apply { color = Color(0xFF0B0E14).copy(alpha = a.coerceIn(0f, .75f)) })
        }
        return out
    }

    /** [mask]、[veil] 按行给：这一行虚化的那张盖多少、底色压多厚 */
    private fun compose(art: ImageBitmap, soft: ImageBitmap?, page: Color, mask: (Int) -> Float, veil: (Int) -> Float): ImageBitmap {
        val out = ImageBitmap(art.width, art.height); val canvas = Canvas(out)
        val size = Size(art.width.toFloat(), art.height.toFloat())
        fun rows(col: Color, a: (Int) -> Float) = Brush.verticalGradient(*Array(ROWS) { it / (ROWS - 1f) to col.copy(alpha = a(it).coerceIn(0f, 1f)) }, startY = 0f, endY = size.height)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, canvas, size) {
            drawImage(art)
            if (soft != null) {
                canvas.saveLayer(Rect(Offset.Zero, size), Paint())
                drawImage(soft, dstSize = IntSize(art.width, art.height))
                drawRect(rows(Color.Black, mask), blendMode = BlendMode.DstIn)
                canvas.restore()
            }
            drawRect(rows(page, veil))
        }
        return out
    }
}

/**
 * 装扮的画。[root] 是最底下那一层，量窗口大小并负责出图；其它层（子页面、播放页）只拿现成的图，按窗口底边对齐，和下面那层严丝合缝。
 * [lyrics] 只有播放页给：翻到歌词时换成整页都能放字的那张
 */
@Composable internal fun OutfitLayer(root: Boolean = false, lyrics: (() -> Float)? = null) {
    val dark = c.dark
    if (root) LaunchedEffect(Outfit.key(Outfit.viewport, dark)) { Outfit.bake(Outfit.viewport, dark) }
    val b = Outfit.baked?.takeIf { it.key.id == Outfit.id && it.key.dark == dark }
    val shown = animateFloatAsState(if (b != null) 1f else 0f, Motion.standard(), label = "outfit")
    Box(Modifier.fillMaxSize().then(if (root) Modifier.onSizeChanged { Outfit.viewport = it } else Modifier).clipToBounds().drawBehind {
        if (b == null) return@drawBehind
        val lt = if (lyrics == null) 1f else lyrics().coerceIn(0f, 1f)
        if (lt < 1f) cover(b.player, shown.value)
        if (lt > 0f) cover(b.page, shown.value * lt)
    })
}

/** 按窗口大小铺满、底边对齐；窗口正在变大小时先拿旧图裁着用，不拉变形 */
private fun DrawScope.cover(img: ImageBitmap, alpha: Float) {
    // 比窗口窄的（播放页样式的小预览图）按自己的大小铺
    val full = size.width > Outfit.viewport.width * .9f
    val vw = size.width; val vh = if (full) maxOf(size.height, Outfit.viewport.height.toFloat()) else size.height
    val k = maxOf(vw / img.width, vh / img.height)
    val w = (img.width * k).roundToInt(); val h = (img.height * k).roundToInt()
    drawImage(img, dstOffset = IntOffset(((size.width - w) / 2).roundToInt(), (size.height - vh / 2 - h / 2f).roundToInt()), dstSize = IntSize(w, h), alpha = alpha)
}
