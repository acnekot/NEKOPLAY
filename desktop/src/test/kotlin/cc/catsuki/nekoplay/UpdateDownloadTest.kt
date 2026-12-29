package cc.catsuki.nekoplay

import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 应用内更新：分块 SHA-256、安装包挑选、资产 digest 解析、下载后的大小 / 校验值核对 */
class UpdateDownloadTest {
    private fun jdk(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    @Test fun streamingSha256MatchesJdkForAnyChunking() {
        val r = Random(7)
        // 覆盖 0、55/56/63/64/65 这些填充边界和跨好几块的长度
        val sizes = listOf(0, 1, 55, 56, 63, 64, 65, 119, 120, 128, 1000, 4096, 70_001)
        for (n in sizes) {
            val data = r.nextBytes(n)
            val h = Sha256Stream()
            var i = 0
            while (i < n) { val k = minOf(r.nextInt(1, 300), n - i); h.update(data, i, k); i += k }
            assertEquals(jdk(data), Sha.hex(h.digest()), "长度 $n")
            assertEquals(jdk(data), Sha.hex(Sha.sha256(data)), "整块算法 长度 $n")
        }
    }

    @Test fun androidPicksApkForDeviceAbi() {
        val names = listOf("NEKOPLAY-1.8.4.msi", "NEKOPLAY-android-armv7.apk", "NEKOPLAY-android-arm64.apk")
        assertEquals("NEKOPLAY-android-arm64.apk", Updater.pickAndroid(names, listOf("arm64-v8a", "armeabi-v7a", "armeabi")))
        assertEquals("NEKOPLAY-android-armv7.apk", Updater.pickAndroid(names, listOf("armeabi-v7a", "armeabi")))
        assertEquals("NEKOPLAY-android-arm64.apk", Updater.pickAndroid(names, emptyList()))
        // 只有一个包时谁都用它
        assertEquals("NEKOPLAY-android-arm64.apk", Updater.pickAndroid(listOf("NEKOPLAY-android-arm64.apk"), listOf("armeabi-v7a")))
        assertNull(Updater.pickAndroid(listOf("NEKOPLAY-1.8.4.msi"), listOf("arm64-v8a")))
        // 增量包不能被当成安装包，两种架构的也不能混
        val patches = names.drop(1).map { "$it.from-0123456789ab.patch" }
        assertEquals("NEKOPLAY-android-arm64.apk", Updater.pickAndroid(patches + names, listOf("arm64-v8a")))
        assertNull(Updater.pickAndroid(patches, listOf("arm64-v8a")))
        assertEquals(listOf(false, true), patches.map { UpdateDelta.fits("NEKOPLAY-android-arm64.apk", it) })
    }

    @Test fun assetReadsSizeAndDigest() {
        val sha = "ef9e52b0fc3eb8835ba951369fbd69c525ccb10f78fcee4685d632684aeca5bd"
        val a = Updater.toAsset(JSONObject().put("name", "NEKOPLAY-android-arm64.apk").put("size", 5030826L)
            .put("browser_download_url", "https://example.invalid/a.apk").put("digest", "sha256:${sha.uppercase()}"))
        assertNotNull(a)
        assertEquals(5030826L, a.size); assertEquals(sha, a.sha256)
        // 老发布没有 digest、或者格式不对：只核对大小
        val old = Updater.toAsset(JSONObject().put("name", "x.apk").put("size", 10).put("browser_download_url", "https://example.invalid/x.apk"))
        assertNull(old?.sha256)
        assertNull(Updater.toAsset(JSONObject().put("name", "x.apk").put("browser_download_url", "u").put("digest", "md5:abc"))?.sha256)
        assertNull(Updater.toAsset(JSONObject().put("name", "x.apk")), "没有下载地址就不算安装包")
    }

    @Test fun verifyRejectsTruncatedAndCorruptPackages() {
        val dir = kotlin.io.path.createTempDirectory("nk-update").toFile()
        try {
            val data = Random(1).nextBytes(300_000)
            val f = File(dir, "a.apk").apply { writeBytes(data) }
            val good = Updater.Asset("a.apk", "u", data.size.toLong(), jdk(data))
            assertNull(UpdateDownload.verify(f, good))
            assertEquals(jdk(data), UpdateDownload.sha256Of(f))
            // 下到一半（浏览器下载断掉的那种）
            File(dir, "half.apk").writeBytes(data.copyOf(200_000))
            assertTrue(UpdateDownload.verify(File(dir, "half.apk"), good)!!.contains("没下完整"))
            // 大小对但内容坏了
            val bad = data.copyOf().also { it[1234] = (it[1234] + 1).toByte() }
            File(dir, "bad.apk").writeBytes(bad)
            assertTrue(UpdateDownload.verify(File(dir, "bad.apk"), good)!!.contains("SHA-256"))
            // 没有 digest 时只看大小
            assertNull(UpdateDownload.verify(File(dir, "bad.apk"), Updater.Asset("a.apk", "u", data.size.toLong(), null)))
        } finally { dir.deleteRecursively() }
    }

    @Test fun cacheFileNameCarriesVersion() {
        assertEquals("v0.8.4-nightly.20261216.1_NEKOPLAY-android-arm64.apk",
            UpdateDownload.fileName("v0.8.4-nightly.20261216.1", "NEKOPLAY-android-arm64.apk"))
        assertEquals("v1_a_b_.apk", UpdateDownload.fileName("v1", "a/b?.apk"))
        assertEquals("80.0 MB", UpdateDownload.fmtSize(80L * 1024 * 1024))
    }

    @Test fun mirrorRoutesFollowChoice() {
        val u = "https://github.com/acnekot/NEKOPLAY/releases/download/v1/a.apk"
        val hosts = { pick: String, digest: Boolean -> UpdateMirror.routes(u, digest, pick).map { it.label ?: "direct" } }
        assertEquals(listOf("direct", "gh-proxy.com", "ghfast.top", "ghproxy.net"), hosts(UpdateMirror.AUTO, true))
        assertEquals(listOf("direct"), hosts(UpdateMirror.DIRECT, true))
        assertEquals(listOf("ghfast.top", "direct", "gh-proxy.com", "ghproxy.net"), hosts("ghfast.top", true))
        // 官方没给 SHA-256：只走直连
        assertEquals(listOf("direct"), hosts(UpdateMirror.AUTO, false))
        assertEquals("https://ghfast.top/$u", UpdateMirror.routes(u, true, "ghfast.top").first().url)
        // 不是 github.com 的地址不套镜像
        assertEquals(listOf("direct"), UpdateMirror.routes("https://example.com/a.apk", true, UpdateMirror.AUTO).map { it.label ?: "direct" })
    }
}
