package cc.catsuki.nekoplay

/*
 * 歌单和专辑的菜单：手机长按、电脑右键。曲库、首页、搜索、歌单广场、歌手页、用户页、侧栏、封面墙共用这几个，
 * 菜单只跟歌单 / 专辑本身有关（是不是自己的、收藏了没有），跟在哪个页面长按无关。
 */

/** 前两项：播放整张、整张加到队列末尾。[load] 点了才去取歌 */
private fun playItems(nav: Nav, src: QueueSrc, load: suspend () -> List<Track>): List<SheetItem> {
    fun with(use: (List<Track>) -> Unit) = Store.run {
        try { load().let { if (it.isEmpty()) nav.toast = "里面还没有歌" else use(it) } }
        catch (e: Exception) { nav.toast = "加载失败：${e.message}" }
    }
    return listOf(
        SheetItem("播放", icon = NIcons.play) { with { Ctl.playList(it, 0, src = src) } },
        SheetItem("加入播放队列", icon = NIcons.queue) { with { Ctl.enqueueAll(it); nav.toast = "已加入播放队列" } },
    )
}

private fun srcOf(page: Page.Detail) = QueueSrc("d", page.id, page.title, page.cover, page.kind)

/** 本机歌单：播放、编辑、删除 */
fun localPlaylistActions(nav: Nav, id: String, name: String) {
    val l = LocalLib.get(id)
    val page = Page.Detail("lpl", id, name)
    val cover = l?.cover ?: l?.tracks?.firstOrNull { it.cover != null }?.cover
    nav.sheet = SheetSpec(name, "本地歌单", playItems(nav, srcOf(page)) { LocalLib.get(id)?.tracks.orEmpty() } + listOf(
        SheetItem("编辑歌单", icon = NIcons.edit) { PlaylistEdit.openFromLibrary(nav, page) },
        SheetItem("删除歌单", danger = true, icon = NIcons.trash) { confirmDeletePlaylist(nav, "lpl", id, name) },
    ), head = SheetHead(cover, name, tr("本地歌单")))
}

/** 本机喜欢：只能播放，不能改名和删除 */
fun localLikedActions(nav: Nav) {
    val l = LocalLib.liked.value
    nav.sheet = SheetSpec("本机喜欢", null, playItems(nav, srcOf(Page.Detail("llike", "llike", "本机喜欢"))) { LocalLib.liked.value },
        head = SheetHead(l.firstOrNull { it.cover != null }?.cover, tr("本机喜欢"), trKnown("${two(l.size)} 首")))
}

/** 音源的歌单：自己建的能编辑和删除，别人的能收藏 / 取消收藏，「我喜欢」只能播放。[name] 是界面上显示的名字，和歌单原名不同时传 */
fun playlistActions(nav: Nav, pl: Playlist, name: String = pl.name) {
    if (pl.id.startsWith("lpl:")) { localPlaylistActions(nav, pl.id, name); return }
    // 是不是自己的、收藏了没有，看账号里的歌单列表：搜索和歌单广场给的条目不带这些
    val known = (Store.playlists.value + PluginStore.playlists.value.values.flatten()).firstOrNull { it.id == pl.id }
    val src = Plugins.ofOrNull(pl.id)
    val page = Page.Detail(if (known?.liked == true && src?.id == Plugins.main()?.id) "liked" else "pl", pl.id, name, pl.cover)
    val n = if (pl.count > 0) pl.count else known?.count ?: 0
    val sub = if (n > 0) trKnown("${two(n)} 首") else src?.name.orEmpty()
    nav.sheet = SheetSpec(name, sub, playItems(nav, srcOf(page)) {
        // 排行榜这类天天变的要拿最新的；断网时退回上次存下的
        runCatching { Store.tracksOf(pl.id, refresh = true) }.getOrElse { e -> Store.cachedTracks(pl.id) ?: throw e }
    } + buildList {
        if (Messages.canShare(pl.id)) add(SheetItem("私信给好友", icon = NIcons.send) { dmShare(nav, DmCard.Pl(pl), name) })
        when {
            known?.liked == true -> Unit
            known?.mine == true -> {
                if (PlaylistEdit.canEdit("pl", pl.id)) add(SheetItem("编辑歌单", icon = NIcons.edit) { PlaylistEdit.openFromLibrary(nav, page) })
                add(SheetItem("删除歌单", danger = true, icon = NIcons.trash) { confirmDeletePlaylist(nav, "pl", pl.id, name) })
            }
            known != null || (src?.has("subscribePlaylist") == true && sourceLoggedIn(src)) -> add(subItem(nav, known != null, name) { on ->
                SourceApi.subscribePlaylist(pl.id, on); Store.refreshPlaylists(); PluginStore.refresh()
            })
        }
    }, head = SheetHead(pl.cover, name, sub))
}

/** 专辑：播放、收藏 / 取消收藏。[subbed] 不知道时传 null，菜单先打开，查到了再把收藏那一项补在最后 */
fun albumActions(nav: Nav, al: Album, subbed: Boolean? = null) {
    val base = playItems(nav, QueueSrc("album", al.id, al.name, al.pic)) { InfoCache.orSaved { SourceApi.album(al.id) }.second }
    fun spec(on: Boolean?) = SheetSpec(al.name, al.artist, if (on == null) base else base + subItem(nav, on, al.name) { v ->
        SourceApi.subAlbum(al.id, v); Store.refreshPlaylists()
    }, head = SheetHead(al.pic, al.name, al.artist))
    val first = spec(subbed)
    nav.sheet = first
    // 收藏的专辑只有主音源的账号查得到
    val main = Plugins.main()
    if (subbed != null || main == null || !SourceApi.loggedIn || Plugins.ofOrNull(al.id)?.id != main.id || !main.has("subAlbum")) return
    Store.run {
        val on = runCatching { InfoCache.orSaved { SourceApi.subAlbums() }.any { it.id == al.id } }.getOrNull() ?: return@run
        if (nav.sheet === first) nav.sheet = spec(on)
    }
}

private fun subItem(nav: Nav, on: Boolean, name: String, act: suspend (Boolean) -> Unit) =
    SheetItem(if (on) "取消收藏" else "收藏", danger = on, icon = if (on) NIcons.close else NIcons.plus) { toggleWithUndo(nav, "收藏", name, !on, onFail = {}, act = act) }

/** 这个音源的账号登录了没有 */
internal fun sourceLoggedIn(s: JsSource): Boolean = if (s.id == Plugins.main()?.id) SourceApi.loggedIn else PluginStore.accounts.value[s.id] != null
