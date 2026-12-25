package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 评论的紧凑布局：默认是标准、选了能存住；昵称和日期两行挨着头像、点赞靠右、正文缩进；长昵称、长正文、大字体都不叠在一起 */
@OptIn(ExperimentalTestApi::class)
class CommentCompactTest {
    private val time = 1_607_650_000_000L // 2020-12-11，只显示日期
    private val day = timeAgo(time)

    @BeforeTest fun setUp() { TestEnv.init(); Boot.initFast(); I18n.set(I18n.ZH_CN) }

    @AfterTest fun tearDown() = CommentBg.saveLayout(0)

    @Test fun choiceIsSavedAndDefaultsToStandard() {
        Plat.prefs("ui").edit().remove("commentLayout").apply()
        CommentBg.load()
        assertFalse(CommentBg.compact, "没选过时是标准")
        CommentBg.saveLayout(1); CommentBg.layout = 0
        CommentBg.load()
        assertTrue(CommentBg.compact)
    }

    private fun comment(user: String, text: String, liked: Int = 51, replies: Int = 0, reply: String? = null) = Comment(7, user, "u", null, text, liked, time, reply, replies)

    private fun ComposeUiTest.row(x: Comment, font: Float = 1f, w: Int = 380, floor: () -> Unit = {}, reply: () -> Unit = {}) = setContent {
        CompositionLocalProvider(LocalNav provides Nav(), LocalPal provides Dark, LocalDensity provides Density(1f, font)) {
            Column(Modifier.width(w.dp)) {
                Box(Modifier.testTag("row")) { CommentRow(x, "s", onFloor = { floor() }, onReply = reply) {} }
            }
        }
    }

    private fun ComposeUiTest.at(text: String) = onNodeWithText(text).getUnclippedBoundsInRoot()
    private fun DpRect.over(o: DpRect) = left < o.right - .5.dp && o.left < right - .5.dp && top < o.bottom - .5.dp && o.top < bottom - .5.dp

    @Test fun nameAndDateStackNextToTheAvatar() = runComposeUiTest {
        CommentBg.saveLayout(1)
        row(comment("晚风不等人", "正文第一行", replies = 3))
        val name = at("晚风不等人"); val date = at(day); val like = at("51"); val body = at("正文第一行"); val more = at("3 条回复 ›")
        assertEquals(name.left, date.left); assertEquals(name.left, body.left); assertEquals(name.left, more.left)
        assertTrue(name.bottom <= date.top + 1.dp && date.bottom <= body.top + .5.dp && body.bottom <= more.top + .5.dp)
        assertTrue(like.left > 300.dp && like.top < date.top, "点赞数和昵称同一行、靠右")
    }

    @Test fun compactIsShorterThanStandard() {
        var std = 0.dp; var tight = 0.dp
        runComposeUiTest { CommentBg.saveLayout(0); row(comment("晚风不等人", "正文")); std = onNodeWithTag("row").getUnclippedBoundsInRoot().height }
        runComposeUiTest { CommentBg.saveLayout(1); row(comment("晚风不等人", "正文")); tight = onNodeWithTag("row").getUnclippedBoundsInRoot().height }
        assertTrue(tight < std * .8f, "紧凑 $tight，标准 $std")
    }

    @Test fun nothingOverlapsWithLongTextAndBigFonts() {
        val name = "名字特别特别特别特别特别特别特别特别长的一位听众 with a long tail"
        val text = "很长的正文".repeat(40); val quote = "@某人：" + "引用的原文".repeat(20)
        for (layout in 0..1) for (font in listOf(1f, 1.3f, 2f)) for (w in listOf(260, 380)) runComposeUiTest {
            CommentBg.saveLayout(layout)
            row(comment(name, text, liked = 123_456, replies = 1286, reply = quote), font, w)
            val parts = listOf(name, day, "回复", "12.3w", text, quote, "1286 条回复 ›").associateWith { at(it) }
            val all = parts.entries.toList()
            for (i in all.indices) {
                val a = all[i]
                assertTrue(a.value.right <= w.dp + .5.dp && a.value.width > 0.dp, "布局 $layout 字体 $font 宽 $w：${a.key.take(8)} 超出去了 ${a.value}")
                for (j in i + 1 until all.size) assertFalse(a.value.over(all[j].value), "布局 $layout 字体 $font 宽 $w：${a.key.take(8)} 和 ${all[j].key.take(8)} 叠在一起")
            }
        }
    }

    @Test fun replyAndFloorStillWork() = runComposeUiTest {
        CommentBg.saveLayout(1)
        var replied = 0; var opened = 0
        row(comment("阿屿", "点正文也是回复", replies = 2), floor = { opened++ }, reply = { replied++ })
        onNodeWithText("回复").performClick(); onNodeWithText("点正文也是回复").performClick()
        onNodeWithText("2 条回复 ›").performClick()
        waitForIdle()
        assertEquals(2, replied); assertEquals(1, opened)
    }
}
