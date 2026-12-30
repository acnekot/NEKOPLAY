package cc.catsuki.nekoplay

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

/** 撤销条的高度，全局提示要让到它上面 */
internal val UNDO_BAR = 55.dp

/** 全局撤销条：做了什么、撤销键，底下一根细条倒数 5 秒（样子和私人 FM 的不喜欢撤销条一致） */
@Composable internal fun UndoBar(modifier: Modifier) {
    val item by Undo.pending.collectAsState()
    var last by remember { mutableStateOf<Undo.Item?>(null) }
    if (item != null) last = item
    val left = remember { Animatable(1f) }
    LaunchedEffect(item) {
        if (item != null) { left.snapTo(1f); left.animateTo(0f, tween(Undo.WINDOW_MS.toInt(), easing = LinearEasing)) }
    }
    val p = c
    AnimatedVisibility(item != null, modifier, enter = fadeIn(Motion.quick()) + slideInVertically(Motion.standard()) { it / 2 },
        exit = fadeOut(Motion.quick()) + slideOutVertically(Motion.standard()) { it / 2 }) {
        // 点在条上不漏到下面的列表
        Column(Modifier.widthIn(max = 480.dp).fillMaxWidth().background(p.k).pointerInput(Unit) { }) {
            Row(Modifier.fillMaxWidth().height(52.dp).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                val text = last?.text.orEmpty().let { trKnown(it) } + last?.name.orEmpty().let { if (it.isEmpty()) "" else "「$it」" }
                T(text, Fs.SUB, p.page, 700, lines = 1, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                Box(Modifier.fillMaxHeight().press(.94f, true) { Undo.undo() }.padding(horizontal = 18.dp), contentAlignment = Alignment.Center) {
                    T(tr("撤销"), Fs.BODY, p.p, 800, ls = .04f)
                }
            }
            Box(Modifier.fillMaxWidth().height(3.dp).drawBehind { drawRect(p.p, Offset.Zero, Size(size.width * left.value, size.height)) })
        }
    }
}

/** 恢复不了的操作先问一句；[action] 是确认键上的字，[sub] 写对谁做（歌名、主题名） */
internal fun confirmDanger(nav: Nav, title: String, action: String, sub: String? = null, run: () -> Unit) {
    nav.sheet = SheetSpec(title, sub, emptyList(), body = {
        androidx.compose.foundation.layout.Box(Modifier.padding(start = Sz.PAGE, end = Sz.PAGE, top = 12.dp, bottom = 8.dp)) {
            DialogBtns("取消", action, danger = true, onCancel = { nav.sheet = null }, onOk = { nav.sheet = null; run() })
        }
    })
}

/** 编辑到一半要离开：保存、不保存，或者取消继续改 */
internal fun askSave(nav: Nav, save: () -> Unit, discard: () -> Unit) {
    nav.sheet = SheetSpec("要保存改动吗？", null, emptyList(), body = {
        androidx.compose.foundation.layout.Box(Modifier.padding(start = Sz.PAGE, end = Sz.PAGE, top = 12.dp, bottom = 8.dp)) {
            DialogBtns("不保存", "保存", onCancel = { nav.sheet = null; discard() }, onOk = { nav.sheet = null; save() })
        }
    })
}
