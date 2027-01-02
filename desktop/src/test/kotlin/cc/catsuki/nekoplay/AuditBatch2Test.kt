package cc.catsuki.nekoplay

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 审计批次二回归测试：备份 v3 PBKDF2 加密与权限收敛、皮肤资产备份、跨端续播队列同步、9.6.48 接口 */
class AuditBatch2Test {
    @AfterTest fun tearDown() {
        runCatching { Plugins.delete("_audit_b2") }
        runCatching { Plugins.delete("_audit_perm") }
        runCatching { SkinStore.deleteCustom("_audit_skin") }
    }

    @Test fun pbkdf2Sha256MatchesJvmImplementation() {
        fun jvmPbkdf2(pwd: String, salt: ByteArray, iter: Int, dkLen: Int): ByteArray {
            val spec = PBEKeySpec(pwd.toCharArray(), salt, iter, dkLen * 8)
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        }
        val salt = "nekoplay-salt-16".encodeToByteArray()
        assertContentEquals(
            jvmPbkdf2("short-pw", salt, 1000, 32),
            Sha.pbkdf2Sha256("short-pw".encodeToByteArray(), salt, 1000, 32),
        )
        val longPw = "a".repeat(80)
        assertContentEquals(
            jvmPbkdf2(longPw, salt, 500, 64),
            Sha.pbkdf2Sha256(longPw.encodeToByteArray(), salt, 500, 64),
        )
        assertTrue(Sha.constantTimeEquals("abc123", "abc123"))
        assertFalse(Sha.constantTimeEquals("abc123", "abc124"))
        assertFalse(Sha.constantTimeEquals("abc", "abcd"))
    }

    @OptIn(ExperimentalEncodingApi::class)
    @Test fun backupV3SealUnsealAndV2LegacyCompat() {
        TestEnv.init()
        val raw = JSONObject()
            .put("v", 1)
            .put("at", 1_766_000_000_000L)
            .put("ui", JSONObject().put("theme", 1))
            .put("plugin_perms", JSONObject())
            .put("plugin_overlays", JSONObject())
        assertFalse(Backup.hasLogin(raw), "plugin_perms / plugin_overlays 不应误判为登录凭证")
        assertTrue(Backup.hasLogin(JSONObject(raw.toString()).put("plugin_netease", JSONObject())))

        val sealed = Backup.seal(raw, "s3cr3t-pass")
        assertEquals(3, sealed.getInt("v"))
        assertEquals("pbkdf2-sha256", sealed.getString("kdf"))
        assertEquals(60_000, sealed.getInt("iter"))
        assertTrue(Backup.isEncrypted(sealed))
        assertEquals(1, Backup.unseal(sealed, "s3cr3t-pass").getJSONObject("ui").getInt("theme"))
        assertFails { Backup.unseal(sealed, "wrong-pass") }
        assertFails { Backup.unseal(JSONObject(sealed.toString()).put("mac", "00".repeat(32)), "s3cr3t-pass") }
        assertFails { Backup.unseal(JSONObject(sealed.toString()).put("iter", 500), "s3cr3t-pass") }

        // 构造旧版 v2 MD5 密文包，验证仍可向后兼容解密
        val salt = ByteArray(16) { (it + 1).toByte() }
        val iv = ByteArray(16) { (it + 17).toByte() }
        val pwd = "legacy-pw"
        val base = pwd.encodeToByteArray() + byteArrayOf(0) + salt
        fun hexBytes(hex: String) = ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
        var h1 = hexBytes(Hash.md5(base + "k1".encodeToByteArray()))
        var h2 = hexBytes(Hash.md5(base + "k2".encodeToByteArray()))
        repeat(1500) {
            h1 = hexBytes(Hash.md5(h1 + base))
            h2 = hexBytes(Hash.md5(h2 + base))
        }
        val key = h1 + h2
        val macKey = Hash.md5(key + salt + "mac".encodeToByteArray())
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        val ctB64 = Base64.encode(cipher.doFinal(raw.toString().encodeToByteArray()))
        val saltB64 = Base64.encode(salt)
        val ivB64 = Base64.encode(iv)
        val v2 = JSONObject()
            .put("v", 2)
            .put("enc", "aes256-cbc")
            .put("salt", saltB64)
            .put("iv", ivB64)
            .put("mac", Hash.md5("$macKey|$saltB64|$ivB64|$ctB64"))
            .put("data", ctB64)
        assertEquals(1, Backup.unseal(v2, pwd).getJSONObject("ui").getInt("theme"))
    }

    @Test fun backupApplyPreventsHighRiskPermEscalationAndRestoresSkinAssets() = runBlocking {
        TestEnv.init()
        Store.init()
        val script = """
            // @id _audit_perm
            // @name 权限测试
            // @version 1.0.0
            // @api 4
            // @permissions storage, lan
            nk.register({});
        """.trimIndent()
        val root = JSONObject()
            .put("v", 1)
            .put("at", 1_766_000_000_000L)
            .put("ui", JSONObject())
            .put("plugin_perms", JSONObject().put("g__audit_perm", JSONArray().put("storage")))
            .put("scripts", JSONObject().put("_audit_perm", script))
        Backup.apply(root)
        val granted = PluginPerms.granted("_audit_perm").orEmpty()
        assertTrue("storage" in granted)
        assertFalse("lan" in granted, "备份恢复不应静默授予未授权的高风险 lan 权限")

        // 自定义皮肤贴纸随备份导出并解包还原
        val pngStub = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val assetPath = SkinStore.saveAsset("_audit_skin", pngStub)
        val pack = SkinPack(
            id = "_audit_skin",
            name = "审计皮肤",
            layers = listOf(SkinLayer(id = "l1", type = "image", asset = assetPath)),
        )
        SkinStore.saveCustom(pack)
        val exported = SkinStore.exportBackupPacks()
        assertTrue(exported.length() >= 1)
        File(assetPath).delete()
        SkinStore.deleteCustom("_audit_skin")
        SkinStore.restoreBackupPacks(exported)
        SkinStore.load()
        val restored = SkinStore.customs.firstOrNull { it.id == "_audit_skin" }
        assertTrue(restored != null)
        val restoredAsset = restored.layers.first().asset
        assertTrue(restoredAsset.isNotEmpty() && File(restoredAsset).isFile, "恢复后的贴纸文件应已解包到皮肤目录")
    }

    @Test fun crossResumeSyncsQueueModeFiltersLocalAndPrunesStale() {
        val online1 = Track("p:1", "Song 1", "A", "Al", 180_000L, null)
        val online2 = Track("p:2", "Song 2", "A", "Al", 190_000L, null)
        val dav = Track("dav:/a.flac", "Dav Song", "A", "Al", 200_000L, null, src = "dav:/a.flac", local = true)
        val local = Track("local:1", "Local", "A", "Al", 120_000L, null, src = "file:///tmp/a.mp3", local = true)
        val cd = Track("cd:1", "CD Track", "A", "Al", 150_000L, null, src = "cd:1", local = true)

        assertTrue(CrossResume.isSyncableTrack(online1))
        assertTrue(CrossResume.isSyncableTrack(dav))
        assertFalse(CrossResume.isSyncableTrack(local))
        assertFalse(CrossResume.isSyncableTrack(cd))

        val (filtered, idx) = CrossResume.sliceQueue(listOf(local, online1, cd, dav, online2), curIndex = 3)
        assertEquals(listOf("p:1", "dav:/a.flac", "p:2"), filtered.map { it.id })
        assertEquals(1, idx)

        val big = (0 until 300).map { Track("p:$it", "S$it", "A", "Al", 100_000L, null) }
        val (sliced, sIdx) = CrossResume.sliceQueue(big, curIndex = 150, limit = 200)
        assertEquals(200, sliced.size)
        assertEquals("p:150", sliced[sIdx].id)

        val dev = HandoffDevice("d1", "PC", "desktop", online2, 42_000L, true, 1_770_000_000_000L, queue = filtered, queueIndex = 2, mode = Mode.SHUFFLE)
        val decoded = CrossResume.decodeStrict(CrossResume.encodeState(mapOf(dev.id to dev)))!!["d1"]!!
        assertEquals(Mode.SHUFFLE, decoded.mode)
        assertEquals(2, decoded.queueIndex)
        assertEquals(listOf("p:1", "dav:/a.flac", "p:2"), decoded.queue.map { it.id })
        assertTrue(HandoffSync.needsWrite(dev.copy(mode = Mode.LOOP_ONE), decoded))

        // 过期与设备上限清理：清理超 30 天真实时间戳设备并限制最多 10 台，保留本机
        val now = 1_770_000_000_000L
        val map = LinkedHashMap<String, HandoffDevice>()
        map["me"] = dev.copy(id = "me", updatedAt = now - 60L * 86_400_000L)
        map["stale"] = dev.copy(id = "stale", updatedAt = now - 40L * 86_400_000L)
        for (i in 1..12) map["d$i"] = dev.copy(id = "d$i", updatedAt = now - i * 1_000L)
        val pruned = HandoffSync.prune(map, now, keepId = "me")
        assertTrue("me" in pruned)
        assertFalse("stale" in pruned)
        assertEquals(HandoffSync.MAX_DEVICES, pruned.size)
    }

    @Test fun sourceApi9648MethodsWorkEndToEnd() = runBlocking {
        TestEnv.init()
        val s = Plugins.importAll(
            """
            // @id _audit_b2
            // @name 9648测试
            // @version 1.0.0
            // @api 4
            let savedSpeed = 1.25;
            nk.register({
              songPrivileges(ids) {
                return ids.map((id) => ({ id, fee: 8, st: 0, maxbr: 999000, playMaxLevel: 'lossless', downloadMaxLevel: 'hires', playable: true }));
              },
              sharedPlaylistContributors(id) {
                return [{ uid: '1001', name: '小猫', avatar: '', signature: 'hello' }];
              },
              sharedPlaylistInvite(id, uids) { return { ok: true, count: uids.length }; },
              sharedPlaylistQuit(id) { return { ok: true }; },
              podcastSpeed() { return savedSpeed; },
              setPodcastSpeed(v) { savedSpeed = v; return savedSpeed; },
            });
            """.trimIndent(),
        )
        assertTrue(s.start())
        val priv = SourceApi.songPrivileges(listOf("@_audit_b2:123"))
        assertEquals(999000, priv["@_audit_b2:123"]?.maxBr)
        assertEquals("lossless", priv["@_audit_b2:123"]?.playMaxLevel)

        val contribs = SourceApi.sharedPlaylistContributors("@_audit_b2:pl1")
        assertEquals(1, contribs.size)
        assertEquals("小猫", contribs[0].name)
        SourceApi.sharedPlaylistInvite("@_audit_b2:pl1", listOf("@_audit_b2:2002"))
        SourceApi.sharedPlaylistQuit("@_audit_b2:pl1")

        assertEquals(1.25f, SourceApi.podcastSpeed("_audit_b2"))
        assertEquals(1.5f, SourceApi.setPodcastSpeed("_audit_b2", 1.5f))
        assertEquals(1.5f, SourceApi.podcastSpeed("_audit_b2"))
    }
}
