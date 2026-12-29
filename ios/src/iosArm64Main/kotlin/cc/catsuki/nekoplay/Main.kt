package cc.catsuki.nekoplay

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ComposeUIViewController
import coil3.ImageLoader
import coil3.SingletonImageLoader
import kotlinx.cinterop.*
import platform.Foundation.NSStringFromClass
import platform.UIKit.*
import platform.darwin.NSObject

/** 程序入口（GitHub Actions 打的 IPA 用）：自己起 UIApplication，不需要 Swift / Xcode 工程 */
fun main(args: Array<String>) {
    memScoped {
        val argv = (listOf("NEKOPLAY") + args).map { it.cstr.ptr }.toCValues()
        autoreleasepool { UIApplicationMain(args.size + 1, argv, null, NSStringFromClass(AppDelegate)) }
    }
}

class AppDelegate @OverrideInit constructor() : UIResponder(), UIApplicationDelegateProtocol {
    companion object : UIResponderMeta(), UIApplicationDelegateProtocolMeta

    private var win: UIWindow? = null
    override fun window(): UIWindow? = win
    override fun setWindow(window: UIWindow?) { win = window }

    override fun application(application: UIApplication, didFinishLaunchingWithOptions: Map<Any?, *>?): Boolean {
        val w = UIWindow(frame = UIScreen.mainScreen.bounds)
        w.rootViewController = MainViewController()
        win = w
        w.makeKeyAndVisible()
        return true
    }

    override fun application(app: UIApplication, openURL: platform.Foundation.NSURL, options: Map<Any?, *>): Boolean { onOpenUrl(openURL.absoluteString ?: ""); return true }
    override fun applicationDidEnterBackground(application: UIApplication) { AppLife.foreground.value = false; onBackground() }
    override fun applicationWillEnterForeground(application: UIApplication) { AppLife.foreground.value = true }
    override fun applicationWillTerminate(application: UIApplication) = onBackground()
}

private var core = false
private var booted = false

/** 最基础的部分：崩溃记录、平台实现、网络。安全模式也要先有这些 */
private fun bootCore() {
    if (core) return
    core = true
    // 崩溃记录最先装：后面任何一步闪退都能记下来
    IosCrash.install()
    Perf.markLaunch()
    Plat.impl = IosPlat()
    IosNet.start()
    // 不设的话 Coil 把图片放在系统的临时目录，没开着应用时会被系统清掉，断网就没有封面
    SingletonImageLoader.setSafe { ctx ->
        ImageLoader.Builder(ctx).diskCache { Covers.diskCache(java.io.File(Plat.impl.cacheDir, "img"), songs = true) }.components { add(Covers.fallback) }.build()
    }
    // 老设备第一次启动默认开「省内存模式」（图片缓存小、逐字高亮约 20 帧），设置里可以关
    if (IosPlat.lowEnd) Plat.prefs("ui").let { if (!it.all().containsKey("lowMem")) it.edit().putBoolean("lowMem", true).apply() }
}

/** 确保应用内核已完成初始化（iPhone 主界面与 CarPlay 场景共用，谁先启动由谁初始化一次）；安全模式页开着时先不初始化 */
fun ensureBooted() {
    bootCore()
    if (booted || SafeMode.active) return
    booted = true
    Boot.init()
    IosKeep.start()
    Perf.start()
    Store.refreshAll()
    UIApplication.sharedApplication.beginReceivingRemoteControlEvents()
}

/** 整个界面（Xcode 工程里的 Swift 入口也调用这个） */
fun MainViewController(): UIViewController {
    bootCore()
    CrashLog.uiStart()
    // 连续几次打不开：设置、插件、播放队列先不加载，先显示安全模式页，用户选好再初始化
    if (CrashLog.safe && !booted) SafeMode.active = true else ensureBooted()
    return ComposeUIViewController {
        if (SafeMode.active) cc.catsuki.nekoplay.ui.SafeModePage { ensureBooted() }
        else NekoTheme {
            Box(Modifier.fillMaxSize()) {
                Root()
                // 左边缘右滑 = 返回（iOS 没有返回键）
                var dx = 0f
                Box(Modifier.align(Alignment.CenterStart).width(22.dp).fillMaxHeight().pointerInput(Unit) {
                    detectHorizontalDragGestures(onDragStart = { dx = 0f }, onDragEnd = { if (dx > 56.dp.toPx()) IosPlat.back() }) { _, d -> dx += d }
                })
            }
        }
    }
}

/** 退到后台 / 退出时保存播放进度 */
fun onBackground() {
    // 用户自己离开界面：还没撑到「启动成功」也不算打不开
    if (core) CrashLog.left()
    if (booted) Engine.savePosition()
}

/** QQ 授权后跳回来的 nekoplay://…（Xcode 工程的 Swift 入口也调用这个） */
fun onOpenUrl(u: String) { if (u.startsWith("nekoplay:") || "ptlogin2.qq.com/jump" in u) DeepLink.url.value = u }
