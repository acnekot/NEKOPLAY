package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * 「最近播放」里账号那一份（设置 → 尝鲜功能 → 账号最近播放）：音源插件实现了 recentPlays、又登录着的才有。
 * 页面还是 Detail("recent")，id 是 "recent" 时看本机记录，是插件 id 时看那个账号的。
 */
internal fun recentSources(accounts: Map<String, String> = PluginStore.accounts.value): List<JsSource> =
    if (!Labs.on("recent")) emptyList() else Plugins.enabledSources.filter { it.has("recentPlays") && it.id in accounts }

/** 本机 / 各个账号 的切换条；没有账号可看时不显示 */
@Composable internal fun RecentTabs(nav: Nav, sel: String, modifier: Modifier = Modifier) {
    val accounts by PluginStore.accounts.collectAsState()
    val src = recentSources(accounts)
    if (src.isEmpty()) return
    Row(modifier.nbf(1.dp, c.k)) {
        (listOf("recent" to tr("本机")) + src.map { it.id to it.name }).forEach { (id, name) ->
            ChipBtn(name, id == sel, border = false) {
                if (id == sel) return@ChipBtn
                val to = Page.Detail("recent", id, "最近播放")
                if (nav.stack.isNotEmpty()) nav.stack[nav.stack.lastIndex] = to else nav.push(to)
            }
        }
    }
}

/** 账号的最近播放，带上按本机时区算的日期，页面按天分组用 */
internal suspend fun accountRecent(pid: String): List<RecentEntry> = SourceApi.recentPlays(pid).map { it.copy(day = Store.dayKey(it.playedAt)) }

/** 行尾的字：几点听的，账号记录还带是在哪台设备上听的 */
internal fun recentLabel(e: RecentEntry): String? =
    listOfNotNull(Store.timeLabel(e.playedAt), e.device.ifEmpty { null }).joinToString(" · ").ifEmpty { null }
