package cc.catsuki.nekoplay

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * 桌面端音频磁盘缓存（上限 1GB，LRU 淘汰）：
 * - 普通在线曲目边播边后台落盘，再次播放直接读本地文件；
 * - 严格遵守 `openOnline()` 语义：受限/试听/借用音频绝不调用此缓存；
 * - 清理时递增代数，阻止进行中的下载把旧文件重新写回。
 */
internal class DesktopAudioCache(
    cacheRoot: File,
    private val maxBytes: Long = Covers.SONGS,
    private val trimTargetBytes: Long = (maxBytes * 9L) / 10L,
    private val http: () -> OkHttpClient = { SourceApi.http },
) {
    private val dir = File(cacheRoot, "audio").apply { mkdirs() }
    private val downloading = HashSet<String>()
    private val clearGen = AtomicInteger(0)
    private val pool = Executors.newFixedThreadPool(2) { r ->
        Thread(r, "audio-cache").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }

    init {
        dir.listFiles()?.filter { it.name.endsWith(".part") }?.forEach { runCatching { it.delete() } }
    }

    internal fun keyHash(key: String): String =
        Sha.hex(Sha.sha256(key.encodeToByteArray())).take(24)

    internal fun extOf(url: String, contentType: String? = null): String {
        val fromUrl = url.substringBefore('?').substringAfterLast('/').substringAfterLast('.', "").lowercase()
        if (fromUrl in AUDIO_EXTS) return fromUrl
        val ct = contentType.orEmpty().lowercase()
        return when {
            "flac" in ct -> "flac"
            "mpeg" in ct || "mp3" in ct -> "mp3"
            "mp4" in ct || "aac" in ct || "m4a" in ct -> "m4a"
            "ogg" in ct || "opus" in ct -> "ogg"
            "wav" in ct -> "wav"
            else -> "bin"
        }
    }

    fun cachedFile(key: String): File? {
        if (key.isBlank()) return null
        val prefix = keyHash(key) + "."
        val f = dir.listFiles()?.firstOrNull {
            it.isFile && it.name.startsWith(prefix) && !it.name.endsWith(".part") && it.length() > 0L
        } ?: return null
        runCatching { f.setLastModified(System.currentTimeMillis()) }
        return f
    }

    fun isCached(key: String): Boolean = cachedFile(key) != null

    fun cacheBytes(): Long =
        dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") }?.sumOf { it.length() } ?: 0L

    fun clear() {
        clearGen.incrementAndGet()
        dir.listFiles()?.forEach { runCatching { it.delete() } }
    }

    fun fetchAsync(url: String, key: String) {
        if (key.isBlank() || !url.startsWith("http", ignoreCase = true)) return
        if (isCached(key)) return
        synchronized(downloading) {
            if (!downloading.add(key)) return
        }
        val gen = clearGen.get()
        pool.execute {
            try {
                fetchSync(url, key, gen)
            } catch (_: Throwable) {
            } finally {
                synchronized(downloading) { downloading.remove(key) }
            }
        }
    }

    /** 同步下载并落盘（也供单元测试直接验证） */
    internal fun fetchSync(url: String, key: String, gen: Int = clearGen.get()): File? {
        if (key.isBlank() || !url.startsWith("http", ignoreCase = true)) return null
        val reqBuilder = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0")
        MediaHeaders.forUrl(url).forEach { (k, v) -> reqBuilder.header(k, v) }
        val resp = http().newCall(reqBuilder.build()).execute()
        resp.use { r ->
            if (!r.isSuccessful) return null
            val body = r.body ?: return null
            val ext = extOf(url, r.header("Content-Type"))
            val hash = keyHash(key)
            val part = File(dir, "$hash.$ext.part")
            val target = File(dir, "$hash.$ext")
            try {
                body.byteStream().use { ins ->
                    part.outputStream().buffered().use { out ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            if (gen != clearGen.get()) {
                                runCatching { part.delete() }
                                return null
                            }
                            val n = ins.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                        }
                    }
                }
                if (gen != clearGen.get() || part.length() <= 0L) {
                    runCatching { part.delete() }
                    return null
                }
                runCatching { AtomicMove.replace(part, target) }.getOrElse {
                    if (target.exists()) target.delete()
                    if (!part.renameTo(target)) {
                        part.delete()
                        return null
                    }
                }
                trim()
                return target
            } catch (e: Throwable) {
                runCatching { part.delete() }
                throw e
            }
        }
    }

    /** 超过 [maxBytes] 时按最近使用时间从旧到新清理至 [trimTargetBytes] */
    internal fun trim() {
        val files = dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") } ?: return
        var total = files.sumOf { it.length() }
        if (total <= maxBytes) return
        for (f in files.sortedBy { it.lastModified() }) {
            val len = f.length()
            if (f.delete()) total -= len
            if (total <= trimTargetBytes) break
        }
    }

    companion object {
        private val AUDIO_EXTS = setOf("flac", "mp3", "m4a", "aac", "mp4", "wav", "ogg", "opus", "webm")
    }
}
