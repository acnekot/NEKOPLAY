@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package cc.catsuki.nekoplay

import platform.Foundation.NSThread
import platform.UIKit.UIDevice
import java.io.File
import kotlin.native.ReportUnhandledExceptionHook
import kotlin.native.setUnhandledExceptionHook

/**
 * iOS 端的崩溃记录：启动一开始就装上。只接得住 Kotlin 异常（没人接的异常交给运行时前先写一份），
 * Objective-C / Swift 层的崩溃和被系统杀掉记不到，只会算进「连续打不开」的次数
 */
object IosCrash {
    fun install() {
        val device = runCatching { UIDevice.currentDevice.let { "${it.model} / ${it.systemName} ${it.systemVersion}" } }.getOrDefault("ios")
        CrashLog.install(File(IosPlat.support, "files/crash"), device)
        var prev: ReportUnhandledExceptionHook? = null
        prev = setUnhandledExceptionHook { e ->
            CrashLog.record(if (NSThread.isMainThread) "main" else "background", e)
            prev?.invoke(e)
        }
    }
}
