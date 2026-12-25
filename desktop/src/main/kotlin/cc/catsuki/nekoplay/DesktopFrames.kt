package cc.catsuki.nekoplay

import org.jetbrains.skia.Canvas
import org.jetbrains.skiko.SkiaLayer
import org.jetbrains.skiko.SkikoRenderDelegate
import java.awt.Container
import java.awt.Window

/**
 * 性能浮窗的帧数：主窗口真正画一次就记一次，自己不要求重画，所以开着浮窗看到的就是平时的重画次数。
 * 耗时是界面这一帧算动画、排版和生成绘制指令用的时间，超过屏幕的一个刷新周期算掉帧
 */
internal object DesktopFrames {
    fun attach(window: Window) {
        val layer = layerOf(window) ?: return
        val real = layer.renderDelegate ?: return
        layer.renderDelegate = object : SkikoRenderDelegate {
            override fun onRender(canvas: Canvas, width: Int, height: Int, nanoTime: Long) {
                val t0 = System.nanoTime()
                real.onRender(canvas, width, height, nanoTime)
                if (!Perf.overlay.value && Perf.watchers.value <= 0) return
                val cost = System.nanoTime() - t0
                val hz = window.graphicsConfiguration?.device?.displayMode?.refreshRate?.takeIf { it > 0 } ?: 60
                Perf.frame(cost, 0, cost > 1_000_000_000L / hz)
            }
        }
        Perf.fed = true
    }

    private fun layerOf(c: Container): SkiaLayer? = c as? SkiaLayer ?: c.components.firstNotNullOfOrNull { (it as? Container)?.let(::layerOf) }
}
