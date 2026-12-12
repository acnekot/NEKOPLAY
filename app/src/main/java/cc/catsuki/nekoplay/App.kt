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
        Plat.impl = AndroidPlat(this)
        Boot.init()
        // 插件的桌面歌词样式（surface: 'desklyric'）开关、锁定都落到悬浮歌词这一个窗口（#112）
        PluginExtV4.deskSurface = DeskLyric.pluginSurface
        // 要在设置读完之后：开关、位置、锁定都从设置里来
        AndroidDeskLyric.start(this)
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
        Engine.savePosition()
        if (!Engine.isPlaying) stopSelf()
    }
    override fun onDestroy() { scope.cancel(); session?.release(); session = null; remotePlayer?.release(); remotePlayer = null; super.onDestroy() }
}
