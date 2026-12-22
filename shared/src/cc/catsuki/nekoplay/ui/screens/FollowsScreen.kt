package cc.catsuki.nekoplay

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

// 用户主页能点进去的列表（关注、粉丝、歌单）和歌手不存在时的 404 页

/** 取歌手详情（测试里换掉） */
internal var artistPageFetch: suspend (String) -> Artist = { SourceApi.artist(it) }

private val goneRe = Regex("""(^|[^0-9])404([^0-9]|$)|不存在|没有找到这位歌手|找不到这位歌手|已下架|not found""", RegexOption.IGNORE_CASE)
/** 歌手确实不存在（显示 404 页），区别于网络出错、插件没装这类「这次没查成」 */
internal fun artistGone(e: Throwable): Boolean = e is GoneError ||
    (e is SourceError && e.code != ErrCode.UNSUPPORTED && !e.message.orEmpty().startsWith("需要「") && goneRe.containsMatchIn(e.message.orEmpty()))

/** 歌手不存在：大号 404、一行标题和返回 */
@Composable fun ArtistGonePage() {
    val nav = LocalNav.current
    val p = c
    Column(Modifier.fillMaxSize().padding(pagePadding())) {
        Tag("ARTIST"); Spacer(Modifier.height(28.dp))
        T("404", 96f, p.p, 800, mono = true, lh = 1.05f)
        Spacer(Modifier.height(10.dp))
        T(tr("歌手不存在"), Fs.HERO, w = 800, lh = 1.3f)
        Spacer(Modifier.height(20.dp)); Rule(); Spacer(Modifier.height(20.dp))
        ActionRow { OutlineBtn("返回", modifier = Modifier.weight(1f)) { nav.back() } }
    }
}

/** 用户主页、关注 / 粉丝、歌单列表取数据（测试里换掉） */
internal var userPageFetch: suspend (String) -> User = { SourceApi.user(it) }
internal var userPlsFetch: suspend (String) -> List<Playlist> = { SourceApi.userPlaylists(it) }
internal var followsFetch: suspend (Page.Follows, Int, Any?) -> FollowChunk = { pg, offset, cursor -> SourceApi.userFollows(pg.uid, pg.fans, offset, 30, cursor) }
/** 这个用户所属的音源能不能列出关注 / 粉丝 */
internal var followListCaps: (String) -> Pair<Boolean, Boolean> = { uid ->
    Plugins.ofOrNull(uid).let { s -> (s?.has("userFollows") == true) to (s?.has("userFans") == true) }
}

/** 关注列表的标题：中文就叫「关注」（「关注」这个词条翻成了按钮上的 Follow，这里要的是 Following） */
private fun followingTitle(): String = tr("正在关注").takeIf { it != "正在关注" } ?: "关注"

// ======================= 关注 / 粉丝 =======================
@Composable fun FollowsPage(pg: Page.Follows) {
    val nav = LocalNav.current
    val p = c
    val list = remember(pg) { mutableStateListOf<FollowItem>() }
    var more by remember(pg) { mutableStateOf(true) }
    var busy by remember(pg) { mutableStateOf(false) }
    var err by remember(pg) { mutableStateOf<String?>(null) }
    var cursor by remember(pg) { mutableStateOf<Any?>(null) }
    // 插件那边已经给过多少条（去重前），下一页从这里开始
    var offset by remember(pg) { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    fun load() {
        if (busy || !more) return
        busy = true
        scope.launch {
            try {
                val r = followsFetch(pg, offset, cursor)
                offset += r.items.size
                list += r.items.filter { x -> list.none { it.id == x.id } }
                cursor = r.cursor; more = r.more && r.items.isNotEmpty(); err = null
            } catch (e: Exception) { err = e.message; more = false }
            busy = false
        }
    }
    LaunchedEffect(pg) { load() }
    val ls = rememberLazyListState()
    val end = ls.nearEnd()
    LaunchedEffect(end, list.size) { if (end && list.isNotEmpty()) load() }
    LazyColumn(Modifier.fillMaxSize(), ls, contentPadding = pagePadding()) {
        item {
            Column {
                Tag(if (pg.fans) "FOLLOWERS" else "FOLLOWING"); Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    T(if (pg.fans) tr("粉丝") else followingTitle(), Fs.HERO, w = 800, lh = 1.3f, modifier = Modifier.weight(1f))
                    T(tr("${two(maxOf(pg.total, list.size))} 位"), 13, p.s, mono = true, modifier = Modifier.padding(bottom = 6.dp))
                }
                Spacer(Modifier.height(10.dp)); Rule()
            }
        }
        items(list, key = { "fo" + it.id }) { u ->
            ListRow({ Cover(u.avatar, 56.dp, u.name) }, u.name, u.signature.ifBlank { if (u.artist) "歌手" else "${Plugins.sourceName(u.id) ?: "在线"}用户" }) {
                nav.push(if (u.artist) Page.Artist(u.id, u.name) else Page.User(u.id, u.name))
            }
        }
        item {
            val tail = when { err != null -> tr("加载失败") + "：$err"; busy -> "LOADING"; list.isEmpty() -> "EMPTY"; !more -> "END"; else -> "" }
            T(tail, 12, if (err != null) p.bad else p.s, mono = true, ls = .08f, lines = if (Debug.on) 12 else 3, modifier = Modifier.padding(vertical = 20.dp))
        }
    }
}

// ======================= 用户的歌单 =======================
@Composable fun UserPlaylistsPage(pg: Page.Playlists) {
    val nav = LocalNav.current
    val p = c
    val me = Store.profile.value
    val isMe = me != null && pg.arg == me.uid
    var err by remember(pg) { mutableStateOf<String?>(null) }
    val pls by produceState<List<Playlist>?>(null, pg) {
        val can = Plugins.ofOrNull(pg.arg)?.let { it.caps.isEmpty() || it.has("userPlaylists") } ?: true
        value = try { if (can) userPlsFetch(pg.arg) else if (isMe) Store.playlists.value else emptyList() }
            catch (e: Exception) { if (isMe) Store.playlists.value else { err = e.message; emptyList() } }
    }
    val liked = pls?.firstOrNull { it.liked }
    val made = pls?.filter { !it.liked && it.mine } ?: emptyList()
    val faved = pls?.filter { !it.liked && !it.mine } ?: emptyList()
    fun open(pl: Playlist) { SharedHero.capture("pl:${pl.id}", pl.cover, pl.name); nav.push(Page.Detail(if (pl.liked && isMe) "liked" else "pl", pl.id, pl.name, pl.cover)) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding()) {
        item {
            Column {
                Tag("PLAYLISTS"); Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    T(tr(pg.title), Fs.HERO, w = 800, lh = 1.3f, modifier = Modifier.weight(1f))
                    T(tr("${two(pls?.size ?: 0)} 个"), 13, p.s, mono = true, modifier = Modifier.padding(bottom = 6.dp))
                }
                Spacer(Modifier.height(10.dp)); Rule()
                when { err != null -> T(tr("加载失败") + "：$err", 13, p.bad, lines = if (Debug.on) 12 else 3, modifier = Modifier.padding(vertical = 24.dp))
                    pls == null -> StatusText("LOADING", Modifier.padding(vertical = 24.dp))
                    pls!!.isEmpty() -> StatusText("EMPTY", Modifier.padding(vertical = 24.dp)) }
            }
        }
        if (liked != null) item {
            ProfileRow({ LikedCover(liked.cover, 56.dp) }, if (isMe) "我喜欢的音乐" else "TA 喜欢的音乐", "${two(liked.count)} 首") { open(liked) }
        }
        if (made.isNotEmpty()) item { Box(Modifier.padding(top = 22.dp, bottom = 4.dp)) { TagRow("CREATED", 12.dp) { T(tr("${two(made.size)} 个"), 13, p.s, mono = true) } } }
        items(made, key = { "m" + it.id }) { pl -> PlRow(pl) { open(pl) } }
        if (faved.isNotEmpty()) item { Box(Modifier.padding(top = 22.dp, bottom = 4.dp)) { TagRow("COLLECTED", 12.dp) { T(tr("${two(faved.size)} 个"), 13, p.s, mono = true) } } }
        items(faved, key = { "f" + it.id }) { pl -> PlRow(pl) { open(pl) } }
    }
}

@Composable private fun PlRow(pl: Playlist, onClick: () -> Unit) =
    ProfileRow({ Cover(pl.cover, 56.dp, pl.name, modifier = Modifier.heroAnchor("pl:${pl.id}", pl.cover, pl.name)) }, pl.name, "${two(pl.count)} 首", onClick)
