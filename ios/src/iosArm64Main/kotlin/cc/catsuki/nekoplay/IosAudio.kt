package cc.catsuki.nekoplay

import java.io.File
import kotlinx.cinterop.*
import kotlinx.coroutines.*
import platform.AVFoundation.*
import platform.AVFAudio.*
import platform.CoreMedia.*
import platform.Foundation.*
import platform.MediaPlayer.*
import platform.UIKit.*
import platform.darwin.NSObject

/**
 * iOS 播放内核：AVQueuePlayer（排好下一首就能无缝接上）。
 * 边播边把整首歌下载进缓存（最多 1GB），下次播放直接读本地文件。
 * 锁屏 / 控制中心 / 耳机按键：MPNowPlayingInfoCenter + MPRemoteCommandCenter。
 */
class IosAudio(cacheRoot: File) : Audio {
    override var listener: Audio.Listener? = null
    private val player = AVQueuePlayer()
    private val dir = File(cacheRoot, "audio").apply { mkdirs() }
    private val scope = MainScope()
    private var cur: AVPlayerItem? = null
    private var next: AVPlayerItem? = null
    private var curMeta: Track? = null
    private var nextMeta: Track? = null
    private var nextKey: Pair<String?, String>? = null
    private var lastPlaying = false
    private var lastBuffering = false
    private var reportedError: AVPlayerItem? = null
    private var observer: Any? = null
    private val downloading = HashSet<String>()
    private var artwork: MPMediaItemArtwork? = null
    private var artworkFor: String? = null
    private var routeObserver: Any? = null
    /** 切换输出时进度被系统重置的保护（#145）：上一次可信的进度、最近一次主动跳转 / 换歌 / 换输出的时间（秒，系统启动后） */
    private var goodPos = 0L
    private var actedAt = 0.0
    private var routeAt = -100.0
    private var suspectAt = -1.0
    private fun uptime() = NSProcessInfo.processInfo.systemUptime

    init {
        // 旧版本存成 .a 的缓存放不了，清掉
        dir.listFiles()?.filter { it.name.endsWith(".a") }?.forEach { it.delete() }
        runCatching {
            val s = AVAudioSession.sharedInstance()
            // 长时音频（音乐）：路由到 HomePod 等 AirPlay 2 设备时用加长缓冲，播放进度按音箱实际出声算（#145）
            if (!s.setCategory(AVAudioSessionCategoryPlayback, AVAudioSessionModeDefault, AVAudioSessionRouteSharingPolicyLongFormAudio, 0uL, null))
                s.setCategory(AVAudioSessionCategoryPlayback, null)
            s.setActive(true, null)
        }
        player.automaticallyWaitsToMinimizeStalling = true
        // 控制远端会话（#57）：锁屏 / 控制中心显示那台设备；切回本机恢复本机信息
        scope.launch { kotlinx.coroutines.flow.combine(Now.state, Remote.active) { _, a -> a }.collect { a -> if (a != null) remoteNowPlaying(a) else updateNowPlaying() } }
        observer = NSNotificationCenter.defaultCenter.addObserverForName(AVPlayerItemDidPlayToEndTimeNotification, null, NSOperationQueue.mainQueue) { n ->
            val item = n?.`object` as? AVPlayerItem ?: return@addObserverForName
            if (item != cur) return@addObserverForName
            val nx = next
            if (nx != null) {
                // 队列自动接到了下一首
                cur = nx; curMeta = nextMeta; next = null; nextMeta = null; nextKey = null
                curDb = nextDb; pushVolume()
                goodPos = 0; suspectAt = -1.0; actedAt = uptime()
                updateNowPlaying(); listener?.onAdvanced()
            } else listener?.onEnded()
        }
        remote()
        // 输出设备变了（选了 AirPlay、切回本机、插拔耳机、连蓝牙）：设备面板跟着显示，歌词换成那台设备的微调
        AudioOut.update(readRoute())
        routeObserver = NSNotificationCenter.defaultCenter.addObserverForName(AVAudioSessionRouteChangeNotification, null, NSOperationQueue.mainQueue) { _ ->
            routeAt = uptime()
            AudioOut.update(readRoute())
            updateNowPlaying()
        }
        // 状态轮询：播放 / 缓冲 / 出错
        scope.launch {
            while (isActive) {
                val playing = player.timeControlStatus == AVPlayerTimeControlStatusPlaying
                val buffering = player.timeControlStatus == AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate
                if (playing != lastPlaying) { lastPlaying = playing; listener?.onPlaying(playing); updateNowPlaying() }
                if (buffering != lastBuffering) { lastBuffering = buffering; listener?.onBuffering(buffering) }
                val c = cur
                if (c != null && c.status == AVPlayerItemStatusFailed && reportedError != c) {
                    reportedError = c; player.pause(); lastPlaying = false; listener?.onPlaying(false); listener?.onBuffering(false)
                    listener?.onError(c.error?.localizedDescription ?: "播放失败")
                }
                guardPosition()
                delay(200)
            }
        }
    }

    /** 当前输出：多台 AirPlay 同时出声时名字连起来；有一台是 AirPlay 就算 AirPlay */
    private fun readRoute(): AudioOut.Route {
        val outs = AVAudioSession.sharedInstance().currentRoute.outputs.mapNotNull { it as? AVAudioSessionPortDescription }
        if (outs.isEmpty()) return AudioOut.Route()
        val air = outs.filter { it.portType == AVAudioSessionPortAirPlay }
        if (air.isNotEmpty()) return AudioOut.Route(AudioOut.AIRPLAY, air.joinToString("、") { it.portName }, air.map { it.UID }.sorted().joinToString("+"))
        val o = outs.first()
        val kind = when (o.portType) {
            AVAudioSessionPortBluetoothA2DP, AVAudioSessionPortBluetoothLE, AVAudioSessionPortBluetoothHFP -> AudioOut.BLUETOOTH
            AVAudioSessionPortHeadphones, AVAudioSessionPortUSBAudio, AVAudioSessionPortLineOut, AVAudioSessionPortHDMI -> AudioOut.WIRED
            AVAudioSessionPortCarAudio -> AudioOut.CAR
            else -> AudioOut.LOCAL
        }
        return AudioOut.Route(kind, o.portName, o.UID)
    }

    /**
     * 有的系统版本在 AirPlay 和本机之间切换时，AVPlayer 会把同一首歌的进度跳回 0（Apple 开发者论坛 724961，至今没有官方修法）。
     * 进度没来由地掉到开头、前后 3 秒内又换过输出，就拉回切换前的位置；自己跳转、换歌不算。
     */
    private fun guardPosition() {
        val c = cur ?: return
        if (c.status != AVPlayerItemStatusReadyToPlay) return
        val now = uptime()
        val pos = position
        if (suspectAt < 0) {
            if (pos < 1500 && goodPos > 3000 && now - actedAt > 1.0) suspectAt = now else { goodPos = pos; return }
        }
        when {
            kotlin.math.abs(routeAt - suspectAt) < 3.0 -> { suspectAt = -1.0; actedAt = now; seek(goodPos) }
            now - suspectAt > 3.0 -> { suspectAt = -1.0; goodPos = pos }
        }
    }

    private fun hash(key: String) = key.encodeToByteArray().fold(1125899906842597L) { h, b -> 31 * h + b }.toULong().toString(16)
    /** 缓存文件带上原来的扩展名（.flac / .mp3 / .m4a）：系统播放器靠扩展名认格式，认不出就「无法打开」 */
    private fun cachedFile(key: String): File? { val h = hash(key) + "."; return dir.listFiles()?.firstOrNull { it.name.startsWith(h) && !it.name.endsWith(".part") } }
    private fun extOf(url: String) = url.substringBefore('?').substringAfterLast('/').substringAfterLast('.', "").lowercase().takeIf { it in setOf("flac", "mp3", "m4a", "aac", "mp4", "wav") }

    private fun itemFor(url: String?, key: String?): AVPlayerItem? {
        val f = key?.let(::cachedFile)
        val u = when {
            f != null -> NSURL.fileURLWithPath(f.path)
            url == null -> return null
            url.startsWith("/") -> NSURL.fileURLWithPath(url)
            else -> NSURL.URLWithString(url) ?: return null
        }
        if (key != null && f == null && url != null && url.startsWith("http")) fetch(url, key)
        if (f == null && url != null && url.startsWith("http")) {
            val auth = basicOf(url)
            val targetUrl = auth?.first ?: url
            val headers = LinkedHashMap<Any?, Any?>()
            MediaHeaders.forUrl(targetUrl).forEach { (k, v) -> headers[k] = v }
            auth?.let { headers["Authorization"] = it.second }
            if (headers.isNotEmpty()) {
                val clean = NSURL.URLWithString(targetUrl) ?: return null
                val asset = AVURLAsset(uRL = clean, options = mapOf<Any?, Any?>("AVURLAssetHTTPHeaderFieldsKey" to headers))
                return AVPlayerItem(asset = asset)
            }
        }
        return AVPlayerItem(uRL = u)
    }

    /** https://用户:密码@主机/… → (不带账号的地址, "Basic …")；没有账号返回 null */
    private fun basicOf(url: String): Pair<String, String>? {
        val m = Regex("^(https?://)([^/@]+)@(.*)$").find(url) ?: return null
        val ui = m.groupValues[2]
        val plain = NSString.create(string = ui).stringByRemovingPercentEncoding ?: ui
        val b64 = NSString.create(string = plain).dataUsingEncoding(NSUTF8StringEncoding)?.base64EncodedStringWithOptions(0u) ?: return null
        return m.groupValues[1] + m.groupValues[3] to "Basic $b64"
    }

    /** 整首下载进缓存（和播放并行）；下完以后下次就读本地 */
    private fun fetch(url: String, key: String) {
        val ext = extOf(url) ?: return // 认不出格式的不缓存，免得存了也放不了
        if (!downloading.add(key)) return
        val target = File(dir, hash(key) + "." + ext)
        val auth = basicOf(url)
        val targetUrl = auth?.first ?: url
        val req = NSMutableURLRequest.requestWithURL(NSURL.URLWithString(targetUrl) ?: return)
        val mh = MediaHeaders.forUrl(targetUrl)
        req.setValue(mh["User-Agent"] ?: "Mozilla/5.0", forHTTPHeaderField = "User-Agent")
        mh.forEach { (k, v) -> if (k != "User-Agent") req.setValue(v, forHTTPHeaderField = k) }
        auth?.let { req.setValue(it.second, forHTTPHeaderField = "Authorization") }
        NSURLSession.sharedSession.downloadTaskWithRequest(req) { loc, resp, err ->
            val ok = err == null && loc != null && ((resp as? NSHTTPURLResponse)?.statusCode?.toInt() ?: 0) in 200..299
            if (ok) {
                val fm = NSFileManager.defaultManager
                fm.removeItemAtPath(target.path, null)
                fm.moveItemAtPath(loc.path!!, target.path, null)
                trim()
            }
            NSOperationQueue.mainQueue.addOperationWithBlock { downloading.remove(key) }
        }.resume()
    }

    /** 缓存超过 1GB 时，从最久没用的删起 */
    private fun trim() {
        val files = dir.listFiles()?.toList() ?: return
        var total = files.sumOf { it.length() }
        if (total <= 1024L * 1024 * 1024) return
        for (f in files.sortedBy { it.lastModified() }) { total -= f.length(); f.delete(); if (total <= 900L * 1024 * 1024) break }
    }

    override fun openOnline(url: String, startMs: Long, autoplay: Boolean, meta: Track) =
        openItem(itemFor(url, null), startMs, autoplay, meta)
    override fun clearOnline() { player.pause(); player.removeAllItems(); cur = null }

    override fun open(url: String?, cacheKey: String, startMs: Long, autoplay: Boolean, meta: Track) =
        openItem(itemFor(url, cacheKey), startMs, autoplay, meta)

    private fun openItem(item: AVPlayerItem?, startMs: Long, autoplay: Boolean, meta: Track) {
        player.removeAllItems()
        next = null; nextMeta = null; nextKey = null
        cur = item; curMeta = meta; reportedError = null; lastPitchLinked = null
        curDb = VolumeNorm.gainDbFor(meta); pushVolume()
        goodPos = startMs; suspectAt = -1.0; actedAt = uptime()
        if (item == null) { listener?.onError("没有可播放的地址"); return }
        player.insertItem(item, null)
        if (startMs > 0) item.seekToTime(CMTimeMakeWithSeconds(startMs / 1000.0, 1000), CMTimeMake(0, 1), CMTimeMake(0, 1), null)
        if (autoplay) {
            runCatching { AVAudioSession.sharedInstance().setActive(true, null) }
            player.play()
            if (desiredRate != 1f) player.rate = desiredRate
        } else {
            player.pause()
        }
        updateNowPlaying()
    }

    override fun queueNext(url: String?, cacheKey: String, meta: Track) {
        clearNext()
        val item = itemFor(url, cacheKey) ?: return
        val c = cur ?: return
        if (player.canInsertItem(item, c)) { player.insertItem(item, c); next = item; nextMeta = meta; nextKey = url to cacheKey; nextDb = VolumeNorm.gainDbFor(meta) }
    }

    override fun clearNext() { next?.let { player.removeItem(it) }; next = null; nextMeta = null; nextKey = null }
    override fun play() { runCatching { AVAudioSession.sharedInstance().setActive(true, null) }; player.play(); if (desiredRate != 1f) player.rate = desiredRate; updateNowPlaying() }
    override fun pause() { player.pause(); updateNowPlaying() }
    override fun seek(ms: Long) {
        goodPos = ms; suspectAt = -1.0; actedAt = uptime()
        player.seekToTime(CMTimeMakeWithSeconds(ms / 1000.0, 1000), CMTimeMake(0, 1), CMTimeMake(0, 1)) { _ -> updateNowPlaying() }
    }
    override val isPlaying get() = player.timeControlStatus != AVPlayerTimeControlStatusPaused && cur?.status != AVPlayerItemStatusFailed
    override val idle get() = cur == null
    override val position: Long get() = CMTimeGetSeconds(player.currentTime()).let { if (it.isNaN()) 0 else (it * 1000).toLong() }
    override val buffered: Long get() {
        val r = cur?.loadedTimeRanges?.lastOrNull() as? NSValue ?: return 0
        return r.CMTimeRangeValue.useContents { (CMTimeGetSeconds(start.readValue()) + CMTimeGetSeconds(duration.readValue())) * 1000 }.toLong()
    }
    override fun isCached(key: String) = cachedFile(key) != null
    override fun cacheBytes(): Long = dir.listFiles()?.sumOf { it.length() } ?: 0
    override fun clearCache() { dir.listFiles()?.forEach { it.delete() } }
    // ---------- 音量均衡 ----------
    /** 系统播放器的音量最大只到 1：均衡只能压低，不能提升 */
    private var userVol = 1f
    private var curDb = 0f
    private var nextDb = 0f
    private fun pushVolume() { player.volume = userVol * VolumeNorm.linear(curDb).coerceAtMost(1f) }
    override var volume: Float get() = userVol; set(v) { userVol = v; pushVolume() }
    override fun setNormGain(trackId: String, db: Float) {
        when (trackId) {
            curMeta?.id -> { curDb = db; pushVolume() }
            nextMeta?.id -> nextDb = db
        }
    }

    /** 响度分析读的本地文件：本地歌曲本身，或已经整首下载进缓存的在线歌曲（还在下载时 null） */
    fun localPath(url: String?, key: String): String? = when {
        url != null && url.startsWith("/") -> url
        url != null && url.startsWith("file:") -> NSURL.URLWithString(url)?.path
        else -> cachedFile(key)?.path
    }
    override fun info(): AudioInfo? {
        val u = (cur?.asset as? AVURLAsset)?.URL?.absoluteString ?: return null
        val ext = u.substringBefore('?').substringAfterLast('.', "").lowercase()
        val codec = when (ext) { "flac" -> "flac"; "mp3" -> "mp3"; "m4a", "aac", "mp4" -> "aac"; else -> return null }
        return AudioInfo(codec, 0, 0, 0, 0)
    }
    private var lastPitchLinked: Boolean? = null
    private var desiredRate: Float = 1f

    override fun setRate(speed: Float, pitchLinked: Boolean) {
        val s = if (speed.isFinite()) speed.coerceIn(0.25f, 4f) else 1f
        desiredRate = s
        NSOperationQueue.mainQueue.addOperationWithBlock {
            if (lastPitchLinked != pitchLinked) {
                cur?.audioTimePitchAlgorithm = if (pitchLinked) AVAudioTimePitchAlgorithmVarispeed else AVAudioTimePitchAlgorithmSpectral
                lastPitchLinked = pitchLinked
            }
            if (player.rate > 0f) player.rate = s
        }
    }
    /** 均衡器等效果：iOS 版暂不支持 */
    override fun applyFx(fx: Fx) {}

    // ---------- 锁屏 / 控制中心 ----------
    private fun remote() {
        NSOperationQueue.mainQueue.addOperationWithBlock {
            UIApplication.sharedApplication.beginReceivingRemoteControlEvents()
        }
        val c = MPRemoteCommandCenter.sharedCommandCenter()
        c.playCommand.enabled = true
        c.pauseCommand.enabled = true
        c.togglePlayPauseCommand.enabled = true
        c.nextTrackCommand.enabled = true
        c.previousTrackCommand.enabled = true
        c.changePlaybackPositionCommand.enabled = true
        c.playCommand.addTargetWithHandler { if (!Now.isPlaying) Ctl.toggle(); MPRemoteCommandHandlerStatusSuccess }
        c.pauseCommand.addTargetWithHandler { Ctl.pause(); MPRemoteCommandHandlerStatusSuccess }
        c.togglePlayPauseCommand.addTargetWithHandler { Ctl.toggle(); MPRemoteCommandHandlerStatusSuccess }
        c.nextTrackCommand.addTargetWithHandler { if (HeadsetControl.isEnabled) Ctl.next(); MPRemoteCommandHandlerStatusSuccess }
        c.previousTrackCommand.addTargetWithHandler { if (HeadsetControl.isEnabled) Ctl.prev(); MPRemoteCommandHandlerStatusSuccess }
        c.changePlaybackPositionCommand.addTargetWithHandler { e ->
            (e as? MPChangePlaybackPositionCommandEvent)?.let { Ctl.seek((it.positionTime * 1000).toLong()) }
            MPRemoteCommandHandlerStatusSuccess
        }
    }

    private fun updateNowPlaying() {
        if (Now.remote) return
        val t = curMeta ?: return
        val playing = player.timeControlStatus == AVPlayerTimeControlStatusPlaying
        val info = mutableMapOf<Any?, Any?>(
            MPMediaItemPropertyTitle to t.title,
            MPMediaItemPropertyArtist to t.artist,
            MPMediaItemPropertyAlbumTitle to t.album,
            MPMediaItemPropertyPlaybackDuration to t.durationMs / 1000.0,
            MPNowPlayingInfoPropertyElapsedPlaybackTime to position / 1000.0,
            MPNowPlayingInfoPropertyPlaybackRate to if (playing) 1.0 else 0.0,
            MPNowPlayingInfoPropertyDefaultPlaybackRate to 1.0,
            MPNowPlayingInfoPropertyMediaType to MPNowPlayingInfoMediaTypeAudio,
        )
        if (artworkFor == t.id) artwork?.let { info[MPMediaItemPropertyArtwork] = it } else loadArtwork(t)
        val center = MPNowPlayingInfoCenter.defaultCenter()
        center.nowPlayingInfo = info
        center.playbackState = if (playing) MPNowPlayingPlaybackStatePlaying else MPNowPlayingPlaybackStatePaused
    }

    /** iOS 只在本 App 持有播放音频会话时显示锁屏信息：手机从没出过声时，锁屏可能不显示远端设备 */
    private fun remoteNowPlaying(a: Remote.Session) {
        val t = a.state.current ?: return
        val dur = if (a.duration > 0) a.duration else t.durationMs
        val info = mutableMapOf<Any?, Any?>(
            MPMediaItemPropertyTitle to t.title,
            MPMediaItemPropertyArtist to "${t.artist} · ${a.name}" + if (!a.connected) " · " + tr("已断开") else "",
            MPMediaItemPropertyAlbumTitle to t.album,
            MPMediaItemPropertyPlaybackDuration to dur / 1000.0,
            MPNowPlayingInfoPropertyElapsedPlaybackTime to a.posNow() / 1000.0,
            MPNowPlayingInfoPropertyPlaybackRate to if (a.state.playing && a.connected) 1.0 else 0.0,
            MPNowPlayingInfoPropertyDefaultPlaybackRate to 1.0,
            MPNowPlayingInfoPropertyMediaType to MPNowPlayingInfoMediaTypeAudio,
        )
        val center = MPNowPlayingInfoCenter.defaultCenter()
        center.nowPlayingInfo = info
        center.playbackState = if (a.state.playing) MPNowPlayingPlaybackStatePlaying else MPNowPlayingPlaybackStatePaused
    }

    private fun loadArtwork(t: Track) {
        val cover = t.cover ?: return
        val sized = MediaHeaders.resize(cover, 512)
        val u = NSURL.URLWithString(sized) ?: return
        val req = NSMutableURLRequest.requestWithURL(u)
        MediaHeaders.forUrl(sized).forEach { (k, v) -> req.setValue(v, forHTTPHeaderField = k) }
        NSURLSession.sharedSession.dataTaskWithRequest(req) { data, _, _ ->
            val img = data?.let { UIImage.imageWithData(it) } ?: return@dataTaskWithRequest
            NSOperationQueue.mainQueue.addOperationWithBlock {
                if (curMeta?.id != t.id) return@addOperationWithBlock
                artwork = MPMediaItemArtwork(boundsSize = img.size) { _ -> img }
                artworkFor = t.id
                updateNowPlaying()
            }
        }.resume()
    }
}
