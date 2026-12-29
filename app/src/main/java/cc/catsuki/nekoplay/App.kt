package cc.catsuki.nekoplay

import android.app.Application
import android.content.Intent
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import okio.Path.Companion.toOkioPath

class App : Application(), SingletonImageLoader.Factory {
    override fun onCreate() {
        super.onCreate()
        // 崩溃记录最先装：后面任何一步闪退都能记下来
        AndroidCrash.install(this)
        Plat.impl = AndroidPlat(this)
        // 连续几次打不开：设置、插件、播放队列先不加载，主界面换成安全模式页，用户选好再调 boot()
        if (CrashLog.safe) SafeMode.active = true else boot()
    }

    private var booted = false

    /** 正常初始化（安全模式里选了启动方式后也走这里） */
    fun boot() {
        if (booted) return
        booted = true
        Boot.init()
        // 插件的桌面歌词样式（surface: 'desklyric'）开关、锁定都落到悬浮歌词这一个窗口（#112）
        PluginExtV4.deskSurface = DeskLyric.pluginSurface
        // 要在设置读完之后：开关、位置、锁定都从设置里来
        AndroidDeskLyric.start(this)
        SyncHoldService.watch(this)
    }

    // 图片：内存缓存 24MB，磁盘缓存 200MB；音源插件声明的 CDN 请求头（MediaHeaders）在这里附加，避免 403
    override fun newImageLoader(context: PlatformContext): ImageLoader {
        val client = SourceApi.http.newBuilder().addInterceptor { ch ->
            // 图片 CDN 需要的 Referer / UA 由音源插件声明（MediaHeaders），宿主不写死任何平台
            val r = ch.request()
            val hs = MediaHeaders.forHost(r.url.host)
            ch.proceed(if (hs.isEmpty()) r else r.newBuilder().apply { hs.forEach { (k, v) -> header(k, v) } }.build())
        }.build()
        return ImageLoader.Builder(context)
            .memoryCache { MemoryCache.Builder().maxSizeBytes((if (UiPref.lowMem) 10L else 24L) * 1024 * 1024).build() }
            .diskCache { DiskCache.Builder().directory(context.cacheDir.resolve("img").toOkioPath()).maxSizeBytes(200L * 1024 * 1024).build() }
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { client }))
                // 动态头像：Android 9+ 用系统解码器，老系统用 GIF 解码器
                if (android.os.Build.VERSION.SDK_INT >= 28) add(coil3.gif.AnimatedImageDecoder.Factory()) else add(coil3.gif.GifDecoder.Factory())
            }
            .build()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN) SingletonImageLoader.get(this).memoryCache?.clear()
    }
}

/** 通知栏 / 锁屏 / 耳机按键的播放控制 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main)
    private var remotePlayer: RemoteSessionPlayer? = null
    override fun onCreate() {
        super.onCreate()
        // 安全模式里播放器还没初始化：系统来拉起播放服务（耳机键、媒体续播）时先不建会话
        if (SafeMode.active) { stopSelf(); return }
        session = MediaSession.Builder(this, AndroidPlat.lead.player)
            .setSessionActivity(MainActivity.openPlayerPendingIntent(this, 100))
            .setCallback(NotifyButtonsCallback(this))
            .setMediaButtonPreferences(NotifyButtonsCallback.buttons())
            .build()
        // 自定义通知按钮（#113）：选的按钮、收藏状态、桌面歌词开关、播放模式变了就刷新
        scope.launch {
            kotlinx.coroutines.flow.combine(NotifyButtons.chosen, Store.likedIds, Now.state.map { it.current?.id to it.mode },
                androidx.compose.runtime.snapshotFlow { DeskLyric.on }) { _, _, _, _ -> NotifyButtonsCallback.buttons() }
                .distinctUntilChanged().collect { session?.setMediaButtonPreferences(it) }
        }
        // 控制远端会话（#57）时通知栏 / 锁屏换成那台设备，切回本机再换回来
        scope.launch {
            // 混音过渡换了主播放器时也跟着换（#mix）
            kotlinx.coroutines.flow.combine(Remote.active.map { it != null }, AndroidPlat.shared.lead) { remote, lead -> remote to lead }
                .distinctUntilChanged().collect { (remote, _) ->
                    val s = session ?: return@collect
                    if (remote) s.player = (remotePlayer ?: RemoteSessionPlayer().also { remotePlayer = it })
                    else { if (s.player !== AndroidPlat.lead.player) s.player = AndroidPlat.lead.player; remotePlayer?.release(); remotePlayer = null }
                }
        }
    }
    override fun onGetSession(info: MediaSession.ControllerInfo) = session
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (SafeMode.active) { stopSelf(); return }
        Engine.savePosition()
        if (!Engine.isPlaying && !Engine.isBusy) stopSelf()
    }
    override fun onDestroy() { scope.cancel(); session?.release(); session = null; remotePlayer?.release(); remotePlayer = null; super.onDestroy() }
}
