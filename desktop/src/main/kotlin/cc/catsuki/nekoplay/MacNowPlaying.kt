package cc.catsuki.nekoplay

import com.sun.jna.Callback
import com.sun.jna.CallbackReference
import com.sun.jna.Memory
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import java.awt.EventQueue
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * macOS 控制中心 / 菜单栏「正在播放」、键盘媒体键、耳机和蓝牙按键：
 * 把当前会话（[Now]，投放时就是设备那边）写进 MPNowPlayingInfoCenter，MPRemoteCommandCenter 的命令转给 [Ctl]。
 * 全部用 JNA 调 Objective-C 运行时（[MacObjC]），不另带原生库；AppKit 对象只在主线程上碰。
 * 出问题时可以用启动参数 -Dnekoplay.mac.nowPlaying=off 整个关掉，-Dnekoplay.mac.nowPlaying.cover=off 只关封面。
 */
internal object MacNowPlaying {
    /** 要发布给系统的一份状态 */
    data class Info(val id: String, val title: String, val artist: String, val album: String, val cover: String?, val durationMs: Long,
                    val positionMs: Long, val playing: Boolean, val canNext: Boolean, val canPrev: Boolean)

    /** 当前会话 → 要发布的状态；没有歌时为 null（清掉控制中心里的条目） */
    fun infoOf(st: PlayState, position: Long, posKnown: Boolean = true): Info? {
        val t = st.current ?: return null
        val dur = t.durationMs.coerceIn(0L, 7L * 24 * 60 * 60 * 1000)
        val pos = if (posKnown) position.coerceIn(0L, if (dur > 0) dur else Long.MAX_VALUE) else 0L
        return Info(t.id, t.title, t.artist, t.album, t.cover?.takeIf { it.isNotBlank() }, dur, pos, st.playing && !st.loading,
            st.queue.size > 1 || st.fm, st.queue.size > 1 || pos > 3000)
    }

    /** 需要重新写一次 nowPlayingInfo：换歌、播放 / 暂停、能不能切歌变了，或者进度和按速率推算的差出 1.5 秒（拖了进度） */
    fun needsPush(prev: Info?, cur: Info, prevAt: Long, now: Long): Boolean {
        if (prev == null) return true
        if (prev.copy(positionMs = 0) != cur.copy(positionMs = 0)) return true
        val expected = if (prev.playing) prev.positionMs + (now - prevAt) else prev.positionMs
        return abs(cur.positionMs - expected) > 1500
    }

    /** 系统发来的命令 */
    enum class Cmd { PLAY, PAUSE, TOGGLE, NEXT, PREV, SEEK, STOP }

    /** 在 AWT 线程上执行系统命令；seekMs 只对 SEEK 有用。返回 false 表示这条命令现在做不了 */
    fun run(cmd: Cmd, seekMs: Long = 0): Boolean {
        val st = Now.state.value
        val info = infoOf(st, Now.position.value, Now.posKnown.value) ?: return false
        val playing = if (st.loading) st.want else Now.isPlaying
        when (cmd) {
            Cmd.PLAY -> if (!playing) Ctl.toggle()
            Cmd.PAUSE, Cmd.STOP -> if (playing) Ctl.pause()
            Cmd.TOGGLE -> Ctl.toggle()
            Cmd.NEXT -> if (info.canNext) Ctl.next() else return false
            Cmd.PREV -> if (info.canPrev) Ctl.prev() else return false
            Cmd.SEEK -> if (info.durationMs > 0 && !st.loading) Ctl.seek(seekMs.coerceIn(0, info.durationMs)) else return false
        }
        return true
    }

    // ---------- 原生部分 ----------
    private val off = System.getProperty("nekoplay.mac.nowPlaying") == "off"
    private val coverOff = System.getProperty("nekoplay.mac.nowPlaying.cover") == "off"
    private val mp: NativeLibrary? by lazy {
        listOf("/System/Library/Frameworks/MediaPlayer.framework/MediaPlayer", "MediaPlayer").firstNotNullOfOrNull { runCatching { NativeLibrary.getInstance(it) }.getOrNull() }
    }

    /** MediaPlayer 里的 NSString 常量；读不到时用它们的实际取值 */
    private fun key(name: String, fallback: String): Pointer? =
        runCatching { mp?.getGlobalVariableAddress(name)?.getPointer(0) }.getOrNull() ?: MacObjC.str(fallback)

    /** 命令处理方法：self, _cmd, MPRemoteCommandEvent → MPRemoteCommandHandlerStatus（0 成功，200 失败） */
    private interface Handler : Callback { fun invoke(self: Pointer?, sel: Pointer?, event: Pointer?): Long }

    private fun handler(cmd: Cmd) = object : Handler {
        override fun invoke(self: Pointer?, sel: Pointer?, event: Pointer?): Long {
            val seek = if (cmd == Cmd.SEEK) (MacObjC.msgDouble(event, "positionTime") * 1000).toLong() else 0L
            val st = Now.state.value
            // 判断能不能做要在这里同步给出结果；真正执行切到 AWT 线程
            val ok = infoOf(st, Now.position.value, Now.posKnown.value)?.let { i ->
                when (cmd) { Cmd.NEXT -> i.canNext; Cmd.PREV -> i.canPrev; Cmd.SEEK -> i.durationMs > 0; else -> true }
            } ?: false
            if (ok) EventQueue.invokeLater { runCatching { run(cmd, seek) } }
            return if (ok) 0L else 200L
        }
    }

    // JNA 回调要一直有强引用
    private val handlers = Cmd.entries.associateWith { handler(it) }
    private fun selOf(c: Cmd) = "nk" + c.name.lowercase() + ":"

    private val target: Pointer? by lazy {
        val name = "NKNowPlayingTarget"
        val c = MacObjC.cls(name) ?: run {
            val k = MacObjC.fn("objc_allocateClassPair")?.invokePointer(arrayOf(MacObjC.cls("NSObject"), name, 0L)) ?: return@lazy null
            val add = MacObjC.fn("class_addMethod") ?: return@lazy null
            handlers.forEach { (cmd, h) -> add.invokeInt(arrayOf(k, MacObjC.sel(selOf(cmd)), h, "q@:@")) }
            MacObjC.fn("objc_registerClassPair")?.invokeVoid(arrayOf(k))
            k
        }
        MacObjC.msg(MacObjC.msg(c, "alloc"), "init")
    }

    private val center: Pointer? get() = MacObjC.msg(MacObjC.cls("MPNowPlayingInfoCenter"), "defaultCenter")
    private val commands: Pointer? get() = MacObjC.msg(MacObjC.cls("MPRemoteCommandCenter"), "sharedCommandCenter")

    private val commandNames = mapOf(Cmd.PLAY to "playCommand", Cmd.PAUSE to "pauseCommand", Cmd.TOGGLE to "togglePlayPauseCommand",
        Cmd.NEXT to "nextTrackCommand", Cmd.PREV to "previousTrackCommand", Cmd.SEEK to "changePlaybackPositionCommand", Cmd.STOP to "stopCommand")

    /** 主线程：给每个命令挂上处理方法 */
    private fun register(): Boolean {
        val cc = commands ?: return false
        val t = target ?: return false
        commandNames.forEach { (k, n) ->
            val c = MacObjC.msg(cc, n) ?: return@forEach
            MacObjC.msgVoid(c, "addTarget:action:", t, MacObjC.sel(selOf(k)))
            MacObjC.msgVoid(c, "setEnabled:", 1)
        }
        return true
    }

    private fun unregister() {
        val cc = commands ?: return
        val t = target ?: return
        commandNames.values.forEach { n -> MacObjC.msg(cc, n)?.let { MacObjC.msgVoid(it, "removeTarget:", t) } }
        center?.let { MacObjC.msgVoid(it, "setNowPlayingInfo:", null); MacObjC.msgVoid(it, "setPlaybackState:", 0L) }
    }

    // ---------- 封面：MPMediaItemArtwork 只能用 block 给图 ----------
    /** block 的 invoke：(block, CGSize) → NSImage；CGSize 是两个 double，按调用约定和两个 double 参数一样传 */
    private interface ImageBlock : Callback { fun invoke(block: Pointer?, w: Double, h: Double): Pointer? }
    @Volatile private var image: Pointer? = null // 当前封面 NSImage（retain 着）
    private val imageFn = object : ImageBlock { override fun invoke(block: Pointer?, w: Double, h: Double): Pointer? = image }

    /** 全局 block（不捕获变量，永不释放）：isa, flags, reserved, invoke, descriptor */
    internal fun globalBlock(isa: Pointer, fn: Callback, signature: String): Memory {
        val sig = Memory(signature.length + 1L).apply { setString(0, signature, "US-ASCII") }
        val desc = Memory(24).apply { setLong(0, 0); setLong(8, 32); setPointer(16, sig) }
        return Memory(32).apply {
            setPointer(0, isa)
            setInt(8, (1 shl 28) or (1 shl 30)) // BLOCK_IS_GLOBAL | BLOCK_HAS_SIGNATURE
            setInt(12, 0)
            setPointer(16, CallbackReference.getFunctionPointer(fn))
            setPointer(24, desc)
        }.also { keep.addAll(listOf(it, sig, desc)) }
    }
    private val keep = mutableListOf<Any>()
    private val imageBlock: Pointer? by lazy {
        val isa = runCatching { NativeLibrary.getProcess().getGlobalVariableAddress("_NSConcreteGlobalBlock") }.getOrNull() ?: return@lazy null
        globalBlock(isa, imageFn, "@24@?0{CGSize=dd}8")
    }

    /** 读封面图片的字节（工作线程）；本地文件或 http(s)，最大 8 MB */
    private fun coverBytes(url: String): ByteArray? = runCatching {
        val u = URI(url)
        when (u.scheme?.lowercase()) {
            "file" -> File(u).takeIf { it.isFile && it.length() < 8 shl 20 }?.readBytes()
            "http", "https" -> (u.toURL().openConnection() as HttpURLConnection).run {
                connectTimeout = 5000; readTimeout = 8000; instanceFollowRedirects = true
                setRequestProperty("User-Agent", "NEKOPLAY")
                try { if (responseCode == 200) inputStream.use { it.readNBytes(8 shl 20) } else null } finally { disconnect() }
            }
            null -> File(url).takeIf { it.isFile && it.length() < 8 shl 20 }?.readBytes()
            else -> null
        }
    }.getOrNull()?.takeIf { it.isNotEmpty() }

    // 下面两个只在主线程上碰
    private var artKey: String? = null
    private var art: Pointer? = null // 当前 MPMediaItemArtwork（retain 着）

    /** 主线程：换了封面时把字节做成 NSImage 和 MPMediaItemArtwork；同一张封面沿用上次的 */
    private fun artworkFor(key: String?, bytes: ByteArray?): Pointer? {
        if (key == artKey) return art
        artKey = key
        art?.let { MacObjC.msgVoid(it, "release") }
        art = null
        if (key == null || bytes == null || coverOff) return null
        val blk = imageBlock ?: return null
        val m = Memory(bytes.size.toLong()).apply { write(0, bytes, 0, bytes.size) }
        val data = MacObjC.msg(MacObjC.cls("NSData"), "dataWithBytes:length:", m, bytes.size.toLong()) ?: return null
        val img = MacObjC.msg(MacObjC.msg(MacObjC.cls("NSImage"), "alloc"), "initWithData:", data) ?: return null
        val old = image
        image = img
        old?.let { MacObjC.msgVoid(it, "release") }
        // CGSize 按值传：两个 double
        art = MacObjC.msg(MacObjC.msg(MacObjC.cls("MPMediaItemArtwork"), "alloc"), "initWithBoundsSize:requestHandler:", 600.0, 600.0, blk)
        return art
    }

    /** 主线程：写一次 nowPlayingInfo 和播放状态 */
    private fun publish(i: Info?, coverKey: String?, cover: ByteArray?) {
        val c = center ?: return
        if (i == null) { MacObjC.msgVoid(c, "setNowPlayingInfo:", null); MacObjC.msgVoid(c, "setPlaybackState:", 3L); return }
        val d = MacObjC.msg(MacObjC.cls("NSMutableDictionary"), "dictionary") ?: return
        fun put(v: Pointer?, k: Pointer?) { if (v != null && k != null) MacObjC.msgVoid(d, "setObject:forKey:", v, k) }
        fun num(x: Double) = MacObjC.msg(MacObjC.cls("NSNumber"), "numberWithDouble:", x)
        put(MacObjC.str(i.title), key("MPMediaItemPropertyTitle", "title"))
        put(MacObjC.str(i.artist), key("MPMediaItemPropertyArtist", "artist"))
        if (i.album.isNotEmpty()) put(MacObjC.str(i.album), key("MPMediaItemPropertyAlbumTitle", "albumTitle"))
        if (i.durationMs > 0) put(num(i.durationMs / 1000.0), key("MPMediaItemPropertyPlaybackDuration", "playbackDuration"))
        put(num(i.positionMs / 1000.0), key("MPNowPlayingInfoPropertyElapsedPlaybackTime", "MPNowPlayingInfoPropertyElapsedPlaybackTime"))
        put(num(if (i.playing) 1.0 else 0.0), key("MPNowPlayingInfoPropertyPlaybackRate", "MPNowPlayingInfoPropertyPlaybackRate"))
        put(num(1.0), key("MPNowPlayingInfoPropertyDefaultPlaybackRate", "MPNowPlayingInfoPropertyDefaultPlaybackRate"))
        runCatching { artworkFor(coverKey, cover) }.getOrNull()?.let { put(it, key("MPMediaItemPropertyArtwork", "artwork")) }
        MacObjC.msgVoid(c, "setNowPlayingInfo:", d)
        MacObjC.msgVoid(c, "setPlaybackState:", if (i.playing) 1L else 2L)
        commands?.let { cc ->
            MacObjC.msg(cc, "nextTrackCommand")?.let { MacObjC.msgVoid(it, "setEnabled:", if (i.canNext) 1 else 0) }
            MacObjC.msg(cc, "previousTrackCommand")?.let { MacObjC.msgVoid(it, "setEnabled:", if (i.canPrev) 1 else 0) }
            MacObjC.msg(cc, "changePlaybackPositionCommand")?.let { MacObjC.msgVoid(it, "setEnabled:", if (i.durationMs > 0) 1 else 0) }
        }
    }

    /** 开始把播放状态发给系统；不是 macOS 或者原生调用不可用时什么都不做。返回停止函数 */
    fun attach(): () -> Unit {
        if (!MacObjC.isMac || off || !MacObjC.ok || !MacObjC.canMain || mp == null) return {}
        val stopped = AtomicBoolean(false)
        MacObjC.main { if (!stopped.get()) runCatching { register() }.onFailure { Debug.log("nowplaying", 0, 0, "register", it.toString()) } }
        val worker = Thread({
            var prev: Info? = null
            var prevAt = 0L
            var coverUrl: String? = null
            var coverData: ByteArray? = null
            try {
                while (!stopped.get()) {
                    val cur = infoOf(Now.state.value, Now.position.value, Now.posKnown.value)
                    val now = System.currentTimeMillis()
                    if (cur == null) {
                        if (prev != null) MacObjC.main { publish(null, null, null) }
                        prev = null
                    } else if (needsPush(prev, cur, prevAt, now)) {
                        // 换了封面才重新下载；下载在这个线程上做，不卡主线程
                        if (cur.cover != coverUrl) { coverUrl = cur.cover; coverData = if (coverOff) null else cur.cover?.let { coverBytes(it) } }
                        val key = coverUrl?.takeIf { coverData != null }
                        val bytes = coverData
                        MacObjC.main { if (!stopped.get()) runCatching { publish(cur, key, bytes) } }
                        prev = cur
                        prevAt = now
                    }
                    Thread.sleep(250)
                }
            } catch (_: InterruptedException) {
            } catch (e: Throwable) {
                Debug.log("nowplaying", 0, 0, "worker", e.toString())
            }
        }, "neko-mac-nowplaying").apply { isDaemon = true }
        worker.start()
        return {
            stopped.set(true)
            worker.interrupt()
            MacObjC.main { runCatching { unregister() } }
        }
    }
}
