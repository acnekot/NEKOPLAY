package cc.catsuki.nekoplay

import platform.Network.nw_interface_type_cellular
import platform.Network.nw_interface_type_wifi
import platform.Network.nw_interface_type_wired
import platform.Network.nw_path_get_status
import platform.Network.nw_path_monitor_create
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.Network.nw_path_monitor_t
import platform.Network.nw_path_status_satisfied
import platform.Network.nw_path_uses_interface_type
import platform.darwin.dispatch_get_main_queue

/** iOS：用 NWPathMonitor 盯网络变化，告诉插件（PluginLife.onNetwork） */
object IosNet {
    private var monitor: nw_path_monitor_t = null

    fun start() {
        if (monitor != null) return
        val m = nw_path_monitor_create()
        nw_path_monitor_set_update_handler(m) { path ->
            val online = nw_path_get_status(path) == nw_path_status_satisfied
            val kind = when {
                !online -> "none"
                nw_path_uses_interface_type(path, nw_interface_type_wifi) -> "wifi"
                nw_path_uses_interface_type(path, nw_interface_type_cellular) -> "cellular"
                nw_path_uses_interface_type(path, nw_interface_type_wired) -> "ethernet"
                else -> "other"
            }
            PluginLife.onNetwork(online, kind, kind)   // 同类网络重复回调不算变化
        }
        nw_path_monitor_set_queue(m, dispatch_get_main_queue())
        nw_path_monitor_start(m)
        monitor = m
    }
}
