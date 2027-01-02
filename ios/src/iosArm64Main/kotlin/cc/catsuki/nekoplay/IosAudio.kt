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

/** 找落点最多等这么久，再慢就先按估的放 */
private const val LOCATE_MS = 6_000L

/** 系统网络错误里算「连不上」的：没网、超时、找不到主机、连不上、断开、解析失败、禁止漫游、不让用数据 */
private val NET_CODES = setOf(-1009L, -1001L, -1003L, -1004L, -1005L, -1006L, -1018L, -1020L)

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
    /**
     * 一首歌从哪来、现在放的这份跳转准不准（#360）。
     * [range] 是跳转时读字节用的；[tail] 是从中间那一帧开始的那份，它的第 0 秒是整首的 [base]，[floor] 是当时要跳到的位置
     */
    private class Src(
        val url: String?, val key: String?, val ext: String?, val exact: Boolean, val range: RangeSource,
        val tail: IosFlacTail? = null, val base: Long = 0, val floor: Long = 0,
    ) {
        /** 读过一次的 flac 文件头，同一首再跳不用重读 */
        var head: FlacTail.Head? = null
        /** 认不出文件头、服务器不能分段读：这份不再试 */
        var noTail = false
    }
    private var curSrc: Src? = null
        set(v) { val old = field; field = v; if (old != v) old?.tail?.close() }
    /** 正在找目标那一帧：这时旧的一份停着，对外算缓冲，[play] 是找到后要不要接着放 */
    private class Locating(var play: Boolean) { var job: Job? = null }
    private var locating: Locating? = null
    private var nextSrc: Src? = null
    /** 跳过去的落点是估的：等精确的那份准备好就换上 */
    private var swapWhenReady = false
    /** 不进缓存的歌：后台准备着的精确那份 */
    private var preparing: AVPlayerItem? = null
    private val hold = SeekHold()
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
    private fun uptimeMs() = (uptime() * 1000).toLong()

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
                cur = nx; curMeta = nextMeta; curSrc = nextSrc; next = null; nextMeta = null; nextSrc = null
                dropSwap()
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
                val l = locating
                // 找落点时对外算「在缓冲」：播放按钮不会闪一下变成暂停
                val playing = if (l != null) lastPlaying && l.play else player.timeControlStatus == AVPlayerTimeControlStatusPlaying
                val buffering = if (l != null) l.play else player.timeControlStatus == AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate
                if (playing != lastPlaying) { lastPlaying = playing; listener?.onPlaying(playing); updateNowPlaying() }
                if (buffering != lastBuffering) { lastBuffering = buffering; listener?.onBuffering(buffering) }
                val c = cur
                if (c != null && c.status == AVPlayerItemStatusFailed && reportedError != c) {
                    reportedError = c; player.pause(); lastPlaying = false; listener?.onPlaying(false); listener?.onBuffering(false)
                    listener?.onError(c.error?.localizedDescription ?: "播放失败", network(c.error))
                }
                guardPosition()
                delay(200)
            }
        }
    }

    /** 是不是网络断了：系统播放器会把真正的原因包在里面一层 */
    private fun network(e: NSError?): Boolean = generateSequence(e) { it.userInfo[NSUnderlyingErrorKey] as? NSError }.take(5)
        .any { it.domain == NSURLErrorDomain && it.code in NET_CODES }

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
        if (c.status != AVPlayerItemStatusReadyToPlay || locating != null) return
        val now = uptime()
        val pos = position
        val base = curSrc?.base ?: 0L // 从中间开始的那份，它的开头是整首的 base
        if (suspectAt < 0) {
            if (pos - base < 1500 && goodPos - base > 3000 && now - actedAt > 1.0) suspectAt = now else { goodPos = pos; return }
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

    /** [exact]：在线的也要求精确计时。跳转不会偏，但要多读很多数据才出声；本地文件一律精确 */
    private fun itemFor(url: String?, key: String?, exact: Boolean = false): Pair<AVPlayerItem, Src>? {
        val f = key?.let(::cachedFile)
        val u = when {
            f != null -> NSURL.fileURLWithPath(f.path)
            url == null -> return null
            url.startsWith("/") -> NSURL.fileURLWithPath(url)
            else -> NSURL.URLWithString(url) ?: return null
        }
        if (key != null && f == null && url != null && url.startsWith("http")) fetch(url, key)
        val online = f == null && url != null && url.startsWith("http")
        val ext = f?.name?.substringAfterLast('.') ?: url?.let(::extOf)
        val options = LinkedHashMap<Any?, Any?>()
        if (exact || !online) options[AVURLAssetPreferPreciseDurationAndTimingKey] = true
        if (online) {
            val auth = basicOf(url)
            val targetUrl = auth?.first ?: url
            val headers = LinkedHashMap<Any?, Any?>()
            MediaHeaders.forUrl(targetUrl).forEach { (k, v) -> headers[k] = v }
            auth?.let { headers["Authorization"] = it.second }
            val clean = NSURL.URLWithString(targetUrl) ?: return null
            if (headers.isNotEmpty()) options["AVURLAssetHTTPHeaderFieldsKey"] = headers
            return AVPlayerItem(asset = AVURLAsset(uRL = clean, options = options)) to Src(url, key, ext, exact, RangeSource(clean, headers))
        }
        return AVPlayerItem(asset = AVURLAsset(uRL = u, options = options)) to Src(url, key, ext, true, RangeSource(u))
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
            NSOperationQueue.mainQueue.addOperationWithBlock { downloading.remove(key); onFetched(key) }
        }.resume()
    }

    /** 缓存超过 1GB 时，从最久没用的删起 */
    private fun trim() {
        val files = dir.listFiles()?.toList() ?: return
        var total = files.sumOf { it.length() }
        if (total <= Covers.SONGS) return
        for (f in files.sortedBy { it.lastModified() }) { total -= f.length(); f.delete(); if (total <= 900L * 1024 * 1024) break }
    }

    override fun openOnline(url: String, startMs: Long, autoplay: Boolean, meta: Track) =
        openItem(itemFor(url, null), startMs, autoplay, meta)
    override fun clearOnline() { player.pause(); player.removeAllItems(); cur = null; curSrc = null; dropSwap() }

    override fun open(url: String?, cacheKey: String, startMs: Long, autoplay: Boolean, meta: Track) =
        openItem(itemFor(url, cacheKey), startMs, autoplay, meta)

    private fun openItem(opened: Pair<AVPlayerItem, Src>?, startMs: Long, autoplay: Boolean, meta: Track) {
        val item = opened?.first
        player.removeAllItems()
        next = null; nextMeta = null; nextSrc = null
        dropSwap()
        cur = item; curSrc = opened?.second; curMeta = meta; reportedError = null; lastPitchLinked = null
        curDb = VolumeNorm.gainDbFor(meta); pushVolume()
        goodPos = startMs; suspectAt = -1.0; actedAt = uptime()
        if (item == null) { listener?.onError("没有可播放的地址"); return }
        player.insertItem(item, null)
        when (if (startMs > 0) seekStep() else null) {
            null -> Unit
            SeekExact.Step.TAIL -> {
                if (autoplay) runCatching { AVAudioSession.sharedInstance().setActive(true, null) }
                toTail(startMs, autoplay)
                updateNowPlaying()
                return
            }
            SeekExact.Step.SEEK_THEN_SWAP -> { swapLater(); seekItem(item, startMs) }
            else -> seekItem(item, startMs)
        }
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
        val (item, src) = itemFor(url, cacheKey) ?: return
        val c = cur ?: return
        if (player.canInsertItem(item, c)) { player.insertItem(item, c); next = item; nextMeta = meta; nextSrc = src; nextDb = VolumeNorm.gainDbFor(meta) }
    }

    override fun clearNext() { next?.let { player.removeItem(it) }; next = null; nextMeta = null; nextSrc = null }
    override fun play() {
        runCatching { AVAudioSession.sharedInstance().setActive(true, null) }
        val l = locating
        if (l != null) l.play = true else { player.play(); if (desiredRate != 1f) player.rate = desiredRate }
        updateNowPlaying()
    }
    override fun pause() { locating?.play = false; player.pause(); updateNowPlaying() }
    override fun seek(ms: Long) {
        goodPos = ms; suspectAt = -1.0; actedAt = uptime()
        when (seekStep()) {
            SeekExact.Step.SEEK -> Unit
            SeekExact.Step.SEEK_THEN_SWAP -> { seekRough(ms, going()); return }
            SeekExact.Step.SWAP -> if (swapToCached(ms)) return
            SeekExact.Step.TAIL -> { toTail(ms, going()); return }
        }
        seekItem(cur ?: return, ms)
    }

    /** 跳转；完成前 [position] 报目标位置，歌词不会先弹回旧位置再跳过来 */
    private fun seekItem(item: AVPlayerItem, ms: Long) {
        val id = hold.begin(ms, uptimeMs())
        item.seekToTime(CMTimeMakeWithSeconds(ms / 1000.0, 1000), CMTimeMake(0, 1), CMTimeMake(0, 1)) { _ ->
            NSOperationQueue.mainQueue.addOperationWithBlock { hold.end(id); updateNowPlaying() }
        }
    }

    private fun seekStep(): SeekExact.Step {
        val s = curSrc ?: return SeekExact.Step.SEEK
        val cached = s.key?.let(::cachedFile) != null
        return SeekExact.onSeek(s.exact, s.ext, cached, readable = !s.noTail || (cached && !s.range.local))
    }

    /** 该不该出声：找落点时看之前的意思，平时看播放器 */
    private fun going() = locating?.play ?: (player.timeControlStatus != AVPlayerTimeControlStatusPaused)

    /**
     * flac：找到 [ms] 所在的那一帧，从那里起另开一份，声音和歌词马上就对得上（#360）。整首下完了就读本地那份，没下完就分段读在线的。
     * iOS 对 flac 不理会「精确计时」，本地文件跳转也差几秒，所以下载过的歌也走这里。
     * 找不到（服务器不能分段读、网太慢）就退回按估的落点放
     */
    private fun toTail(ms: Long, play: Boolean) {
        val s = curSrc ?: return
        val f = s.key?.let(::cachedFile)
        val range = if (f != null && !s.range.local) RangeSource(NSURL.fileURLWithPath(f.path)) else s.range
        dropSwap()
        player.pause()
        hold.begin(ms, uptimeMs())
        val l = Locating(play)
        locating = l
        l.job = scope.launch {
            var h = s.head.takeIf { range === s.range }
            val spot = withTimeoutOrNull(LOCATE_MS) {
                if (h == null) h = FlacTail.head(range)
                h?.let { FlacTail.locate(it, ms, range) }
            }
            if (locating != l) return@launch
            val go = l.play
            locating = null
            if (spot == null) { s.noTail = true; seekRough(ms, go); return@launch }
            val tail = IosFlacTail(range, spot)
            val src = Src(s.url, s.key, s.ext, false, range, tail, spot.ms, ms).also { it.head = h }
            swapTo(AVPlayerItem(asset = tail.asset), src, ms, go)
        }
    }

    /** 先按估的落点放，准备好精确的再换。手上这份是从中间开始的就换回完整的，它没有前半首 */
    private fun seekRough(ms: Long, going: Boolean) {
        val s = curSrc ?: return
        if (s.tail != null) {
            val (item, src) = itemFor(s.url, s.key) ?: return
            src.noTail = true
            swapTo(item, src, ms, going)
            if (!src.exact) swapLater()
            return
        }
        swapLater()
        seekItem(cur ?: return, ms)
        if (going) { player.play(); if (desiredRate != 1f) player.rate = desiredRate }
    }

    /** 先照估的落点放着。整首正往缓存里下就等它下完，不进缓存的（或下载失败了）在后台另备一份精确的；flac 备了也不准，只能等下完 */
    private fun swapLater() {
        swapWhenReady = true
        val s = curSrc ?: return
        if (SeekExact.flac(s.ext) || (s.key != null && s.key in downloading) || preparing != null) return
        val (item, src) = itemFor(s.url, null, exact = true) ?: return
        preparing = item
        item.asset.loadValuesAsynchronouslyForKeys(listOf("duration")) {
            NSOperationQueue.mainQueue.addOperationWithBlock {
                if (preparing != item) return@addOperationWithBlock
                preparing = null
                if (swapWhenReady && item.asset.statusOfValueForKey("duration", null) == AVKeyValueStatusLoaded) swapTo(item, Src(s.url, s.key, src.ext, true, src.range), position)
            }
        }
    }

    private fun dropSwap() {
        locating?.job?.cancel(); locating = null
        swapWhenReady = false
        preparing?.asset?.cancelLoading(); preparing = null
        hold.cancel()
    }

    /** 整首下载结束：之前跳过、落点是估的，就换成本地那份，声音对回歌词的位置 */
    private fun onFetched(key: String) {
        if (swapWhenReady && curSrc?.key == key && !swapToCached(position)) swapLater()
    }

    private fun swapToCached(ms: Long): Boolean {
        val s = curSrc ?: return false
        if (s.key == null || cachedFile(s.key) == null) return false
        if (SeekExact.flac(s.ext)) { toTail(ms, going()); return true }
        val (item, src) = itemFor(s.url, s.key) ?: return false
        swapTo(item, src, ms)
        return true
    }

    /**
     * 把正在放的这首换成精确计时的一份，从 [ms] 接着放（#360）。排好的下一首原样接回去。
     * 走和 [openItem] 一样的「清空、插入、跳转、播放」，不用 replaceCurrentItem：那条路在 iOS 18.4 上接着跳转会卡住。
     */
    private fun swapTo(item: AVPlayerItem, src: Src, ms: Long, going: Boolean = going()) {
        val nx = next
        player.removeAllItems()
        dropSwap()
        cur = item; curSrc = src; reportedError = null
        lastPitchLinked?.let { item.audioTimePitchAlgorithm = pitchOf(it) }
        goodPos = ms; suspectAt = -1.0; actedAt = uptime()
        player.insertItem(item, null)
        if (nx != null) { if (player.canInsertItem(nx, item)) player.insertItem(nx, item) else clearNext() }
        if (src.tail == null) seekItem(item, ms) // 从中间开始的那份，开头就是要去的地方
        if (going) { player.play(); if (desiredRate != 1f) player.rate = desiredRate }
        updateNowPlaying()
    }
    override val isPlaying get() = going() && cur?.status != AVPlayerItemStatusFailed
    override val idle get() = cur == null
    override val position: Long get() {
        val at = CMTimeGetSeconds(player.currentTime()).let { if (it.isNaN()) 0 else (it * 1000).toLong() }
        val s = curSrc
        // 那一帧的开头比目标早不到 0.1 秒，这一小段照着目标报，点歌词跳过去不会先亮一下上一句
        return hold.read(if (s?.tail != null) maxOf(s.floor, s.base + at) else at, uptimeMs())
    }
    override val buffered: Long get() {
        val r = cur?.loadedTimeRanges?.lastOrNull() as? NSValue ?: return 0
        return (curSrc?.base ?: 0L) + r.CMTimeRangeValue.useContents { (CMTimeGetSeconds(start.readValue()) + CMTimeGetSeconds(duration.readValue())) * 1000 }.toLong()
    }
    override val duration: Long get() {
        val d = cur?.duration?.let { CMTimeGetSeconds(it) } ?: return 0L
        return if (!d.isNaN() && d > 0) (d * 1000.0).toLong() else 0L
    }
    override fun livePosition(): Long = position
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
    private fun pitchOf(linked: Boolean) = if (linked) AVAudioTimePitchAlgorithmVarispeed else AVAudioTimePitchAlgorithmSpectral

    override fun setRate(speed: Float, pitchLinked: Boolean) {
        val s = if (speed.isFinite()) speed.coerceIn(0.25f, 4f) else 1f
        desiredRate = s
        NSOperationQueue.mainQueue.addOperationWithBlock {
            if (lastPitchLinked != pitchLinked) {
                cur?.audioTimePitchAlgorithm = pitchOf(pitchLinked)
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
