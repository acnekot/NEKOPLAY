package cc.catsuki.nekoplay

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/** 设置页及选项条的多语言覆盖守门：新增设置项或 ChipRow 选项不补英 / 日译文时直接红 */
class I18nCoverageTest {
    private val src = File("../shared/src/cc/catsuki/nekoplay")
    private val cjk = Regex("""[\u4e00-\u9fff]""")
    private val rowRe = Regex("""(?:SetLine|SwitchRow|NavRow|ActRow|SecRow)\(\s*"([^"$]+)"(?:\s*,\s*"([^"$]+)")?""")
    private val chipRe = Regex("""ChipRow\(\s*listOf\(([^)]+)\)""")
    private val litRe = Regex(""""([^"$]+)"""")

    @Test fun settingsAndChipLiteralsAreTranslated() {
        val literals = linkedSetOf<String>()
        src.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { f ->
            val text = f.readText()
            rowRe.findAll(text).forEach { m ->
                for (g in 1..2) {
                    val s = m.groupValues[g]
                    if (s.isNotEmpty() && cjk.containsMatchIn(s)) literals += s
                }
            }
            chipRe.findAll(text).forEach { m ->
                litRe.findAll(m.groupValues[1]).forEach { lm ->
                    val s = lm.groupValues[1]
                    if (s.isNotEmpty() && cjk.containsMatchIn(s)) literals += s
                }
            }
        }
        literals += LyricPref.ANCHORS + LyricPref.ALIGNS + LyricPref.STYLES +
            DeskLyric.LINE_MODES + DeskLyric.ALIGNS + DeskLyric.COLOR_NAMES + Monet.MODES + Monet.ALGOS + CommentBg.MODES + CommentBg.REPLY_MODES + CommentBg.LAYOUTS

        assertTrue(literals.size > 100, "扫到的设置词条过少：${literals.size}")
        val missEn = literals.filter { it !in I18nDict.en }
        val missJa = literals.filter { it !in I18nDict.ja }
        assertTrue(missEn.isEmpty(), "缺少英文译文（${missEn.size}）：$missEn")
        assertTrue(missJa.isEmpty(), "缺少日文译文（${missJa.size}）：$missJa")
    }
}
