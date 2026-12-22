package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import cc.catsuki.nekoplay.ui.settings.StoragePage
import cc.catsuki.nekoplay.ui.settings.storageScanOverride
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 存储空间管理的「应用内占用」：目录归类、比例、两种视图都能画出来（设了 SHOT_DIR 时存图） */
class StorageAppViewTest {
    @AfterTest fun tearDown() { storageScanOverride = null }

    private fun sized(f: File, bytes: Long) {
        f.parentFile.mkdirs()
        RandomAccessFile(f, "rw").use { it.setLength(bytes) }
    }

    @Test fun scanSortsDirectoriesIntoParts() {
        val root = Files.createTempDirectory("np-storage").toFile()
        try {
            val files = File(root, "files"); val cache = File(root, "cache"); val dl = File(files, "downloads")
            sized(File(files, "plugins/netease.js"), 300)
            sized(File(files, "cache/liked.json"), 200)
            sized(File(files, "skins/a/skin.json"), 50)
            sized(File(files, "fonts/custom-font"), 70)
            sized(File(files, "crash/1.txt"), 10)
            sized(File(files, "stats.json"), 40)
            sized(File(dl, "song.flac"), 9_999)
            sized(File(cache, "audio/x.bin"), 1_000)
            sized(File(cache, "img/y.bin"), 400)
            sized(File(cache, "update/z.apk"), 30)
            val prefs = File(root, "ui.properties").also { sized(it, 5) }
            val parts = AppUsageScan.scan(files, cache, listOf(prefs), dl, downloadBytes = 2_000)
            assertEquals(300L, parts[AppPart.PLUGIN])
            assertEquals(200L, parts[AppPart.LIBRARY])
            assertEquals(120L, parts[AppPart.SKIN])
            assertEquals(10L, parts[AppPart.LOG])
            assertEquals(45L, parts[AppPart.SETTINGS], "files 里没归类的文件和平台给的设置文件")
            assertEquals(2_000L, parts[AppPart.DOWNLOAD], "下载目录在 files 里时不重复计算，用下载列表的大小")
            assertEquals(1_000L, parts[AppPart.AUDIO])
            assertEquals(400L, parts[AppPart.IMAGE])
            assertEquals(30L, parts[AppPart.OTHER_CACHE])
            assertEquals(AppPart.DOWNLOAD, AppUsageScan.legend(parts).first().first)
            assertTrue(AppUsageScan.legend(parts).none { it.second == 0L })
        } finally { root.deleteRecursively() }
    }

    @Test fun fractionsSumToOneAndKeepSmallPartsVisible() {
        val parts = mapOf(AppPart.DOWNLOAD to 10_000_000_000L, AppPart.AUDIO to 1_000_000_000L, AppPart.LOG to 1_000L)
        val f = AppUsageScan.fractions(parts)
        assertTrue(abs(f.values.sum() - 1f) < 0.001f)
        assertTrue(f.getValue(AppPart.LOG) >= 0.012f, "很小的分类也要看得见")
        assertEquals(0f, f.getValue(AppPart.PLUGIN))
        assertTrue(AppUsageScan.fractions(emptyMap()).values.all { it == 0f })
    }

    @Test fun bothViewsRender() {
        TestEnv.init()
        val dir = System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() } }
        val gb = 1024L * 1024 * 1024
        val mb = 1024L * 1024
        val dev = StorageStats(totalBytes = 256 * gb, availableBytes = 88 * gb)
        val summary = StorageCalc.summarize(cacheBytes = 742 * mb + 186 * mb, downloadBytes = 3 * gb + 412 * mb, dev = dev)
        val usage = linkedMapOf(
            AppPart.AUDIO to 742 * mb, AppPart.IMAGE to 186 * mb, AppPart.OTHER_CACHE to 23 * mb,
            AppPart.DOWNLOAD to 3 * gb + 412 * mb, AppPart.LIBRARY to 38 * mb, AppPart.PLUGIN to 4 * mb,
            AppPart.MIX to 61 * mb, AppPart.SKIN to 17 * mb, AppPart.SETTINGS to 2 * mb, AppPart.LOG to 300 * 1024L,
        )
        storageScanOverride = { summary to usage }
        val keepLang = Plat.prefs("ui").getString("lang", I18n.AUTO) ?: I18n.AUTO
        I18n.set(I18n.ZH_CN)
        try {
            for ((tag, pal) in listOf("dark" to Dark, "light" to Light)) for (app in listOf(false, true)) {
                val nav = Nav()
                val dens = 2f
                val s = ImageComposeScene((412 * dens).toInt(), (892 * dens).toInt(), Density(dens)) {
                    CompositionLocalProvider(LocalPal provides pal, LocalNav provides nav) {
                        Box(Modifier.fillMaxSize().background(pal.page)) { StoragePage(startAppView = app) }
                    }
                }
                try {
                    var t = 0L
                    while (t <= 2_000) { s.render(t * 1_000_000); Thread.sleep(8); t += 16 }
                    val img = s.render(t * 1_000_000)
                    dir?.let { File(it, "${if (app) "app" else "device"}-$tag.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
                } finally { s.close() }
            }
        } finally { I18n.set(keepLang) }
    }
}
