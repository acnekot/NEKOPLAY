package cc.catsuki.nekoplay

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * 0.8.0 安卓桌面歌词崩溃的回归检查：在 `ComposeView(...).apply { setContent { … Content() } }` 里，
 * 不带接收者的 `Content()` 会解析成 ComposeView 自己的 `Content()`，它又去跑 setContent 的内容，自己调自己直到栈溢出。
 * 用到 ComposeView 的文件里不许再声明叫 `Content` 的可组合函数。安卓代码这边没有界面测试，只能这样从源码上拦。
 */
class ComposeViewContentTest {
    @Test fun noContentComposableNextToComposeView() {
        val roots = listOf("app/src", "shared/src").map { File(TestEnv.repo, it) }.filter { it.isDirectory }
        assertTrue(roots.isNotEmpty(), "没找到源码目录：${TestEnv.repo}")
        val bad = roots.flatMap { r -> r.walk().filter { it.isFile && it.extension == "kt" }.toList() }
            .filter { f -> f.readText().let { "ComposeView(" in it && Regex("""\bfun\s+Content\s*\(""").containsMatchIn(it) } }
            .map { it.relativeTo(TestEnv.repo).path }
        assertTrue(bad.isEmpty(), "这些文件用了 ComposeView，又声明了 Content()，在 apply 里调用会无限递归：$bad")
    }
}
