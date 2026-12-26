package cc.catsuki.nekoplay

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items

/** 设置首页「尝鲜功能」右边的数字：打开的 / 全部；本体和插件都没有可试的功能时是 null，那一行不显示 */
internal fun labsCount(): Pair<Int, Int>? {
    val own = Labs.list
    val plug = PluginExtV4.settings("labs").filter { it.type == "switch" }
    val all = own.size + plug.size
    return if (all == 0) null else (own.count { Labs.on(it.id) } + plug.count { PluginExtV4.settingValue(it) == true }) to all
}

/** 设置 → 尝鲜功能：本体的条目；插件写在 labs 分区的设置由 [pluginSettingsSection] 接在后面 */
internal fun LazyListScope.settingsLabsSection(nav: Nav) {
    items(Labs.list, key = { "lab_${it.id}" }) { lab ->
        SwitchRow(lab.name, null, Labs.on(lab.id)) { on ->
            Labs.set(lab.id, on)
            if (on && lab.cap.isNotEmpty() && Plugins.enabledSources.none { it.has(lab.cap) }) nav.toast = tr("要先更新音源插件才能用")
        }
    }
}
