package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** 对话开着时多久看一次有没有新消息；切到后台、出过错就停 */
private const val CHAT_POLL_MS = 15_000L
/** 两条隔了这么久，中间写一行时间 */
private const val CHAT_GAP_MS = 5 * 60_000L
private val LINK = Regex("""https?://\S+""")

/** 没发出去的草稿，按人存在内存里 */
private val drafts = HashMap<String, String>()

/** 新的在前，同一条只留一份 */
internal fun mergeChat(old: List<DmMsg>, add: List<DmMsg>): List<DmMsg> = (add + old).distinctBy { it.id }.sortedByDescending { it.time }

/** 和一个人的对话。只有点了发送按钮才发；内容不落盘 */
@Composable fun ChatPage(pg: Page.Chat) {
    val nav = LocalNav.current
    val uid = pg.peer.uid
    val key = "chat:$uid"
    var msgs by remember(uid) { mutableStateOf(PageMemo.peek<List<DmMsg>>(key) ?: emptyList()) }
    var more by remember(uid) { mutableStateOf(false) }
    var busy by remember(uid) { mutableStateOf(false) }
    var ready by remember(uid) { mutableStateOf(msgs.isNotEmpty()) }
    var err by remember(uid) { mutableStateOf<String?>(null) }
    var tries by remember(uid) { mutableIntStateOf(0) }
    var text by remember(uid) { mutableStateOf(drafts[uid].orEmpty()) }
    /** 这次打开以后问过一次了 */
    var asked by remember(uid) { mutableStateOf(false) }
    var had by remember(uid) { mutableIntStateOf(pg.had) }
    val scope = rememberCoroutineScope()
    val fr = remember { FocusRequester() }
    val focus = LocalFocusManager.current
    val front by AppLife.foreground.collectAsState()

    fun take(l: List<DmMsg>, askedAt: Long) {
        msgs = mergeChat(msgs, l)
        PageMemo.put(key, msgs.take(60))
        Outbox.settle(uid, msgs, askedAt)
    }
    suspend fun pull() {
        val at = System.currentTimeMillis()
        val r = Messages.history(uid)
        // 和手上的接不上（隔了太久，中间缺一段）：从这一页重新开始
        val gap = r.more && r.items.none { x -> msgs.any { it.id == x.id } }
        if (gap) msgs = emptyList()
        take(r.items, at)
        if (!asked || gap) more = r.more
        asked = true; ready = true; err = null
        // 切到后台、被播放页盖住时读到的不算看过，等下一次
        if (!AppLife.foreground.value || nav.player) return
        val newest = maxOf(pg.at, msgs.firstOrNull()?.time ?: 0L)
        // 进来前标着的条数只减一次
        Messages.markSeen(uid, newest, had)
        had = 0
        if (msgs.isNotEmpty() || pg.at > 0) Messages.tellRead(uid, maxOf(pg.at, msgs.firstOrNull { !it.mine }?.time ?: 0L))
    }
    fun older() {
        val last = msgs.lastOrNull() ?: return
        if (busy || !more) return
        busy = true
        scope.launch {
            try {
                val before = msgs.size
                val r = Messages.history(uid, last.time)
                take(r.items, 0)
                more = r.more && msgs.size > before
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { more = false; nav.toast = tr("更早的没读到：") + e.message }
            busy = false
        }
    }
    LaunchedEffect(uid, front, tries) {
        while (front) {
            try { pull() } catch (e: CancellationException) { throw e } catch (e: Exception) { err = e.message ?: ""; break }
            delay(CHAT_POLL_MS)
        }
    }
    /** 点发送时平台上已经有的消息；还没读到过列表时不知道，给 null */
    fun known(): Set<String>? = if (asked) msgs.mapTo(HashSet()) { it.id } else null
    fun taken(): String { val v = text.trim(); text = ""; drafts.remove(uid); return v }

    fun send() {
        if (text.isBlank()) return
        val v = taken()
        Outbox.add(uid, DmWhat.Text(v), v, known = known())
    }

    /** 把正在播放的歌发过去，输入框里写了字就一起带上；点了菜单里的发送才发 */
    fun sendSong(t: Track) {
        val v = taken()
        Outbox.add(uid, DmWhat.Share("song", t.id, v), v, DmCard.Song(t), known())
    }
    fun askSong(t: Track) {
        nav.sheet = SheetSpec(t.title, t.artist, listOf(SheetItem(if (text.isBlank()) "发送这首歌" else "连同写的话一起发送", icon = NIcons.send) { sendSong(t) }))
    }
    /** 选好了还没发的图 */
    var pic by remember(uid) { mutableStateOf<DmDraft?>(null) }
    val now by Now.state.collectAsState()
    val nowPlaying = now.current?.takeIf { !it.local && Plugins.pidOf(it.id) == Plugins.pidOf(uid) && Messages.canShare(it.id) }

    // 正在发的贴着输入框；没发成的留在它那个时间的位置
    val box = Outbox.boxes[uid] ?: Outbox.Box()
    val outs = box.items.associateBy { it.msg.id }
    // 平台给的时间一样时，按自己点发送的先后
    fun turn(m: DmMsg) = (box.alias[m.id] ?: m.id).takeIf { it.startsWith("out:") }?.substring(4)?.toLongOrNull() ?: 0L
    val all = box.items.filter { !it.stuck }.map { it.msg }.reversed() +
        (box.items.filter { it.stuck }.map { it.msg } + msgs).sortedWith(compareByDescending<DmMsg> { it.time }.thenByDescending { turn(it) })
    LaunchedEffect(uid) {
        // 有一条发出去了：马上看看平台列表，把自己画的那条换掉
        snapshotFlow { Outbox.boxes[uid]?.landed ?: 0 }.drop(1).collect {
            try { pull() } catch (e: CancellationException) { throw e } catch (e: Exception) { /* 没读到就等下一次轮询 */ }
        }
    }
    val ls = rememberLazyListState()
    LaunchedEffect(all.firstOrNull()?.id) { if (all.isNotEmpty() && ls.firstVisibleItemIndex <= 2) ls.scrollToItem(0) }
    // 自己刚发的一定看得到
    LaunchedEffect(box.items.lastOrNull()?.msg?.let { it.id to it.time }) { if (box.items.lastOrNull()?.stuck == false) ls.scrollToItem(0) }
    val end = ls.nearEnd()
    LaunchedEffect(end, msgs.size) { if (end && msgs.isNotEmpty()) older() }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().height(60.dp).press(hover = Hov.FILL) { nav.push(Page.User(uid, pg.peer.name)) }.bottomLine().padding(horizontal = room.page),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Cover(pg.peer.avatar, 36.dp, pg.peer.name)
                Spacer(Modifier.width(12.dp))
                T(pg.peer.name, 18, w = 800, modifier = Modifier.weight(1f))
                NIcon(NIcons.chevronRight, 16.dp, c.s)
            }
            // 倒着排：最新的贴着输入框，往上翻是更早的
            LazyColumn(Modifier.fillMaxWidth().weight(1f), ls, reverseLayout = true, contentPadding = PaddingValues(horizontal = room.page, vertical = 12.dp)) {
                itemsIndexed(all, key = { _, m -> box.alias[m.id] ?: m.id }) { i, m ->
                    Column(Modifier.fillMaxWidth()) {
                        val prev = all.getOrNull(i + 1)
                        if (m.time > 0 && (prev == null || m.time - prev.time > CHAT_GAP_MS)) Box(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp), contentAlignment = Alignment.Center) {
                            T(chatTime(m.time), 11, c.s, mono = true)
                        }
                        val o = outs[m.id]?.takeIf { it.step != DmOut.Step.SENT }
                        Bubble(m, uid, o, ChatSend.thumb(box.alias[m.id] ?: m.id)) { if (o != null) Outbox.retry(o, known()) }
                    }
                }
                item {
                    if (err != null) LoadFail(err, Modifier.padding(vertical = 12.dp)) { err = null; tries++ }
                    else if (!ready || busy) StatusText("LOADING", Modifier.padding(vertical = 12.dp))
                    else if (all.isEmpty()) StatusText("NO MESSAGES", Modifier.padding(vertical = 12.dp))
                }
            }
            // 音源没有 sendMessage：只能看，不给输入框
            if (!Messages.canReply(uid)) Box(Modifier.fillMaxWidth().topLine().padding(horizontal = room.page, vertical = 16.dp)) { T(tr("只能看，回复到官方 App"), 13, c.s) }
            else Box(Modifier.padding(horizontal = (room.page - 10.dp).coerceAtLeast(0.dp))) {
                val pics = Messages.canSendImage(uid)
                val lead: (@Composable () -> Unit)? = if (!pics && nowPlaying == null) null else {
                    {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (pics) PicBtn { focus.clearFocus(); pic = it }
                            nowPlaying?.let { t -> LeadBtn(NIcons.lyric, tr("分享正在播放的歌")) { askSong(t) } }
                        }
                    }
                }
                CommentInputBar(text, { text = it.take(Messages.MAX_TEXT); drafts[uid] = text }, true, tr("写私信"), null, {}, false, fr, c.bar, insets = false, lead = lead) { send() }
            }
        }
        pic?.let { d ->
            ChatSendPic(pg.peer, d, onClose = { pic = null }) {
                pic = null
                ChatSend.send(uid, d, known())
            }
        }
    }
}

/** 输入框左边的方块按钮：选图片、分享正在播放的歌 */
@Composable internal fun LeadBtn(icon: String, what: String, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).semantics { contentDescription = what }.press(.92f, true, onClick = onClick).background(c.k.copy(alpha = .07f)), contentAlignment = Alignment.Center) {
        NIcon(icon, 20.dp)
    }
}

/** 一条消息：自己的靠右、主色底，对方的靠左、浅底。长按（电脑右键）复制。[out] 是还没发成的那条，左边带标记，点一下能重发或撤掉；[local] 是自己发的图 */
@Composable private fun Bubble(m: DmMsg, uid: String, out: DmOut? = null, local: ImageBitmap? = null, onRetry: () -> Unit = {}) {
    val nav = LocalNav.current
    val p = c
    // 和按钮、输入框同一层浅底，深浅色都和页面分得开
    val soft = p.k.copy(alpha = .07f)
    val copy = rememberCopy()
    // 认不出或者可能显示得不对的消息，多给一项只有字段名的排查信息
    val long: () -> Unit = {
        if (m.debug.isEmpty()) copy(m.text, "消息")
        else nav.sheet = SheetSpec("消息", null, listOfNotNull(
            SheetItem("复制", icon = NIcons.doc) { copy(m.text, "消息") }.takeIf { m.text.isNotBlank() },
            SheetItem("复制排查信息", icon = NIcons.code) { copy(m.debug, "排查信息") },
        ))
    }
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = if (m.mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(Modifier.widthIn(max = 520.dp).fillMaxWidth(.82f), horizontalAlignment = if (m.mine) Alignment.End else Alignment.Start) {
            // 邀请这类卡片：文字里那一长串链接已经在卡片里了，不再写一遍
            val text = if (m.card is DmCard.Open) m.text.replace(LINK, "").trim().trimEnd('：', ':', '，', ',') else m.text
            val said = text.isNotBlank()
            if (said) Marked(out.takeIf { m.card == null }) {
                SpeechBox(m.mine, long) {
                    ChatText(text, m.emojis, if (m.mine) p.onP else p.k)
                }
            }
            m.card?.let { card ->
                if (said) Spacer(Modifier.height(4.dp))
                Marked(out) {
                    when (card) {
                        is DmCard.Pic -> ChatPicture(card.pic, card.sticker, long, local, out?.step == DmOut.Step.UPLOADING) { if (card.pic.url.isNotEmpty()) nav.push(Page.ChatPic(card.pic)) }
                        is DmCard.Video -> ChatVideo(card, long) { nav.push(Page.ChatVideo(uid, card)) }
                        else -> Box(Modifier.fillMaxWidth().background(soft)) { CardBody(card, m, long) }
                    }
                }
            }
            if (out?.stuck == true) T(ChatSend.why(out), 12, if (out.step == DmOut.Step.FAILED) p.bad else p.s, lines = 3, lh = 1.4f, align = TextAlign.End, modifier = Modifier.padding(top = 4.dp))
        }
        // 还没发成的整条点下去都是同一个菜单，不去放歌、看图
        if (out != null) Box(Modifier.matchParentSize().press(hover = Hov.OFF) { ChatSend.menu(nav, out, { copy(it, "消息") }, onRetry) })
    }
}

/** 左边带上发送状态 */
@Composable private fun Marked(out: DmOut?, body: @Composable () -> Unit) = Box {
    body()
    if (out != null) OutMark(out, Modifier.align(Alignment.BottomStart).offset(x = (-24).dp))
}

@Composable private fun CardBody(card: DmCard, m: DmMsg, onLong: () -> Unit) {
    val nav = LocalNav.current
    val uri = LocalUriHandler.current
    @Composable fun inApp(cover: String?, title: String, kind: String, by: String, page: Page) =
        MediaCard(cover, title, if (by.isEmpty()) tr(kind) else "${tr(kind)} · $by", NIcons.chevronRight, onLong) { nav.push(page) }
    when (card) {
        is DmCard.Song -> {
            val t = card.track
            MediaCard(t.cover, t.title, t.artist, NIcons.play, onLong = { trackActions(nav, t) }) { Ctl.tapList(listOf(t), 0) }
        }
        is DmCard.Pl -> card.pl.let { inApp(it.cover, it.name, "歌单", it.creator, Page.Detail("pl", it.id, it.name, it.cover)) }
        is DmCard.Al -> card.album.let { inApp(it.pic, it.name, "专辑", it.artist, Page.Album(it.id, it.name, it.pic)) }
        is DmCard.Who -> card.artist.let { inApp(it.pic, it.name, "歌手", "", Page.Artist(it.id, it.name)) }
        is DmCard.Station -> card.radio.let { inApp(it.pic, it.name, "电台", it.desc, Page.Detail("radio", it.id, it.name, it.pic)) }
        is DmCard.Clip -> card.mv.let { inApp(it.cover, it.name, "MV", it.artist, Page.Mv(it.id, it.name, it.artist)) }
        // 活动这类网页：点了才用系统浏览器打开，写明是哪个网站
        is DmCard.Link -> {
            val sub = card.sub.ifEmpty { PluginNet.hostOf(card.url) }.ifEmpty { tr("到官方 App 里看") }
            MediaCard(card.cover, card.title, sub, if (card.url.isEmpty()) null else NIcons.globe, onLong) {
                if (card.url.isEmpty()) nav.toast = tr("这条要到官方 App 里看")
                else runCatching { uri.openUri(card.url) }.onFailure { nav.toast = tr("打不开，到官方 App 里看") }
            }
        }
        is DmCard.Open -> OpenCard(card, m)
        is DmCard.Pic, is DmCard.Video -> Unit
    }
}

@Composable private fun MediaCard(cover: String?, title: String, sub: String, icon: String?, onLong: (() -> Unit)? = null, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().press(onLong = onLong, hover = Hov.FILL, onClick = onClick).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Cover(cover, 48.dp, title)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) { T(title, 15, w = 700, lh = 1.35f); T(sub, 12, c.s) }
        if (icon != null) NIcon(icon, 18.dp)
        Spacer(Modifier.width(6.dp))
    }

/** 要交给别的插件打开的卡片：能打开就给按钮，差一步时说清楚差哪步、带用户过去 */
@Composable private fun OpenCard(card: DmCard.Open, m: DmMsg) {
    val nav = LocalNav.current
    val copy = rememberCopy()
    val scope = rememberCoroutineScope()
    var busy by remember(m.id) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().press(onLong = { copy(m.text, "消息") }, hover = Hov.OFF) {}.padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        val state = PluginOpens.state(card)
        if (card.cover != null) { Cover(card.cover, 48.dp, card.title); Spacer(Modifier.width(12.dp)) }
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            T(trKnown(card.title), 15, w = 700, lh = 1.35f)
            if (card.value.isEmpty()) T(tr("没认出来，到官方 App 里点开"), 12, c.s, lines = 2)
            else if (!m.mine) when (state) {
                PluginOpens.State.READY -> Unit
                PluginOpens.State.MISSING -> T(tr("要先安装插件") + "：${card.name}", 12, c.s, lines = 2)
                PluginOpens.State.OFF -> T(tr("插件关着，或者要更新") + "：${card.name}", 12, c.s, lines = 2)
                PluginOpens.State.SWITCH -> T(tr("要先在设置里打开") + "：${card.name}", 12, c.s, lines = 2)
            }
        }
        // 自己发出去的不用再打开
        if (m.mine || card.value.isEmpty()) return@Row
        Spacer(Modifier.width(8.dp))
        when (state) {
            PluginOpens.State.READY -> FillBtn(if (busy) "…" else card.button) {
                if (busy) return@FillBtn
                busy = true
                scope.launch {
                    try { applyPluginResult(nav, PluginOpens.run(card), card.plugin); Plugins.bump() }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { nav.toast = e.message }
                    busy = false
                }
            }
            PluginOpens.State.SWITCH -> OutlineBtn("去打开", Btn.M) { nav.push(PluginOpens.switchSection(card)?.let { Page.SetSub(it) } ?: Page.PluginDetail(card.plugin)) }
            PluginOpens.State.OFF -> OutlineBtn("去看看", Btn.M) { nav.push(Page.PluginDetail(card.plugin)) }
            PluginOpens.State.MISSING -> OutlineBtn("去安装", Btn.M) {
                scope.launch {
                    // 没进过插件中心时订阅还没读，详情页会是空的
                    if (PluginSubs.subs.isEmpty()) runCatching { PluginSubs.refresh() }
                    nav.push(if (PluginSubs.subs.values.any { s -> s.items.any { it.id == card.plugin } }) Page.PluginDetail(card.plugin) else Page.PluginMgr)
                }
            }
        }
    }
}
