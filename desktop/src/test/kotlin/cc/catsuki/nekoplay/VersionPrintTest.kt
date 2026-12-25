package cc.catsuki.nekoplay

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 版本指纹热力图：同一个提交到哪都一样，不同提交明显不同，认不出的不乱画 */
class VersionPrintTest {
    private val shas = listOf("4d344bba0ebfd2d25b36d27057d017440c82d65f", "8141bb2ace7a151e4dbc9aae8780d6f3749c26d0", "4be036979690e8ae895a9f56d22788acf2ee1e5c",
        "cd6ed418c09c22f782be38ad12419897249bf303", "fa4b2339d2707682628b75ea8672330f889fd2ba", "8f06b6671233ac4e784385e33e1487692024d7b7", "0ed267a8fe1dfb59b3384db1924c97efc1b154c8")

    @Test fun onlyCommitsAreAccepted() {
        assertEquals("4d344bb", VersionPrint.key(shas[0])); assertEquals("4d344bb", VersionPrint.key("4D344BB"))
        for (bad in listOf(null, "", "main", "4d344b", "v0.8.6", "g".repeat(40), "a".repeat(41))) { assertNull(VersionPrint.key(bad), "$bad"); assertNull(VersionPrint.cells(bad), "$bad") }
    }

    @Test fun shortAndFullHashGiveTheSamePicture() {
        for (s in shas) assertContentEquals(VersionPrint.cells(s), VersionPrint.cells(s.take(7)))
    }

    /** 固定下来：改了算法，老版本的图案就全变了，要改得是有意的 */
    @Test fun pictureIsFrozen() {
        val c = assertNotNull(VersionPrint.cells(shas[0]))
        assertEquals(GOLDEN, (0 until 12).joinToString(" ") { "%06x".format(c[it] and 0xFFFFFF) })
    }

    @Test fun versionsLookDifferent() {
        val all = shas.map { VersionPrint.cells(it)!! }
        for (i in all.indices) for (j in 0 until i) {
            val far = all[i].indices.count { k -> (0..2).sumOf { ch -> kotlin.math.abs((all[i][k] shr ch * 8 and 255) - (all[j][k] shr ch * 8 and 255)) } > 60 }
            assertTrue(far > 100, "${shas[i].take(7)} 和 ${shas[j].take(7)} 只有 $far 格明显不同")
        }
    }

    @Test fun revealStartsAsPaperAndEndsAsColours() {
        val c = VersionPrint.cells(shas[1])!!; val t = VersionPrint.tones(c)
        for ((ink, paper) in listOf(0xFFE6EDF3.toInt() to 0xFF383E46.toInt(), 0xFF0E1117.toInt() to 0xFFC7D8DD.toInt())) {
            assertTrue(VersionPrint.frame(c, t, ink, paper, 0f).all { it == paper }, "一开始全是底色")
            assertTrue(VersionPrint.frame(c, t, ink, paper, .3f).all { it == paper || it == ink }, "第一段只有两种颜色")
            val end = VersionPrint.frame(c, t, ink, paper, 1f)
            for (i in end.indices) assertEquals(c[i / VersionPrint.DOTS / 4 * VersionPrint.SIZE + i % VersionPrint.DOTS / 4], end[i])
        }
    }

    /** Canary：同一套颜色排成金丝雀，鸟以外是空的，每版花纹不同，喙和眼睛每版一样 */
    @Test fun canaryIsABirdInEveryVersion() {
        val bird = PrintShape.CANARY
        val all = shas.map { VersionPrint.cells(it, bird)!! }
        for (c in all) {
            assertEquals(bird.size * bird.size, c.size)
            for (i in c.indices) assertEquals(bird.filled(i), c[i] != 0, "第 $i 格")
        }
        val fixed = (0 until bird.size * bird.size).filter { bird.at(it) in "KEL" }
        for (i in fixed) assertEquals(1, all.map { it[i] }.toSet().size)
        assertEquals(shas.size, all.map { it.toList() }.toSet().size)
        for (i in all.indices) for (j in 0 until i) assertTrue(all[i].indices.count { all[i][it] != all[j][it] } > 60, "$i 和 $j 太像")
        assertNull(VersionPrint.cells("main", bird))
        // 显现动画：空格子一直透明，最后落在真实颜色上
        val c = all[0]; val n = bird.size * VersionPrint.DOTS_PER_CELL
        for (t in listOf(0f, .3f, 1f)) {
            val f = VersionPrint.frame(c, VersionPrint.tones(c), 0xFF0E1117.toInt(), 0xFFC7D8DD.toInt(), t, bird.size)
            for (i in f.indices) { val cell = i / n / 4 * bird.size + i % n / 4; if (c[cell] == 0) assertEquals(0, f[i]) else if (t == 1f) assertEquals(c[cell], f[i]) }
        }
    }

    private companion object { const val GOLDEN = "005351 005351 005351 6bae78 6bae78 6bae78 6bae78 00acbe 00acbe 6bae78 ff6d6c 00acbe" }
}
