package cc.catsuki.nekoplay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 猫头挂件：在「关于」页长按猫头，猫头跑到屏幕右下角，变成一个圆形挂件，
 * 随低音一跳一跳，周围一圈频谱条跟着正在播的歌动。长按挂件把它收回去。
 *
 * 频谱来自音频仪表的采样（[MeterEngine]）；平台没有采样时（比如 iOS）按播放状态画一圈缓慢起伏的条，挂件不会是死的。
 */
object CatWidget {
    private val prefs by lazy { Plat.prefs("catWidget") }
    private var loaded = false
    /** 挂在角落上 */
    var docked by mutableStateOf(false); private set
    /** 关于页猫头在根坐标里的位置：起飞和收回都以它为准；关于页不在屏幕上时为 null */
    var home by mutableStateOf<Rect?>(null)
    /** 这次挂上去要不要从 [home] 飞过来（重启后直接出现在角落） */
    internal var flyFrom: Rect? = null; private set
    /** 收回去时飞回的位置；null 表示原地缩小消失 */
    internal var flyBack by mutableStateOf<Rect?>(null); private set
    /** 正在收回（动画播完才真正 docked = false） */
    var leaving by mutableStateOf(false); private set

    fun load() { if (loaded) return; loaded = true; docked = prefs.getBoolean("docked", false) }

    fun dock() {
        load()
        if (docked && !leaving) return
        flyFrom = home; leaving = false; flyBack = null
        docked = true; prefs.edit().putBoolean("docked", true).apply()
    }

    fun undock() {
        if (!docked || leaving) return
        flyBack = home; leaving = true
    }

    internal fun finishUndock() {
        leaving = false; flyBack = null; flyFrom = null
        docked = false; prefs.edit().putBoolean("docked", false).apply()
    }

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

/** 挂件层：放在根布局最上面（弹窗下面）。[bottomGap] 是挂件离底边的距离，留出迷你播放条和底栏 */
@Composable fun BoxScope.CatWidgetLayer(hidden: Boolean, bottomGap: androidx.compose.ui.unit.Dp) {
    CatWidget.load()
    if (!CatWidget.docked) return
    val p = c
    val dens = LocalDensity.current
    val scope = rememberCoroutineScope()
    var box by remember { mutableStateOf(IntSize.Zero) }
    // 0 = 在起飞点（关于页猫头），1 = 在角落
    val fly = remember { Animatable(if (CatWidget.flyFrom != null && !AnimStyle.off) 0f else 1f) }
    val show = remember { Animatable(if (hidden) 0f else 1f) }
    val blink = remember { Animatable(1f) }
    val bounce = remember { Animatable(0f) }
    LaunchedEffect(Unit) { if (fly.value < 1f) fly.animateTo(1f, Motion.hero()) }
    LaunchedEffect(hidden) { show.animateTo(if (hidden) 0f else 1f, Motion.standard()) }
    LaunchedEffect(CatWidget.leaving) {
        if (!CatWidget.leaving) return@LaunchedEffect
        if (!AnimStyle.off) fly.animateTo(0f, Motion.page())
        CatWidget.finishUndock()
    }

    // 频谱：有采样就用真的，没有就按播放状态画缓慢起伏
    val playing by remember { Now.state.map { it.playing }.distinctUntilChanged() }.collectAsState(Now.state.value.playing)
    val useTap = Plat.impl.tap != null || MeterEngine.testSource != null
    if (useTap && playing && !hidden) DisposableEffect(Unit) { MeterEngine.acquire(); onDispose { MeterEngine.release() } }
    val level = remember { FloatArray(CatWidget.BARS) }
    val raw = remember { FloatArray(CatWidget.BARS) }
    val kick = remember { floatArrayOf(0f) }
    var frame by remember { mutableLongStateOf(0L) }
    LaunchedEffect(playing, hidden) {
        var last = 0L
        while (true) {
            val now = withFrameNanos { it }
            val dt = if (last == 0L) 0.016f else ((now - last) / 1e9f).coerceIn(0f, 0.1f); last = now
            val f = if (useTap && MeterEngine.error == null) MeterEngine.frame else null
            var bass = 0f
            if (f != null && playing) {
                CatWidget.bands(f.spectrum, f.sampleRate, raw); bass = CatWidget.bass(f.spectrum, f.sampleRate)
            } else if (playing) {
                val t = now / 1e9f
                for (i in raw.indices) raw[i] = (0.28f + 0.22f * sin(t * 2.1f + i * 0.7f) * sin(t * 0.9f + i * 1.9f)).coerceIn(0f, 1f)
                bass = (0.5f + 0.5f * sin(t * PI.toFloat() * 2f * 1.9f)).pow(6)
            } else raw.fill(0f)
            // 上升快、回落慢，条不会一闪一闪
            val fall = 1f - (dt * 3.2f).coerceAtMost(1f)
            for (i in level.indices) level[i] = if (raw[i] > level[i]) raw[i] else level[i] * fall + raw[i] * (1f - fall)
            kick[0] = if (bass > kick[0]) bass else kick[0] * (1f - (dt * 6f).coerceAtMost(1f))
            frame = now
            if (!playing && level.all { it < 0.002f } && kick[0] < 0.002f) break
        }
    }

    val r = with(dens) { (if (Screen.wide) 64.dp else 56.dp).toPx() }
    val gap = with(dens) { bottomGap.toPx() } + WindowInsets.navigationBars.getBottom(dens)
    val corner = Offset(box.width - r * 0.72f, box.height - gap - r)
    fun center(): Pair<Offset, Float> {
        val k = fly.value
        val h = (CatWidget.flyBack.takeIf { CatWidget.leaving } ?: CatWidget.flyFrom)
        if (h == null || k >= 0.999f) return corner to r
        // 起飞点：关于页猫头的中心和大小（猫头图形占方格 0.85 宽）
        val from = h.center; val fromR = h.width * 0.5f
        return Offset(from.x + (corner.x - from.x) * k, from.y + (corner.y - from.y) * k) to (fromR + (r - fromR) * k)
    }
    val catPath = remember { Path() }
    Canvas(Modifier.fillMaxSize().onSizeChanged { box = it }) {
        frame // 每帧重画
        val a = show.value * (if (CatWidget.leaving && CatWidget.flyBack == null) fly.value else 1f)
        if (a < 0.003f || box == IntSize.Zero) return@Canvas
        val (ctr, rad) = center()
        val disc = fly.value // 飞行途中从猫头渐变成圆盘
        val pulse = 1f + 0.07f * kick[0] + 0.05f * bounce.value
        drawCatWidget(ctr, rad * pulse, disc, a, level, blink.value, catPath, p.p, p.k, p.page)
    }
    // 只有圆盘本身接手势，频谱条不挡下面的东西
    val (ctr0, rad0) = center()
    if (show.value > 0.5f && fly.value > 0.98f && !CatWidget.leaving) {
        val d = with(dens) { (rad0 * 2f).toDp() }
        Box(Modifier.offset { IntOffset((ctr0.x - rad0).roundToInt(), (ctr0.y - rad0).roundToInt()) }.size(d).pointerInput(Unit) {
            detectTapGestures(
                onTap = {
                    scope.launch { blink.animateTo(0.08f, tween(65)); blink.animateTo(1f, tween(110)) }
                    scope.launch { bounce.snapTo(1f); bounce.animateTo(0f, tween(320)) }
                },
                onLongPress = { CatWidget.undock() },
            )
        })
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
    // 圆盘：主题色底 + 一圈白边；飞行途中从透明渐变出来
    if (disc > 0.001f) {
        drawCircle(accent.copy(alpha = alpha * disc), rad, ctr)
        drawCircle(Color.White.copy(alpha = alpha * disc * 0.92f), rad * 0.965f, ctr, style = Stroke(rad * 0.07f))
    }
    // 猫头：起飞时和关于页一样大小、一样颜色，到角落时缩进圆盘里、变成白色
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
