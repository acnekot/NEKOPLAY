package cc.catsuki.nekoplay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * 资料缓存：音源插件返回的资料、歌单、专辑这些存在本机，网络差或没网时照样有东西显示。
 *
 * 存的是插件返回的原文（[JsSource.call] 成功后记一份），一个接口加一组参数一个文件。读的时候用 [saved] 包住平时联网的那段代码：
 * 里面调插件不联网、也不启动脚本，直接拿存下的原文走同一套解析，所以页面不用为缓存另写一份读写。
 *
 * - 只存 [READ] 里的只读接口。登录、播放地址、私信、搜索、评论都不存；歌单里的歌由 [Store] 存，歌词有自己的缓存。
 * - 按音源分目录。退出登录、换了账号就整个音源清掉；登录过期（插件说没登录）时留着，但账号自己的内容（[PERSONAL]）不再显示。
 * - 总大小和份数有上限，超了先删最久没更新的。算在「歌单与播放记录」里，不跟着「清理数据缓存」走。
 */
object InfoCache {
    /** 会存的接口 → 翻页位置是第几个参数（从 0 数，没有翻页是 -1）。翻页的只存第一页 */
    private val READ = mapOf(
        "account" to -1, "user" to -1, "vipInfo" to -1, "userPlaylists" to -1, "myPlaylists" to -1, "userFollows" to 1, "userFans" to 1,
        "subAlbums" to -1, "subArtists" to -1, "playRecord" to -1, "recentPlays" to -1, "cloud" to -1,
        "album" to -1, "artist" to -1, "artistAlbums" to 1, "artistMvs" to -1, "simiArtists" to -1, "simiSongs" to -1, "simiPlaylists" to -1, "songWiki" to -1,
        "songChorus" to -1, "fmModes" to -1, "playlistInfo" to -1, "profileInfo" to -1, "regions" to -1,
        "daily" to -1, "dailyStyles" to -1, "dailyStyleSongs" to -1, "historyDates" to -1, "historySongs" to -1,
        "toplists" to -1, "recPlaylists" to -1, "categories" to -1, "square" to 1, "newAlbums" to 1, "newSongs" to -1,
        "recMvs" to -1, "topMvs" to -1, "hotRadios" to 0, "radioPrograms" to -1,
    )

    /** 属于登录账号自己的：没登录时不拿存下的出来显示 */
    private val PERSONAL = setOf(
        "account", "vipInfo", "myPlaylists", "subAlbums", "subArtists", "playRecord", "recentPlays", "cloud",
        "daily", "dailyStyles", "dailyStyleSongs", "historyDates", "historySongs",
    )

    /** 单份、总大小、份数的上限 */
    internal const val MAX_ONE = 2 shl 20
    @kotlin.concurrent.Volatile internal var maxBytes = 32L shl 20
    @kotlin.concurrent.Volatile internal var maxFiles = 800
    private const val TRIM_EVERY = 24
    private const val OWNER = "owner"

    private val root get() = File(File(Plat.impl.filesDir, "cache"), "info")
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val epochs = HashMap<String, Int>()
    private val emptyOnce = HashSet<String>()
    private var writes = 0
    /** 还没写完的 */
    private val pending = HashSet<kotlinx.coroutines.Job>()

    /** 清过一次就 +1：内存里的页面数据（PageMemo）跟着作废，开着的页面重新加载 */
    var gen by mutableIntStateOf(0); private set

    /** 某个音源的内容被清掉时通知曲库（由 AppGraph 接线） */
    var onWipe: (pid: String) -> Unit = {}

    /** 「只看存下的」标记，放在协程上下文里；[hit] 读到过，[missed] 有没存过的 */
    class SavedOnly internal constructor() : AbstractCoroutineContextElement(SavedOnly) {
        internal var hit = false
        internal var missed = false
        companion object Key : CoroutineContext.Key<SavedOnly>
    }

    /** 没有存过 */
    class Miss : SourceError("还没有存过这项内容", ErrCode.NOT_FOUND)

    /** 用存下的内容跑一遍 [load]；里面有一样没存过、或根本没用到插件，就是 null */
    suspend fun <T : Any> saved(load: suspend () -> T): T? {
        if (!root.exists()) return null
        val mark = SavedOnly()
        return try {
            withContext(mark) { load() }.takeIf { mark.hit && !mark.missed }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
    }

    /** 联网拿；没拿到就用存下的，也没存过才报错。给「播放整张专辑」这类只要一次结果的操作用 */
    suspend fun <T : Any> orSaved(load: suspend () -> T): T = try { load() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { saved(load) ?: throw e }

    internal suspend fun mark(): SavedOnly? = currentCoroutineContext()[SavedOnly]

    /** [JsSource.call] 在「只看存下的」时走这里 */
    internal suspend fun replay(mark: SavedOnly, pid: String, fn: String, args: JSONArray): Any? {
        val text = if (fn in PERSONAL && !PluginStore.accounts.value.containsKey(pid)) null else withContext(Dispatchers.IO) { read(pid, fn, args) }
        if (text == null) { mark.missed = true; throw Miss() }
        mark.hit = true
        return parse(text)
    }

    /** 插件返回的 JSON 原文 → 值 */
    internal fun parse(out: String?): Any? {
        if (out == null || out == "null") return null
        return when (out.firstOrNull()) { '{' -> JSONObject(out); '[' -> JSONArray(out); else -> JSONArray("[$out]").opt(0) }
    }

    private fun fileOf(pid: String, fn: String, args: JSONArray) =
        File(File(root, pid), fn + "_" + Hash.md5(args.toString().encodeToByteArray()).take(20) + ".json")

    private fun wanted(fn: String, args: JSONArray): Boolean {
        val at = READ[fn] ?: return false
        return at < 0 || args.optInt(at, 0) == 0
    }

    private fun read(pid: String, fn: String, args: JSONArray): String? {
        if (!wanted(fn, args)) return null
        return runCatching { fileOf(pid, fn, args).takeIf { it.exists() }?.readText()?.takeIf { it.isNotEmpty() } }.getOrNull()
    }

    /** 调用开始时记一下；中途换了账号，这次的结果就不存 */
    internal fun epoch(pid: String): Int = synchronized(epochs) { epochs[pid] ?: 0 }

    /** 插件调用成功：账号接口顺便核对是不是换了人，其余该存的存下来 */
    internal suspend fun note(pid: String, epoch: Int, fn: String, args: JSONArray, out: String?) {
        var now = epoch
        if (fn == "account") {
            val uid = (runCatching { parse(out) }.getOrNull() as? JSONObject)?.let { it.opt("uid") ?: it.opt("name") }?.toString() ?: return
            withContext(Dispatchers.IO) { owner(pid, uid) }; now = epoch(pid)
        }
        if (!wanted(fn, args)) return
        val text = out ?: "null"
        if (text.length > MAX_ONE) return
        val v = nextWriteVersion()
        val job = io.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) { runCatching { write(pid, now, fileOf(pid, fn, args), v, text) }.logFailure("InfoCache.write") }
        synchronized(pending) { pending += job }
        job.invokeOnCompletion { synchronized(pending) { pending -= job } }
        job.start()
    }

    private fun write(pid: String, epoch: Int, f: File, version: Long, text: String) {
        synchronized(epochs) {
            if (epoch(pid) != epoch) return
            // 有的插件没连上网时给空列表而不报错：存着内容时，头一次拿到空的先不盖，再拿到一次才算真的空了
            val key = pid + "/" + f.name
            if (blank(text)) { if (f.exists() && !blank(f.readText()) && emptyOnce.add(key)) return } else emptyOnce -= key
            f.writeTextAtomicIfNewer(version, text)
            if (writes++ % TRIM_EVERY == 0) trim()
        }
    }

    private fun blank(s: String) = s == "null" || s == "[]" || s == "{}" || s.startsWith("{\"items\":[]")

    /** 账号对不上就清掉这个音源的；第一次见到（老版本升上来）只记下是谁 */
    private fun owner(pid: String, uid: String) {
        val id = Hash.md5("nekoplay:$uid".encodeToByteArray())
        val f = File(File(root, pid), OWNER)
        val had = synchronized(epochs) {
            val h = runCatching { if (f.exists()) f.readText() else null }.getOrNull()
            if (h == id) return
            if (h == null) runCatching { f.writeTextAtomic(id) }
            h
        }
        if (had == null) { gen++; return }
        // 上一位已经退出、清过了：记下新的就行，这期间存的是没登录时的公开内容，也一起换掉
        wipe(pid, notify = had.isNotEmpty())
        synchronized(epochs) { runCatching { f.writeTextAtomic(id) } }
    }

    /** 清掉一个音源存下的内容：退出登录、换账号时 */
    fun wipe(pid: String, notify: Boolean = true) {
        synchronized(epochs) {
            epochs[pid] = epoch(pid) + 1
            emptyOnce.removeAll { it.startsWith("$pid/") }
            val dir = File(root, pid)
            dir.listFiles()?.forEach { it.delete() }
            runCatching { File(dir, OWNER).writeTextAtomic("") }
        }
        gen++
        if (notify) onWipe(pid)
    }

    /** 插件删掉了：连目录一起删 */
    fun forget(pid: String) {
        synchronized(epochs) {
            epochs[pid] = epoch(pid) + 1
            emptyOnce.removeAll { it.startsWith("$pid/") }
            File(root, pid).deleteRecursively()
        }
        gen++
    }

    private fun trim() {
        val all = root.listFiles()?.flatMap { d -> d.listFiles()?.filter { it.name != OWNER }.orEmpty() }.orEmpty()
        trimOldest(all, maxBytes, maxFiles)
    }

    /** 超过上限时从最久没更新的开始删，删到上限以内 */
    internal fun trimOldest(files: List<File>, maxBytes: Long, maxFiles: Int) {
        var n = files.size
        var sum = files.sumOf { it.length() }
        if (n <= maxFiles && sum <= maxBytes) return
        for ((f, _) in files.map { it to it.lastModified() }.sortedBy { it.second }) {
            if (n <= maxFiles && sum <= maxBytes) return
            val len = f.length()
            if (f.delete()) { n--; sum -= len }
        }
    }

    /** 测试用：等排队的写完 */
    internal suspend fun awaitWrites() = synchronized(pending) { pending.toList() }.forEach { it.join() }
}
