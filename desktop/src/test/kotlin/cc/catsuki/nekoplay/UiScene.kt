package cc.catsuki.nekoplay

import androidx.compose.runtime.Composable
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.CoroutineDispatcher
import org.jetbrains.skia.Image
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.ConcurrentLinkedQueue
import javax.swing.SwingUtilities
import kotlin.coroutines.CoroutineContext

/** 在界面线程（Swing 主线程）上做完再回来，出错原样抛出 */
internal fun <T> onUi(body: () -> T): T {
    if (SwingUtilities.isEventDispatchThread()) return body()
    var out: Result<T>? = null
    try { SwingUtilities.invokeAndWait { out = runCatching(body) } } catch (e: InvocationTargetException) { throw e.targetException }
    return out!!.getOrThrow()
}

/**
 * 跑整个界面用的离屏画面。和真窗口一样，组合、排版、绘制、点按都在界面线程上，界面协程也回到这条线程、画下一帧之前跑完。
 * 直接在测试线程上画会和 Compose 自己派到界面线程的刷新抢同一棵界面树，偶尔报「LayoutNode not found in RectList」或数组越界。
 */
internal class UiScene(w: Int, h: Int, density: Density, content: @Composable () -> Unit) : AutoCloseable {
    private class Queue : CoroutineDispatcher() {
        private val tasks = ConcurrentLinkedQueue<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { tasks += block }
        fun drain() { while (true) (tasks.poll() ?: return).run() }
    }

    private val queue = Queue()
    private val scene = onUi { ImageComposeScene(w, h, density, queue, content) }

    var constraints: Constraints
        get() = scene.constraints
        set(v) = onUi { scene.constraints = v }

    /** 先跑完排队的界面协程，再画 [ms] 毫秒那一帧。用完要 close：一帧几兆字节，不在 Java 堆里，等垃圾回收会把机器内存占满 */
    fun render(ms: Long): Image = onUi { queue.drain(); scene.render(ms * 1_000_000) }
    fun drain() = onUi { queue.drain() }
    /** 界面要不要重画 */
    val dirty: Boolean get() = onUi { scene.hasInvalidations() }
    fun send(type: PointerEventType, at: Offset, ms: Long, pointer: PointerType = PointerType.Mouse, buttons: PointerButtons? = null, button: PointerButton? = null) =
        onUi { scene.sendPointerEvent(type, at, timeMillis = ms, type = pointer, buttons = buttons, button = button); Unit }
    override fun close() = onUi { scene.close() }
}
