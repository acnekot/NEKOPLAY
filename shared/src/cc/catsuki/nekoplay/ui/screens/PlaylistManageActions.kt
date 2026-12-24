package cc.catsuki.nekoplay

/** 批量收藏多首曲目到本机歌单或同源账号歌单 */
fun addTracksToPlaylist(nav: Nav, tracks: List<Track>) {
    if (tracks.isEmpty()) return
    if (tracks.size == 1) {
        addToPlaylist(nav, tracks.first())
        return
    }
    val pids = tracks.mapNotNull { if (Plugins.isPlugin(it.id)) Plugins.pidOf(it.id) else null }.distinct()
    val src = if (pids.size == 1 && tracks.none { it.local }) Plugins.get(pids.first()) else null
    val isMain = src != null && src.id == Plugins.main()?.id
    val srcLoggedIn = src != null && (if (isMain) SourceApi.loggedIn else PluginStore.accounts.value[src.id] != null)
    val sameSrc = srcLoggedIn && src.has("editPlaylist")
    val mine = if (!sameSrc) emptyList() else {
        (if (isMain) Store.playlists.value else PluginStore.playlists.value[src.id].orEmpty()).filter { it.mine }
    }

    fun addOnline(pl: Playlist) = Store.run {
        try {
            SourceApi.playlistTracks(pl.id, "add", tracks.map { it.id })
            nav.toast = "已加入「${if (pl.liked) "我喜欢" else pl.name}」"
            if (isMain) Store.refreshPlaylists(pl.id) else PluginStore.refresh()
        } catch (e: Exception) {
            nav.toast = "添加失败：${e.message}"
        }
    }

    fun addLocal(id: String, name: String) {
        val added = LocalLib.add(id, tracks)
        nav.toast = if (added > 0) "已加入「$name」（$added 首）" else "「$name」里已有这些歌"
    }

    nav.sheet = SheetSpec(
        "收藏到歌单",
        "${tracks.size} 首",
        buildList {
            add(
                SheetItem("＋ 新建本地歌单") {
                    nav.input = InputSpec("新建本地歌单", "歌单名称") { name ->
                        addLocal(LocalLib.create(name).id, name)
                    }
                },
            )
            LocalLib.lists.value.forEach { l ->
                add(SheetItem("本地 · " + l.name) { addLocal(l.id, l.name) })
            }
            mine.forEach { pl ->
                add(SheetItem(if (pl.liked) "我喜欢" else pl.name) { addOnline(pl) })
            }
        },
    )
}

internal fun playlistPinTop(nav: Nav, p: Page.Detail, track: Track, current: List<Track>) {
    if (p.kind == "lpl" || p.kind == "llike") LocalLib.pinTop(p.id, track.id)
    else PlaylistOrder.pinTop(p.id, track.id, current)
    nav.toast = "已置顶"
}

/** current：拖动前界面上的顺序 */
internal fun playlistReorder(nav: Nav, p: Page.Detail, current: List<Track>, ordered: List<Track>) {
    val ids = ordered.map { it.id }
    if (p.kind == "lpl" || p.kind == "llike") { LocalLib.reorder(p.id, ids); return }
    val before = current.map { it.id }
    PlaylistOrder.saveOrder(p.id, ids)
    // 账号里自己建的歌单：音源支持时把新顺序同步到账号；本机记的顺序照样保留，同步失败也不影响这里的显示
    if (p.kind != "pl" || ids == before || PlaylistEdit.ownOnline(p.id) == null || Plugins.ofOrNull(p.id)?.has("reorderPlaylist") != true) return
    Store.run {
        try {
            // 顺序是按整张歌单同步的，刚删的歌得先真的删掉
            Undo.settle(); PlaylistTrash.settle(p.id)
            SourceApi.reorderPlaylist(p.id, ids)
        }
        catch (e: Exception) { nav.toast = "顺序只保存在本机，同步到账号失败：${e.message}" }
    }
}

internal fun playlistRemoveMany(nav: Nav, p: Page.Detail, targets: List<Track>) = removeFromPlaylist(nav, p.id, targets)

/** 从歌单删歌（单首、多选都走这里）：先不见，5 秒内能撤销；账号歌单过了 5 秒才同步到账号（见 [PlaylistTrash]） */
internal fun removeFromPlaylist(nav: Nav, pl: String, targets: List<Track>) {
    if (targets.isEmpty()) return
    val ids = targets.map { it.id }
    val text = if (targets.size == 1) "已从歌单删除" else "已从歌单删除 ${targets.size} 首"
    val name = targets.singleOrNull()?.title.orEmpty()
    if (pl.startsWith("lpl:") || pl == "llike") {
        val before = if (pl == "llike") LocalLib.liked.value else LocalLib.get(pl)?.tracks ?: return
        LocalLib.removeMany(pl, ids.toSet())
        Undo.offer(text, name) { LocalLib.putBack(pl, before, ids.toSet()) }
        return
    }
    val key = PlaylistTrash.remove(pl, ids)
    Undo.offer(text, name, commit = { PlaylistTrash.commit(key) { why -> Store.run { nav.toast = "删除失败：$why" } } }) { PlaylistTrash.undo(key) }
}
