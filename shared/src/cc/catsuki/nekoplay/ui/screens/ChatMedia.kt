package cc.catsuki.nekoplay

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/*
 * 私信里的图片、动图、表情和视频。图片只放在内存里，不写进磁盘缓存；表情是公开的小图，照常缓存。
 */

/** 对话里图片最大多大；太长太宽的裁掉一点，不让一张图占满屏幕 */
private val PIC_MAX = DpSize(220.dp, 260.dp)
private val STICKER_MAX = DpSize(120.dp, 120.dp)
private const val MAX_ZOOM = 6f

/** 两条消息中间那行时间：不管哪一年都带几点几分 */
internal fun chatTime(ms: Long, now: Long = System.currentTimeMillis()): String {
    val t = Calendar.getInstance().apply { timeInMillis = ms }
    fun sameDay(c: Calendar) = c.get(Calendar.YEAR) == t.get(Calendar.YEAR) && c.get(Calendar.DAY_OF_YEAR) == t.get(Calendar.DAY_OF_YEAR)
    val today = Calendar.getInstance().apply { timeInMillis = now }
    val yesterday = Calendar.getInstance().apply { timeInMillis = now; add(Calendar.DAY_OF_YEAR, -1) }
    val sameYear = today.get(Calendar.YEAR) == t.get(Calendar.YEAR)
    fun at(f: String) = SimpleDateFormat(f, Locale.CHINA).format(Date(ms))
    return if (sameDay(today)) "${tr("今天")} ${at("HH:mm")}"
    else if (sameDay(yesterday)) "${tr("昨天")} ${at("HH:mm")}"
    else at(if (sameYear) "MM-dd HH:mm" else "yyyy-MM-dd HH:mm")
}

/** 图片在对话里显示多大：按原来的比例缩进 [max]，比例太夸张时裁到 1:2.5；还不知道多大时先占一块方的 */
internal fun picBox(w: Int, h: Int, max: DpSize): DpSize {
    if (w <= 0 || h <= 0) return DpSize(minOf(max.width, 160.dp), minOf(max.width, 160.dp))
    val ratio = (w.toFloat() / h).coerceIn(.4f, 2.5f)
    val width = minOf(max.width, max.height * ratio, w.dp).coerceAtLeast(48.dp)
    return DpSize(width, width / ratio)
}

@Composable private fun request(url: String, keep: Boolean): ImageRequest {
    val ctx = LocalPlatformContext.current
    return remember(url, keep) { ImageRequest.Builder(ctx).data(url).apply { if (!keep) diskCachePolicy(CachePolicy.DISABLED) }.build() }
}

/** 对话里的一张图：没下来时按比例占位，没成功点一下重试，好了点开看大图。[local] 是自己刚发的图，先垫着；[uploading] 时写着正在上传 */
@Composable internal fun ChatPicture(pic: DmPic, sticker: Boolean, onLong: (() -> Unit)?, local: ImageBitmap? = null, uploading: Boolean = false, onOpen: () -> Unit) {
    val p = c
    var size by remember(pic.url) { mutableStateOf(if (pic.w <= 0 && local != null) local.width to local.height else pic.w to pic.h) }
    var tries by remember(pic.url) { mutableIntStateOf(0) }
    var bad by remember(pic.url, tries) { mutableStateOf(false) }
    val box = picBox(size.first, size.second, if (sticker) STICKER_MAX else PIC_MAX)
    val what = tr(if (sticker) "表情" else "图片")
    Box(
        Modifier.size(box).semantics { contentDescription = what }.press(onLong = onLong, hover = Hov.DIM) { if (bad) tries++ else onOpen() }
            .background(if (sticker) Color.Transparent else p.k.copy(alpha = .07f)).clipToBounds(),
        contentAlignment = Alignment.Center,
    ) {
        if (local != null) Image(local, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        if (pic.url.isNotEmpty()) key(tries) {
            AsyncImage(request(pic.url, false), null, Modifier.matchParentSize(), contentScale = if (sticker) ContentScale.Fit else ContentScale.Crop, onState = { s ->
                if (s is AsyncImagePainter.State.Error) bad = true
                // 平台没给大小：下来以后按真的比例摆
                if (s is AsyncImagePainter.State.Success && size.first <= 0) size = s.result.image.let { it.width to it.height }
            })
        }
        if (pic.gif && !bad) Plat.impl.GifFrames(pic.url, with(LocalDensity.current) { maxOf(box.width, box.height).roundToPx() }, Modifier.matchParentSize())
        if (bad && local == null) PicFail()
        if (uploading) Box(Modifier.align(Alignment.BottomEnd).background(Color(0x99000000)).padding(horizontal = 6.dp, vertical = 2.dp)) { T(tr("正在上传"), 11, Color.White) }
    }
}

@Composable private fun PicFail() = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    NIcon(NIcons.image, 22.dp, c.s)
    T(tr("没加载出来，点一下重试"), 11, c.s, lines = 2, align = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(top = 4.dp, start = 6.dp, end = 6.dp))
}

/** 视频消息：封面、播放按钮、时长 */
@Composable internal fun ChatVideo(v: DmCard.Video, onLong: (() -> Unit)?, onOpen: () -> Unit) {
    val box = picBox(v.w.takeIf { it > 0 } ?: 1600, v.h.takeIf { it > 0 } ?: 900, PIC_MAX)
    val what = tr("视频")
    Box(
        Modifier.size(box).semantics { contentDescription = what }.press(onLong = onLong, hover = Hov.DIM, onClick = onOpen).background(Color(0xFF16181D)).clipToBounds(),
        contentAlignment = Alignment.Center,
    ) {
        if (v.cover != null) AsyncImage(request(v.cover, false), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        Box(Modifier.size(44.dp).background(Color(0x99000000)), contentAlignment = Alignment.Center) { NIcon(NIcons.play, 22.dp, Color.White) }
        if (v.ms > 0) Box(Modifier.align(Alignment.BottomEnd).background(Color(0x99000000)).padding(horizontal = 5.dp, vertical = 1.dp)) { T(fmt(v.ms), 11, Color.White, mono = true) }
    }
}

/** 正文；[emojis] 里的「[大笑]」换成图，图没下来的那几个还是显示文字 */
@Composable internal fun ChatText(text: String, emojis: Map<String, String>, color: Color, modifier: Modifier = Modifier) {
    val bad = remember(emojis) { mutableStateListOf<String>() }
    val use = emojis.keys.filter { it !in bad }
    if (use.isEmpty()) { T(text, 15, color, lines = 60, lh = 1.5f, modifier = modifier); return }
    val parts = remember(text, use) { splitEmojis(text, use) }
    // 整条只有表情时放大一点
    val only = parts.all { it.second || it.first.isBlank() } && parts.count { it.second } <= 3
    val side = if (only) 44.sp else 22.sp
    val inline = use.associateWith { k ->
        InlineTextContent(Placeholder(side, side, PlaceholderVerticalAlign.TextCenter)) {
            AsyncImage(request(emojis.getValue(k), true), k, Modifier.fillMaxSize(), contentScale = ContentScale.Fit, onState = { if (it is AsyncImagePainter.State.Error && k !in bad) bad += k })
        }
    }
    val s = buildAnnotatedString { parts.forEach { (t, emoji) -> if (emoji) appendInlineContent(t, t) else append(t) } }
    BasicText(s, modifier, TextStyle(color = color, fontSize = 15.sp, fontFamily = Typo.family, lineHeight = if (only) 48.sp else 24.sp), maxLines = 60, inlineContent = inline)
}

/** 把正文切成一段一段：字，或者 [keys] 里的一个表情 */
internal fun splitEmojis(text: String, keys: Collection<String>): List<Pair<String, Boolean>> {
    val out = ArrayList<Pair<String, Boolean>>()
    var i = 0
    while (i < text.length) {
        val hit = keys.mapNotNull { k -> text.indexOf(k, i).takeIf { it >= 0 }?.let { it to k } }.minByOrNull { it.first }
        if (hit == null) { out += text.substring(i) to false; break }
        if (hit.first > i) out += text.substring(i, hit.first) to false
        out += hit.second to true
        i = hit.first + hit.second.length
    }
    return out
}

/** 看大图：双指或滚轮放大、拖动，双击在原来大小和两倍之间换 */
@Composable fun ChatPicPage(pic: DmPic) {
    var zoom by remember { mutableFloatStateOf(1f) }
    var dx by remember { mutableFloatStateOf(0f) }
    var dy by remember { mutableFloatStateOf(0f) }
    var tries by remember { mutableIntStateOf(0) }
    var bad by remember(tries) { mutableStateOf(false) }
    var ready by remember(tries) { mutableStateOf(false) }
    var side by remember { mutableIntStateOf(0) }
    fun scale(to: Float) { zoom = to.coerceIn(1f, MAX_ZOOM); if (zoom == 1f) { dx = 0f; dy = 0f } }
    val what = tr("图片")
    Box(
        Modifier.fillMaxSize().background(Color.Black).clipToBounds().semantics { contentDescription = what }
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { scale(if (zoom > 1f) 1f else 2f) }, onTap = { if (bad) tries++ }) }
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, by, _ ->
                    scale(zoom * by)
                    val mx = size.width * (zoom - 1) / 2; val my = size.height * (zoom - 1) / 2
                    dx = (dx + pan.x).coerceIn(-mx, mx); dy = (dy + pan.y).coerceIn(-my, my)
                }
            }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent()
                        if (e.type != PointerEventType.Scroll) continue
                        scale(zoom * (1f - (e.changes.firstOrNull()?.scrollDelta?.y ?: 0f) * .1f))
                        e.changes.forEach { it.consume() }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = dx; translationY = dy }) {
            val px = minOf(constraints.maxWidth, constraints.maxHeight)
            LaunchedEffect(px) { side = px }
            key(tries) {
                AsyncImage(request(pic.url, false), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit, onState = {
                    if (it is AsyncImagePainter.State.Error) bad = true
                    if (it is AsyncImagePainter.State.Success) ready = true
                })
            }
            if (pic.gif && side > 0) Plat.impl.GifFrames(pic.url, side, Modifier.fillMaxSize())
        }
        if (bad) PicFail() else if (!ready) StatusText("LOADING")
    }
}

/** 私信里的视频：放的时候音乐先停，离开后接着放 */
@Composable fun ChatVideoPage(pg: Page.ChatVideo) {
    val v = pg.video
    val ratio = if (v.w > 0 && v.h > 0) (v.w.toFloat() / v.h).coerceIn(.4f, 3f) else 16 / 9f
    VideoPage(v.id, "VIDEO", v.name, "", ratio, resume = true) { Messages.videoUrl(pg.uid, v.id) }
}

/** 菜单、分享面板里的「私信给好友」：弹出选人，点了发送弹窗就收起，在后台发，发完告诉用户 */
internal fun dmShare(nav: Nav, card: DmCard, title: String) = Store.run {
    try {
        val o = HostAsk.share(card, title) { nav.toast = tr("正在发给") + "「$it」" }
        if (o != null) nav.toast = if (o.second.step == DmOut.Step.SENT) tr("已发给") + "「${o.first}」" else ChatSend.why(o.second) + tr("。到和对方的私信里处理")
    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
    catch (e: Exception) { nav.toast = e.message }
}
