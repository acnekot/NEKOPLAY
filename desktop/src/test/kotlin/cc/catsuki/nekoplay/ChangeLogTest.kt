package cc.catsuki.nekoplay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 更新摘要：哪条算新增、去掉、改动，哪些是本机还没有的 */
class ChangeLogTest {
    private fun lines(l: List<Change>) = l.map { it.kind.sign + it.text }

    @Test fun headingsDecideTheKind() {
        val md = "一段开头的话\n### 新增\n- 加了 **A**\n  - 细节 `x`\n### 移除\n- [B](https://example.invalid) 没了\n### 新增与优化\n- 说不准\n### 修复\n- 去掉「C」的错\n---\n- 校验"
        assertEquals(listOf("+加了 A", "+细节 x", "-B 没了", "~说不准", "*去掉「C」的错"), lines(ChangeLog.parse(md)))
    }

    /** 提交标题没有小标题，看开头；拿不准的不标成去掉 */
    @Test fun commitTitles() {
        val md = "- 加自定义封面 (#1)\n- 加载慢 (#2)\n- 去掉「样式」选项 (#3)\n- 移除：旧插件\n- 去掉重复请求\n- 删除歌单时会多退一页\n- 修两条测试\n- 修改默认值"
        assertEquals(listOf("+加自定义封面", "~加载慢", "-去掉「样式」选项", "-移除：旧插件", "~去掉重复请求", "~删除歌单时会多退一页", "*修两条测试", "~修改默认值"), lines(ChangeLog.parse(md)))
    }

    @Test fun onlyWhatIsNew() {
        val old = ChangeLog.parse("### 新增\n- 软件更新里多一个尝鲜版，合进主线就打包\n- 旧的\n")
        val new = ChangeLog.parse("### 新增\n- 软件更新里多一个 Canary，合进主线就打包\n- 旧的\n- 全新的功能\n")
        assertEquals(listOf("~软件更新里多一个 Canary，合进主线就打包", "+全新的功能"), lines(ChangeLog.minus(new, old)), "改过措辞的不算新增")
    }

    @Test fun briefAndHead() {
        assertEquals("「关于」页的彩蛋", Change(ChangeKind.DROP, "去掉「关于」页的彩蛋。").brief)
        assertEquals("第一句", Change(ChangeKind.ADD, "第一句。第二句。").brief)
        assertEquals("宽屏播放页补齐五种样式", Change(ChangeKind.ADD, "宽屏播放页补齐五种样式：" + "长".repeat(60)).brief)
        assertTrue(Change(ChangeKind.ADD, "长".repeat(200)).brief.let { it.length <= 56 && it.endsWith("…") })
        val l = ChangeLog.parse("### 修复\n" + "- 修\n".repeat(20) + "### 新增\n- 加一\n- 加二\n### 移除\n- 去一\n")
        assertEquals(listOf("+加一", "+加二", "-去一", "*修", "*修", "*修"), lines(ChangeLog.head(l, 6)))
        assertEquals(23, ChangeLog.head(l, Int.MAX_VALUE).size)
    }

    /** 打包时确实把更新日志带进来了，内容和仓库里最上面那一节一致 */
    @Test fun shipsWithTheBuild() {
        val built = assertNotNull(Updater.built)
        val log = java.io.File(TestEnv.repo, "CHANGELOG.md").readText()
        val first = log.split(Regex("(?m)^(?=## \\[)")).drop(1).map { it.substringAfter("\n") }.first { "\n- " in it }
        assertEquals(lines(ChangeLog.parse(first)), lines(built.list))
        assertTrue(assertNotNull(built.from).startsWith("v0."))
    }
}
