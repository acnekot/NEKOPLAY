package cc.catsuki.nekoplay

import androidx.compose.ui.unit.Dp

/** 共享歌单协作者面板：查看协作者、邀请用户加入或退出共享歌单 */
internal fun sharedPlaylistSheet(nav: Nav, playlistId: String, mine: Boolean) {
    val src = Plugins.get(Plugins.pidOf(playlistId)) ?: return
    Store.run {
        val list = runCatching { SourceApi.sharedPlaylistContributors(playlistId) }.getOrElse {
            nav.toast = it.message ?: tr("加载失败")
            return@run
        }
        val items = ArrayList<SheetItem>()
        list.forEach { u ->
            items += SheetItem(
                label = u.name.ifBlank { Plugins.raw(u.uid) },
                lead = { sz: Dp -> Cover(u.avatar, sz, u.name) },
            ) { nav.push(Page.User(u.uid, u.name)) }
        }
        if (mine && src.has("sharedPlaylistInvite")) {
            items += SheetItem("邀请协作者", icon = NIcons.plus, dividerBefore = items.isNotEmpty()) {
                nav.input = InputSpec("邀请协作者", "输入用户 ID（多个用逗号隔开）") { raw ->
                    val ids = raw.split(',', '，', ' ').map { it.trim() }.filter { it.isNotEmpty() }
                    if (ids.isEmpty()) return@InputSpec
                    Store.run {
                        runCatching { SourceApi.sharedPlaylistInvite(playlistId, ids) }
                            .onSuccess { nav.toast = tr("已发送邀请") }
                            .onFailure { nav.toast = it.message ?: tr("操作失败") }
                    }
                }
            }
        }
        if (!mine && src.has("sharedPlaylistQuit")) {
            items += SheetItem("退出共享歌单", danger = true, icon = NIcons.trash, dividerBefore = items.isNotEmpty()) {
                confirmDanger(nav, "退出共享歌单？", "退出") {
                    Store.run {
                        runCatching { SourceApi.sharedPlaylistQuit(playlistId) }
                            .onSuccess {
                                nav.toast = tr("已退出共享歌单")
                                Store.refreshPlaylists()
                                PluginStore.refresh()
                                nav.pageBack()
                            }
                            .onFailure { nav.toast = it.message ?: tr("操作失败") }
                    }
                }
            }
        }
        val sub = if (list.isEmpty()) tr("暂无协作者") else "${list.size} ${tr("人")}"
        nav.sheet = SheetSpec("协作者", sub, items)
    }
}
