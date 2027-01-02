package cc.catsuki.nekoplay

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.viewinterop.UIKitViewController
import java.io.File
import java.io.toByteArray
import java.io.toNSData
import kotlinx.cinterop.*
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import platform.AVFoundation.*
import platform.AVKit.AVPlayerViewController
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMakeWithSeconds
import platform.Foundation.*
import platform.PhotosUI.*
import platform.UIKit.*
import platform.UniformTypeIdentifiers.UTTypeItem
import platform.darwin.*
import platform.posix.memcpy

/** iOS 平台实现 */
class IosPlat : PlatImpl {
    companion object {
        /** 返回键（iOS 没有）：页面注册的处理函数，左边缘右滑时调用最上面那个 */
        private val backStack = ArrayList<Pair<() -> Boolean, () -> Unit>>()
        fun back(): Boolean { val h = backStack.lastOrNull { it.first() } ?: return false; h.second(); return true }
        fun canBack() = backStack.any { it.first() }
        val lowEnd: Boolean = NSProcessInfo.processInfo.physicalMemory < 2_600_000_000uL

        val docs: File = File(NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true).first() as String)
        val support: File = File(NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true).first() as String)
        private val caches: File = File(NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true).first() as String)

        fun topController(): UIViewController? {
            var c = UIApplication.sharedApplication.keyWindow?.rootViewController
            while (c?.presentedViewController != null) c = c.presentedViewController
            return c
        }
    }

    override val name = "ios"
    override fun metered(): Boolean = IosNet.metered
    override fun deviceName(): String = UIDevice.currentDevice.name
    override val supportsFx: Boolean = false
    override val filesDir: File = File(support, "files").apply { mkdirs() }
    override val cacheDir: File = File(caches, "nekoplay").apply { mkdirs() }
    override fun storageStats(): StorageStats? = runCatching {
        val attrs = NSFileManager.defaultManager.attributesOfFileSystemForPath(filesDir.absolutePath, null) ?: return null
        val total = (attrs[NSFileSystemSize] as? NSNumber)?.longLongValue ?: return null
        val avail = (attrs[NSFileSystemFreeSize] as? NSNumber)?.longLongValue ?: 0L
        if (total > 0L) StorageStats(total, avail.coerceIn(0L, total)) else null
    }.getOrNull()
    override fun appDataExtras(): List<File> = listOf(File(support, "prefs"))
    private val kvs = HashMap<String, KV>()
    override fun prefs(name: String): KV = kvs.getOrPut(name) { JsonKV(File(File(support, "prefs").apply { mkdirs() }, "$name.json")) }

    private fun font(n: String, w: FontWeight): androidx.compose.ui.text.font.Font {
        val p = NSBundle.mainBundle.pathForResource("font/$n", "ttf") ?: NSBundle.mainBundle.pathForResource(n, "ttf")
        return Font("nekoplay-$n", File(p ?: error("缺少字体 $n")).readBytes(), w)
    }
    override val inter by lazy {
        FontFamily(font("inter_400", FontWeight.W400), font("inter_500", FontWeight.W500), font("inter_600", FontWeight.W600),
            font("inter_700", FontWeight.W700), font("inter_800", FontWeight.W800), font("inter_900", FontWeight.W900))
    }
    override val mono by lazy { FontFamily(font("mono_400", FontWeight.W400), font("mono_500", FontWeight.W500), font("mono_600", FontWeight.W600), font("mono_700", FontWeight.W700)) }
    /** 2GB 内存的老设备（iPhone SE 一代 / 6s）关掉实时模糊，省 GPU */
    override val liveBlur = !lowEnd
    override fun systemLang(): String = (NSLocale.preferredLanguages.firstOrNull() as? String) ?: "zh-CN"
    override fun deviceInfo(): String {
        val d = UIDevice.currentDevice
        return "${d.model} / ${d.systemName} ${d.systemVersion}"
    }
    override val audio: Audio by lazy { IosAudio(cacheDir) }
    override val mic: Mic get() = IosMic
    override fun decodeMono(url: String?, cacheKey: String, sr: Int, maxMs: Long): FloatArray? {
        val path = (audio as? IosAudio)?.localPath(url, cacheKey) ?: return null
        return IosDecode.decodeMono(path, sr, maxMs)
    }
    override fun decodePcm(url: String?, cacheKey: String, maxMs: Long, sink: PcmSink): Boolean {
        val path = (audio as? IosAudio)?.localPath(url, cacheKey) ?: return false
        return IosDecode.stream(path, maxMs, sink)
    }
    /** iOS / iPadOS 画中画桌面歌词（#154） */
    override val deskLyric: DeskLyricHost get() = IosPipLyric
    /** 设备面板里的 AirPlay：弹系统的输出选择器（#145） */
    override val systemPanels: Set<String> get() = setOf(AudioOut.AIRPLAY)
    override fun openSystemPanel(kind: String) { if (kind == AudioOut.AIRPLAY) AirPlayPicker.show() }

    /** 下载放「文件」App 里能看到的位置：我的 iPhone / NEKOPLAY / NEKOPLAY */
    override fun downloadDir(): File = File(docs, "NEKOPLAY")
    override fun dirPresets() = listOf("文件 App / NEKOPLAY" to File(docs, "NEKOPLAY").path, "文件 App 根目录" to docs.path)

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
    override fun saveJpeg(img: ImageBitmap, file: File) {
        val data = org.jetbrains.skia.Image.makeFromBitmap(img.asSkiaBitmap()).encodeToData(org.jetbrains.skia.EncodedImageFormat.JPEG, 90) ?: return
        file.writeBytes(data.bytes)
    }
    override fun qrText(png: ByteArray): String? = runCatching {
        // 图很小，先放大 4 倍再给 CoreImage 识别
        val ci = platform.CoreImage.CIImage.imageWithData(png.toNSData())?.imageByApplyingTransform(platform.CoreGraphics.CGAffineTransformMakeScale(4.0, 4.0)) ?: return null
        val det = platform.CoreImage.CIDetector.detectorOfType(platform.CoreImage.CIDetectorTypeQRCode, null,
            mapOf<Any?, Any?>(platform.CoreImage.CIDetectorAccuracy to platform.CoreImage.CIDetectorAccuracyHigh)) ?: return null
        (det.featuresInImage(ci).firstOrNull() as? platform.CoreImage.CIQRCodeFeature)?.messageString
    }.getOrNull()

    override fun savePicture(img: ImageBitmap, name: String): String {
        val data = org.jetbrains.skia.Image.makeFromBitmap(img.asSkiaBitmap()).encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG) ?: throw Exception("编码失败")
        val ui = UIImage.imageWithData(data.bytes.toNSData()) ?: throw Exception("编码失败")
        UIImageWriteToSavedPhotosAlbum(ui, null, null, null)
        return "相册"
    }

    override val canSharePicture: Boolean get() = true

    override suspend fun sharePicture(img: ImageBitmap, text: String) {
        val data = org.jetbrains.skia.Image.makeFromBitmap(img.asSkiaBitmap())
            .encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG) ?: throw Exception("编码失败")
        val ui = UIImage.imageWithData(data.bytes.toNSData()) ?: throw Exception("编码失败")
        val items = buildList<Any> {
            add(ui)
            if (text.isNotBlank()) add(text)
        }
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
            val host = topController() ?: throw Exception("无法打开系统分享面板")
            val act = UIActivityViewController(activityItems = items, applicationActivities = null)
            act.popoverPresentationController?.let { pop ->
                pop.sourceView = host.view
                pop.sourceRect = platform.CoreGraphics.CGRectMake(
                    host.view.bounds.useContents { size.width / 2.0 },
                    host.view.bounds.useContents { size.height / 2.0 },
                    1.0,
                    1.0,
                )
            }
            host.presentViewController(act, animated = true, completion = null)
        }
    }

    override fun fontFrom(file: File): FontFamily? = runCatching {
        val b = file.readBytes()
        FontFamily(Font("nekoplay-custom-" + b.contentHashCode(), b, FontWeight.W400))
    }.getOrNull()

    /** 扫「文件」App 里本 App 的文件夹（用户可以把音乐拖进来），读取内嵌标签与时长 */
    override fun scanLocal(): List<LocalSong> {
        val exts = setOf("mp3", "flac", "m4a", "aac", "wav", "alac", "aiff", "caf")
        return docs.walk().filter { it.isFile && it.extension.lowercase() in exts && it.length() > 0 }.map { f ->
            val n = f.nameWithoutExtension
            val (fAr, fTi) = if (" - " in n) n.substringBefore(" - ").trim() to n.substringAfter(" - ").trim() else "未知歌手" to n
            var ti = fTi
            var ar = fAr
            var al = f.parentFile?.name ?: ""
            var dur = 0L
            runCatching {
                val asset = AVURLAsset(uRL = NSURL.fileURLWithPath(f.path), options = null)
                val sec = CMTimeGetSeconds(asset.duration)
                if (!sec.isNaN() && sec > 0) dur = (sec * 1000.0).toLong()
                asset.commonMetadata.mapNotNull { it as? AVMetadataItem }.forEach { m ->
                    val v = m.stringValue?.trim()?.takeIf { it.isNotEmpty() } ?: return@forEach
                    when (m.commonKey) {
                        AVMetadataCommonKeyTitle -> ti = v
                        AVMetadataCommonKeyArtist -> ar = v
                        AVMetadataCommonKeyAlbumName -> al = v
                    }
                }
            }
            LocalSong(f.path, ti, ar, al, dur)
        }.toList()
    }

    // ---------- 选图片：系统照片选择器（iOS 14+） ----------
    private var pickerDelegate: PickDelegate? = null
    private class PickDelegate(val onPick: (ByteArray) -> Unit, val done: () -> Unit) : NSObject(), PHPickerViewControllerDelegateProtocol {
        override fun picker(picker: PHPickerViewController, didFinishPicking: List<*>) {
            picker.dismissViewControllerAnimated(true, null)
            val r = didFinishPicking.firstOrNull() as? PHPickerResult
            if (r == null) { done(); return }
            r.itemProvider.loadDataRepresentationForTypeIdentifier("public.image") { data, _ ->
                val bytes = data?.toByteArray()
                dispatch_async(dispatch_get_main_queue()) { if (bytes != null) onPick(bytes); done() }
            }
        }
    }
    @Composable override fun imagePicker(onPick: (ByteArray) -> Unit): () -> Unit {
        val cb by rememberUpdatedState(onPick)
        return {
            val cfg = PHPickerConfiguration().apply { setFilter(PHPickerFilter.imagesFilter); setSelectionLimit(1) }
            val p = PHPickerViewController(cfg)
            val d = PickDelegate({ cb(it) }) { pickerDelegate = null }
            pickerDelegate = d
            p.delegate = d
            topController()?.presentViewController(p, true, null)
        }
    }

    // ---------- 选文件 / 导出文件：系统文件选择器（iOS 14+） ----------
    private var docDelegate: DocDelegate? = null
    private class DocDelegate(
        val onUrls: (List<NSURL>) -> Unit,
        val onCancel: () -> Unit,
        val done: () -> Unit,
    ) : NSObject(), UIDocumentPickerDelegateProtocol {
        override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
            val urls = didPickDocumentsAtURLs.mapNotNull { it as? NSURL }
            done()
            if (urls.isNotEmpty()) onUrls(urls) else onCancel()
        }

        override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
            done()
            onCancel()
        }
    }

    @Composable override fun filePicker(onPick: (ByteArray) -> Unit): (() -> Unit) {
        val cb by rememberUpdatedState(onPick)
        return {
            val picker = UIDocumentPickerViewController(forOpeningContentTypes = listOf(UTTypeItem), asCopy = true)
            picker.allowsMultipleSelection = false
            val d = DocDelegate(
                onUrls = { urls ->
                    val u = urls.first()
                    val accessed = u.startAccessingSecurityScopedResource()
                    val bytes = try {
                        NSData.dataWithContentsOfURL(u)?.toByteArray()
                    } finally {
                        if (accessed) u.stopAccessingSecurityScopedResource()
                    }
                    if (bytes != null) cb(bytes)
                },
                onCancel = {},
                done = { docDelegate = null },
            )
            docDelegate = d
            picker.delegate = d
            topController()?.presentViewController(picker, true, null)
        }
    }

    @Composable override fun fileSaver(onDone: (String?) -> Unit): ((String, ByteArray) -> Unit) {
        val cb by rememberUpdatedState(onDone)
        return { name, bytes ->
            val safe = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "export.dat" }
            val tmpDir = File(cacheDir, "export").apply { mkdirs() }
            val tmp = File(tmpDir, safe)
            if (runCatching { tmp.writeBytes(bytes) }.isFailure) {
                cb(null)
            } else {
                val url = NSURL.fileURLWithPath(tmp.path)
                val picker = UIDocumentPickerViewController(forExportingURLs = listOf(url), asCopy = true)
                val d = DocDelegate(
                    onUrls = { urls ->
                        runCatching { tmp.delete() }
                        cb(urls.firstOrNull()?.lastPathComponent ?: safe)
                    },
                    onCancel = {
                        runCatching { tmp.delete() }
                        cb(null)
                    },
                    done = { docDelegate = null },
                )
                docDelegate = d
                picker.delegate = d
                val host = topController()
                if (host != null) host.presentViewController(picker, true, null) else { runCatching { tmp.delete() }; cb(null) }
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

    @Composable override fun VideoFullscreenEffect(on: Boolean) {
        DisposableEffect(on) {
            if (on) {
                requestOrientation(landscape = true)
                onDispose { requestOrientation(landscape = false) }
            } else {
                onDispose {}
            }
        }
    }

    private fun requestOrientation(landscape: Boolean) {
        runCatching {
            val major = UIDevice.currentDevice.systemVersion.substringBefore('.').toIntOrNull() ?: 0
            if (major >= 16) {
                val mask = if (landscape) UIInterfaceOrientationMaskLandscapeRight else UIInterfaceOrientationMaskPortrait
                val scene = UIApplication.sharedApplication.connectedScenes.mapNotNull { it as? UIWindowScene }
                    .firstOrNull { it.activationState == UISceneActivationStateForegroundActive }
                    ?: UIApplication.sharedApplication.connectedScenes.mapNotNull { it as? UIWindowScene }.firstOrNull()
                scene?.requestGeometryUpdateWithPreferences(UIWindowSceneGeometryPreferencesIOS(interfaceOrientations = mask), errorHandler = null)
            } else {
                val ori = if (landscape) UIInterfaceOrientationLandscapeRight else UIInterfaceOrientationPortrait
                UIDevice.currentDevice.setValue(NSNumber.numberWithLong(ori), forKey = "orientation")
                UIViewController.attemptRotationToDeviceOrientation()
            }
        }
    }

    /** MV：系统播放器 */
    @Composable override fun VideoPlayer(url: String?, modifier: Modifier, onState: (Boolean, Long, Long, String?) -> Unit, control: VideoControl) {
        val player = remember { AVPlayer() }
        DisposableEffect(Unit) {
            control.toggle = { if (player.rate != 0f) player.pause() else player.play() }
            control.seek = { player.seekToTime(CMTimeMakeWithSeconds(it / 1000.0, 1000)) }
            onDispose { player.pause(); player.replaceCurrentItemWithPlayerItem(null) }
        }
        LaunchedEffect(url) {
            if (url == null) return@LaunchedEffect
            val u = NSURL.URLWithString(url) ?: return@LaunchedEffect
            val mh = MediaHeaders.forUrl(url)
            val item = if (mh.isNotEmpty()) AVPlayerItem(asset = AVURLAsset(uRL = u, options = mapOf<Any?, Any?>("AVURLAssetHTTPHeaderFieldsKey" to mh))) else AVPlayerItem(uRL = u)
            player.replaceCurrentItemWithPlayerItem(item); player.play()
        }
        LaunchedEffect(Unit) {
            var lastSize = 0 to 0
            while (true) {
                val it = player.currentItem
                val sz = it?.presentationSize?.useContents { width.toInt() to height.toInt() }
                if (sz != null && sz.first > 0 && sz.second > 0 && sz != lastSize) {
                    lastSize = sz
                    control.onSize(sz.first, sz.second)
                }
                val dur = it?.duration?.let { d -> CMTimeGetSeconds(d) }?.takeIf { d -> !d.isNaN() && d > 0 } ?: 0.0
                val err = if (it?.status == AVPlayerItemStatusFailed) "播放失败：" + (it.error?.localizedDescription ?: "") else null
                onState(player.rate != 0f, (CMTimeGetSeconds(player.currentTime()).takeIf { d -> !d.isNaN() } ?: 0.0).times(1000).toLong(), (dur * 1000).toLong(), err)
                delay(250)
            }
        }
        UIKitViewController(factory = { AVPlayerViewController().apply { this.player = player; showsPlaybackControls = false; videoGravity = AVLayerVideoGravityResizeAspect } }, modifier = modifier)
    }

    override val supportsLoopVideo get() = true

    /** 动态封面：静音循环，不接触摸，也不改锁屏上的正在播放 */
    @Composable override fun LoopVideo(file: File, modifier: Modifier, playing: Boolean, onReady: () -> Unit) {
        val ready by rememberUpdatedState(onReady)
        val on by rememberUpdatedState(playing)
        val player = remember { AVPlayer().apply { muted = true; preventsDisplaySleepDuringVideoPlayback = false } }
        DisposableEffect(file) {
            val item = AVPlayerItem(uRL = NSURL.fileURLWithPath(file.path))
            val end = NSNotificationCenter.defaultCenter.addObserverForName(AVPlayerItemDidPlayToEndTimeNotification, item, NSOperationQueue.mainQueue) { _ ->
                player.seekToTime(CMTimeMakeWithSeconds(0.0, 1000)); if (on) player.play()
            }
            player.replaceCurrentItemWithPlayerItem(item)
            onDispose { NSNotificationCenter.defaultCenter.removeObserver(end); player.pause(); player.replaceCurrentItemWithPlayerItem(null) }
        }
        LaunchedEffect(playing) { if (playing) player.play() else player.pause() }
        LaunchedEffect(file) {
            while (player.currentItem?.status != AVPlayerItemStatusReadyToPlay) { if (player.currentItem?.status == AVPlayerItemStatusFailed) return@LaunchedEffect; delay(50) }
            ready()
        }
        UIKitViewController(
            factory = {
                AVPlayerViewController().apply {
                    this.player = player; showsPlaybackControls = false; videoGravity = AVLayerVideoGravityResizeAspectFill; updatesNowPlayingInfoCenter = false
                    view.userInteractionEnabled = false
                }
            },
            modifier = modifier,
            properties = androidx.compose.ui.viewinterop.UIKitInteropProperties(interactionMode = null),
        )
    }

    override val hasWebView get() = true
    override val hasIsolatedWebView get() = true
    override val sourceSessionVault: SourceSessionVault get() = IosSourceSessionVault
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
        val cb by rememberUpdatedState(intercept)
        val cookieCb by rememberUpdatedState(onCookie)
        val ua = if (desktopUa) "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Safari/605.1.15"
            else "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1"
        val del = remember { WebDelegate { cb } }
        val loaded = remember { arrayOfNulls<String>(1) }
        val cleared = remember { booleanArrayOf(clearCookie.isNullOrBlank()) }
        val webRef = remember { arrayOfNulls<platform.WebKit.WKWebView>(1) }
        val containerRef = remember { arrayOfNulls<UIView>(1) }
        val uiDel = remember(ua) { WebUiDelegate({ containerRef[0] }, ua, del) }
        val cookieHost = remember(cookieUrl) { cookieUrl?.let { NSURL.URLWithString(it)?.host?.lowercase() }.orEmpty() }
        LaunchedEffect(cookieHost) {
            if (cookieHost.isEmpty()) return@LaunchedEffect
            delay(900)
            while (true) {
                val w = webRef[0]
                if (w != null && cleared[0]) {
                    w.configuration.websiteDataStore.httpCookieStore.getAllCookies { list ->
                        val joined = list?.mapNotNull { it as? NSHTTPCookie }
                            ?.filter { c ->
                                val d = c.domain.lowercase().trimStart('.')
                                cookieHost == d || cookieHost.endsWith(".$d")
                            }
                            ?.joinToString("; ") { "${it.name}=${it.value}" }
                            .orEmpty()
                        if (joined.isNotEmpty()) cookieCb(joined)
                    }
                }
                delay(1200)
            }
        }
        androidx.compose.ui.viewinterop.UIKitView(factory = {
            UIView(frame = platform.CoreGraphics.CGRectZero.readValue()).also { container ->
                containerRef[0] = container
                val cfg = platform.WebKit.WKWebViewConfiguration().apply {
                    preferences.javaScriptCanOpenWindowsAutomatically = true
                    if (isolated) websiteDataStore = platform.WebKit.WKWebsiteDataStore.nonPersistentDataStore()
                }
                val w = platform.WebKit.WKWebView(frame = container.bounds, configuration = cfg).apply {
                    autoresizingMask = UIViewAutoresizingFlexibleWidth or UIViewAutoresizingFlexibleHeight
                    navigationDelegate = del
                    UIDelegate = uiDel
                    customUserAgent = ua
                }
                webRef[0] = w
                container.addSubview(w)
            }
        }, modifier = modifier, update = { _ ->
            val w = webRef[0] ?: return@UIKitView
            if (loaded[0] != url) {
                loaded[0] = url
                val load = { NSURL.URLWithString(url)?.let { w.loadRequest(NSURLRequest.requestWithURL(it)) }; Unit }
                if (!cleared[0] && !clearCookie.isNullOrBlank()) {
                    val store = w.configuration.websiteDataStore.httpCookieStore
                    store.getAllCookies { list ->
                        list?.mapNotNull { it as? NSHTTPCookie }?.filter { c ->
                            c.name == clearCookie && (cookieHost.isEmpty() || c.domain.lowercase().trimStart('.').let { d -> cookieHost == d || cookieHost.endsWith(".$d") })
                        }?.forEach { store.deleteCookie(it, null) }
                        cleared[0] = true
                        load()
                    }
                } else load()
            }
        })
    }

    @Composable override fun AnimatedImage(url: String, modifier: Modifier) =
        coil3.compose.AsyncImage(if (UiPref.lowMem) img(url, 256) else url, null, modifier, contentScale = ContentScale.Crop)

    /** 内存：系统统计的本进程实占（phys_footprint，和 Xcode 显示的一致） */
    private fun footprintMb(): Long = memScoped {
        val info = alloc<task_vm_info_data_t>()
        val count = alloc<mach_msg_type_number_tVar>()
        count.value = (sizeOf<task_vm_info_data_t>() / sizeOf<integer_tVar>()).toUInt()
        val kr = task_info(mach_task_self_, TASK_VM_INFO.toUInt(), info.ptr.reinterpret(), count.ptr)
        if (kr == KERN_SUCCESS) (info.phys_footprint / 1048576u).toLong() else 0L
    }
    /** CPU：本进程用户态 + 内核态累计耗时（getrusage）每秒取差值，按核数平摊，口径和安卓读 /proc/self/stat 一样 */
    private var lastCpuUs = -1L
    private var lastWallS = 0.0
    private fun cpuPercent(): Float = memScoped {
        val r = alloc<platform.posix.rusage>()
        if (platform.posix.getrusage(platform.posix.RUSAGE_SELF, r.ptr) != 0) return 0f
        val us = r.ru_utime.tv_sec.toLong() * 1_000_000L + r.ru_utime.tv_usec.toLong() +
            r.ru_stime.tv_sec.toLong() * 1_000_000L + r.ru_stime.tv_usec.toLong()
        val now = NSProcessInfo.processInfo.systemUptime
        val cores = NSProcessInfo.processInfo.activeProcessorCount.toInt().coerceAtLeast(1)
        val pct = if (lastCpuUs >= 0 && now > lastWallS) ((us - lastCpuUs) / 1e6 / (now - lastWallS) / cores * 100).toFloat() else 0f
        lastCpuUs = us; lastWallS = now
        pct.coerceAtLeast(0f)
    }
    override fun cpuMem(): Pair<Float, Long>? = cpuPercent() to footprintMb()
    override fun memInfo(): String = "实占 ${footprintMb()}M"
    override fun memAnalysis(): String = "iOS 只提供总的实占内存：${footprintMb()}M"
}

/** 设置存成 JSON 文件（和桌面版一样宽容：类型不对就用默认值） */
private class JsonKV(val f: File) : KV {
    private val m = LinkedHashMap<String, Any?>()
    init {
        runCatching {
            val o = JSONObject(f.readText())
            for (k in o.keySet()) {
                val v = o.opt(k)
                m[k] = if (v is JSONArray) (0 until v.length()).map { v.optString(it) }.toSet() else v
            }
        }
    }
    private fun save() {
        synchronized(m) {
            val o = JSONObject()
            for ((k, v) in m) o.put(k, if (v is Set<*>) JSONArray(v.toList()) else v)
            runCatching { f.writeTextAtomic(o.toString()) }
        }
    }
    private fun raw(k: String) = synchronized(m) { m[k] }
    override fun getString(k: String, d: String?) = raw(k)?.let { if (it is Set<*>) it.joinToString("\u0001") else it.toString() } ?: d
    override fun getInt(k: String, d: Int) = when (val v = raw(k)) { is Number -> v.toInt(); is String -> v.toIntOrNull() ?: v.toFloatOrNull()?.toInt() ?: d; else -> d }
    override fun getLong(k: String, d: Long) = when (val v = raw(k)) { is Number -> v.toLong(); is String -> v.toLongOrNull() ?: d; else -> d }
    override fun getFloat(k: String, d: Float) = when (val v = raw(k)) { is Number -> v.toFloat(); is String -> v.toFloatOrNull() ?: d; else -> d }
    override fun getBoolean(k: String, d: Boolean) = when (val v = raw(k)) { is Boolean -> v; is String -> v.toBooleanStrictOrNull() ?: d; else -> d }
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(k: String, d: Set<String>?): Set<String>? = when (val v = raw(k)) { is Set<*> -> v as Set<String>; is String -> if (v.isEmpty()) emptySet() else v.split('\u0001').toSet(); else -> d }
    override fun all(): Map<String, Any?> = synchronized(m) { LinkedHashMap(m) }
    override fun edit(): KV.Ed = object : KV.Ed {
        val ops = ArrayList<() -> Unit>()
        private fun put(k: String, v: Any?) = apply { ops += { if (v == null) m.remove(k) else m[k] = v } }
        override fun putString(k: String, v: String?) = put(k, v)
        override fun putInt(k: String, v: Int) = put(k, v)
        override fun putLong(k: String, v: Long) = put(k, v)
        override fun putFloat(k: String, v: Float) = put(k, v.toDouble())
        override fun putBoolean(k: String, v: Boolean) = put(k, v)
        override fun putStringSet(k: String, v: Set<String>?) = put(k, v?.toSet())
        override fun remove(k: String) = apply { ops += { m.remove(k) } }
        override fun clear() = apply { ops += { m.clear() } }
        override fun apply() { synchronized(m) { ops.forEach { it() } }; save() }
    }
}


/** 网页跳转拦截与 OAuth 弹窗容器支持 */
private class WebDelegate(val cb: () -> ((String) -> Boolean)) : NSObject(), platform.WebKit.WKNavigationDelegateProtocol {
    override fun webView(webView: platform.WebKit.WKWebView, decidePolicyForNavigationAction: platform.WebKit.WKNavigationAction, decisionHandler: (platform.WebKit.WKNavigationActionPolicy) -> Unit) {
        val u = decidePolicyForNavigationAction.request.URL?.absoluteString ?: ""
        val main = decidePolicyForNavigationAction.targetFrame?.mainFrame ?: true
        decisionHandler(if (main && cb()(u)) platform.WebKit.WKNavigationActionPolicy.WKNavigationActionPolicyCancel else platform.WebKit.WKNavigationActionPolicy.WKNavigationActionPolicyAllow)
    }
}

private class WebUiDelegate(
    private val containerRef: () -> UIView?,
    private val ua: String,
    private val navDel: WebDelegate,
) : NSObject(), platform.WebKit.WKUIDelegateProtocol {
    override fun webView(
        webView: platform.WebKit.WKWebView,
        createWebViewWithConfiguration: platform.WebKit.WKWebViewConfiguration,
        forNavigationAction: platform.WebKit.WKNavigationAction,
        windowFeatures: platform.WebKit.WKWindowFeatures,
    ): platform.WebKit.WKWebView? {
        val host = containerRef() ?: return null
        val child = platform.WebKit.WKWebView(frame = host.bounds, configuration = createWebViewWithConfiguration).apply {
            autoresizingMask = UIViewAutoresizingFlexibleWidth or UIViewAutoresizingFlexibleHeight
            customUserAgent = ua
            navigationDelegate = navDel
            UIDelegate = this@WebUiDelegate
        }
        host.addSubview(child)
        return child
    }

    override fun webViewDidClose(webView: platform.WebKit.WKWebView) {
        webView.removeFromSuperview()
    }
}
