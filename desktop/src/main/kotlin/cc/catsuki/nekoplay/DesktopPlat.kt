@file:Suppress("ktlint:standard:function-naming")

package cc.catsuki.nekoplay

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import kotlinx.coroutines.delay
import java.io.File
import java.util.Properties

/** 桌面平台实现（Windows / macOS / Linux） */
/** 一张动图解出来的帧最多占多少内存 */
private const val GIF_BYTES = 24 * 1024 * 1024

class DesktopPlat : PlatImpl {
    init {
        atomicReplace = AtomicMove::replace
        LanServer.canTranscodeHook = { MpvLib.lib != null }
        LanServer.transcodeHook = { src, target -> MpvTranscode.transcode(src, target) }
    }
    companion object {
        private var backStack = ArrayList<Pair<() -> Boolean, () -> Unit>>()
        /** Esc：交给当前启用的返回处理 */
        fun back(): Boolean { val h = backStack.lastOrNull { it.first() } ?: return false; h.second(); return true }
        /** 正常退出（保存进度、释放单实例锁）；Main 里设置，应用内更新交给 Windows 安装程序后用 */
        @Volatile var quitApp: (() -> Unit)? = null
        /** 桌面端视频全屏切换（由 Main 挂载） */
        @Volatile var setVideoFullscreen: ((Boolean) -> Unit)? = null
        /** 数据根目录（设置、文件、缓存都在这下面）；崩溃记录在 DesktopPlat 创建之前就要用 */
        fun homeDir(): File = File(System.getProperty("user.home"), if (System.getProperty("os.name").lowercase().contains("win")) "AppData/Roaming/NEKOPLAY" else ".nekoplay")
    }

    override val canInstallUpdate: Boolean get() = true
    /**
     * 应用内更新：
     * - Windows：msi 交给 msiexec（exe 直接运行），安装程序要替换正在用的文件，所以随后退出本应用
     * - macOS：打开 dmg（系统挂载并弹出 Finder 窗口），把 NEKOPLAY 拖进「应用程序」替换
     * - Linux：用 xdg-open 交给系统的软件安装器
     * 打不开时退一步打开安装包所在的文件夹。
     */
    override fun installUpdate(f: File): String? {
        val os = System.getProperty("os.name").orEmpty().lowercase()
        val n = f.name.lowercase()
        val win = "win" in os; val mac = "mac" in os
        val ok = runCatching {
            when {
                win && n.endsWith(".msi") -> ProcessBuilder("msiexec", "/i", f.absolutePath).start()
                win -> ProcessBuilder(f.absolutePath).start()
                mac -> ProcessBuilder("open", f.absolutePath).start()
                else -> ProcessBuilder("xdg-open", f.absolutePath).start()
            }
        }.isSuccess
        if (!ok) {
            val shown = runCatching { java.awt.Desktop.getDesktop().open(f.parentFile) }.isSuccess
            return if (shown) "没能自动打开安装包，已打开它所在的文件夹，双击安装即可" else "没能打开安装包，请手动安装：${f.absolutePath}"
        }
        return when {
            win -> {
                // 给安装程序一点时间弹出窗口，再正常退出，免得它提示文件被占用
                Thread { Thread.sleep(1500); java.awt.EventQueue.invokeLater { quitApp?.invoke() } }.apply { isDaemon = true }.start()
                null
            }
            mac -> "已打开安装包：把 NEKOPLAY 拖进「应用程序」替换旧版，再重新打开"
            else -> "已交给系统安装器，装好后重新打开 NEKOPLAY"
        }
    }

    override val name = "desktop"
    override fun deviceName(): String = System.getenv("COMPUTERNAME") ?: System.getenv("HOSTNAME")
        ?: runCatching { File("/etc/hostname").readText().trim() }.getOrNull()?.takeIf { it.isNotEmpty() }
        ?: runCatching { java.net.InetAddress.getLocalHost().hostName }.getOrDefault("desktop")
    override fun qrText(png: ByteArray): String? = DesktopNet.qrText(png)
    override fun systemLang(): String = java.util.Locale.getDefault().toLanguageTag()
    private val home: File = homeDir().apply { mkdirs() }
    override val filesDir: File = File(home, "files").apply { mkdirs() }
    override val cacheDir: File = File(home, "cache").apply { mkdirs() }
    private val kvs = HashMap<String, KV>()
    override fun prefs(name: String): KV = kvs.getOrPut(name) { FileKV(File(home, "$name.properties")) }

    private fun font(n: String, w: FontWeight) = Font("nekoplay-$n", javaClass.getResourceAsStream("/font/$n.ttf")!!.readBytes(), w)
    override val inter = FontFamily(font("inter_400", FontWeight.W400), font("inter_500", FontWeight.W500), font("inter_600", FontWeight.W600),
        font("inter_700", FontWeight.W700), font("inter_800", FontWeight.W800), font("inter_900", FontWeight.W900))
    override val mono = FontFamily(font("mono_400", FontWeight.W400), font("mono_500", FontWeight.W500), font("mono_600", FontWeight.W600), font("mono_700", FontWeight.W700))
    override val liveBlur = true
    override fun deviceInfo(): String {
        val os = System.getProperty("os.name") ?: "Desktop"
        val ver = System.getProperty("os.version") ?: ""
        val arch = System.getProperty("os.arch") ?: ""
        val jvm = System.getProperty("java.version") ?: ""
        return "$os $ver ($arch) / JVM $jvm".trim()
    }
    private val audioCache = DesktopAudioCache(cacheDir)
    private val mpvAudio = MpvAudio(cache = audioCache)
    /** 混音过渡用的第二台：平时闲着，过渡时放下一首；原生引擎开着时走第二路管道一起混音 */
    private val mpvAux = MpvAudio("-b", cache = audioCache)
    override val audio: Audio = cc.catsuki.nekoplay.mix.MixAudio(arrayOf<cc.catsuki.nekoplay.mix.MixDeck>(mpvAudio, mpvAux))
    private val vstHost by lazy { DesktopVstHost { pipe, aux -> mpvAudio.setPcmPipe(pipe); mpvAux.setPcmPipe(aux, required = pipe != null) } }
    override val vst: VstHost get() = vstHost
    override val tap: AudioTap get() = vstHost.tap
    override val mic: Mic get() = DesktopMic
    override fun decodeMono(url: String?, cacheKey: String, sr: Int, maxMs: Long): FloatArray? =
        MpvDecode.decode(url ?: audioCache.cachedFile(cacheKey)?.toURI()?.toString(), sr, maxMs)
    override fun decodePcm(url: String?, cacheKey: String, maxMs: Long, sink: PcmSink): Boolean =
        MpvDecode.stream(url ?: audioCache.cachedFile(cacheKey)?.toURI()?.toString(), maxMs, sink)
    override val lan: LanHost get() = LanServer
    override val cd: CdHost get() = DesktopCd
    override val supportsTaskbarLyric: Boolean
        get() = MacObjC.isMac || System.getProperty("os.name").orEmpty().lowercase().contains("win")
    override fun storageStats(): StorageStats? = runCatching {
        val total = filesDir.totalSpace
        val avail = filesDir.usableSpace
        if (total > 0L) StorageStats(total, avail.coerceIn(0L, total)) else null
    }.getOrNull()

    override fun appDataExtras(): List<File> = home.listFiles { f -> f.isFile && f.extension == "properties" }?.toList().orEmpty()

    override fun decodeImage(bytes: ByteArray, maxSide: Int): ImageBitmap? {
        val img = org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap()
        val m = maxOf(img.width, img.height)
        return if (m <= maxSide) img else scaled(img, (img.width * maxSide / m).coerceAtLeast(1), (img.height * maxSide / m).coerceAtLeast(1))
    }
    override fun pixels(img: ImageBitmap): IntArray { val px = IntArray(img.width * img.height); img.readPixels(px); return px }
    override fun fromPixels(px: IntArray, w: Int, h: Int): ImageBitmap {
        val b = org.jetbrains.skia.Bitmap()
        b.allocPixels(org.jetbrains.skia.ImageInfo.makeN32(w, h, org.jetbrains.skia.ColorAlphaType.UNPREMUL))
        val bytes = ByteArray(w * h * 4)
        for (i in px.indices) { val c = px[i]; bytes[i * 4] = (c and 255).toByte(); bytes[i * 4 + 1] = ((c shr 8) and 255).toByte(); bytes[i * 4 + 2] = ((c shr 16) and 255).toByte(); bytes[i * 4 + 3] = (c ushr 24).toByte() }
        b.installPixels(bytes)
        return b.asComposeImageBitmap()
    }
    override fun scaled(img: ImageBitmap, w: Int, h: Int): ImageBitmap {
        val src = org.jetbrains.skia.Image.makeFromBitmap(img.asSkiaBitmap())
        val surf = org.jetbrains.skia.Surface.makeRasterN32Premul(w, h)
        surf.canvas.drawImageRect(src, org.jetbrains.skia.Rect.makeWH(src.width.toFloat(), src.height.toFloat()), org.jetbrains.skia.Rect.makeWH(w.toFloat(), h.toFloat()), org.jetbrains.skia.SamplingMode.LINEAR, null, true)
        return surf.makeImageSnapshot().toComposeImageBitmap()
    }
    override fun scanLocal(): List<LocalSong> {
        val root = LocalMusic.folder.takeIf { it.isNotBlank() }?.let(::File) ?: File(System.getProperty("user.home"), "Music")
        return DesktopLibrary.scan(root, File(cacheDir, "durations.json"))
    }
    override fun savePicture(img: ImageBitmap, name: String): String {
        val dir = File(System.getProperty("user.home"), "Pictures/NEKOPLAY").apply { mkdirs() }
        val f = File(dir, name.replace(Regex("[\\\\/:*?\"<>|]"), "_") + ".png")
        val data = org.jetbrains.skia.Image.makeFromBitmap(img.asSkiaBitmap()).encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG) ?: throw Exception("编码失败")
        f.writeBytes(data.bytes); return f.absolutePath
    }
    override fun saveJpeg(img: ImageBitmap, file: File) {
        val data = org.jetbrains.skia.Image.makeFromBitmap(img.asSkiaBitmap()).encodeToData(org.jetbrains.skia.EncodedImageFormat.JPEG, 90) ?: return
        file.writeBytes(data.bytes)
    }

    /** 用应用内的选择器（缩略图网格 + 预览），代替系统的文件对话框 */
    @Composable override fun imagePicker(onPick: (ByteArray) -> Unit): () -> Unit {
        var open by remember { mutableStateOf(false) }
        if (open) ImagePickerDialog(onDismiss = { open = false }) { f -> open = false; onPick(f.readBytes()) }
        return { open = true }
    }

    override fun fontFrom(file: File): FontFamily? = runCatching {
        val b = file.readBytes()
        // 身份带上内容哈希：换了一个字体文件时 Skia 不会拿缓存里的旧字体
        FontFamily(Font("nekoplay-custom-" + b.contentHashCode(), b))
    }.getOrNull()

    private fun ownerFrame(): java.awt.Frame? =
        java.awt.Frame.getFrames().firstOrNull { it.isActive } ?: java.awt.Frame.getFrames().firstOrNull { it.isVisible }

    @Composable override fun filePicker(onPick: (ByteArray) -> Unit): (() -> Unit)? = {
        val owner = ownerFrame()
        Thread {
            val d = java.awt.FileDialog(owner, "选择文件", java.awt.FileDialog.LOAD)
            d.isVisible = true
            val dir = d.directory
            val file = d.file
            if (dir != null && file != null) {
                val bytes = runCatching { File(dir, file).readBytes() }.getOrNull()
                if (bytes != null) java.awt.EventQueue.invokeLater { onPick(bytes) }
                else java.awt.EventQueue.invokeLater { Keys.nav?.toast = "读取文件失败" }
            }
        }.apply { isDaemon = true; name = "file-pick" }.start()
    }
    @Composable override fun fileSaver(onDone: (String?) -> Unit): ((String, ByteArray) -> Unit)? = { name, bytes ->
        val owner = ownerFrame()
        Thread {
            val d = java.awt.FileDialog(owner, "保存", java.awt.FileDialog.SAVE)
            d.file = name
            d.isVisible = true
            val dir = d.directory
            val file = d.file
            if (dir == null || file == null) {
                java.awt.EventQueue.invokeLater { onDone(null) }
            } else {
                val f = File(dir, file)
                val ok = runCatching { f.writeBytes(bytes) }.isSuccess
                java.awt.EventQueue.invokeLater { onDone(if (ok) f.absolutePath else null) }
            }
        }.apply { isDaemon = true; this.name = "file-save" }.start()
    }

    @Composable override fun VideoFullscreenEffect(on: Boolean) {
        DisposableEffect(on) {
            if (on) {
                setVideoFullscreen?.invoke(true)
                onDispose { setVideoFullscreen?.invoke(false) }
            } else {
                onDispose {}
            }
        }
    }

    @Composable override fun BackHandler(enabled: Boolean, onBack: () -> Unit) {
        val en by rememberUpdatedState(enabled); val cb by rememberUpdatedState(onBack)
        DisposableEffect(Unit) {
            val h: Pair<() -> Boolean, () -> Unit> = { en } to { cb() }
            backStack.add(h); onDispose { backStack.remove(h) }
        }
    }

    // 内嵌网页（插件网页登录）：Windows x64 使用 WebView2，macOS 使用系统 WKWebView（单独的登录窗口），Linux 使用 JavaFX WebView；有原生扫码的插件桌面端仍优先扫码
    override val hasWebView get() = DesktopWebView.available || MacWebView.available || FxWebView.available
    // 独立会话隔离登录：macOS 使用 WKWebsiteDataStore.nonPersistentDataStore()，Linux 使用独立内存 CookieManager；Windows webview.dll 不支持每实例目录隔离，保持 false
    override val hasIsolatedWebView get() = MacWebView.available || FxWebView.available
    override val sourceSessionVault: SourceSessionVault? by lazy { desktopSourceSessionVault() }
    @Composable override fun WebPage(
        url: String,
        modifier: Modifier,
        desktopUa: Boolean,
        onInfo: (String) -> Unit,
        stopOn: String?,
        cookieUrl: String?,
        clearCookie: String?,
        onCookie: (String) -> Unit,
        isolated: Boolean,
        intercept: (String) -> Boolean,
    ) {
        if (isolated) {
            if (MacWebView.available) MacWebPage(url, modifier, stopOn, cookieUrl, clearCookie, onCookie, onInfo, intercept, isolated = true)
            else if (FxWebView.available) FxWebPage(url, modifier, desktopUa, stopOn, cookieUrl, clearCookie, onCookie, onInfo, intercept, isolated = true)
            return
        }
        if (DesktopWebView.available) DesktopWebPage(url, modifier, stopOn, cookieUrl, clearCookie, onCookie, onInfo, intercept)
        else if (MacWebView.available) MacWebPage(url, modifier, stopOn, cookieUrl, clearCookie, onCookie, onInfo, intercept)
        else FxWebPage(url, modifier, desktopUa, stopOn, cookieUrl, clearCookie, onCookie, onInfo, intercept)
    }

    /** MV：Windows x64 优先用 WebView2 + 本地回环代理内嵌播放，编码不支持或非 Windows 时回退系统 mpv / ffplay / 浏览器 */
    @Composable override fun VideoPlayer(url: String?, modifier: Modifier, onState: (Boolean, Long, Long, String?) -> Unit, control: VideoControl) {
        val stateCb by rememberUpdatedState(onState)
        var useExternal by remember(url) { mutableStateOf(!DesktopWebView.available) }
        if (url != null && !useExternal) {
            DesktopVideoPage(url, modifier, { pl, ps, d, e -> stateCb(pl, ps, d, e) }, { useExternal = true }, control)
            return
        }
        DisposableEffect(url, useExternal) {
            if (url == null || !useExternal) return@DisposableEffect onDispose {}
            val hs = MediaHeaders.forUrl(url)
            val mpvArgs = listOf("mpv", "--force-window=yes", "--title=NEKOPLAY MV") +
                listOfNotNull(hs["Referer"]?.let { "--referrer=$it" }, hs["User-Agent"]?.let { "--user-agent=$it" }) +
                mpvHeaderFields(hs).takeIf { it.isNotEmpty() }?.let { listOf("--http-header-fields=$it") }.orEmpty() + url
            val ffHeaders = hs.entries.joinToString("\r\n") { (k, v) -> "$k: $v" }
            val ffArgs = listOf("ffplay", "-autoexit", "-window_title", "NEKOPLAY MV") +
                (if (ffHeaders.isNotEmpty()) listOf("-headers", "$ffHeaders\r\n") else emptyList()) + url
            var proc: Process? = null
            val msg = when {
                runCatching { proc = ProcessBuilder(mpvArgs).start() }.isSuccess -> "已在 mpv 窗口中播放"
                runCatching { proc = ProcessBuilder(ffArgs).start() }.isSuccess -> "已在 ffplay 窗口中播放"
                hs.isEmpty() && runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(url)) }.isSuccess -> "已在系统浏览器中打开"
                else -> "需要安装 mpv 或 ffplay 才能播放视频"
            }
            stateCb(false, 0, 0, msg)
            onDispose { runCatching { proc?.destroy() } }
        }
    }

    /** 动态头像：下载原图，用 Skia 解出每一帧自己播；只有一帧就当静态图 */
    @Composable override fun AnimatedImage(url: String, modifier: Modifier) {
        if (UiPref.lowMem) { coil3.compose.AsyncImage(img(url, 256), null, modifier, contentScale = androidx.compose.ui.layout.ContentScale.Crop); return }
        var frames by remember(url) { mutableStateOf(animCache[url]) }
        LaunchedEffect(url) {
            if (frames == null) frames = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { decodeFrames(url) }.getOrNull() }?.also { animCache[url] = it }
        }
        val f = frames
        if (f == null) { coil3.compose.AsyncImage(img(url, 256), null, modifier, contentScale = androidx.compose.ui.layout.ContentScale.Crop); return }
        var i by remember(f) { mutableIntStateOf(0) }
        if (f.size > 1) LaunchedEffect(f) { while (true) { delay(f[i].second.coerceAtLeast(20).toLong()); i = (i + 1) % f.size } }
        androidx.compose.foundation.Image(f[i % f.size].first, null, modifier, contentScale = androidx.compose.ui.layout.ContentScale.Crop)
    }
    /** 动图头像解码后的帧：只留最近 8 个，免得翻评论区时内存一直涨 */
    private val animCache = java.util.Collections.synchronizedMap(object : LinkedHashMap<String, List<Pair<ImageBitmap, Int>>>(16, .75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, List<Pair<ImageBitmap, Int>>>?) = size > 8
    })

    /** 私信里的动图：帧只在显示着的时候留在内存里，不进缓存 */
    @Composable override fun GifFrames(url: String, px: Int, modifier: Modifier) {
        if (UiPref.lowMem) return
        val f by androidx.compose.runtime.produceState<List<Pair<ImageBitmap, Int>>?>(null, url, px) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { decodeFrames(url, px) }.getOrNull() }?.takeIf { it.size > 1 }
        }
        val l = f ?: return
        var i by remember(l) { mutableIntStateOf(0) }
        LaunchedEffect(l) { while (true) { delay(l[i].second.coerceAtLeast(20).toLong()); i = (i + 1) % l.size } }
        androidx.compose.foundation.Image(l[i % l.size].first, null, modifier, contentScale = androidx.compose.ui.layout.ContentScale.Fit)
    }
    private fun decodeFrames(url: String, px: Int = 160): List<Pair<ImageBitmap, Int>> {
        val req = okhttp3.Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").apply { MediaHeaders.forUrl(url).forEach { (k, v) -> header(k, v) } }.build()
        return framesOf(SourceApi.http.newCall(req).execute().use { it.body!!.bytes() }, px)
    }
    /** 把动图解成一帧一帧，最长边不超过 [px]；帧多时再缩小，一张图的所有帧最多占 [GIF_BYTES] */
    internal fun framesOf(bytes: ByteArray, px: Int): List<Pair<ImageBitmap, Int>> {
        val codec = org.jetbrains.skia.Codec.makeFromData(org.jetbrains.skia.Data.makeFromBytes(bytes))
        val n = codec.frameCount.coerceIn(1, 120)
        val info = codec.framesInfo
        val full = org.jetbrains.skia.Bitmap(); full.allocPixels(codec.imageInfo)
        val m = maxOf(codec.width, codec.height)
        val to = minOf(px, m, kotlin.math.sqrt(GIF_BYTES / (4f * n)).toInt())
        val tw = (codec.width * to / m).coerceAtLeast(1); val th = (codec.height * to / m).coerceAtLeast(1)
        // 逐帧解到同一块缓冲（GIF 帧会叠加在前一帧上），再缩成小图存起来
        return (0 until n).map { k ->
            codec.readPixels(full, k)
            // 每一帧都要画到自己的一块内存里：makeClone 和原图共用像素，最后会全变成最后一帧
            val surf = org.jetbrains.skia.Surface.makeRasterN32Premul(tw, th)
            surf.canvas.drawImageRect(org.jetbrains.skia.Image.makeFromBitmap(full), org.jetbrains.skia.Rect.makeWH(codec.width.toFloat(), codec.height.toFloat()),
                org.jetbrains.skia.Rect.makeWH(tw.toFloat(), th.toFloat()), org.jetbrains.skia.SamplingMode.LINEAR, null, true)
            val small = org.jetbrains.skia.Bitmap.makeFromImage(surf.makeImageSnapshot())
            small.setImmutable(); small.asComposeImageBitmap() to (info.getOrNull(k)?.duration ?: 100)
        }
    }

    /** CPU：JVM 报告的本进程占用；内存：已提交的内存（接近任务管理器里的值） */
    override fun downloadDir(): File = File(System.getProperty("user.home"), "Music/NEKOPLAY")
    override fun dirPresets(): List<Pair<String, String>> {
        val home = System.getProperty("user.home")
        return listOf("音乐/NEKOPLAY" to "$home${File.separator}Music${File.separator}NEKOPLAY", "下载/NEKOPLAY" to "$home${File.separator}Downloads${File.separator}NEKOPLAY")
    }
    /** 选文件夹：用应用内的选择器（文件夹模式），和选图片同一套界面，也能粘贴路径、收藏位置 */
    override fun pickFolder(start: String?, done: (String?) -> Unit) { FolderPick.req = start to done }
    private var lastRssAt = 0L
    private var cachedMacRss = 0L
    private fun macRssMB(): Long? {
        if (!System.getProperty("os.name").lowercase().contains("mac")) return null
        val now = System.currentTimeMillis()
        if (now - lastRssAt < 3000L && cachedMacRss > 0L) return cachedMacRss
        val rss = runCatching {
            val pid = ProcessHandle.current().pid()
            val out = ProcessBuilder("ps", "-o", "rss=", "-p", pid.toString()).start().inputStream.bufferedReader().readText().trim()
            out.toLong() / 1024L
        }.getOrNull() ?: return cachedMacRss.takeIf { it > 0L }
        cachedMacRss = rss; lastRssAt = now
        return rss
    }
    override fun heapMb(): Long {
        val rt = Runtime.getRuntime()
        return (rt.totalMemory() - rt.freeMemory()) / 1048576L
    }
    override fun cpuMem(): Pair<Float, Long>? = runCatching {
        val os = java.lang.management.ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean
        val cpu = (os.processCpuLoad * 100).toFloat().coerceAtLeast(0f)
        val rss = WinMem.workingSetMB()
            ?: runCatching { File("/proc/self/status").readLines().first { it.startsWith("VmRSS") }.split(Regex("\\s+"))[1].toLong() / 1024 }.getOrNull()
            ?: macRssMB()
        val mem = rss ?: run {
            val heap = java.lang.management.ManagementFactory.getMemoryMXBean()
            (heap.heapMemoryUsage.committed + heap.nonHeapMemoryUsage.committed) / 1048576 + 60 // 加上 Skia / 原生库的大致占用
        }
        cpu to mem
    }.getOrNull()

    override fun memInfo(): String {
        val rt = Runtime.getRuntime()
        val rss = WinMem.workingSetMB() ?: runCatching { File("/proc/self/status").readLines().first { it.startsWith("VmRSS") }.split(Regex("\\s+"))[1].toLong() / 1024 }.getOrNull()
        return "${if (rss != null) "常驻内存 ${rss}M · " else ""}Java 堆 ${(rt.totalMemory() - rt.freeMemory()) / 1048576}M / 上限 ${rt.maxMemory() / 1048576}M"
    }
    /** 内存分项：Java 堆 / 类元数据 / 代码缓存 / 直接内存 / 线程，剩下的是原生部分（Skia 渲染、mpv、JVM 自身） */
    override fun memAnalysis(): String {
        val mx = java.lang.management.ManagementFactory.getMemoryMXBean()
        val pools = java.lang.management.ManagementFactory.getMemoryPoolMXBeans()
        fun mb(b: Long) = b / 1048576
        val heap = mx.heapMemoryUsage; val non = mx.nonHeapMemoryUsage
        val meta = pools.filter { it.name.contains("Metaspace") || it.name.contains("Class") }.sumOf { it.usage.committed }
        val code = pools.filter { it.name.contains("CodeHeap") || it.name.contains("Code Cache") }.sumOf { it.usage.committed }
        val direct = java.lang.management.ManagementFactory.getPlatformMXBeans(java.lang.management.BufferPoolMXBean::class.java).sumOf { it.memoryUsed }
        val threads = Thread.activeCount()
        val ws = WinMem.workingSetMB(); val priv = WinMem.privateMB()
        val javaPart = mb(heap.committed) + mb(non.committed) + mb(direct)
        return buildString {
            if (ws != null) append("工作集 ${ws}M · 私有 ${priv}M\n")
            append("Java 堆 已用 ${mb(heap.used)}M / 已申请 ${mb(heap.committed)}M\n")
            append("类元数据 ${mb(meta)}M · 代码缓存 ${mb(code)}M · 直接内存 ${mb(direct)}M · 线程 $threads\n")
            if (priv != null) append("原生（Skia/mpv/JVM）约 ${priv - javaPart}M")
        }
    }
}

/** 简单的 properties 文件存储 */
private class FileKV(val f: File) : KV {
    private val p = Properties().apply { if (f.exists()) runCatching { f.inputStream().use { load(it) } } }
    private fun save() = synchronized(p) {
        runCatching {
            val tmp = File(f.parentFile, "${f.name}.tmp")
            tmp.outputStream().use { p.store(it, null) }
            java.nio.file.Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
    }
    override fun getString(k: String, d: String?) = p.getProperty(k) ?: d
    override fun all(): Map<String, Any?> = synchronized(p) { p.stringPropertyNames().associateWith { p.getProperty(it) } }
    override fun getInt(k: String, d: Int) = p.getProperty(k)?.toIntOrNull() ?: d
    override fun getLong(k: String, d: Long) = p.getProperty(k)?.toLongOrNull() ?: d
    override fun getFloat(k: String, d: Float) = p.getProperty(k)?.toFloatOrNull() ?: d
    override fun getBoolean(k: String, d: Boolean) = p.getProperty(k)?.toBooleanStrictOrNull() ?: d
    override fun getStringSet(k: String, d: Set<String>?): Set<String>? = p.getProperty(k)?.let { if (it.isEmpty()) emptySet() else it.split('\u0001').toSet() } ?: d
    override fun edit(): KV.Ed = object : KV.Ed {
        val ops = ArrayList<() -> Unit>()
        override fun putString(k: String, v: String?) = apply { ops += { if (v == null) p.remove(k) else p.setProperty(k, v) } }
        override fun putInt(k: String, v: Int) = putString(k, v.toString())
        override fun putLong(k: String, v: Long) = putString(k, v.toString())
        override fun putFloat(k: String, v: Float) = putString(k, v.toString())
        override fun putBoolean(k: String, v: Boolean) = putString(k, v.toString())
        override fun putStringSet(k: String, v: Set<String>?) = putString(k, v?.joinToString("\u0001"))
        override fun remove(k: String) = apply { ops += { p.remove(k) } }
        override fun clear() = apply { ops += { p.clear() } }
        override fun apply() { synchronized(p) { ops.forEach { it() } }; save() }
    }
}

/** Windows：用 psapi 读当前进程的工作集 / 私有内存（和任务管理器的数字对得上） */
object WinMem {
    @com.sun.jna.Structure.FieldOrder("cb", "PageFaultCount", "PeakWorkingSetSize", "WorkingSetSize", "QuotaPeakPagedPoolUsage", "QuotaPagedPoolUsage",
        "QuotaPeakNonPagedPoolUsage", "QuotaNonPagedPoolUsage", "PagefileUsage", "PeakPagefileUsage", "PrivateUsage")
    class Counters : com.sun.jna.Structure() {
        @JvmField var cb = 0; @JvmField var PageFaultCount = 0
        @JvmField var PeakWorkingSetSize = 0L; @JvmField var WorkingSetSize = 0L
        @JvmField var QuotaPeakPagedPoolUsage = 0L; @JvmField var QuotaPagedPoolUsage = 0L
        @JvmField var QuotaPeakNonPagedPoolUsage = 0L; @JvmField var QuotaNonPagedPoolUsage = 0L
        @JvmField var PagefileUsage = 0L; @JvmField var PeakPagefileUsage = 0L; @JvmField var PrivateUsage = 0L
    }
    private interface Psapi : Library { fun GetProcessMemoryInfo(p: Pointer, c: Counters, cb: Int): Boolean }
    private interface K32 : Library { fun GetCurrentProcess(): Pointer; fun SetProcessWorkingSetSize(p: Pointer, min: Long, max: Long): Boolean }
    private val win = System.getProperty("os.name").startsWith("Windows")
    private val ps by lazy { runCatching { Native.load("psapi", Psapi::class.java) }.getOrNull() }
    private val k by lazy { runCatching { Native.load("kernel32", K32::class.java) }.getOrNull() }
    private fun read(): Counters? {
        if (!win) return null
        val c = Counters(); c.cb = c.size()
        return c.takeIf { runCatching { ps!!.GetProcessMemoryInfo(k!!.GetCurrentProcess(), it, it.cb) }.getOrDefault(false) }
    }
    fun workingSetMB(): Long? = read()?.WorkingSetSize?.div(1048576)
    fun privateMB(): Long? = read()?.PrivateUsage?.div(1048576)
    /** 把暂时不用的页还给系统（最小化时用） */
    fun trim() { if (win) runCatching { k!!.SetProcessWorkingSetSize(k!!.GetCurrentProcess(), -1, -1) } }
}
