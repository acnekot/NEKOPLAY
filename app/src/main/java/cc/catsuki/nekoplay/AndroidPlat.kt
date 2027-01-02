package cc.catsuki.nekoplay

import android.content.Context
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.FrameMetrics
import android.view.Window
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.lifecycle.lifecycleScope
import java.io.File

/** 安卓平台实现 */
private const val DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
private const val MOBILE_UA = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

class AndroidPlat(private val ctx: Context) : PlatImpl {
    companion object {
        lateinit var shared: ExoShared
        /** 第一台播放器；混音过渡时两台轮流当主播放器，通知栏 / 状态栏歌词用 [lead] */
        lateinit var exoAudio: ExoAudio
        lateinit var exoAux: ExoAudio
        lateinit var mixAudio: cc.catsuki.nekoplay.mix.MixAudio
        val lead: ExoAudio get() = shared.lead.value ?: exoAudio
        /** 系统 FrameMetrics → 性能统计 */
        private val perfThread by lazy { HandlerThread("perf").apply { start() } }
        /** 只在性能浮窗 / 设置页性能区打开时挂监听：平时每帧不再多一次跨线程回调 */
        fun attachFrameMetrics(w: Window, owner: androidx.lifecycle.LifecycleOwner) {
            val l = Window.OnFrameMetricsAvailableListener { _, m, _ ->
                val total = m.getMetric(FrameMetrics.TOTAL_DURATION)
                val gpu = if (Build.VERSION.SDK_INT >= 31) m.getMetric(FrameMetrics.GPU_DURATION) else 0L
                val deadline = if (Build.VERSION.SDK_INT >= 31) m.getMetric(FrameMetrics.DEADLINE) else 16_666_667L
                Perf.frame(total, gpu, Perf.late(total, gpu, deadline))
            }
            var on = false
            owner.lifecycleScope.launch {
                Perf.active.distinctUntilChanged().collect { a ->
                    if (a && !on) { w.addOnFrameMetricsAvailableListener(l, Handler(perfThread.looper)); on = true }
                    else if (!a && on) { runCatching { w.removeOnFrameMetricsAvailableListener(l) }; on = false }
                }
            }
        }
    }

    init {
        shared = ExoShared(ctx); exoAudio = ExoAudio(ctx, shared, true); exoAux = ExoAudio(ctx, shared, false)
        mixAudio = cc.catsuki.nekoplay.mix.MixAudio(arrayOf(exoAudio, exoAux))
        LyricNotify.start(ctx) { lead }; WidgetSync.start(ctx); attachTiltSensor(ctx); watchNetwork(); AndroidAwake.start(ctx)
        // 设备面板里显示 / 切换声音从哪出（蓝牙、耳机、扬声器）
        AndroidAudioOut.start(ctx, exoAudio.exo, exoAux.exo)
        // 独占 USB 通道（安卓 14+）：接了 USB 声卡时绕过系统混音和重采样
        AndroidUsbExclusive.start(ctx, { lead.exo }, exoAudio.exo, exoAux.exo)
        // DLNA SSDP 局域网发现需要短暂持有 Wi-Fi 组播锁，避免系统过滤多播回包
        LanServer.multicastLockHook = { acquireMulticastLock() }
    }

    private fun acquireMulticastLock(): (() -> Unit)? {
        val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager ?: return null
        val lock = runCatching { wm.createMulticastLock("nekoplay-ssdp").apply { setReferenceCounted(false); acquire() } }.getOrNull() ?: return null
        return { runCatching { if (lock.isHeld) lock.release() } }
    }

    /** 网络变化告诉插件（PluginLife.onNetwork）：断网、恢复、换 Wi-Fi / 移动网络、系统在后台不让联网 */
    private fun watchNetwork() = runCatching {
        val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java)
        fun kind(c: android.net.NetworkCapabilities?) = when {
            c == null -> "other"
            c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            else -> "other"
        }
        cm.registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() {
            // 网络是好的，但系统不让本应用用（安卓 15 起应用进后台会这样，省电、流量限制也会）
            private var blocked = false
            private var last: android.net.Network? = null
            /** 换了网络：旧网络上留着备用的连接已经不通了，拿来发请求要等到超时才知道 */
            private fun drop() { runCatching { Http.client.connectionPool.evictAll() } }
            private fun report(network: android.net.Network, c: android.net.NetworkCapabilities?) =
                if (blocked) PluginLife.onNetwork(false, "none", blocked = true) else PluginLife.onNetwork(true, kind(c), network.toString(), moves = true)
            override fun onAvailable(network: android.net.Network) { if (last != null && last != network) drop(); last = network; report(network, cm.getNetworkCapabilities(network)) }
            override fun onCapabilitiesChanged(network: android.net.Network, c: android.net.NetworkCapabilities) { report(network, c) }
            override fun onBlockedStatusChanged(network: android.net.Network, blocked: Boolean) { this.blocked = blocked; report(network, cm.getNetworkCapabilities(network)) }
            override fun onLost(network: android.net.Network) { drop(); PluginLife.onNetwork(false, "none") }
        })
    }

    /** 移动端按需陀螺仪 / 重力倾斜传感（仅封面墙打开时监听，自动以初始握持角度为零点平滑偏移） */
    private fun attachTiltSensor(context: Context) {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? android.hardware.SensorManager ?: return
        val sensor = sm.getDefaultSensor(android.hardware.Sensor.TYPE_GRAVITY)
            ?: sm.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER) ?: return
        var baseX = Float.NaN; var baseY = Float.NaN
        var smoothX = 0f; var smoothY = 0f
        val listener = object : android.hardware.SensorEventListener {
            override fun onSensorChanged(e: android.hardware.SensorEvent) {
                val gx = e.values[0]; val gy = e.values[1]
                // 横屏时传感器坐标轴旋转 90°：手机左右倾斜对应 gy，前后俯仰对应 gx
                val rawX = if (Screen.landscape) gy else -gx
                val rawY = if (Screen.landscape) gx else gy
                if (baseX.isNaN()) { baseX = rawX; baseY = rawY }
                // 缓慢漂移基准角，改变握持姿势后几秒自动回中
                baseX += (rawX - baseX) * 0.012f
                baseY += (rawY - baseY) * 0.012f
                val tx = ((rawX - baseX) / 3.2f).coerceIn(-1f, 1f)
                val ty = ((rawY - baseY) / 3.2f).coerceIn(-1f, 1f)
                smoothX += (tx - smoothX) * 0.18f
                smoothY += (ty - smoothY) * 0.18f
                if (kotlin.math.abs(TiltBus.x.value - smoothX) > 0.004f) TiltBus.x.value = smoothX
                if (kotlin.math.abs(TiltBus.y.value - smoothY) > 0.004f) TiltBus.y.value = smoothY
            }
            override fun onAccuracyChanged(s: android.hardware.Sensor?, accuracy: Int) {}
        }
        TiltBus.onObserve = { active ->
            if (active) {
                baseX = Float.NaN; baseY = Float.NaN; smoothX = 0f; smoothY = 0f
                runCatching { sm.registerListener(listener, sensor, android.hardware.SensorManager.SENSOR_DELAY_GAME) }
            } else {
                runCatching { sm.unregisterListener(listener) }
                TiltBus.x.value = 0f; TiltBus.y.value = 0f
            }
        }
    }

    override val name = "android"
    override fun systemLang(): String = java.util.Locale.getDefault().toLanguageTag()
    override fun deviceInfo(): String {
        val brand = Build.BRAND.orEmpty().replaceFirstChar { it.uppercase() }
        val model = Build.MODEL.orEmpty()
        val dev = if (model.startsWith(brand, ignoreCase = true)) model else "$brand $model".trim()
        return "$dev / Android ${Build.VERSION.RELEASE} / SDK ${Build.VERSION.SDK_INT}"
    }
    override val filesDir: File = ctx.filesDir
    override val cacheDir: File = ctx.cacheDir
    /** 公共「音乐/NEKOPLAY」：没写权限或写不进去时，退回 App 自己的音乐目录 */
    override fun downloadDir(): File {
        val pub = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_MUSIC), "NEKOPLAY")
        if ((pub.isDirectory || pub.mkdirs()) && runCatching { File(pub, ".probe").apply { writeText("") }.delete() }.getOrDefault(false)) return pub
        return File(ctx.getExternalFilesDir(android.os.Environment.DIRECTORY_MUSIC) ?: ctx.filesDir, "NEKOPLAY")
    }
    override fun dirPresets(): List<Pair<String, String>> {
        val ext = android.os.Environment.getExternalStorageDirectory().absolutePath
        return listOf("音乐/NEKOPLAY" to "$ext/Music/NEKOPLAY", "下载/NEKOPLAY" to "$ext/Download/NEKOPLAY", "音乐" to "$ext/Music")
    }
    override fun metered(): Boolean = runCatching { ctx.getSystemService(android.net.ConnectivityManager::class.java).isActiveNetworkMetered }.getOrDefault(false)
    override fun scanLocal(): List<LocalSong> {
        val out = ArrayList<LocalSong>()
        @Suppress("DEPRECATION") val proj = arrayOf(android.provider.MediaStore.Audio.Media.DATA, android.provider.MediaStore.Audio.Media.TITLE, android.provider.MediaStore.Audio.Media.ARTIST, android.provider.MediaStore.Audio.Media.ALBUM, android.provider.MediaStore.Audio.Media.DURATION)
        ctx.contentResolver.query(android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, proj, "${android.provider.MediaStore.Audio.Media.IS_MUSIC} != 0", null, null)?.use { c ->
            while (c.moveToNext()) {
                val path = c.getString(0) ?: continue
                out += LocalSong(path, c.getString(1) ?: File(path).nameWithoutExtension, c.getString(2)?.takeIf { it != "<unknown>" } ?: "未知歌手", c.getString(3) ?: "", c.getLong(4))
            }
        }
        return out
    }
    @Composable override fun audioPermission(): Pair<Boolean, () -> Unit> {
        val perm = if (Build.VERSION.SDK_INT >= 33) android.Manifest.permission.READ_MEDIA_AUDIO else android.Manifest.permission.READ_EXTERNAL_STORAGE
        val c = LocalContext.current
        var ok by remember { mutableStateOf(androidx.core.content.ContextCompat.checkSelfPermission(c, perm) == android.content.pm.PackageManager.PERMISSION_GRANTED) }
        val l = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok = it }
        return ok to { l.launch(perm) }
    }
    override fun systemSeed(): Int? = if (android.os.Build.VERSION.SDK_INT >= 31) ctx.getColor(android.R.color.system_accent1_500) else null
    override fun storageStats(): StorageStats? = runCatching {
        val stat = android.os.StatFs(filesDir.absolutePath)
        val total = stat.totalBytes
        val avail = stat.availableBytes
        if (total > 0L) StorageStats(total, avail.coerceIn(0L, total)) else null
    }.getOrNull()
    override fun appDataExtras(): List<File> = filesDir.parentFile?.let { listOf(File(it, "shared_prefs"), File(it, "databases")) }.orEmpty()
    override fun mediaScan(f: File) { android.media.MediaScannerConnection.scanFile(ctx, arrayOf(f.absolutePath), null, null) }
    private val kvs = HashMap<String, KV>()
    override fun prefs(name: String): KV = kvs.getOrPut(name) { SpKV(ctx.getSharedPreferences(name, Context.MODE_PRIVATE)) }
    override val inter = FontFamily(
        Font(R.font.inter_400, FontWeight.W400), Font(R.font.inter_500, FontWeight.W500), Font(R.font.inter_600, FontWeight.W600),
        Font(R.font.inter_700, FontWeight.W700), Font(R.font.inter_800, FontWeight.W800), Font(R.font.inter_900, FontWeight.W900),
    )
    override val mono = FontFamily(Font(R.font.mono_400, FontWeight.W400), Font(R.font.mono_500, FontWeight.W500), Font(R.font.mono_600, FontWeight.W600), Font(R.font.mono_700, FontWeight.W700))
    override val liveBlur = Build.VERSION.SDK_INT >= 31
    override val audio: Audio get() = mixAudio
    override val tap: AudioTap get() = shared.tap
    override fun decodeMono(url: String?, cacheKey: String, sr: Int, maxMs: Long): FloatArray? = AndroidDecode.decode(ctx, shared.cached, url, cacheKey, sr, maxMs)
    override fun decodePcm(url: String?, cacheKey: String, maxMs: Long, sink: PcmSink): Boolean = AndroidDecode.stream(ctx, shared.cached, url, cacheKey, maxMs, sink)
    override val mic: Mic by lazy { AndroidMic(ctx) }
    /** #42 内录：安卓 10+ 才有 AudioPlaybackCapture */
    override val deviceAudio: DeviceAudio? by lazy { if (android.os.Build.VERSION.SDK_INT >= 29) AndroidDeviceAudio(ctx) else null }
    override val floatRecognize: FloatRecognize by lazy { AndroidFloat(ctx) }
    override val lan: LanHost get() = LanServer
    override val deskLyric: DeskLyricHost get() = AndroidDeskLyric

    override fun decodeImage(path: String, maxSide: Int) = decodeSampled(maxSide) { BitmapFactory.decodeFile(path, it) }
    override fun decodeImage(bytes: ByteArray, maxSide: Int) = upright(bytes, decodeSampled(maxSide) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, it) })
    /** 手机竖着拍的照片，像素常是横着存的，方向写在 EXIF 里；系统解码不管它，这里转正 */
    private fun upright(bytes: ByteArray, img: ImageBitmap?): ImageBitmap? {
        if (img == null || bytes.size < 4 || bytes[0] != 0xFF.toByte() || bytes[1] != 0xD8.toByte()) return img
        val o = runCatching {
            android.media.ExifInterface(bytes.inputStream()).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)
        }.getOrDefault(1)
        val m = android.graphics.Matrix()
        when (o) {
            2 -> m.setScale(-1f, 1f); 3 -> m.setRotate(180f); 4 -> m.setScale(1f, -1f)
            5 -> { m.setRotate(90f); m.postScale(-1f, 1f) }; 6 -> m.setRotate(90f)
            7 -> { m.setRotate(-90f); m.postScale(-1f, 1f) }; 8 -> m.setRotate(-90f)
            else -> return img
        }
        val b = img.asAndroidBitmap()
        return android.graphics.Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true).asImageBitmap()
    }
    private inline fun decodeSampled(maxSide: Int, decode: (BitmapFactory.Options) -> android.graphics.Bitmap?): ImageBitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        decode(o)
        var s = 1; while (maxOf(o.outWidth, o.outHeight) / s > maxSide.coerceAtLeast(1)) s *= 2
        return decode(BitmapFactory.Options().apply { inSampleSize = s })?.asImageBitmap()
    }
    override fun pixels(img: ImageBitmap): IntArray { val b = img.asAndroidBitmap(); val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height); return px }
    override fun fromPixels(px: IntArray, w: Int, h: Int): ImageBitmap = android.graphics.Bitmap.createBitmap(px, w, h, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
    override fun scaled(img: ImageBitmap, w: Int, h: Int): ImageBitmap = android.graphics.Bitmap.createScaledBitmap(img.asAndroidBitmap(), w, h, true).asImageBitmap()
    override fun qrText(png: ByteArray): String? = runCatching {
        val b = BitmapFactory.decodeByteArray(png, 0, png.size)
        val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        val bmp = com.google.zxing.BinaryBitmap(com.google.zxing.common.HybridBinarizer(com.google.zxing.RGBLuminanceSource(b.width, b.height, px)))
        // 先当纯二维码（本体生成的图），不行再仔细找（截图、照片）
        listOf(mapOf(com.google.zxing.DecodeHintType.PURE_BARCODE to true), mapOf(com.google.zxing.DecodeHintType.TRY_HARDER to true)).firstNotNullOfOrNull { h ->
            runCatching { com.google.zxing.qrcode.QRCodeReader().decode(bmp, h).text }.getOrNull()
        }
    }.getOrNull()
    override val systemPanels: Set<String> get() = setOf("bluetooth", "wifi")
    override val notifyButtons: Boolean get() = true
    override fun openSystemPanel(kind: String) {
        val action = when (kind) {
            "bluetooth" -> android.provider.Settings.ACTION_BLUETOOTH_SETTINGS
            "wifi" -> android.provider.Settings.ACTION_WIFI_SETTINGS
            else -> return
        }
        runCatching { ctx.startActivity(android.content.Intent(action).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .recoverCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
    override fun cpuAbis(): List<String> = Build.SUPPORTED_ABIS.toList()
    override val canInstallUpdate: Boolean get() = true
    /** 应用内更新：校验过的 apk 经 FileProvider 交给系统安装界面；安卓 8+ 先要「允许安装未知应用」 */
    override fun installUpdate(f: File): String? {
        val newTask = android.content.Intent.FLAG_ACTIVITY_NEW_TASK
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            runCatching {
                ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    android.net.Uri.parse("package:" + ctx.packageName)).addFlags(newTask))
            }
            return "请在系统设置里允许 NEKOPLAY 安装应用，回来后点「安装更新」"
        }
        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".update", f)
        ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(newTask or android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION))
        return null
    }
    override val installedPackage: File? get() = File(ctx.applicationInfo.sourceDir).takeIf { it.canRead() }
    override fun applyUpdatePatch(base: File, baseSha: String, patch: File, out: File, work: File, alive: () -> Unit) =
        UpdatePatch.apply(base, baseSha, patch, out, work, alive)
    @Suppress("DEPRECATION")
    override fun signedLikeInstalled(f: File): Boolean {
        val pm = ctx.packageManager
        // 有的系统读安装包文件时不给 signingInfo，旧的 signatures 都给
        val flags = android.content.pm.PackageManager.GET_SIGNATURES or
            (if (Build.VERSION.SDK_INT >= 28) android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES else 0)
        fun certs(i: android.content.pm.PackageInfo) =
            ((if (Build.VERSION.SDK_INT >= 28) i.signingInfo?.apkContentsSigners else null) ?: i.signatures)?.toSet().orEmpty()
        val new = pm.getPackageArchiveInfo(f.path, flags) ?: return false
        val mine = certs(pm.getPackageInfo(ctx.packageName, flags))
        return new.packageName == ctx.packageName && mine.isNotEmpty() && certs(new) == mine
    }
    override fun deviceName(): String = runCatching { android.provider.Settings.Global.getString(ctx.contentResolver, "device_name") }.getOrNull()
        ?.takeIf { it.isNotBlank() } ?: "${Build.MANUFACTURER} ${Build.MODEL}".trim()

    override val canSharePicture = true
    override suspend fun sharePicture(img: ImageBitmap, text: String) {
        val uri = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val dir = File(ctx.cacheDir, "song-cards").apply { mkdirs() }
            val cutoff = System.currentTimeMillis() - 86_400_000L
            dir.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
            val f = File.createTempFile("card-", ".png", dir)
            f.outputStream().use { check(img.asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
            androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".update", f)
        }
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(android.content.Intent.EXTRA_STREAM, uri)
            putExtra(android.content.Intent.EXTRA_TEXT, text)
            clipData = android.content.ClipData.newUri(ctx.contentResolver, "NEKOPLAY", uri)
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(android.content.Intent.createChooser(send, null).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override fun savePicture(img: ImageBitmap, name: String): String {
        val v = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "$name.png"); put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= 29) put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/NEKOPLAY")
        }
        if (Build.VERSION.SDK_INT < 29) {
            val dir = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_PICTURES), "NEKOPLAY").apply { mkdirs() }
            val f = File(dir, "$name.png"); f.outputStream().use { img.asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            android.media.MediaScannerConnection.scanFile(ctx, arrayOf(f.path), null, null); return f.path
        }
        val uri = ctx.contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v) ?: throw Exception("无法写入相册")
        ctx.contentResolver.openOutputStream(uri)!!.use { img.asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        return "相册 / Pictures/NEKOPLAY"
    }
    override fun saveJpeg(img: ImageBitmap, file: File) { file.outputStream().use { img.asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) } }

    @Composable override fun imagePicker(onPick: (ByteArray) -> Unit): () -> Unit {
        val c = LocalContext.current
        val l = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) c.contentResolver.openInputStream(uri)?.use { onPick(it.readBytes()) }
        }
        return { l.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    }

    override fun fontFrom(file: File): FontFamily? = runCatching {
        android.graphics.Typeface.createFromFile(file) // 坏文件在这里就抛出来，不等到画字时
        FontFamily(Font(file))
    }.getOrNull()

    @Composable override fun filePicker(onPick: (ByteArray) -> Unit): (() -> Unit)? {
        val c = LocalContext.current
        val l = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) c.contentResolver.openInputStream(uri)?.use { onPick(it.readBytes()) } }
        return { l.launch(arrayOf("*/*")) }
    }
    @Composable override fun fileSaver(onDone: (String?) -> Unit): ((String, ByteArray) -> Unit)? {
        val c = LocalContext.current
        val data = remember { arrayOfNulls<ByteArray>(1) }
        val l = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
            if (uri == null) onDone(null) else { c.contentResolver.openOutputStream(uri)?.use { it.write(data[0]) }; onDone(uri.lastPathSegment ?: "已保存") }
        }
        return { name, bytes -> data[0] = bytes; l.launch(name) }
    }

    @Composable override fun AnimatedImage(url: String, modifier: Modifier) =
        coil3.compose.AsyncImage(if (UiPref.lowMem) img(url, 256) else url, null, modifier, contentScale = androidx.compose.ui.layout.ContentScale.Crop)

    override val hasWebView get() = true
    override val sourceSessionVault: SourceSessionVault by lazy { AndroidSourceSessionVault(ctx) }
    override val hasIsolatedWebView get() = androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.MULTI_PROFILE)
    private var cleanedLoginProfiles = false
    @android.annotation.SuppressLint("SetJavaScriptEnabled")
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
        val info by rememberUpdatedState(onInfo)
        val cookieCb by rememberUpdatedState(onCookie)
        val loaded = remember { arrayOfNulls<String>(1) }
        val mainRef = remember { arrayOfNulls<android.webkit.WebView>(1) }
        val containerRef = remember { arrayOfNulls<android.widget.FrameLayout>(1) }
        val popups = remember { ArrayList<android.webkit.WebView>() }
        val profile = remember {
            if (isolated) "nk-source-" + java.util.UUID.randomUUID() else null
        }
        fun cookies(view: android.webkit.WebView): android.webkit.CookieManager = if (profile == null) android.webkit.CookieManager.getInstance()
            else androidx.webkit.WebViewCompat.getProfile(view).cookieManager
        var hasPopup by remember { mutableStateOf(false) }
        fun closePopup(w: android.webkit.WebView) {
            containerRef[0]?.removeView(w)
            popups.remove(w)
            runCatching { w.stopLoading(); w.destroy() }
            hasPopup = popups.isNotEmpty()
        }
        androidx.activity.compose.BackHandler(enabled = hasPopup) {
            popups.lastOrNull()?.let { top ->
                if (top.canGoBack()) top.goBack() else closePopup(top)
            }
        }
        LaunchedEffect(cookieUrl, clearCookie) {
            val target = cookieUrl?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
            delay(800)
            while (true) {
                val w = mainRef[0] ?: break
                val cm = cookies(w)
                val curUrl = mainRef[0]?.url?.takeIf { !isolated && it.startsWith("http") }
                val ck1 = runCatching { cm.getCookie(target) }.getOrNull().orEmpty()
                val ck2 = if (curUrl != null && curUrl != target) runCatching { cm.getCookie(curUrl) }.getOrNull().orEmpty() else ""
                val merged = listOf(ck1, ck2).filter { it.isNotBlank() }.joinToString("; ")
                if (merged.isNotBlank()) cookieCb(merged)
                delay(1200)
            }
        }
        fun setupSettings(w: android.webkit.WebView) {
            if (profile != null) {
                if (!cleanedLoginProfiles) {
                    val store = androidx.webkit.ProfileStore.getInstance()
                    store.allProfileNames.filter { it.startsWith("nk-source-") }.forEach { runCatching { store.deleteProfile(it) } }
                    cleanedLoginProfiles = true
                }
                androidx.webkit.WebViewCompat.setProfile(w, profile)
                w.settings.allowFileAccess = false
                w.settings.allowContentAccess = false
            }
            w.layoutParams = android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            )
            w.settings.javaScriptEnabled = true
            w.settings.domStorageEnabled = true
            w.settings.databaseEnabled = true
            w.settings.javaScriptCanOpenWindowsAutomatically = true
            w.settings.setSupportMultipleWindows(true)
            w.settings.loadWithOverviewMode = true
            w.settings.useWideViewPort = true
            w.settings.mixedContentMode = if (isolated) android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                else android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            w.settings.userAgentString = if (desktopUa) DESKTOP_UA else MOBILE_UA
            cookies(w).setAcceptCookie(true)
            if (!isolated) cookies(w).setAcceptThirdPartyCookies(w, true)
        }
        fun makeChrome(ctx: Context, container: android.widget.FrameLayout): android.webkit.WebChromeClient = object : android.webkit.WebChromeClient() {
            override fun onProgressChanged(v: android.webkit.WebView, p: Int) {
                info(if (p < 100) "加载中 $p% · ${android.net.Uri.parse(v.url ?: "").host ?: ""}" else "")
            }
            override fun onCreateWindow(view: android.webkit.WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message?): Boolean {
                val transport = resultMsg?.obj as? android.webkit.WebView.WebViewTransport ?: return false
                val child = android.webkit.WebView(ctx).apply {
                    setupSettings(this)
                    webChromeClient = makeChrome(ctx, container)
                    webViewClient = object : android.webkit.WebViewClient() {
                        override fun shouldOverrideUrlLoading(v: android.webkit.WebView, r: android.webkit.WebResourceRequest): Boolean {
                            val u = r.url.toString()
                            return if (!isolated && (u.startsWith("http") || u.startsWith("about:"))) false else r.isForMainFrame && cb(u)
                        }
                        override fun onPageFinished(v: android.webkit.WebView, pageUrl: String?) {
                            if (!cookieUrl.isNullOrBlank()) {
                                val cm = cookies(v)
                                val ck = runCatching { cm.getCookie(cookieUrl) }.getOrNull()
                                    ?: pageUrl?.takeUnless { isolated }?.let { runCatching { cm.getCookie(it) }.getOrNull() }
                                if (!ck.isNullOrBlank()) cookieCb(ck)
                            }
                        }
                        override fun onReceivedError(v: android.webkit.WebView, r: android.webkit.WebResourceRequest, e: android.webkit.WebResourceError) {
                            if (r.isForMainFrame) info("弹窗加载失败：${e.description}（${e.errorCode}）")
                        }
                        override fun onReceivedHttpError(v: android.webkit.WebView, r: android.webkit.WebResourceRequest, e: android.webkit.WebResourceResponse) {
                            if (r.isForMainFrame) info("弹窗返回 HTTP ${e.statusCode} · ${r.url.host ?: ""}")
                        }
                    }
                }
                popups.add(child)
                container.addView(child)
                hasPopup = true
                transport.webView = child
                resultMsg.sendToTarget()
                return true
            }
            override fun onCloseWindow(window: android.webkit.WebView?) {
                if (window != null && window in popups) closePopup(window)
            }
        }
        androidx.compose.ui.viewinterop.AndroidView(factory = { ctx ->
            android.widget.FrameLayout(ctx).also { container ->
                containerRef[0] = container
                val wv = android.webkit.WebView(ctx).apply {
                    setupSettings(this)
                    if (!clearCookie.isNullOrBlank() && !cookieUrl.isNullOrBlank()) {
                        val cm = cookies(this)
                        val host = android.net.Uri.parse(cookieUrl).host.orEmpty()
                        cm.setCookie(cookieUrl, "$clearCookie=; Max-Age=0; Path=/")
                        if (host.isNotEmpty()) cm.setCookie(cookieUrl, "$clearCookie=; Max-Age=0; Path=/; Domain=.$host")
                        cm.flush()
                    }
                    webChromeClient = makeChrome(ctx, container)
                    webViewClient = object : android.webkit.WebViewClient() {
                        override fun shouldOverrideUrlLoading(v: android.webkit.WebView, r: android.webkit.WebResourceRequest): Boolean = r.isForMainFrame && cb(r.url.toString())
                        override fun onPageFinished(v: android.webkit.WebView, pageUrl: String?) {
                            if (!cookieUrl.isNullOrBlank()) {
                                runCatching { cookies(v).getCookie(cookieUrl) }
                                    .getOrNull()?.takeIf { it.isNotBlank() }?.let { cookieCb(it) }
                            }
                        }
                        override fun onReceivedError(v: android.webkit.WebView, r: android.webkit.WebResourceRequest, e: android.webkit.WebResourceError) {
                            if (r.isForMainFrame) info("加载失败：${e.description}（${e.errorCode}）")
                        }
                        override fun onReceivedHttpError(v: android.webkit.WebView, r: android.webkit.WebResourceRequest, e: android.webkit.WebResourceResponse) {
                            if (r.isForMainFrame) info("加载失败：HTTP ${e.statusCode}")
                        }
                    }
                }
                mainRef[0] = wv
                container.addView(wv)
            }
        }, modifier = modifier, update = { _ ->
            val w = mainRef[0]
            if (w != null && loaded[0] != url) { loaded[0] = url; w.loadUrl(url) }
        }, onRelease = { container ->
            if (profile != null) mainRef[0]?.let { runCatching { cookies(it).removeAllCookies(null) } }
            popups.toList().forEach { runCatching { container.removeView(it); it.destroy() } }
            popups.clear()
            mainRef[0]?.let { runCatching { container.removeView(it); it.destroy() } }
            mainRef[0] = null
            containerRef[0] = null
            if (profile != null) runCatching { androidx.webkit.ProfileStore.getInstance().deleteProfile(profile) }
        })
    }

    @Composable override fun BackHandler(enabled: Boolean, onBack: () -> Unit) = androidx.activity.compose.BackHandler(enabled, onBack)

    @Composable override fun VideoPlayer(url: String?, modifier: Modifier, onState: (Boolean, Long, Long, String?) -> Unit, control: VideoControl) {
        val c = LocalContext.current
        val player = remember {
            val http = DefaultHttpDataSource.Factory().setUserAgent("Mozilla/5.0")
            val ds = androidx.media3.datasource.ResolvingDataSource.Factory(http) { spec ->
                MediaHeaders.forHost(spec.uri.host.orEmpty()).let { hs -> if (hs.isEmpty()) spec else spec.withAdditionalHeaders(hs) }
            }
            ExoPlayer.Builder(c).setMediaSourceFactory(DefaultMediaSourceFactory(ds)).build()
        }
        var err by remember { mutableStateOf<String?>(null) }
        DisposableEffect(Unit) {
            val l = object : Player.Listener {
                override fun onPlayerError(e: PlaybackException) { err = "播放失败：${e.errorCodeName}" }
                override fun onVideoSizeChanged(v: androidx.media3.common.VideoSize) { if (v.width > 0 && v.height > 0) control.onSize((v.width * v.pixelWidthHeightRatio).toInt(), v.height) }
            }
            player.addListener(l)
            control.toggle = { if (player.isPlaying) player.pause() else player.play() }
            control.seek = { player.seekTo(it) }
            onDispose { player.removeListener(l); player.release() }
        }
        LaunchedEffect(url) { if (url != null) { player.setMediaItem(MediaItem.fromUri(url)); player.prepare(); player.play() } }
        LaunchedEffect(Unit) { while (true) { onState(player.isPlaying, player.currentPosition, player.duration.coerceAtLeast(0), err); delay(250) } }
        androidx.compose.ui.viewinterop.AndroidView({ android.view.SurfaceView(it).also { v -> player.setVideoSurfaceView(v) } }, modifier)
    }

    override val supportsLoopVideo get() = true

    /** 动态封面：用 TextureView，跟着封面一起裁圆角、缩放、淡入，SurfaceView 做不到 */
    @Composable override fun LoopVideo(file: File, modifier: Modifier, playing: Boolean, onReady: () -> Unit) {
        val c = LocalContext.current
        val ready by rememberUpdatedState(onReady)
        val view = remember { android.view.TextureView(c).apply { isOpaque = false } }
        val player = remember {
            ExoPlayer.Builder(c).build().apply {
                volume = 0f; repeatMode = Player.REPEAT_MODE_ONE
                trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_AUDIO, true).build()
            }
        }
        DisposableEffect(Unit) {
            var vw = 0f; var vh = 0f
            // TextureView 默认把画面拉满，不是正方形的视频会变形：按铺满裁切摆正
            fun fit() {
                val w = view.width.toFloat(); val h = view.height.toFloat()
                if (w <= 0f || h <= 0f || vw <= 0f || vh <= 0f) return
                val s = maxOf(w / vw, h / vh)
                view.setTransform(android.graphics.Matrix().apply { setScale(vw * s / w, vh * s / h, w / 2f, h / 2f) })
            }
            val onLayout = android.view.View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fit() }
            val l = object : Player.Listener {
                override fun onVideoSizeChanged(v: androidx.media3.common.VideoSize) { vw = v.width * v.pixelWidthHeightRatio; vh = v.height.toFloat(); fit() }
                override fun onRenderedFirstFrame() { ready() }
            }
            view.addOnLayoutChangeListener(onLayout); player.addListener(l); player.setVideoTextureView(view)
            onDispose { view.removeOnLayoutChangeListener(onLayout); player.removeListener(l); player.release() }
        }
        LaunchedEffect(file) { player.setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(file))); player.prepare() }
        LaunchedEffect(playing) { player.playWhenReady = playing }
        androidx.compose.ui.viewinterop.AndroidView({ view }, modifier)
    }

    /** 实占内存（PSS，和系统设置里一致）+ 分项 */
    override fun memInfo(): String = try {
        val m = HashMap<String, Long>()
        File("/proc/self/smaps_rollup").readLines().forEach { l -> val p = l.split(Regex("\\s+")); if (p.size >= 2) p[1].toLongOrNull()?.let { m[p[0]] = it } }
        val rt = Runtime.getRuntime()
        "实占(PSS) ${m["Pss:"]!! / 1024}M · 匿名 ${(m["Pss_Anon:"] ?: 0) / 1024}M · 文件 ${(m["Pss_File:"] ?: 0) / 1024}M\nJava 堆 ${(rt.totalMemory() - rt.freeMemory()) / 1048576}M · 原生堆 ${android.os.Debug.getNativeHeapAllocatedSize() / 1048576}M"
    } catch (e: Exception) { "读取失败" }
    
    /** 逐段读取 /proc/self/smaps，按用途汇总 PSS */
    override fun memAnalysis(): String {
        val sum = HashMap<String, Long>(); var cat = "其他"
        val head = Regex("^[0-9a-f]+-[0-9a-f]+ ")
        File("/proc/self/smaps").forEachLine { l ->
            if (head.containsMatchIn(l)) {
                val parts = l.split(Regex("\\s+")); val n = if (parts.size >= 6) parts.subList(5, parts.size).joinToString(" ").lowercase() else ""
                cat = when {
                    n.contains("dalvik") || n.contains(".art") || n.contains("jit") -> "Java/ART"
                    n.contains("kgsl") || n.contains("mali") || n.contains("dmabuf") || n.contains("gpu") || n.startsWith("/dev/") -> "显存/驱动"
                    n.contains("scudo") || n.contains("malloc") || n.contains("jemalloc") -> "原生堆(绘制/解码)"
                    n.contains("stack") -> "线程栈"
                    n.startsWith("/") -> "文件映射"
                    n.isEmpty() -> "匿名(未命名)"
                    else -> "其他"
                }
            } else if (l.startsWith("Pss:")) sum[cat] = (sum[cat] ?: 0) + (l.split(Regex("\\s+"))[1].toLongOrNull() ?: 0)
        }
        return sum.entries.sortedByDescending { it.value }.take(7).joinToString("\n") { "${it.key} ${it.value / 1024}M" }
    }

    @Composable override fun VideoFullscreenEffect(on: Boolean) {
        val c = LocalContext.current
        DisposableEffect(c, on) {
            var cur: Context? = c
            var act: android.app.Activity? = null
            while (cur != null) {
                if (cur is android.app.Activity) { act = cur; break }
                cur = (cur as? android.content.ContextWrapper)?.baseContext
            }
            if (act != null && on) {
                val prev = act.requestedOrientation
                act.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                val ic = androidx.core.view.WindowCompat.getInsetsController(act.window, act.window.decorView)
                ic.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                ic.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
                onDispose {
                    act.requestedOrientation = prev
                    ic.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
                }
            } else {
                onDispose {}
            }
        }
    }
}

/** SharedPreferences 套一层 KV */
private class SpKV(val sp: android.content.SharedPreferences) : KV {
    // 读的时候容忍类型不对（从电脑版备份恢复的值可能是字符串），转不过来就用默认值
    private fun raw(k: String): Any? = sp.all[k]
    override fun getString(k: String, d: String?) = raw(k)?.let { if (it is Set<*>) it.joinToString("\u0001") else it.toString() } ?: d
    override fun getInt(k: String, d: Int) = when (val v = raw(k)) { is Int -> v; is Number -> v.toInt(); is String -> v.toIntOrNull() ?: v.toFloatOrNull()?.toInt() ?: d; else -> d }
    override fun getLong(k: String, d: Long) = when (val v = raw(k)) { is Long -> v; is Number -> v.toLong(); is String -> v.toLongOrNull() ?: d; else -> d }
    override fun getFloat(k: String, d: Float) = when (val v = raw(k)) { is Float -> v; is Number -> v.toFloat(); is String -> v.toFloatOrNull() ?: d; else -> d }
    override fun getBoolean(k: String, d: Boolean) = when (val v = raw(k)) { is Boolean -> v; is String -> v.toBooleanStrictOrNull() ?: d; else -> d }
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(k: String, d: Set<String>?): Set<String>? = when (val v = raw(k)) { is Set<*> -> v as Set<String>; is String -> if (v.isEmpty()) emptySet() else v.split('\u0001').toSet(); else -> d }
    override fun all(): Map<String, Any?> = sp.all
    override fun edit(): KV.Ed = E(sp.edit())
    private class E(val e: android.content.SharedPreferences.Editor) : KV.Ed {
        override fun putString(k: String, v: String?) = apply { e.putString(k, v) }
        override fun putInt(k: String, v: Int) = apply { e.putInt(k, v) }
        override fun putLong(k: String, v: Long) = apply { e.putLong(k, v) }
        override fun putFloat(k: String, v: Float) = apply { e.putFloat(k, v) }
        override fun putBoolean(k: String, v: Boolean) = apply { e.putBoolean(k, v) }
        override fun putStringSet(k: String, v: Set<String>?) = apply { e.putStringSet(k, v) }
        override fun remove(k: String) = apply { e.remove(k) }
        override fun clear() = apply { e.clear() }
        override fun apply() { e.apply() }
    }
}
