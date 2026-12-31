package cc.catsuki.nekoplay

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.font.FontFamily
import java.io.File

/**
 * 平台接口：共用代码只通过这里碰平台相关的东西。
 * 安卓（app/）和桌面（desktop/）各自实现一份，启动时赋给 Plat.impl。
 */

/** 键值存储（安卓 SharedPreferences / 桌面 properties 文件），方法名照 SharedPreferences 取，迁移最省事 */
interface KV {
    fun getString(k: String, d: String?): String?
    fun getInt(k: String, d: Int): Int
    fun getLong(k: String, d: Long): Long
    fun getFloat(k: String, d: Float): Float
    fun getBoolean(k: String, d: Boolean): Boolean
    fun getStringSet(k: String, d: Set<String>?): Set<String>?
    fun edit(): Ed
    /** 全部键值（备份用） */
    fun all(): Map<String, Any?>
    interface Ed {
        fun putString(k: String, v: String?): Ed
        fun putInt(k: String, v: Int): Ed
        fun putLong(k: String, v: Long): Ed
        fun putFloat(k: String, v: Float): Ed
        fun putBoolean(k: String, v: Boolean): Ed
        fun putStringSet(k: String, v: Set<String>?): Ed
        fun remove(k: String): Ed
        fun clear(): Ed
        fun apply()
    }
}

/** 播放内核：一次只放一首，队列由 Engine 管 */
/** 真实音质参数：编码、采样率、位深（0 = 未知）、声道、码率（kbps，0 = 未知） */
/** 界面上不直接显示编码，统一按 AudioQuality 分档显示 */
data class AudioInfo(val codec: String, val rate: Int, val bits: Int, val ch: Int, val kbps: Int)

interface Audio {
    interface Listener {
        fun onPlaying(p: Boolean)
        fun onBuffering(b: Boolean)
        /** 无缝接上了提前排好的下一首 */
        fun onAdvanced() {}
        fun onEnded()
        fun onError(msg: String)
        /** [network]：播放内核知道是网络断了（连不上、读到一半断开），歌本身没问题 */
        fun onError(msg: String, network: Boolean) = onError(msg)
    }
    var listener: Listener?
    /** url 为空表示读本地缓存（cacheKey 对应的那份）；meta 给通知栏 / 系统媒体控制用 */
    fun open(url: String?, cacheKey: String, startMs: Long, autoplay: Boolean, meta: Track)
    /** Open a network stream without writing it to the offline audio cache. */
    fun openOnline(url: String, startMs: Long, autoplay: Boolean, meta: Track): Unit =
        throw SourceError("此播放内核不支持仅在线取流", ErrCode.UNSUPPORTED)
    fun clearOnline() = pause()
    fun play()
    fun pause()
    fun seek(ms: Long)
    val isPlaying: Boolean
    val idle: Boolean
    val position: Long
    /** 精确的当前位置（[position] 可能是定时刷新的缓存值） */
    fun livePosition(): Long = position
    /** 已经缓冲（下载）到的位置 */
    val buffered: Long
    /** 解码器读到的当前这首总时长（毫秒，0 = 未知）；曲目信息里没有时长时用它补（#94） */
    val duration: Long get() = 0L
    /** 某个缓存键是否已经完整缓存 */
    fun isCached(key: String): Boolean
    fun cacheBytes(): Long
    fun clearCache()
    /** 音量 0..1（桌面用） */
    var volume: Float
    /**
     * 音量均衡：[trackId] 这首的增益（dB）。正在放的是这首就立即生效（平滑过渡由调用方分步给），
     * 是排好的下一首就记下、接上时用。播放器打开 / 排歌时自己向 [VolumeNorm.gainDbFor] 要初始值。
     */
    fun setNormGain(trackId: String, db: Float) {}
    /** 效果器 / 均衡器 */
    /** 无缝播放：提前把下一首排在后面，当前这首一播完就直接接上（不经过 onEnded） */
    fun queueNext(url: String?, cacheKey: String, meta: Track) {}
    /** 撤掉提前排好的下一首（用户切歌、改队列时） */
    fun clearNext() {}
    /** 正在播放的真实音频参数（解码器读到的），拿不到时 null */
    fun info(): AudioInfo? = null
    /** 实时变速与变调（长按快进/快退时 pitchLinked=true 模拟实体转速变调；恢复传 1f, false） */
    fun setRate(speed: Float, pitchLinked: Boolean = false) {}
    fun applyFx(fx: Fx)
}

interface PlatImpl {
    val name: String               // "android" / "desktop" / "ios"
    /** 系统当前首选语言标签（如 zh-CN / zh-TW / en-US / ja-JP） */
    fun systemLang(): String = "zh-CN"
    /** 设备与系统信息（关于页展示） */
    fun deviceInfo(): String = name
    /** 本平台音频内核是否已实现内置效果器/均衡器 */
    val supportsFx: Boolean get() = true
    val filesDir: File
    val cacheDir: File
    fun prefs(name: String): KV
    val inter: FontFamily
    val mono: FontFamily
    /** 系统是否支持实时模糊（歌词远处的轻微模糊用） */
    val liveBlur: Boolean
    val audio: Audio
    /** 解码图片，长边不超过 maxSide。网络缩略图直接用内存中的字节，避免写临时文件。 */
    fun decodeImage(bytes: ByteArray, maxSide: Int): ImageBitmap?
    fun decodeImage(path: String, maxSide: Int): ImageBitmap? = decodeImage(File(path).readBytes(), maxSide)
    /** 读像素 / 用像素造图：ARGB，颜色不预乘透明度 */
    fun pixels(img: ImageBitmap): IntArray
    fun fromPixels(px: IntArray, w: Int, h: Int): ImageBitmap
    fun scaled(img: ImageBitmap, w: Int, h: Int): ImageBitmap
    fun saveJpeg(img: ImageBitmap, file: File)
    /** 存一张 PNG 到相册 / 图片文件夹，返回给人看的位置 */
    fun savePicture(img: ImageBitmap, name: String): String
    val canSharePicture: Boolean get() = false
    suspend fun sharePicture(img: ImageBitmap, text: String) { error("Unsupported") }
    /** 识别二维码图片里的文字；不支持的平台返回 null */
    fun qrText(png: ByteArray): String? = null
    /** 下载歌曲存放的目录 */
    fun downloadDir(): File = File(filesDir, "downloads")
    /** 下载位置的常用选项（名字 to 路径），设置里直接点选 */
    fun dirPresets(): List<Pair<String, String>> = emptyList()
    /** 弹出系统的选文件夹窗口；不支持的平台直接回调 null */
    fun pickFolder(start: String?, done: (String?) -> Unit) { done(null) }
    /** 从字体文件建一个字体（设置 → 外观 → 字体 → 导入）；不支持的平台返回 null */
    fun fontFrom(file: File): FontFamily? = null
    /** 本机支持的 CPU 架构，首选在前（安卓挑 arm64 / armv7 安装包用），其它平台空 */
    fun cpuAbis(): List<String> = emptyList()
    /** 能不能在应用里下载更新并调起安装（安卓、桌面）；不能的平台（iOS）仍然打开下载网页 */
    val canInstallUpdate: Boolean get() = false
    /** 打开下载好、校验过的安装包：返回 null 表示已交给系统安装，否则是给人看的提示（如去允许安装未知应用） */
    fun installUpdate(f: File): String? = "此平台不支持应用内安装"
    /** 本机装着的安装包，增量更新拿它当底子；拿不到或不支持的平台是 null，更新时下完整的包 */
    val installedPackage: File? get() = null
    /** 用本机的安装包 [base]（SHA-256 是 [baseSha]）和增量包 [patch] 拼出新的安装包 [out]，拼不出来就抛异常；[work] 是临时文件 */
    fun applyUpdatePatch(base: File, baseSha: String, patch: File, out: File, work: File, alive: () -> Unit) { error("Unsupported") }
    /** 这个安装包和本机装着的是不是同一个应用、同一个签名 */
    fun signedLikeInstalled(f: File): Boolean = false
    /** 下载完通知系统媒体库（Android 让其它播放器也能看到） */
    fun mediaScan(f: File) {}
    /** 系统壁纸取出的主色（Android 12+），其它平台 null */
    fun systemSeed(): Int? = null
    /** 当前网络是否按流量计费（手机流量 / 热点） */
    fun metered(): Boolean = false
    /** 设备名（给插件的 device.identity 用）：电脑名、手机型号等 */
    fun deviceName(): String = name
    /** 能直接跳过去的系统设置页（#107 设备面板）："bluetooth"、"wifi" */
    val systemPanels: Set<String> get() = emptySet()
    fun openSystemPanel(kind: String) {}
    /** 播放通知能不能加自定义按钮（#113，安卓） */
    val notifyButtons: Boolean get() = false
    /** 是否支持系统菜单栏 / 任务栏歌词（macOS / Windows） */
    val supportsTaskbarLyric: Boolean get() = false
    /** 扫描本地音乐 */
    fun scanLocal(): List<LocalSong>
    /** 读取音乐的权限：(已允许, 去申请) */
    @Composable fun audioPermission(): Pair<Boolean, () -> Unit> = true to {}
    /** 选图片：返回一个「打开选择器」的函数，选好后回调图片的字节 */
    @Composable fun imagePicker(onPick: (ByteArray) -> Unit): () -> Unit
    /** 选一个文件读出来（备份导入、导入音源脚本用）；不支持的平台返回 null */
    @Composable fun filePicker(onPick: (ByteArray) -> Unit): (() -> Unit)? = null
    /** 「另存为」：返回启动函数 (默认文件名, 内容)，保存后回调位置（取消为 null）；不支持返回 null */
    @Composable fun fileSaver(onDone: (String?) -> Unit): ((String, ByteArray) -> Unit)? = null
    @Composable fun BackHandler(enabled: Boolean, onBack: () -> Unit)
    /** MV 播放区域 */
    @Composable fun VideoPlayer(url: String?, modifier: Modifier, onState: (playing: Boolean, pos: Long, dur: Long, err: String?) -> Unit, control: VideoControl)
    /** 能不能在封面上循环放没声音的视频（动态封面）；电脑版带的播放内核只有音频，放不了 */
    val supportsLoopVideo: Boolean get() = false
    /** 循环放一个本机视频，铺满裁切、不出声、不接触摸；[onReady] 在第一帧出来后调一次 */
    @Composable fun LoopVideo(file: File, modifier: Modifier, playing: Boolean, onReady: () -> Unit) {}
    /** 能动的图片（动态头像 GIF 等），不支持就按静态图显示 */
    @Composable fun AnimatedImage(url: String, modifier: Modifier)
    /** 自己解动图的平台（电脑版）用这个盖在 Coil 的静态图上，[px] 是显示多大；Coil 本来就会动的平台什么都不画 */
    @Composable fun GifFrames(url: String, px: Int, modifier: Modifier) {}
    /** 内嵌网页（插件网页登录用）。intercept 返回 true 表示拦下这次跳转；cookieUrl 不为空时自动监听并回传对应域名 Cookie */
    /** stopOn：地址匹配这个正则的页面打开时先停止加载；clearCookie：打开前先清理指定旧 Cookie 键以便切换账号 */
    @Composable fun WebPage(
        url: String,
        modifier: Modifier,
        desktopUa: Boolean = false,
        onInfo: (String) -> Unit = {},
        stopOn: String? = null,
        cookieUrl: String? = null,
        clearCookie: String? = null,
        onCookie: (String) -> Unit = {},
        isolated: Boolean = false,
        intercept: (String) -> Boolean,
    ) {}
    val hasWebView: Boolean get() = false
    val hasIsolatedWebView: Boolean get() = false
    val sourceSessionVault: SourceSessionVault? get() = null
    /** 设备存储总容量与可用容量（字节）；拿不到时返回 null */
    fun storageStats(): StorageStats? = null
    /** files / cache 目录之外的应用数据（设置、数据库），给存储空间管理的应用内占用统计用 */
    fun appDataExtras(): List<File> = emptyList()
    /** 桌面版：本进程 CPU（%）和内存 RSS/WorkingSet（MB）；安卓返回 null（用 /proc） */
    fun cpuMem(): Pair<Float, Long>? = null
    /** 当前已用堆内存（MB）；不支持的平台返回 0 */
    fun heapMb(): Long = 0L
    fun memInfo(): String
    fun memAnalysis(): String
    /** 桌面端 VST2 / VST3 实时宿主；移动端返回 null */
    val vst: VstHost? get() = null
    /** 正在播放的声音的实时采样（给频谱 / 电平这类仪表用）；平台不支持时为 null */
    val tap: AudioTap? get() = null
    /** 混音过渡：把一首歌解码成单声道 float（[sr] Hz，最多 maxMs 毫秒），url 为空读播放缓存；不支持或失败返回 null（阻塞，放后台线程调） */
    fun decodeMono(url: String?, cacheKey: String, sr: Int, maxMs: Long): FloatArray? = null
    /** 响度分析：把开头最多 [maxMs] 的音频解成交错 float PCM 分块交给 [sink]；解不了返回 false */
    fun decodePcm(url: String?, cacheKey: String, maxMs: Long, sink: PcmSink): Boolean = false
    /** 麦克风（听歌识曲用）；平台不支持时为 null */
    val mic: Mic? get() = null
    /** 本机正在播放的声音（#42 内录识曲）；平台不支持时为 null */
    val deviceAudio: DeviceAudio? get() = null
    /** 浮窗识曲（#42）；平台不支持时为 null */
    val floatRecognize: FloatRecognize? get() = null
    /** 把歌临时放到局域网上（#46 投放）；平台不支持时为 null */
    val lan: LanHost? get() = null
    /** 电脑版读音乐 CD；没有这个能力的平台为 null */
    val cd: CdHost? get() = null
    /** 手机桌面歌词（#53）：在其他应用上层显示歌词；电脑版的悬浮窗不走这里，不支持的平台为 null */
    val deskLyric: DeskLyricHost? get() = null
    /** 视频全屏时切横屏并隐藏系统栏（手机端实现，离开自动还原） */
    @Composable fun VideoFullscreenEffect(on: Boolean) {}
}

/** 录本机正在播放的声音（#42）：别的应用放的媒体声音，不含麦克风 */
interface DeviceAudio {
    /** 授权：(已就绪, 去授权)；去授权会依次要录音权限和系统的「开始录制」确认 */
    @Composable fun permission(): Pair<Boolean, () -> Unit>
    /** 开始录；没授权或授权已失效时抛 SourceError */
    fun open(): MicStream
    /** 识曲页不再需要了：浮窗也没开着的话收回系统录制授权（状态栏的录制标记随之消失） */
    fun release()
}

/** 浮窗识曲（#42）：在别的应用上层放一个识曲小方块 */
interface FloatRecognize {
    val showing: kotlinx.coroutines.flow.StateFlow<Boolean>
    /** 返回开关函数；打开时缺的权限（上层显示、录音、录制确认）依次去申请 */
    @Composable fun toggler(): (on: Boolean) -> Unit
    /** [FloatSource] 改了之后调用：换成麦克风时收回系统录制授权（识曲页没在用的话） */
    fun sourceChanged() {}
}

/** 浮窗识曲录哪里：false 麦克风，录扬声器外放的声音（默认）；true 本机声音，要系统的录制确认，状态栏会有录屏标记 */
object FloatSource {
    var device by mutableStateOf(Plat.prefs("ui").getBoolean("recogFloatDevice", false))
        private set
    fun use(v: Boolean) { device = v; Plat.prefs("ui").edit().putBoolean("recogFloatDevice", v).apply() }
}

interface DeskLyricHost {
    /** 返回开关函数；打开时缺权限或系统不支持画中画时返回 false */
    @Composable fun toggler(): (on: Boolean) -> Boolean
    /** 非 Composable 入口（如播放页「更多」菜单）直接开关；不需要额外权限弹窗的平台（iOS 画中画）可覆盖 */
    fun toggleDirect(on: Boolean): Boolean = false
    /** 无法打开时的提示文案 */
    val unavailableHint: String get() = "请允许 NEKOPLAY 显示在其他应用上层"
    /** 应用重开后浮窗能不能自己恢复；iOS 画中画不行，重开时开关要回到关闭（#220） */
    val restoresOnLaunch: Boolean get() = true
    /** 自己画悬浮窗的平台能调底板、描边、锁定、位置和插件样式；iOS 画中画的窗口归系统管，这些不显示（#359） */
    val ownWindow: Boolean get() = true
}

/** 麦克风录音（#34 听歌识曲） */
interface Mic {
    /** 录音权限：(已允许, 去申请) */
    @Composable fun permission(): Pair<Boolean, () -> Unit> = true to {}
    /** 打开麦克风开始录音；打不开时抛 SourceError，带给人看的原因 */
    fun open(): MicStream
}

interface MicStream : AutoCloseable {
    val sampleRate: Int
    /** 阻塞读单声道采样（-1..1）写进 out，返回个数；≤ 0 表示没有了 */
    fun read(out: FloatArray): Int
}

data class VstFound(val path: String, val name: String, val format: String)
data class VstSlot(val id: Int, val path: String, val name: String, val format: String, val bypass: Boolean, val editorOpen: Boolean)
data class VstParam(val index: Int, val id: Long, val name: String, val value: Float, val display: String)

/**
 * 音频分析 tap：只读、不消费正在输出的声音（交错立体声 float）。
 * acquire / release 成对调用（引用计数），没人用时平台可以关掉采样，零开销。
 */
interface AudioTap {
    val sampleRate: Int
    /** tap 拿到的数据比耳朵听到的早多少毫秒（安卓 AudioTrack 还有一段缓冲没播），仪表按这个往后对齐 */
    val leadMs: Int get() = 0
    /** 开始采样；返回错误信息，null 表示成功 */
    fun acquire(): String?
    fun release()
    /** 读 cursor[0] 之后新写入的帧（最多 maxFrames，多了只要最新的），写进 out，更新 cursor[0]，返回帧数 */
    fun read(out: FloatArray, maxFrames: Int, cursor: LongArray): Int
}

interface VstHost {
    val available: Boolean
    val loadError: String?
    val enabled: Boolean
    val onTop: Boolean
    val customDirs: List<String>
    val chain: List<VstSlot>
    fun setEnabled(on: Boolean): String?
    fun setOnTop(on: Boolean)
    fun addDir(dir: String)
    fun removeDir(dir: String)
    fun scan(): List<VstFound>
    fun addPlugin(path: String): String?
    fun removePlugin(id: Int)
    fun movePlugin(id: Int, newIndex: Int)
    fun setBypass(id: Int, bypass: Boolean)
    fun params(id: Int): List<VstParam>
    fun setParam(id: Int, index: Int, value: Float)
    fun openEditor(id: Int): String?
    fun closeEditor(id: Int)
}

data class StorageStats(val totalBytes: Long, val availableBytes: Long)

/** MV 播放控制（由平台实现填充） */
class VideoControl {
    var toggle: () -> Unit = {}
    var seek: (Long) -> Unit = {}
    /** 平台知道了画面多大就告诉界面，好按真正的比例摆 */
    var onSize: (w: Int, h: Int) -> Unit = { _, _ -> }
}

/** 别的 App 跳回来的地址（nekoplay://…），QQ 授权后用 */
object DeepLink { val url = kotlinx.coroutines.flow.MutableStateFlow<String?>(null) }

object Plat {
    lateinit var impl: PlatImpl
    val isDesktop get() = impl.name == "desktop"
    fun prefs(name: String) = impl.prefs(name)
}
