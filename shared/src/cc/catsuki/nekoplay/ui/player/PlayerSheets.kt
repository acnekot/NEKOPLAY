package cc.catsuki.nekoplay

import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

// ======================= 迷你播放条 =======================
/** 间奏三点进度：只在当前句才订阅进度，不连累整份歌词 */

@Composable fun CommentSheet() {
    val nav = LocalNav.current
    val p = c
    var last by remember { mutableStateOf<Track?>(null) }
    nav.comments?.let { last = it }
    AnimatedVisibility(nav.comments != null, Modifier.fillMaxSize(), enter = slideInVertically(sp) { it }, exit = slideOutVertically(sp) { it }) {
        val t = last ?: return@AnimatedVisibility
        val pull = rememberPanelPull(Unit, nav.comments != null) { nav.comments = null }
        Box(Modifier.fillMaxSize().panelPull(pull)) { CommentsBody(t, grip = true, lift = { h -> 1f - pull.topPx(h) / h.coerceAtLeast(1f) }) { nav.comments = null } }
    }
}

/** 评论内容（手机是全屏弹层，[grip] 画出能往下拉的短横条，[lift] 是拉到一半还剩多少；PC 宽屏放在右栏替换歌词）；背景按设置里的「评论区背景」套 */
@Composable fun CommentsBody(t: Track, grip: Boolean = false, lift: (Float) -> Float = { 1f }, showHead: Boolean = true, onClose: () -> Unit) =
    CommentSurface(t, lift) { CommentsInner(t, grip, showHead, onClose) }

@Composable private fun CommentsInner(t: Track, grip: Boolean, showHead: Boolean, onClose: () -> Unit) {
    val nav = LocalNav.current
    val p = c
    val me = Store.profile.collectAsState().value
    var hot by remember(t.id) { mutableStateOf(true) }
    val list = remember(t.id, hot) { mutableStateListOf<Comment>() }
    var total by remember(t.id, hot) { mutableIntStateOf(-1) }
    var busy by remember(t.id, hot) { mutableStateOf(false) }
    var end by remember(t.id, hot) { mutableStateOf(false) }
    var err by remember(t.id, hot) { mutableStateOf<String?>(null) }
    var text by remember(t.id) { mutableStateOf("") }
    var replyTo by remember(t.id) { mutableStateOf<Comment?>(null) }
    var sending by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val fm = androidx.compose.ui.platform.LocalFocusManager.current
    val fr = remember { androidx.compose.ui.focus.FocusRequester() }
    fun more() {
        if (busy || end) return
        busy = true
        scope.launch {
            try {
                val (l, n) = SourceApi.comments(t.id, hot, list.size, if (!hot) list.lastOrNull()?.time ?: 0 else 0)
                list += l.filter { x -> list.none { it.id == x.id } }; total = n; if (l.isEmpty() || (total in 0..list.size)) end = true
            } catch (e: Exception) { err = e.message; end = true }
            busy = false
        }
    }
    LaunchedEffect(t.id, hot) { more() }
    val ls = remember(t.id, hot) { androidx.compose.foundation.lazy.LazyListState() }
    val enterFx = remember(t.id, hot) { CommentEnterState() }
    val nearEnd by remember(ls) { derivedStateOf { (ls.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= ls.layoutInfo.totalItemsCount - 4 } }
    LaunchedEffect(nearEnd, list.size) { if (nearEnd && list.isNotEmpty()) more() }
    fun send() {
        val v = text.trim(); if (v.isEmpty() || sending) return
        if (me == null) { nav.toast = "登录后才能评论"; return }
        sending = true
        val r = replyTo
        scope.launch {
            try {
                SourceApi.commentPost(t.id, v, r?.id)
                text = ""; replyTo = null; fm.clearFocus()
                nav.toast = if (r != null) "回复已发送" else "评论已发送"
                if (!hot) list.add(0, Comment(System.currentTimeMillis(), me.name, me.uid, me.avatar, v, 0, System.currentTimeMillis(), r?.let { "@${it.user}：${it.content}" }))
            } catch (e: Exception) { nav.toast = "发送失败：${e.message}" }
            sending = false
        }
    }
    val onImage = CommentBg.image // 自定义背景图模式：输入栏跟其它栏位一样半透明。底色都由 CommentSurface 画
    Column(Modifier.fillMaxSize().statusBarsPadding().drawBehind { if (!Look.flat) drawRect(p.k, size = Size(size.width, 3.dp.toPx())) }) {
        if (grip) PanelGrip()
        if (showHead) Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp, top = if (grip) 4.dp else 14.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { TagRow("COMMENTS" + if (total > 0) " · $total" else "", 8.dp) }
            CloseBtn { fm.clearFocus(); onClose() }
        } else Spacer(Modifier.height(6.dp))
        Row(Modifier.padding(horizontal = 18.dp).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(true to "热门", false to "最新").forEach { (k, l) ->
                ChipBtn(l, hot == k) { hot = k }
            }
            Spacer(Modifier.weight(1f)); T(t.title, 13, p.s, modifier = Modifier.align(Alignment.CenterVertically).widthIn(max = 180.dp))
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(if (Look.flat) Color.Transparent else p.l2))
        LazyColumn(Modifier.fillMaxWidth().weight(1f), ls, contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 16.dp)) {
            itemsIndexed(list, key = { _, x -> x.id }, contentType = { _, _ -> "comment" }) { _, x ->
                val replyOf: (Comment) -> Unit = { r -> if (me == null) nav.toast = "登录后才能回复" else { replyTo = r; fr.requestFocus() } }
                val userOf: (Comment) -> Unit = { r -> fm.clearFocus(); nav.comments = null; nav.player = false; nav.push(Page.User(r.uid, r.user)) }
                CommentRow(x, t.id, Modifier.commentEnter(x.id, enterFx), onReply = { replyOf(x) }, onUserOf = userOf, onReplyOf = replyOf,
                    onFloor = { like -> fm.clearFocus(); nav.floor = CommentFloor(t, x, like) }) { userOf(x) }
            }
            item {
                ListTail(err, busy, list.isEmpty(), !end, emptyTag = "NO COMMENTS") { err = null; end = false; more() }
            }
        }
        val hint = if (replyTo != null) "回复 @${replyTo!!.user}…" else "说点什么…"
        CommentInputBar(text, { text = it }, me != null, hint, replyTo, { replyTo = null }, sending, fr, if (onImage) p.bar.copy(alpha = UiPref.barAlpha) else p.bar) { send() }
    }
}

/** 聊天式输入栏：贴在键盘上，回复某条时上面带一行引用。评论区和楼层回复面板共用；[insets] 为 false 时键盘和导航栏由外层让开；[lead] 是输入框左边的按钮 */
@Composable internal fun CommentInputBar(
    text: String, onText: (String) -> Unit, canType: Boolean, hint: String, quote: Comment?, onUnquote: () -> Unit, sending: Boolean,
    fr: androidx.compose.ui.focus.FocusRequester, bg: Color, insets: Boolean = true, onFocus: () -> Unit = {}, lead: (@Composable () -> Unit)? = null, onSend: () -> Unit,
) {
    val p = c
    Column(Modifier.fillMaxWidth().background(bg).drawBehind { if (!Look.flat) drawRect(p.k, size = Size(size.width, 2.dp.toPx())) }) {
        quote?.let { r ->
            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(3.dp).height(30.dp).background(p.p)); Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) { T("${tr("回复")} @${r.user}", 12, p.p, 700); T(r.content, 12, p.s) }
                IconHit(NIcons.close, Sz.ICON_ROW) { onUnquote() }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.Bottom) {
            lead?.let { it(); Spacer(Modifier.width(8.dp)) }
            Box(Modifier.weight(1f).heightIn(min = 44.dp).nbf(1.dp, p.k).background(p.page).padding(horizontal = 12.dp, vertical = 11.dp), contentAlignment = Alignment.CenterStart) {
                if (text.isEmpty()) T(if (canType) hint else "登录后才能评论", 15, p.s)
                androidx.compose.foundation.text.BasicTextField(text, onText, Modifier.fillMaxWidth().focusRequester(fr).onFocusChanged { if (it.isFocused) onFocus() },
                    enabled = canType, maxLines = 5,
                    textStyle = androidx.compose.ui.text.TextStyle(color = p.k, fontSize = 15.sp, fontFamily = Typo.family, lineHeight = 21.sp),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(p.p))
            }
            Spacer(Modifier.width(8.dp))
            val can = text.isNotBlank() && !sending
            val send = tr("发送")
            Box(Modifier.size(44.dp).semantics { contentDescription = send }.press(.92f, true) { onSend() }.background(if (can) p.p else p.l3), contentAlignment = Alignment.Center) {
                if (sending) T("…", 16, Color.White, 800) else NIcon(NIcons.send, 20.dp, Color.White)
            }
        }
        if (insets) Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.ime.union(WindowInsets.navigationBars)))
    }
}

/** 一条评论，排法跟着 设置 → 播放页 → 评论布局 走。[onFloor] 为空时不带「N 条回复」；[like] 不为空时点赞状态由外面拿着 */
@Composable internal fun CommentRow(
    x: Comment, songId: String, modifier: Modifier = Modifier, nested: Boolean = false, parentUser: String? = null,
    like: MutableState<Boolean>? = null, onFloor: ((MutableState<Boolean>) -> Unit)? = null,
    onReply: () -> Unit, onUserOf: (Comment) -> Unit = {}, onReplyOf: (Comment) -> Unit = {}, onUser: () -> Unit,
) {
    val p = c
    val copy = rememberCopy()
    val tight = CommentBg.compact
    val likeState = like ?: remember(x.id) { mutableStateOf(x.likedByMe) }
    val ago = remember(x.id, x.time) { timeAgo(x.time) }
    Row(modifier.fillMaxWidth().drawBehind { if (!Look.flat) drawRect(p.l1, Offset(0f, size.height - 1.dp.toPx()), Size(size.width, 1.dp.toPx())) }.padding(vertical = if (tight) 8.dp else 14.dp)) {
        Box(Modifier.size(if (!tight) 36.dp else if (nested) 26.dp else 30.dp).background(p.ph).nb(1.dp, p.k).press(onClick = onUser)) {
            if (x.avatar != null) coil3.compose.AsyncImage(img(x.avatar, 96), null, Modifier.matchParentSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        }
        Spacer(Modifier.width(if (tight) 10.dp else 12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = if (tight) Alignment.Top else Alignment.CenterVertically) {
                if (!tight) T(x.user, 13, p.s, 600, modifier = Modifier.weight(1f).press(onClick = onUser))
                else Column(Modifier.weight(1f)) {
                    T(x.user, 13, p.s, 600, modifier = Modifier.fillMaxWidth().press(onClick = onUser))
                    // 日期太长（字体放得很大）时先截日期，「回复」留全
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        T(ago, 11, p.s, mono = true, modifier = Modifier.weight(1f, fill = false))
                        T(tr("回复"), 11, p.s, 600, modifier = Modifier.press(onClick = onReply).padding(horizontal = 10.dp))
                    }
                }
                CommentLike(x, songId, likeState, tight)
            }
            Spacer(Modifier.height(if (tight) 3.dp else 4.dp))
            // 轻点回复，长按复制这条评论（跟歌名、歌词的长按复制一样）
            T(x.content, if (tight) 14 else 15, p.k, lines = 40, lh = if (tight) 1.4f else 1.5f, modifier = Modifier.press(onLong = { copy(x.content, "评论") }, onClick = onReply))
            // 楼里的回复不再引用原文：回楼主的什么都不加，回楼里别人的只标一行「回复 @某人」
            if (x.reply != null) {
                if (!nested) T(x.reply, 13, p.s, lines = 4, lh = 1.5f, modifier = Modifier.padding(top = 6.dp).fillMaxWidth().background(p.hl).padding(8.dp))
                else { val who = x.reply.removePrefix("@").substringBefore("："); if (who != parentUser) T("${tr("回复")} @$who", 12, p.s, modifier = Modifier.padding(top = 4.dp)) }
            }
            if (!tight) {
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    T(ago, 11, p.s, mono = true, modifier = Modifier.weight(1f))
                    T(tr("回复"), 12, p.s, 600, modifier = Modifier.press(onClick = onReply).padding(vertical = 4.dp, horizontal = 2.dp))
                }
            }
            if (onFloor != null && x.replies > 0) FloorReplies(x, songId, onUserOf, onReplyOf) { onFloor(likeState) }
        }
    }
}

/** 点赞：点了红色实心，没点空心。紧凑布局数字在前，心形贴着右边排成一竖列 */
@Composable private fun CommentLike(x: Comment, songId: String, state: MutableState<Boolean>, numFirst: Boolean) {
    val nav = LocalNav.current
    var liked by state
    val n = x.liked + (if (liked) 1 else 0) - (if (x.likedByMe) 1 else 0)
    val tint = if (liked) LikeRed else c.s
    Row(Modifier.press(.9f, true) {
        if (!SourceApi.loggedIn) { nav.toast = "登录后才能点赞"; return@press }
        val on = !liked; liked = on
        Store.run { try { SourceApi.commentLike(songId, x.id, on) } catch (e: Exception) { liked = !on; nav.toast = "点赞失败：${e.message}" } }
    }.padding(start = 12.dp, top = if (numFirst) 0.dp else 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (numFirst) { T(likeNum(n), 12, tint, mono = true); Spacer(Modifier.width(4.dp)) }
        NIcon(if (liked) NIcons.heart else NIcons.heartLine, 15.dp, tint)
        if (!numFirst) { Spacer(Modifier.width(4.dp)); T(likeNum(n), 12, tint, mono = true) }
    }
}

val LikeRed = Color(0xFFE5484D)

/** 楼层回复：点「N 条回复」弹出面板（[onPopup]），或就地展开、楼里的回复缩进显示，跟着 设置 → 播放页 → 评论回复 走 */
@Composable private fun FloorReplies(x: Comment, songId: String, onUserOf: (Comment) -> Unit, onReplyOf: (Comment) -> Unit, onPopup: () -> Unit) {
    val p = c
    val nav = LocalNav.current
    var expanded by remember(x.id) { mutableStateOf(false) }
    val open = expanded && !CommentBg.replyPopup
    var list by remember(x.id) { mutableStateOf<List<Comment>>(emptyList()) }
    var cursor by remember(x.id) { mutableStateOf(-1L) }
    var busy by remember(x.id) { mutableStateOf(false) }
    var loadedOnce by remember(x.id) { mutableStateOf(false) }
    val enterFx = remember(x.id) { CommentEnterState() }
    val scope = rememberCoroutineScope()
    fun more() {
        if (busy) return; busy = true
        scope.launch {
            try { val (l, cur) = SourceApi.commentFloor(songId, x.id, if (loadedOnce) cursor else -1); list = list + l.filter { a -> list.none { it.id == a.id } }; cursor = cur; loadedOnce = true }
            catch (e: Exception) { nav.toast = "回复加载失败：${e.message}" }
            busy = false
        }
    }
    Column(Modifier.padding(top = if (CommentBg.compact) 2.dp else 6.dp)) {
        if (open) Column(Modifier.fillMaxWidth().drawBehind { drawRect(p.l2, size = Size(2.dp.toPx(), size.height)) }.padding(start = 10.dp)) {
            list.forEach { r ->
                CommentRow(r, songId, Modifier.commentEnter(r.id, enterFx), nested = true, parentUser = x.user,
                    onReply = { onReplyOf(r) }, onUser = { onUserOf(r) }, onUserOf = onUserOf)
            }
            if (busy) StatusText("LOADING", Modifier.padding(vertical = 8.dp))
            else if (cursor != -1L) T(tr("加载更多回复"), 12, p.s, 600, modifier = Modifier.press { more() }.padding(vertical = 8.dp))
        }
        T(tr(if (open) "收起回复" else "${x.replies} 条回复 ›"), 12, p.p, 600, modifier = Modifier.press {
            if (CommentBg.replyPopup) onPopup() else { expanded = !expanded; if (expanded && !loadedOnce) more() }
        }.padding(vertical = 4.dp))
    }
}

/** 像聊天软件那样的时间：刚刚 / 5 分钟前 / 今天 13:20 / 昨天 / 2024-03-01 */
fun timeAgo(ms: Long): String {
    val d = System.currentTimeMillis() - ms
    val now = java.util.Calendar.getInstance(); val c0 = java.util.Calendar.getInstance().apply { timeInMillis = ms }
    val sameDay = now.get(java.util.Calendar.YEAR) == c0.get(java.util.Calendar.YEAR) && now.get(java.util.Calendar.DAY_OF_YEAR) == c0.get(java.util.Calendar.DAY_OF_YEAR)
    return when {
        d < 60_000 -> "刚刚"
        d < 3_600_000 -> "${d / 60_000} 分钟前"
        sameDay -> java.text.SimpleDateFormat("今天 HH:mm", java.util.Locale.CHINA).format(java.util.Date(ms))
        d < 172_800_000 -> java.text.SimpleDateFormat("昨天 HH:mm", java.util.Locale.CHINA).format(java.util.Date(ms))
        now.get(java.util.Calendar.YEAR) == c0.get(java.util.Calendar.YEAR) -> java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA).format(java.util.Date(ms))
        else -> java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.CHINA).format(java.util.Date(ms))
    }
}

fun likeNum(n: Int) = if (n >= 10000) "%.1fw".format(n / 10000f) else n.toString()

/** 宽屏播放页：左栏封面、歌名、控制（限制宽度居中），右栏歌词 */
