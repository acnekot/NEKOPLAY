package cc.catsuki.nekoplay

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** 选好、还没发出去的一张图：[jpeg] 是要上传的内容，[thumb] 是对话里先显示的小图，[gif] 表示原图会动 */
internal class DmDraft(val jpeg: ByteArray, val img: ImageBitmap, val thumb: ImageBitmap, val gif: Boolean)

internal object ChatSend {
    /** 长边最多这么多像素；对话里的小图 */
    private const val SIDE = 1600
    private const val THUMB = 640
    private const val MAX_THUMBS = 20

    /** 发件箱里那条的 id → 小图。平台的图下来之前一直垫在下面，换过去时不闪 */
    private val thumbs = LinkedHashMap<String, ImageBitmap>()
    fun thumb(id: String): ImageBitmap? = thumbs[id]

    fun send(uid: String, d: DmDraft, known: Set<String>?) {
        val o = Outbox.add(uid, DmWhat.Pic(d.jpeg, d.img.width, d.img.height), card = DmCard.Pic(DmPic("", d.img.width, d.img.height), false), known = known)
        thumbs[o.msg.id] = d.thumb
        while (thumbs.size > MAX_THUMBS) thumbs.remove(thumbs.keys.first())
    }

    /** 缩小、垫上白底、转成 jpg；读不了返回 null。只在内存和用完就删的临时文件里 */
    fun prepare(bytes: ByteArray): DmDraft? {
        // 安卓按 2 的倍数缩着读，先读大一点再缩到位，免得糊
        val src = runCatching { Plat.impl.decodeImage(bytes, SIDE * 2) }.getOrNull()?.takeIf { it.width > 0 && it.height > 0 } ?: return null
        val img = shrink(src, SIDE)
        val tmp = File(Plat.impl.cacheDir, "dm_send_${System.nanoTime()}.jpg")
        val jpeg = try { Plat.impl.saveJpeg(img, tmp); tmp.readBytes() } catch (e: Exception) { return null } finally { tmp.delete() }
        val gif = bytes.size > 3 && bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte()
        return DmDraft(jpeg, img, shrink(img, THUMB), gif)
    }

    private fun shrink(src: ImageBitmap, side: Int): ImageBitmap {
        val k = minOf(1f, side.toFloat() / maxOf(src.width, src.height))
        val w = (src.width * k).toInt().coerceAtLeast(1)
        val h = (src.height * k).toInt().coerceAtLeast(1)
        val img = ImageBitmap(w, h)
        Canvas(img).apply {
            drawRect(Rect(0f, 0f, w.toFloat(), h.toFloat()), Paint().apply { color = Color.White })
            drawImageRect(src, IntOffset.Zero, IntSize(src.width, src.height), IntOffset.Zero, IntSize(w, h), Paint().apply { filterQuality = FilterQuality.High })
        }
        return img
    }

    /** 没发成的原因，写给用户看 */
    fun why(o: DmOut): String = when {
        o.step == DmOut.Step.UNKNOWN -> tr("没收到回应，可能已经发出去了")
        o.atUpload -> tr("图片没传上去，没有发出") + "：${o.error}"
        o.what is DmWhat.Pic && o.what.up != null -> tr("图片传上去了，但没有发出") + "：${o.error}"
        else -> tr("没有发出") + "：${o.error}"
    }

    /** 点一下还没发成的那条：重发、撤掉都由用户选 */
    fun menu(nav: Nav, o: DmOut, copy: (String) -> Unit, retry: () -> Unit) {
        val copyIt = SheetItem("复制", icon = NIcons.doc) { copy(o.msg.text) }.takeIf { o.msg.text.isNotBlank() }
        fun drop(label: String) = SheetItem(label, danger = true, icon = NIcons.trash) { if (!Outbox.remove(o)) nav.toast = tr("已经在发了，收不回来") }
        nav.sheet = when (o.step) {
            DmOut.Step.FAILED -> SheetSpec("没有发出", why(o), listOfNotNull(SheetItem("重新发送", icon = NIcons.send) { retry() }, copyIt, drop("删除")))
            DmOut.Step.UNKNOWN -> SheetSpec("可能已经发出去了", tr("先看看对话里有没有，再决定要不要重发"), listOfNotNull(SheetItem("再发一次", icon = NIcons.send) { retry() }, copyIt, drop("删除")))
            DmOut.Step.WAITING, DmOut.Step.UPLOADING -> SheetSpec("还没发出去", null, listOfNotNull(copyIt, drop("取消发送")))
            else -> SheetSpec("正在发送", null, listOfNotNull(copyIt))
        }
    }
}

/** 气泡左边的标记：在发是一个钟，没发成是红底感叹号，不知道发没发出去是灰底问号 */
@Composable internal fun OutMark(o: DmOut, modifier: Modifier = Modifier) {
    val what = tr(when (o.step) { DmOut.Step.FAILED -> "没有发出"; DmOut.Step.UNKNOWN -> "可能已经发出去了"; else -> "正在发送" })
    Box(modifier.size(16.dp).semantics { contentDescription = what }, contentAlignment = Alignment.Center) {
        if (!o.stuck) NIcon(NIcons.clockSmall, 14.dp, c.s)
        else Box(Modifier.fillMaxSize().background(if (o.step == DmOut.Step.FAILED) c.bad else c.s), contentAlignment = Alignment.Center) {
            T(if (o.step == DmOut.Step.FAILED) "!" else "?", 11, Color.White, 800)
        }
    }
}

/** 发图片前的预览，盖在对话上：点了发送就收起，图马上出现在对话里，在后台上传再发 */
@Composable internal fun ChatSendPic(peer: DmPeer, draft: DmDraft, onClose: () -> Unit, onSend: () -> Unit) {
    val p = c
    PageLayer { onClose() }
    Column(
        Modifier.fillMaxSize().background(p.page).pointerInput(Unit) { detectTapGestures {} }.padding(horizontal = room.page, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        T(tr("发给") + "「${peer.name}」", 18, w = 800, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxWidth().weight(1f).background(p.k.copy(alpha = .07f)), contentAlignment = Alignment.Center) {
            Image(draft.img, tr("图片"), Modifier.fillMaxSize(), contentScale = ContentScale.Inside)
        }
        if (draft.gif) T(tr("动图发出去是静止的"), 13, p.s, lines = 2, align = TextAlign.Center, modifier = Modifier.padding(top = 10.dp))
        Spacer(Modifier.height(14.dp))
        Box(Modifier.widthIn(max = 420.dp)) { DialogBtns("取消", "发送", onCancel = onClose, onOk = onSend) }
    }
}

/** 选图按钮：选好以后交给 [onPick]，读不了就提示 */
@Composable internal fun PicBtn(onPick: (DmDraft) -> Unit) {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val pick = Plat.impl.imagePicker { bytes ->
        scope.launch {
            val d = withContext(Dispatchers.IO) { ChatSend.prepare(bytes) }
            if (d == null) nav.toast = "读不了这张图片" else onPick(d)
        }
    }
    LeadBtn(NIcons.image, tr("发图片")) { pick() }
}
