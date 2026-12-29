package cc.catsuki.nekoplay

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.Deflater
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 增量包的拼装。样本由 .github/scripts/test_patch.py sample 生成，和发布时用的是同一份代码 */
class UpdatePatchTest {
    private val dir = kotlin.io.path.createTempDirectory("nk-patch").toFile()
    @AfterTest fun tearDown() { dir.deleteRecursively() }

    private val sample = File(TestEnv.repo, "desktop/src/test/resources/patch")
    private val old = File(sample, "old.apk")
    private val new = File(sample, "new.apk")
    private val patch = File(sample, "sample.patch")
    private val sha = UpdateDownload.sha256Of(old)
    private val out = File(dir, "out.apk")
    private val work = File(dir, "work")

    private fun jdk(b: ByteArray, level: Int): ByteArray {
        val d = Deflater(level, true)
        d.setInput(b); d.finish()
        val o = ByteArrayOutputStream(); val buf = ByteArray(8192)
        while (!d.finished()) o.write(buf, 0, d.deflate(buf))
        d.end()
        return o.toByteArray()
    }

    private fun ours(b: ByteArray, level: Int, r: Random): ByteArray {
        val o = ByteArrayOutputStream()
        val z = ZlibDeflate(level) { x, n -> o.write(x, 0, n) }
        var i = 0
        while (i < b.size) { val n = minOf(b.size - i, r.nextInt(1, 90_000)); z.write(b, i, n); i += n }
        z.finish()
        return o.toByteArray()
    }

    /** 打包机用 JDK 压，这里要压出一模一样的字节。这条红了说明 JDK 换了 zlib，新发的包就省不了流量了（照样能升级） */
    @Test fun recompressesExactlyLikeTheJdk() {
        val r = Random(3)
        val words = List(300) { r.nextBytes(r.nextInt(2, 14)) }
        val kinds = listOf<(Int) -> ByteArray>(
            { r.nextBytes(it) }, { ByteArray(it) }, { n -> ByteArray(n) { r.nextInt(4).toByte() } },
            { n -> ByteArrayOutputStream().apply { while (size() < n) write(words.random(r)) }.toByteArray().copyOf(n) },
            { n -> val s = r.nextBytes(n / 9 + 1); ByteArray(n) { if (r.nextInt(50) == 0) r.nextInt().toByte() else s[it % s.size] } },
        )
        for (n in listOf(0, 1, 2, 3, 259, 5_000, 40_000, 66_000, 300_000)) for ((k, make) in kinds.withIndex()) {
            val b = make(n)
            for (level in ZlibDeflate.LEVELS) assertContentEquals(jdk(b, level), ours(b, level, r), "$n 字节，第 $k 种内容，$level 级")
        }
    }

    @Test fun rebuildsThePublishedPackage() {
        UpdatePatch.apply(old, sha, patch, out, work)
        assertContentEquals(new.readBytes(), out.readBytes())
        assertFalse(work.exists(), "临时文件要删掉")
    }

    @Test fun refusesAnotherBase() {
        assertFailsWith<PatchError> { UpdatePatch.apply(new, UpdateDownload.sha256Of(new), patch, out, work) }
        assertFailsWith<PatchError> { UpdatePatch.apply(old, "0".repeat(64), patch, out, work) }
        assertFalse(out.exists())
    }

    @Test fun needsRoomForTemporaryFiles() {
        val e = assertFailsWith<PatchError> { UpdatePatch.apply(old, sha, patch, out, work, free = { 1_000_000L }) }
        assertTrue("空间" in e.message!!)
        assertFalse(out.exists() || work.exists())
    }

    @Test fun stopsWhenCancelled() {
        var n = 0
        assertFailsWith<InterruptedException> { UpdatePatch.apply(old, sha, patch, out, work, alive = { if (++n == 4) throw InterruptedException() }) }
        assertFalse(work.exists())
    }

    /** 坏的增量包：说坏了，或者拼出校验值不对的东西（调用的地方会拦下）；不能抛别的异常、卡住或者吃光内存 */
    @Test fun damagedPatchIsCaught() {
        val good = patch.readBytes()
        val r = Random(5)
        val want = UpdateDownload.sha256Of(new)
        val bad = File(dir, "bad.patch")
        fun rebuilt(b: ByteArray): Boolean {
            bad.writeBytes(b)
            val ok = try { UpdatePatch.apply(old, sha, bad, out, work); UpdateDownload.sha256Of(out) == want } catch (_: IOException) { false }
            assertFalse(work.exists())
            return ok
        }
        for (b in listOf(0, 7, 120, good.size / 2, good.size - 1).map { good.copyOf(it) } + r.nextBytes(good.size)) assertFalse(rebuilt(b), "${b.size} 字节")
        // 开头的每个字节、后面随便挑的字节，各改一次。备查的校验值、字典大小这些改了不影响内容，照样拼得对也没关系
        for (at in (0 until 151) + List(60) { r.nextInt(151, good.size) }) {
            val ok = rebuilt(good.copyOf().also { it[at] = (it[at] + 1 + r.nextInt(255)).toByte() })
            assertTrue(!ok || at in 56 until 151, "改了第 $at 个字节")
        }
    }
}
