package cc.catsuki.nekoplay

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File

/**
 * 把本机的歌传到音源账号的云盘（设置 → 尝鲜功能 → 云盘上传）。只在用户点了「上传」时才传，一次传一首，不存盘、不会重启后接着传。
 * 怎么传由音源插件的 cloudUpload 决定，文件内容走 [PluginFiles]。
 */
object CloudUpload {
    enum class State { WAITING, UPLOADING, DONE, EXISTED, FAILED }
    data class Item(val track: Track, val pid: String, val state: State, val error: String = "") {
        val busy: Boolean get() = state == State.WAITING || state == State.UPLOADING
    }

    /** 歌曲 id → 这次打开应用以来的上传情况 */
    val items = MutableStateFlow<Map<String, Item>>(emptyMap())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val one = Mutex()
    private val jobs = HashMap<String, Job>()
    /** 最后点上传的那首：后点的先等它，几个协程一起抢锁时顺序不会乱 */
    private var tail: Job? = null

    /** 能传到哪些账号：开关打开、插件支持、登录着 */
    fun targets(): List<JsSource> =
        if (!Labs.on("cloudUp")) emptyList() else PluginStore.accounts.value.let { acc -> Plugins.enabledSources.filter { it.has("cloudUpload") && it.id in acc } }

    /** 本机扫描到的歌对应的文件；WebDAV、CD、在线的歌没有 */
    fun fileOf(t: Track): File? = t.src?.takeIf { it.startsWith("file:") }?.let { runCatching { File(java.net.URI(it)) }.getOrNull() }
    fun canUpload(t: Track): Boolean = fileOf(t) != null && targets().isNotEmpty()

    fun add(pid: String, t: Track) {
        if (items.value[t.id]?.busy == true) return
        put(Item(t, pid, State.WAITING))
        val job = synchronized(jobs) {
            val before = tail
            scope.launch(start = CoroutineStart.LAZY) { upload(before, pid, t) }.also { tail = it; jobs[t.id] = it }
        }
        job.start()
    }

    private suspend fun upload(before: Job?, pid: String, t: Track) {
        try {
            // 前一首可能是等着的时候被取消的，更早的还在传，所以等完还要拿锁
            before?.join()
            one.withLock { put(Item(t, pid, State.UPLOADING)); put(Item(t, pid, send(pid, t))) }
        } catch (e: CancellationException) { throw e }
        catch (e: Throwable) { put(Item(t, pid, State.FAILED, e.message.orEmpty())) }
        finally { synchronized(jobs) { jobs.remove(t.id) } }
    }

    fun cancel(id: String) {
        synchronized(jobs) { jobs.remove(id) }?.cancel()
        synchronized(this) { items.value = items.value - id }
    }

    @Synchronized private fun put(i: Item) { items.value = items.value + (i.track.id to i) }

    private suspend fun send(pid: String, t: Track): State {
        val s = Plugins.get(pid)?.takeIf { Plugins.on(pid) && it.start() && it.has("cloudUpload") } ?: throw SourceError("这个音源不能上传", ErrCode.UNSUPPORTED)
        val f = fileOf(t)?.takeIf { it.isFile } ?: throw SourceError("文件不在了", ErrCode.NOT_FOUND)
        val ext = f.name.substringAfterLast('.', "").lowercase()
        val handle = PluginFiles.grant(s, f)
        try {
            val r = s.call(
                "cloudUpload",
                JSONObject().put("handle", handle).put("name", f.name).put("ext", ext).put("mime", mime(ext)).put("size", f.length()).put("md5", Hash.md5(f))
                    .put("title", t.title).put("artist", t.artist).put("album", t.album).put("duration", t.durationMs),
            ) as? JSONObject
            return if (r?.optBoolean("existed") == true) State.EXISTED else State.DONE
        } finally { PluginFiles.revoke(handle) }
    }

    private fun mime(ext: String) = when (ext) {
        "flac" -> "audio/flac"; "wav" -> "audio/wav"; "m4a", "mp4" -> "audio/mp4"; "aac" -> "audio/aac"; "ogg", "opus" -> "audio/ogg"; "ape" -> "audio/ape"
        "wma" -> "audio/x-ms-wma"; else -> "audio/mpeg"
    }
}
