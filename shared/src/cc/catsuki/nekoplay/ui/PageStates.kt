package cc.catsuki.nekoplay

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * 导航栈里点进下一级再返回，上一级停在离开时的位置与界面状态（#365 及全局页面状态保持）。
 *
 * 子页面层和宽屏内容区都只画栈顶那一页，下面的页离开组合时，列表滚动位置和输入状态会跟着丢掉。
 * 这里给栈里的每一页按「第几层 + 哪一页」存一份状态，同一页在不同层各记各的；
 * 页从栈里拿掉（返回、清栈）就把它那份删掉，下次重新打开从头开始。
 */
object PageStates {
    /** [page] 刚推上来、栈是 [stack] 时它那份状态的键；不在栈里返回 null */
    fun keyFor(stack: List<Page>, page: Page): String? {
        val at = stack.lastIndexOf(page)
        if (at < 0) return null
        return keyAt(stack, at)
    }

    /** 栈里第 [at] 层的键；越界返回 null */
    fun keyAt(stack: List<Page>, at: Int): String? =
        if (at in stack.indices) "$at:${stack[at]}" else null

    /** 现在栈里还用得着的键 */
    fun live(stack: List<Page>): Set<String> = stack.indices.mapNotNull { keyAt(stack, it) }.toSet()

    /** [saved] 里已经离开栈、该删掉的键 */
    fun stale(saved: Set<String>, stack: List<Page>): Set<String> = saved - live(stack)
}

/** 栈里各页的界面状态；没提供时（单独画一页的测试）就不记 */
internal val LocalPageStates = staticCompositionLocalOf<PageStateStore?> { null }

/** [holder] 存着各页的状态，[keys] 记着存过哪些键，页离开栈时据此删掉 */
internal class PageStateStore(val holder: SaveableStateHolder) {
    val keys = mutableSetOf<String>()
    fun prune(stack: List<Page>) {
        PageStates.stale(keys, stack).forEach { holder.removeState(it); keys.remove(it) }
    }
}

/** 包在宽窄屏两套布局外面：两边切换时状态也还在 */
@Composable fun ProvidePageStates(nav: Nav, content: @Composable () -> Unit) {
    val holder = rememberSaveableStateHolder()
    val store = remember(holder) { PageStateStore(holder) }
    LaunchedEffect(store) { snapshotFlow { nav.stack.toList() }.collect { store.prune(it) } }
    CompositionLocalProvider(LocalPageStates provides store, content = content)
}

/** 让 [page] 的界面状态（列表滚到哪）在它被别的页盖住、再露出来时还在 */
@Composable internal fun KeepPageState(page: Page, content: @Composable () -> Unit) {
    val store = LocalPageStates.current
    val nav = LocalNav.current
    // 这一页第一次画出来时就在栈顶，用那一刻的层数；退场动画期间它已经不在栈里了，键不能跟着变
    val key = remember(page) { PageStates.keyFor(nav.stack.toList(), page) }
    if (store == null || key == null) { content(); return }
    store.keys += key
    store.holder.SaveableStateProvider(key, content)
}
