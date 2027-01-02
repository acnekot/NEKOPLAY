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
 * 设置里点进下一级再返回，上一级要停在离开时的位置（#365）。
 *
 * 子页面层和宽屏内容区都只画栈顶那一页，下面的页离开组合时，列表的滚动位置跟着丢了，回来就从顶上重新开始。
 * 这里给栈里的每一页存一份界面状态：键是「第几层 + 哪一页」，所以同一页在不同层各记各的；
 * 页从栈里拿掉（返回、清栈）就把它那份删掉，下次再点进来从头开始。
 *
 * 只管设置这一路：栈里这一页和它下面有设置首页时才记。别的页面（歌单、歌手……）照旧每次进来从顶上开始。
 */
object PageStates {
    /** [page] 刚推上来、栈是 [stack] 时它那份状态的键；不在设置这一路里返回 null */
    fun keyFor(stack: List<Page>, page: Page): String? {
        val at = stack.lastIndexOf(page)
        if (at < 0) return null
        return keyAt(stack, at)
    }

    /** 栈里第 [at] 层的键；它和它下面都没有设置首页时返回 null */
    fun keyAt(stack: List<Page>, at: Int): String? {
        val home = stack.indexOf(Page.Settings)
        if (home < 0 || home > at) return null
        return "$at:${stack[at]}"
    }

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
