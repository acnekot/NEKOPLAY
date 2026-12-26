package cc.catsuki.nekoplay

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 动态封面（设置 → 尝鲜功能 → 动态封面）：没声音的短视频，地址从音源插件的 dynamicCover 来。
 * 先整个下到缓存里再循环放，免得每循环一遍都走一次网络；按流量计费的网络上只用已经下好的，不新下。
 */
object MotionCovers {
    const val LAB = "motionCover"
    /** 单个视频的上限和总共留多少；都是给手机省地方 */
    private const val MAX_ONE = 20L shl 20
    private const val MAX_ALL = 80L shl 20
    private val lock = Mutex()
    /** 确认过没有动态封面的歌，这次打开应用里不再问 */
    private val none = HashSet<String>()

    private val dir: File get() = File(Plat.impl.cacheDir, "motion")
    private fun fileOf(id: String) = File(dir, Hash.md5(id) + ".mp4")

    /** 测试时换成假的下载 */
    internal var fetch: (String) -> ByteArray = ::download

    private fun download(url: String): ByteArray {
        val req = okhttp3.Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").apply { MediaHeaders.forUrl(url).forEach { (k, v) -> header(k, v) } }.build()
        return SourceApi.http.newCall(req).execute().use { r ->
            if (r.code != 200) throw SourceError("动态封面下载失败（${r.code}）", ErrCode.NETWORK)
            PluginNet.readCapped(r.body!!, MAX_ONE)
        }
    }
    internal fun useRealFetch() { fetch = ::download }

    /** 这首歌的动态封面文件；没有、下不了时是 null */
    suspend fun file(id: String): File? = withContext(Dispatchers.IO) {
        lock.withLock {
            val f = fileOf(id)
            if (f.exists() && f.length() > 0) return@withLock f
            if (id in none || Plat.impl.metered()) return@withLock null
            val url = SourceApi.dynamicCover(id)
            if (url == null) { none.add(id); return@withLock null }
            val bytes = fetch(url)
            dir.mkdirs()
            // 先写半截文件再改名：中途退出不会留下放不了的视频
            val part = File(dir, f.name + ".part")
            part.writeBytes(bytes)
            if (!part.renameTo(f)) { part.delete(); return@withLock null }
            trim(f)
            f
        }
    }

    /** 超过上限时从最早下的删起，刚下的留着 */
    internal fun trim(keep: File, max: Long = MAX_ALL) {
        val all = dir.listFiles()?.filter { it.name != keep.name }?.sortedBy { it.lastModified() } ?: return
        var sum = keep.length() + all.sumOf { it.length() }
        for (f in all) { if (sum <= max) break; sum -= f.length(); f.delete() }
    }

    internal fun clear() { none.clear(); dir.deleteRecursively() }
}
