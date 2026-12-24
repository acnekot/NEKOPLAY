package cc.catsuki.nekoplay

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

// ======================= 楼层回复的弹出面板 =======================

/** 弹出面板里看的那一楼。[liked] 和评论列表里那一行共用，两边点赞看到的是同一个状态 */
class CommentFloor(val track: Track, val parent: Comment, val liked: MutableState<Boolean>)

/** 设置里的评论回复显示方式 */
@Composable fun CommentReplySettings() = SetLine("评论回复", null) {
    ChipRow(CommentBg.REPLY_MODES.map { tr(it) }, CommentBg.reply) { CommentBg.saveReply(it) }
}

/** 手机从底部滑上来（头部能往上拖展开、往下拖关掉），宽屏在中间弹出，和其它面板一样 */
@Composable fun CommentFloorSheet(wide: Boolean) {
    val nav = LocalNav.current
    var last by remember { mutableStateOf<CommentFloor?>(null) }
    // 面板跟着评论区走：评论区从别处被关掉（点了搜索、切到歌词）时一起收起
    val cur = nav.floor?.takeIf { nav.comments != null }
    cur?.let { last = it }
    LaunchedEffect(nav.comments == null) { if (nav.comments == null) nav.floor = null }
    val close = { nav.floor = null }
    Plat.impl.BackHandler(cur != null && nav.sheet == null && nav.input == null && !nav.devices && Updater.dialog == null && PluginConsent.req == null, close)
    // 评论区一打开就开始取色，等点开回复时面板已经是对的颜色
    val pal = (nav.comments ?: last?.track)?.let { rememberCommentPal(it) } ?: c

    AnimatedVisibility(cur != null, enter = fadeIn(Motion.standard()), exit = fadeOut(Motion.quick())) {
        Box(Modifier.fillMaxSize().background(Color(if (wide) 0x55000000 else 0x80000000)).pointerInput(Unit) { detectTapGestures { close() } })
    }
    CompositionLocalProvider(LocalPal provides pal) {
        if (wide) {
            val origin = remember(last) { OriginBus.tapTransformOrigin() }
            AnimatedVisibility(cur != null, Modifier.fillMaxSize(), enter = widePopupEnter(origin), exit = widePopupExit(origin)) {
                val f = last ?: return@AnimatedVisibility
                Box(Modifier.fillMaxSize().imePadding().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                    Column(Modifier.width(440.dp).heightIn(max = 620.dp).fillMaxHeight().background(c.sheet).nb(1.dp, c.k).topLine()
                        .pointerInput(Unit) { detectTapGestures { } }) { key(f) { FloorPanel(f, null, close) } }
                }
            }
        } else AnimatedVisibility(cur != null, Modifier.fillMaxSize(), enter = slideInVertically(sp) { it }, exit = slideOutVertically(sp) { it }) {
            val f = last ?: return@AnimatedVisibility
            val drag = remember(f) { SheetDrag(close) }
            val frac = rememberSheetFrac(drag)
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                // 高度定死，回复分批加载出来时面板不会一截一截往上长
                Column(Modifier.fillMaxWidth().layout { m, cs ->
                    val h = (cs.maxHeight * frac.value).toInt().coerceAtLeast(1)
                    val pl = m.measure(cs.copy(minHeight = h, maxHeight = h))
                    layout(pl.width, pl.height) { pl.place(0, 0) }
                }.background(c.sheet).topLine().pointerInput(Unit) { detectTapGestures { } }) { key(f) { FloorPanel(f, drag, close) } }
            }
        }
    }
}

/** 楼主那条评论 + 这一楼的回复 + 输入栏。[drag] 不为空时头部可以拖（手机） */
@Composable private fun ColumnScope.FloorPanel(f: CommentFloor, drag: SheetDrag?, onClose: () -> Unit) {
    val nav = LocalNav.current
    val p = c
    val me = Store.profile.collectAsState().value
    val x = f.parent
    val list = remember { mutableStateListOf<Comment>() }
    var cursor by remember { mutableStateOf(-1L) }
    var busy by remember { mutableStateOf(false) }
    var end by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    var sent by remember { mutableIntStateOf(0) }
    var text by remember { mutableStateOf("") }
    var replyTo by remember { mutableStateOf<Comment?>(null) }
    var sending by remember { mutableStateOf(false) }
    val enterFx = remember { CommentEnterState() }
    val scope = rememberCoroutineScope()
    val fm = LocalFocusManager.current
    val fr = remember { FocusRequester() }
    val ls = rememberLazyListState()

    fun more() {
        if (busy || end) return
        busy = true; err = null
        scope.launch {
            try {
                val (l, next) = SourceApi.commentFloor(f.track.id, x.id, cursor)
                list += l.filter { a -> list.none { it.id == a.id } }
                cursor = next; end = next == -1L || l.isEmpty()
            } catch (e: CancellationException) { throw e } catch (e: Exception) { err = e.message ?: e.toString() }
            busy = false
        }
    }
    LaunchedEffect(Unit) { more() }
    val near = ls.nearEnd()
    LaunchedEffect(near, list.size) { if (near && list.isNotEmpty() && err == null) more() }

    fun send() {
        val v = text.trim(); if (v.isEmpty() || sending) return
        if (me == null) { nav.toast = "登录后才能评论"; return }
        sending = true
        val to = replyTo ?: x
        // 不跟着面板一起取消：点了发送马上关掉面板，也要能看到有没有发出去
        Store.run {
            try {
                SourceApi.commentPost(f.track.id, v, to.id)
                text = ""; replyTo = null; sent++
                nav.toast = "回复已发送"
                val now = System.currentTimeMillis()
                list.add(0, Comment(now, me.name, me.uid, me.avatar, v, 0, now, "@${to.user}：${to.content}"))
                if (nav.floor === f) { fm.clearFocus(); scope.launch { ls.animateScrollToItem(1) } }
            } catch (e: Exception) { nav.toast = "发送失败：${e.message}" }
            sending = false
        }
    }
    val replyOf: (Comment) -> Unit = { r ->
        if (me == null) nav.toast = "登录后才能回复" else { replyTo = r.takeIf { it.id != x.id }; fr.requestFocus() }
    }
    val userOf: (Comment) -> Unit = { r -> fm.clearFocus(); nav.floor = null; nav.comments = null; nav.player = false; nav.push(Page.User(r.uid, r.user)) }

    Column(Modifier.fillMaxWidth().then(if (drag == null) Modifier else Modifier.pointerInput(drag) {
        detectVerticalDragGestures(onDragEnd = drag::end, onDragCancel = drag::end) { ch, dy -> ch.consume(); drag.drag(dy) }
    })) {
        if (drag != null) Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) { Box(Modifier.width(36.dp).height(4.dp).background(p.l3)) }
        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp, top = if (drag == null) 10.dp else 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { TagRow("REPLIES · ${x.replies + sent}", 8.dp) }
            IconHit(NIcons.close) { fm.clearFocus(); onClose() }
        }
    }
    LazyColumn(Modifier.fillMaxWidth().weight(1f), ls, contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 16.dp)) {
        item("parent") {
            CommentRow(x, f.track.id, like = f.liked, onReply = { replyOf(x) }) { userOf(x) }
            Box(Modifier.fillMaxWidth().layoutNoPad(18.dp).height(6.dp).background(p.l1))
        }
        items(list, key = { it.id }, contentType = { "reply" }) { r ->
            CommentRow(r, f.track.id, Modifier.commentEnter(r.id, enterFx), nested = true, parentUser = x.user, onReply = { replyOf(r) }) { userOf(r) }
        }
        item("status") {
            val pad = Modifier.padding(vertical = 16.dp)
            when {
                busy -> StatusText("LOADING", pad)
                err != null -> Column(pad) {
                    T(tr("加载失败：") + err, 13, p.s, lines = 3, modifier = Modifier.padding(bottom = 8.dp))
                    LinkBtn(tr("重试")) { more() }
                }
                end -> StatusText(if (list.isEmpty()) "NO REPLIES" else "END", pad)
                else -> T(tr("加载更多回复"), 12, p.s, 600, modifier = Modifier.press { more() }.then(pad))
            }
        }
    }
    CommentInputBar(text, { text = it }, me != null, "${tr("回复")} @${(replyTo ?: x).user}…", replyTo, { replyTo = null }, sending, fr, p.bar, insets = drag != null,
        onFocus = { drag?.expanded = true }) { send() }
}
