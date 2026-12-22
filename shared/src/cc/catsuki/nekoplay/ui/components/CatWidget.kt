package cc.catsuki.nekoplay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * 关于页彩蛋：长按「关于」页的猫头，猫头就在原地变成一个圆形挂件，随低音一跳一跳，
 * 周围一圈频谱条跟着正在播的歌动；再长按一次变回猫头。位置一直不动，只在关于页里出现。
 *
 * 频谱来自音频仪表的采样（[MeterEngine]）；平台没有采样时（比如 iOS）按播放状态画一圈缓慢起伏的条，挂件不会是死的。
 */
object CatWidget {
    private val prefs by lazy { Plat.prefs("catWidget") }
    private var loaded = false
    /** 关于页猫头已经变成挂件（记住，下次进关于页还是挂件） */
    var on by mutableStateOf(false); private set

    fun load() { if (loaded) return; loaded = true; on = prefs.getBoolean("docked", false) }

    fun set(v: Boolean) {
        load()
        if (on == v) return
        on = v; prefs.edit().putBoolean("docked", v).apply()
    }

    fun toggle() { load(); set(!on) }

    /** 挂件圆盘半径占猫头方格边长的比例：留出一圈给频谱条，不压到下面的字 */
    internal const val DISC = 0.32f

    const val BARS = 40
    private const val LO_HZ = 40f
    private const val HI_HZ = 16000f

    /** 把一帧 FFT 幅度（dB，长度 N/2）按对数频率分成 [out].size 段，每段取最大值，归一到 0..1 */
    fun bands(spectrum: FloatArray, sampleRate: Int, out: FloatArray) {
        val n = spectrum.size
        if (n == 0 || sampleRate <= 0) { out.fill(0f); return }
        val hzPerBin = sampleRate / 2f / n
        val span = ln(HI_HZ / LO_HZ)
        for (b in out.indices) {
            val f0 = LO_HZ * kotlin.math.exp(span * b / out.size)
            val f1 = LO_HZ * kotlin.math.exp(span * (b + 1) / out.size)
            val i0 = (f0 / hzPerBin).toInt().coerceIn(0, n - 1)
            val i1 = (f1 / hzPerBin).toInt().coerceIn(i0, n - 1)
            var m = -200f
            for (i in i0..i1) m = max(m, spectrum[i])
            out[b] = ((m + 72f) / 60f).coerceIn(0f, 1f)
        }
    }

    /** 低音（大约 40–150Hz）的响度 0..1，用来让圆盘随鼓点跳 */
    fun bass(spectrum: FloatArray, sampleRate: Int): Float {
        val n = spectrum.size
        if (n == 0 || sampleRate <= 0) return 0f
        val hzPerBin = sampleRate / 2f / n
        val i0 = (40f / hzPerBin).toInt().coerceIn(0, n - 1)
        val i1 = (150f / hzPerBin).toInt().coerceIn(i0, n - 1)
        var m = -200f
        for (i in i0..i1) m = max(m, spectrum[i])
        return ((m + 60f) / 45f).coerceIn(0f, 1f)
    }
}

/** 猫头轮廓（和应用图标同一套比例），画在边长 s、左上角 (ox, oy) 的方格里 */
internal fun catHeadPath(path: Path, ox: Float, oy: Float, s: Float) {
    path.reset()
    path.moveTo(ox + s * 0.15f, oy + s * 0.925f)
    path.lineTo(ox + s * 0.15f, oy + s * 0.12f)
    path.lineTo(ox + s * 0.395f, oy + s * 0.353f)
    path.lineTo(ox + s * 0.617f, oy + s * 0.353f)
    path.lineTo(ox + s * 0.85f, oy + s * 0.12f)
    path.lineTo(ox + s * 0.85f, oy + s * 0.925f)
    path.close()
}

/**
 * 关于页的猫头。轻点眨眼；长按在原地变成随音乐跳的挂件，再长按变回来。
 * 画布就是 [size] 大小的方格，猫头和挂件的中心都在方格正中，频谱条最长时会稍微伸出方格一点。
 */
@Composable fun AboutCat(size: Dp) {
    CatWidget.load()
    val p = c
    val scope = rememberCoroutineScope()
    // 0 = 猫头，1 = 挂件
    val disc = remember { Animatable(if (CatWidget.on) 1f else 0f) }
    val blink = remember { Animatable(1f) }
    val bounce = remember { Animatable(0f) }
    LaunchedEffect(CatWidget.on) {
        val to = if (CatWidget.on) 1f else 0f
        if (AnimStyle.off) disc.snapTo(to) else disc.animateTo(to, if (CatWidget.on) Motion.hero() else Motion.page())
    }

    // 频谱：有采样就用真的，没有就按播放状态画缓慢起伏
    val playing by remember { Now.state.map { it.playing }.distinctUntilChanged() }.collectAsState(Now.state.value.playing)
    val live = CatWidget.on && playing
    val useTap = Plat.impl.tap != null || MeterEngine.testSource != null
    if (useTap && live) DisposableEffect(Unit) { MeterEngine.acquire(); onDispose { MeterEngine.release() } }
    val level = remember { FloatArray(CatWidget.BARS) }
    val raw = remember { FloatArray(CatWidget.BARS) }
    val kick = remember { floatArrayOf(0f) }
    var frame by remember { mutableLongStateOf(0L) }
    LaunchedEffect(live) {
        var last = 0L
        while (true) {
            val now = withFrameNanos { it }
            val dt = if (last == 0L) 0.016f else ((now - last) / 1e9f).coerceIn(0f, 0.1f); last = now
            val f = if (useTap && MeterEngine.error == null) MeterEngine.frame else null
            var bass = 0f
            if (f != null && live) {
                CatWidget.bands(f.spectrum, f.sampleRate, raw); bass = CatWidget.bass(f.spectrum, f.sampleRate)
            } else if (live) {
                val t = now / 1e9f
                for (i in raw.indices) raw[i] = (0.28f + 0.22f * sin(t * 2.1f + i * 0.7f) * sin(t * 0.9f + i * 1.9f)).coerceIn(0f, 1f)
                bass = (0.5f + 0.5f * sin(t * PI.toFloat() * 2f * 1.9f)).pow(6)
            } else raw.fill(0f)
            // 上升快、回落慢，条不会一闪一闪
            val fall = 1f - (dt * 3.2f).coerceAtMost(1f)
            for (i in level.indices) level[i] = if (raw[i] > level[i]) raw[i] else level[i] * fall + raw[i] * (1f - fall)
            kick[0] = if (bass > kick[0]) bass else kick[0] * (1f - (dt * 6f).coerceAtMost(1f))
            frame = now
            if (!live && level.all { it < 0.002f } && kick[0] < 0.002f) break
        }
    }

    val catPath = remember { Path() }
    Canvas(
        Modifier.size(size).pointerInput(Unit) {
            detectTapGestures(
                onTap = {
                    scope.launch { blink.animateTo(0.08f, tween(65)); blink.animateTo(1f, tween(110)) }
                    if (CatWidget.on) scope.launch { bounce.snapTo(1f); bounce.animateTo(0f, tween(320)) }
                },
                onLongPress = { CatWidget.toggle() },
            )
        }
    ) {
        frame // 每帧重画
        val side = min(this.size.width, this.size.height)
        val ctr = Offset(this.size.width * 0.5f, this.size.height * 0.5f)
        val k = disc.value
        // 猫头时半径 = 方格一半（猫头画满方格），挂件时缩成 DISC
        val rad = side * (0.5f + (CatWidget.DISC - 0.5f) * k)
        val pulse = 1f + (0.07f * kick[0] + 0.05f * bounce.value) * k
        drawCatWidget(ctr, rad * pulse, k, 1f, level, blink.value, catPath, p.p, p.k, p.page)
    }
}

private fun DrawScope.drawCatWidget(
    ctr: Offset, rad: Float, disc: Float, alpha: Float, level: FloatArray, blink: Float,
    catPath: Path, accent: Color, ink: Color, page: Color,
) {
    val n = level.size
    // 频谱条：一圈 2n 根，左右对称，从圆盘边缘往外长
    if (disc > 0.3f) {
        val ba = alpha * ((disc - 0.3f) / 0.7f)
        val w = max(2f, rad * 0.045f)
        val total = n * 2
        for (j in 0 until total) {
            val v = level[if (j < n) j else total - 1 - j]
            val len = rad * (0.06f + 0.62f * v)
            val ang = (j.toFloat() / total) * 2f * PI.toFloat() - PI.toFloat() / 2f
            val cx = cos(ang); val sy = sin(ang)
            val r0 = rad * 1.04f
            drawLine(ink.copy(alpha = ba * (0.25f + 0.45f * v)), Offset(ctr.x + cx * r0, ctr.y + sy * r0),
                Offset(ctr.x + cx * (r0 + len), ctr.y + sy * (r0 + len)), w, StrokeCap.Butt)
        }
    }
    // 圆盘：主题色底 + 一圈白边；变身途中从透明渐变出来
    if (disc > 0.001f) {
        drawCircle(accent.copy(alpha = alpha * disc), rad, ctr)
        drawCircle(Color.White.copy(alpha = alpha * disc * 0.92f), rad * 0.965f, ctr, style = Stroke(rad * 0.07f))
    }
    // 猫头：一开始和关于页 logo 一样大小、一样颜色，变成挂件后缩进圆盘里、变成白色
    val s = rad * 2f * (1f - 0.42f * disc)
    val ox = ctr.x - s * 0.5f; val oy = ctr.y - s * (0.5f + 0.03f * disc)
    catHeadPath(catPath, ox, oy, s)
    val body = lerpColor(ink, Color.White, disc)
    drawPath(catPath, body.copy(alpha = alpha))
    val ew = s * 0.083f
    val eh = (s * 0.110f * blink).coerceAtLeast(1.5f)
    val ey = oy + s * 0.575f - eh * 0.5f
    val eye = lerpColor(page, accent, disc).copy(alpha = alpha)
    drawRect(eye, Offset(ox + s * 0.348f - ew * 0.5f, ey), Size(ew, eh))
    drawRect(eye, Offset(ox + s * 0.652f - ew * 0.5f, ey), Size(ew, eh))
}

private fun lerpColor(a: Color, b: Color, t: Float): Color {
    val k = min(1f, max(0f, t))
    return Color(a.red + (b.red - a.red) * k, a.green + (b.green - a.green) * k, a.blue + (b.blue - a.blue) * k, a.alpha + (b.alpha - a.alpha) * k)
}
