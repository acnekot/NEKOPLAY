package cc.catsuki.nekoplay

import cc.catsuki.nekoplay.APP_VERSION
import cc.catsuki.nekoplay.Hash
import cc.catsuki.nekoplay.PluginSubs
import cc.catsuki.nekoplay.Updater
import org.json.JSONObject
import java.security.MessageDigest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VersionTest {
    @Test fun appVersionIsSemver() {
        assertTrue(Regex("""^\d+\.\d+\.\d+$""").matches(APP_VERSION), "APP_VERSION 要是 x.y.z：$APP_VERSION")
    }

    /** 1.0 之前都是 Alpha，哪个更新通道都一样；1.0.0 起（包括它的预发布）不再是 */
    @Test fun everythingBeforeOneIsAlpha() {
        listOf("0.1.0", "0.8.6", "v0.8.6", "0.10.0", "0.8.6-nightly.20261225.4", "0.8.6-canary.20261226.1").forEach { assertTrue(isAlpha(it), it) }
        listOf("1.0.0", "v1.0.0", "1.0.0-nightly.20270101.1", "1.0.0-canary.20270101.1", "1.2.3", "10.0.0", "10.8.6-nightly.20270101.1", "", "abc")
            .forEach { assertFalse(isAlpha(it), it) }
        assertEquals(isAlpha(APP_VERSION), isAlpha(), "不传参数时看本机这一版")
        listOf(I18nDict.en, I18nDict.ja).forEach { assertTrue(ALPHA_NOTE in it, "关于页的 Alpha 提示没有译文") }
    }

    @Test fun newerComparesNumerically() {
        assertTrue(PluginSubs.newer("1.10.0", "1.9.9"))
        assertTrue(PluginSubs.newer("1.2.1", "1.2"))
        assertTrue(PluginSubs.newer("2", "1.99.99"))
        assertFalse(PluginSubs.newer("1.0", "1.0.0"))
        assertFalse(PluginSubs.newer("1.2.0", "1.2.1"))
        assertFalse(PluginSubs.newer("abc", "0"))
    }

    @Test fun epochParsesIsoTimestamps() {
        assertEquals(0L, Updater.epoch("1970-01-01T00:00:00Z"))
        assertEquals(1795272800L, Updater.epoch("2026-11-21T14:53:20Z"))
        // 带时区偏移：+08:00 比 UTC 早 8 小时
        assertEquals(Updater.epoch("2026-11-21T06:53:20Z"), Updater.epoch("2026-11-21T14:53:20+08:00"))
        assertEquals(0L, Updater.epoch("不是时间"))
    }

    @Test fun newestPrereleaseIgnoresGithubListOrder() {
        // GitHub 实际返回的顺序：.9 排在 .13 前面
        fun rel(tag: String, pub: String, pre: Boolean = true, draft: Boolean = false) =
            JSONObject().put("tag_name", tag).put("published_at", pub).put("prerelease", pre).put("draft", draft)
        val list = listOf(
            rel("v0.8.1-nightly.20261211.9", "2026-12-11T09:06:21Z"),
            rel("v0.8.1-nightly.20261211.8", "2026-12-11T07:43:52Z"),
            rel("v0.8.1-nightly.20261211.13", "2026-12-11T10:07:43Z"),
            rel("v0.8.1-nightly.20261211.10", "2026-12-11T09:23:47Z"),
            rel("v0.8.1-nightly.20261211.14", "2026-12-11T11:00:00Z", draft = true),
            rel("v0.8.1", "2026-12-12T00:00:00Z", pre = false),
        )
        assertEquals("v0.8.1-nightly.20261211.13", Updater.newestPrerelease(list)?.optString("tag_name"))
        // 发布时间相同就按标签数字比，.10 大于 .9
        val tie = listOf(rel("v0.8.1-nightly.20261211.9", "2026-12-11T09:00:00Z"), rel("v0.8.1-nightly.20261211.10", "2026-12-11T09:00:00Z"))
        assertEquals("v0.8.1-nightly.20261211.10", Updater.newestPrerelease(tie)?.optString("tag_name"))
        assertEquals(null, Updater.newestPrerelease(listOf(rel("v1.0.0", "2026-12-11T09:00:00Z", pre = false))))
    }

    @Test fun nightlySkipsReleasesWithoutThisPlatformsPackage() {
        TestEnv.init()
        fun rel(tag: String, pub: String, vararg files: String) = JSONObject().put("tag_name", tag).put("published_at", pub).put("prerelease", true)
            .put("assets", org.json.JSONArray(files.map { JSONObject().put("name", it).put("browser_download_url", "https://example.invalid/$it") }))
        val os = System.getProperty("os.name").orEmpty().lowercase()
        val mine = when { "win" in os -> "NEKOPLAY-1.msi"; "mac" in os -> if (System.getProperty("os.arch") == "aarch64") "NEKOPLAY-1-arm64.dmg" else "NEKOPLAY-1-x64.dmg"; else -> "nekoplay_1_amd64.deb" }
        val older = rel("v0.8.1-nightly.20261211.4", "2026-12-11T08:00:00Z", mine, "NEKOPLAY-ios-unsigned.ipa")
        val newer = rel("v0.8.1-nightly.20261211.5", "2026-12-11T09:00:00Z", "NEKOPLAY-android-arm64.apk")
        assertEquals("v0.8.1-nightly.20261211.4", Updater.nightlyFor(listOf(newer, older))?.optString("tag_name"))
        // 都没有本平台的包时仍然给最新的那个（让人去网页看）
        val bare = rel("v0.8.1-nightly.20261211.3", "2026-12-11T07:00:00Z")
        assertEquals("v0.8.1-nightly.20261211.5", Updater.nightlyFor(listOf(bare, newer))?.optString("tag_name"))
    }

    @Test fun macPicksDmgForThisCpu() {
        val both = listOf("NEKOPLAY-1.8.4-arm64.dmg", "NEKOPLAY-1.8.4-x64.dmg", "NEKOPLAY-1.8.4.msi", "nekoplay_0.8.4_amd64.deb")
        assertEquals("NEKOPLAY-1.8.4-arm64.dmg", Updater.pickDesktop(both, "Mac OS X", "aarch64"))
        assertEquals("NEKOPLAY-1.8.4-x64.dmg", Updater.pickDesktop(both, "Mac OS X", "x86_64"))
        assertEquals("NEKOPLAY-1.8.4-x64.dmg", Updater.pickDesktop(both.reversed(), "Mac OS X", "x86_64"))
        // 旧版只有一个不带架构的 dmg（Apple 芯片版）：Apple 芯片照用，Intel 机不能装，交给网页
        val old = listOf("NEKOPLAY-1.8.3.dmg", "NEKOPLAY-1.8.3.msi")
        assertEquals("NEKOPLAY-1.8.3.dmg", Updater.pickDesktop(old, "Mac OS X", "aarch64"))
        assertEquals(null, Updater.pickDesktop(old, "Mac OS X", "x86_64"))
        assertEquals("NEKOPLAY-1.8.4.msi", Updater.pickDesktop(both, "Windows 11", "amd64"))
        assertEquals("nekoplay_0.8.4_amd64.deb", Updater.pickDesktop(both, "Linux", "amd64"))
    }

    /** nightly 先发别的平台，Apple 芯片 Mac 的包后补：没补上时停在上一个有包的版本，不会拿到 Intel 的包；补上后才提示新版 */
    @Test fun appleSiliconWaitsForLatePackage() {
        TestEnv.init()
        fun rel(n: Int, vararg files: String) = JSONObject().put("tag_name", "v0.8.6-nightly.20261225.$n").put("published_at", "2026-12-25T0$n:00:00Z")
            .put("prerelease", true)
            .put("assets", org.json.JSONArray(files.map { JSONObject().put("name", it).put("browser_download_url", "https://example.invalid/$n/$it") }))
        val arm = "NEKOPLAY-1.8.6-arm64.dmg"; val intel = "NEKOPLAY-1.8.6-x64.dmg"
        val full = rel(1, arm, intel); val waiting = rel(2, intel, "NEKOPLAY-1.8.6.msi"); val filled = rel(2, intel, "NEKOPLAY-1.8.6.msi", arm)
        fun got(cpu: String, vararg list: JSONObject): String? {
            val by = { names: List<String> -> Updater.pickDesktop(names, "Mac OS X", cpu) }
            return Updater.nightlyFor(list.toList(), by)?.let { Updater.assetOf(it, by)?.url }
        }
        assertEquals("https://example.invalid/1/$arm", got("aarch64", waiting, full))
        assertEquals("https://example.invalid/2/$intel", got("x86_64", waiting, full))
        assertEquals("https://example.invalid/2/$arm", got("aarch64", filled, full))
    }

    @Test fun md5MatchesJdk() {
        val r = Random(42)
        repeat(50) {
            val s = buildString { repeat(r.nextInt(0, 200)) { append(Char(r.nextInt(32, 0x4E00 + 200))) } }
            val want = MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
            assertEquals(want, Hash.md5(s), "md5(\"$s\")")
        }
    }
}
