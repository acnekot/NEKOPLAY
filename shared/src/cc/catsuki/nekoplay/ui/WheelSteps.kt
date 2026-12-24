package cc.catsuki.nekoplay

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.unit.IntSize

/** 鼠标现在是不是停在「滚一格换一个」的控件上。电脑版的平滑滚动（SmoothWheel）看到它就不拆滚轮事件 */
internal object WheelSteps {
    private var hovered = 0
    val on get() = hovered > 0
    fun enter() { hovered++ }
    fun leave() { hovered-- }
}

/**
 * 标记滚轮按格切换的控件（封面流、FM 拨轮）：一格就是一步，滚轮事件要原样送到，不能拆成一小段一小段。
 * 只有电脑版的平滑滚动会看这个标记，手机上没有作用。
 */
internal fun Modifier.wheelSteps(on: Boolean = true): Modifier = this then WheelStepsElement(on)

private data class WheelStepsElement(val on: Boolean) : ModifierNodeElement<WheelStepsNode>() {
    override fun create() = WheelStepsNode(on)
    override fun update(node: WheelStepsNode) { node.on = on; node.sync() }
}

private class WheelStepsNode(var on: Boolean) : Modifier.Node(), PointerInputModifierNode {
    private var inside = false
    private var counted = false

    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
        if (pass != PointerEventPass.Initial) return
        inside = pointerEvent.type != PointerEventType.Exit
        sync()
    }

    override fun onCancelPointerInput() { inside = false; sync() }

    override fun onDetach() { inside = false; sync() }

    fun sync() {
        val want = on && inside
        if (want == counted) return
        counted = want
        if (want) WheelSteps.enter() else WheelSteps.leave()
    }
}
