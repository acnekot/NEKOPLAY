package cc.catsuki.nekoplay

import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import platform.Network.nw_interface_type_cellular
import platform.Network.nw_interface_type_wifi
import platform.Network.nw_interface_type_wired
import platform.Network.nw_path_get_status
import platform.Network.nw_path_is_expensive
import platform.Network.nw_path_monitor_create
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.Network.nw_path_monitor_t
import platform.Network.nw_path_status_satisfied
import platform.Network.nw_path_uses_interface_type
import platform.UIKit.UIApplication
import platform.UIKit.UIBackgroundTaskInvalid
import platform.darwin.dispatch_get_main_queue

/**
 * iOS 只在出声时让应用在后台跑。切歌取地址、等网络那一段没有声音，不说一声的话几秒内就会被挂起，停在两首歌中间；
 * 下载刚切到后台也一样。用后台任务撑着，系统一般给 30 秒左右，再长就没有办法，回到前台接着来。
 */
object IosKeep {
    private var id = UIBackgroundTaskInvalid
    fun start() {
        MainScope().launch {
            // 前后台变了也看一眼：上次用完了时间的，回到前台要重新拿一个，下次切走才有
            combine(Engine.busy, SyncHold.state.map { it?.transfer == true }, AppLife.foreground) { a, b, front -> (a || b) to front }
                .distinctUntilChanged().collect { (on, _) -> if (on) begin() else end() }
        }
    }
    private fun begin() {
        if (id == UIBackgroundTaskInvalid) id = UIApplication.sharedApplication.beginBackgroundTaskWithName("nekoplay.keep") { end() }
    }
    private fun end() {
        val t = id
        if (t == UIBackgroundTaskInvalid) return
        id = UIBackgroundTaskInvalid
        UIApplication.sharedApplication.endBackgroundTask(t)
    }
}

/** iOS：用 NWPathMonitor 盯网络变化，告诉插件（PluginLife.onNetwork） */
object IosNet {
    private var monitor: nw_path_monitor_t = null
    @kotlin.concurrent.Volatile var metered: Boolean = false
        private set

    fun start() {
        if (monitor != null) return
        val m = nw_path_monitor_create()
        nw_path_monitor_set_update_handler(m) { path ->
            val online = nw_path_get_status(path) == nw_path_status_satisfied
            metered = online && nw_path_is_expensive(path)
            val kind = when {
                !online -> "none"
                nw_path_uses_interface_type(path, nw_interface_type_wifi) -> "wifi"
                nw_path_uses_interface_type(path, nw_interface_type_cellular) -> "cellular"
                nw_path_uses_interface_type(path, nw_interface_type_wired) -> "ethernet"
                else -> "other"
            }
            PluginLife.onNetwork(online, kind, kind, moves = true)   // 同类网络重复回调不算变化
        }
        nw_path_monitor_set_queue(m, dispatch_get_main_queue())
        nw_path_monitor_start(m)
        monitor = m
    }
}
