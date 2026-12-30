package cc.catsuki.nekoplay

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.LaunchedEffect

/** 订阅里标了 @labs、这台设备还没装的插件：装好之前先占一行，不然不知道有这个功能 */
private fun labsToInstall(): List<PluginSubs.Item> = PluginSubs.subs.values.flatMap { it.items }.filter { it.labs && Plugins.get(it.id) == null }.distinctBy { it.id }

/** 设置首页「尝鲜功能」右边的数字：打开的 / 全部；本体和插件都没有可试的功能时是 null，那一行不显示 */
internal fun labsCount(): Pair<Int, Int>? {
    val own = Labs.list
    val plug = PluginExtV4.settings("labs").filter { it.type == "switch" }
    val all = own.size + plug.size + labsToInstall().size
    return if (all == 0) null else (own.count { Labs.on(it.id) } + plug.count { PluginExtV4.settingValue(it) == true }) to all
}

/** 设置 → 尝鲜功能：本体的条目，再是还没装的插件；装着的插件写在 labs 分区的设置由 [pluginSettingsSection] 接在后面 */
internal fun LazyListScope.settingsLabsSection(nav: Nav) {
    items(Labs.list, key = { "lab_${it.id}" }) { lab ->
        SwitchRow(lab.name, null, Labs.on(lab.id)) { on ->
            Labs.set(lab.id, on)
            if (on && lab.cap.isNotEmpty() && Plugins.enabledSources.none { it.has(lab.cap) }) nav.toast = tr("要先更新音源插件才能用")
        }
        if (Labs.on(lab.id)) {
            lab.opts.forEach { o -> SwitchRow(o.name, null, Labs.on(o.id)) { on -> Labs.set(o.id, on) } }
            if (lab.id == Labs.OUTFIT) {
                NavRow("装扮", null, tr(Outfit.name)) { nav.push(Page.Outfit) }
                if (!Screen.wide) NavRow("底栏", null, tr("%d 个").format(NavItems.shown.size)) { nav.push(Page.NavBar) }
            }
        }
    }
    // 订阅平时进插件中心才拉；从这里进来也要能看到还没装的
    item(key = "labs_subs") { LaunchedEffect(Unit) { if (PluginSubs.subs.isEmpty() && !PluginSubs.loading) runCatching { PluginSubs.refresh() } } }
    items(labsToInstall(), key = { "lab_get_${it.id}" }) { i -> NavRow(i.name, null, tr("安装")) { nav.push(Page.PluginDetail(i.id)) } }
}
