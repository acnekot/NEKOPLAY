package cc.catsuki.nekoplay

import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.util.lerp
import androidx.compose.ui.geometry.lerp as lerpRect

enum class HeroCoverStyle(val cornerDp: Int = 0) {
    Plain,
    Immersive,
    Spotify(8),
    Ytm(10),
    Disc,
}

internal data class HeroAnchorEntry(
    val token: Int,
    val key: String,
    val url: String?,
    val title: String,
    val border: Boolean,
    val isTarget: Boolean,
    val tag: String,
    val priority: Int,
    val coverStyle: HeroCoverStyle = HeroCoverStyle.Plain,
    val discAngle: State<Float>? = null,
    val artwork: PlayerArtwork? = null,
    val corners: (Rect) -> HeroCorners = { HeroCorners.Square },
    // 所在页面正在退场（比如从播放页点歌手跳走时的私人 FM 页），不能再当回飞终点。
    val leaving: () -> Boolean = { false },
    // 量的是未裁剪的位置：跟着整页平移到屏幕外时仍可以当终点，飞的途中会跟着它滑回来。
    val unclipped: Boolean = false,
    val getRect: () -> Rect?,
)

internal data class PendingHero(
    val key: String,
    val url: String?,
    val title: String,
    val border: Boolean,
    val from: Rect,
    val atMs: Long,
    val sourceToken: Int,
    val corners: HeroCorners,
)

internal data class HeroFlight(
    val seq: Int,
    val key: String,
    val url: String?,
    val title: String,
    val border: Boolean,
    val from: Rect,
    val destToken: Int,
    var lastTo: Rect,
    val hideSrcToken: Int = -1,
    val coverStyle: HeroCoverStyle = HeroCoverStyle.Plain,
    val returning: Boolean = false,
    val startFraction: Float = if (returning) 1f else 0f,
    val fadeFromLyrics: Boolean = false,
    val fromCorners: HeroCorners = HeroCorners.Square,
    val toCorners: HeroCorners = HeroCorners.Square,
    val artwork: PlayerArtwork? = null,
    val miniDisc: State<Float>? = null,
    val playerDisc: State<Float>? = null,
    val miniWidth: Float = if (returning) lastTo.width else from.width,
) {
    // 目标可能在布局阶段才注册。浮层进入组合前，原图仍要负责这一帧。
    var overlayReady by mutableStateOf(false)

    // 终点在飞行途中随页面退场时，从这一刻的进度开始淡出，不停在旧位置。
    var lostAt = -1f

    // 只在反向切换时读取上次绘制的进度，避免每帧分配 Rect 或触发重组。
    var drawnProgress = 0f
    fun drawnRect(): Rect = lerpRect(from, lastTo, drawnProgress)
    fun drawnCorners() = fromCorners.at(toCorners, drawnProgress.coerceIn(0f, 1f))
    // 按屏幕上的实际尺寸过渡，避免小唱片的外圈跟着封面一起被放大。
    fun vinylFraction(progress: Float): Float {
        val t = progress.coerceIn(0f, 1f)
        val width = lerp(from.width, lastTo.width, t).coerceAtLeast(1f)
        return (1f - (1f - playerFraction(t)) * miniWidth / width).coerceIn(0f, 1f)
    }

    fun playerFraction(progress: Float): Float =
        (startFraction + ((if (returning) 0f else 1f) - startFraction) * progress).coerceIn(0f, 1f)
}

/** 锚点最终在屏幕上显示的像素。皮肤可以单独指定四个角，播放器还可能在外面再裁一层。 */
internal data class HeroCorners(
    val radius: Float = 0f,
    val tl: Float = 0f,
    val tr: Float = 0f,
    val br: Float = 0f,
    val bl: Float = 0f,
    val cut: Boolean = false,
) {
    val square get() = radius == 0f && tl == 0f && tr == 0f && br == 0f && bl == 0f

    // 先求两端实际可见的圆角再插值。切角与外层圆角各自裁切，不能合并。
    private fun corner(a: Float, b: Float, to: HeroCorners, t: Float) =
        if (cut || to.cut) lerp(a, b, t) else lerp(maxOf(radius, a), maxOf(to.radius, b), t)

    // 只有中途反向才需要生成新的起点。
    fun at(to: HeroCorners, t: Float) = HeroCorners(
        lerp(radius, to.radius, t), corner(tl, to.tl, to, t), corner(tr, to.tr, to, t),
        corner(br, to.br, to, t), corner(bl, to.bl, to, t), cut || to.cut,
    )

    // graphicsLayer 还会把裁剪形状一同缩放，需要反除当前缩放比例。
    fun outline(to: HeroCorners, t: Float, scale: Float): Shape {
        val topStart = corner(tl, to.tl, to, t) / scale
        val topEnd = corner(tr, to.tr, to, t) / scale
        val bottomEnd = corner(br, to.br, to, t) / scale
        val bottomStart = corner(bl, to.bl, to, t) / scale
        return if (cut || to.cut) CutCornerShape(topStart, topEnd, bottomEnd, bottomStart)
        else RoundedCornerShape(topStart, topEnd, bottomEnd, bottomStart)
    }

    companion object {
        val Square = HeroCorners()

        fun resolve(rect: Rect, layoutWidth: Int, density: Float, radius: Float, disc: Boolean): HeroCorners {
            val limit = minOf(rect.width, rect.height) / 2f
            if (disc) return HeroCorners(limit)
            val skin = SkinStore.active()
            val shape = skin?.coverShape ?: skin?.defaultShape ?: return if (radius == 0f) Square else HeroCorners(radius)
            val factor = density * rect.width / layoutWidth.coerceAtLeast(1)
            fun px(dp: Float) = (dp * factor).coerceIn(0f, limit)
            return HeroCorners(radius, px(shape.tl), px(shape.tr), px(shape.br), px(shape.bl), shape.isCut)
        }
    }
}
