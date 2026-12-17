package cc.catsuki.nekoplay

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.File

/** 安卓端的崩溃记录：Application.onCreate 第一件事就装上，比设置、插件、播放器都早 */
object AndroidCrash {
    fun install(ctx: Context) {
        CrashLog.install(File(ctx.filesDir, "crash"), device())
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            CrashLog.record(t.name, e)
            if (prev != null) prev.uncaughtException(t, e)
            else { android.os.Process.killProcess(android.os.Process.myPid()); kotlin.system.exitProcess(10) }
        }
        // 原生代码崩溃、ANR 走不到上面的处理器：Android 11 起系统会记下退出原因，下次启动补一条（后台读，不拖慢启动）
        if (Build.VERSION.SDK_INT >= 30) Thread { runCatching { exitReasons(ctx) } }.apply { isDaemon = true; name = "crash-exit-reasons" }.start()
    }

    private fun device(): String = runCatching {
        val brand = Build.BRAND.orEmpty().replaceFirstChar { it.uppercase() }
        val model = Build.MODEL.orEmpty()
        val dev = if (model.startsWith(brand, ignoreCase = true)) model else "$brand $model".trim()
        "$dev / Android ${Build.VERSION.RELEASE} / SDK ${Build.VERSION.SDK_INT} / ${Build.SUPPORTED_ABIS.firstOrNull().orEmpty()}"
    }.getOrDefault("android")

    @androidx.annotation.RequiresApi(30)
    private fun exitReasons(ctx: Context) {
        val am = ctx.getSystemService(ActivityManager::class.java) ?: return
        val seen = CrashLog.exitSeen()
        am.getHistoricalProcessExitReasons(ctx.packageName, 0, 8)
            .filter { it.timestamp > seen && it.reason in KINDS }
            .sortedBy { it.timestamp }
            .forEach { info ->
                val body = buildString {
                    append("reason: ").append(KINDS[info.reason]).append('\n')
                    append("process: ").append(info.processName).append('\n')
                    info.description?.let { append("description: ").append(it).append('\n') }
                    append("importance: ").append(info.importance).append('\n')
                    // ANR 有线程快照（纯文字）；原生崩溃的 tombstone 是二进制，不读
                    if (info.reason == ApplicationExitInfo.REASON_ANR) runCatching {
                        info.traceInputStream?.use { s -> append('\n').append(s.readBytes().decodeToString().take(48_000)) }
                    }
                }
                CrashLog.external(info.timestamp, KINDS[info.reason] ?: "exit", body)
            }
    }

    private val KINDS = mapOf(
        ApplicationExitInfo.REASON_CRASH_NATIVE to "native crash",
        ApplicationExitInfo.REASON_ANR to "ANR",
        ApplicationExitInfo.REASON_CRASH to "crash",
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE to "init failure",
    )
}
