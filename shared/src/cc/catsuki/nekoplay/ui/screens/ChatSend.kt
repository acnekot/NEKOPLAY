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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** 选好、还没发出去的一张图：[jpeg] 是要上传的内容，[gif] 表示原图会动 */
internal class DmDraft(val jpeg: ByteArray, val img: ImageBitmap, val gif: Boolean)

internal object ChatSend {
    /** 长边最多这么多像素 */
    private const val SIDE = 1600

    /** 缩小、垫上白底、转成 jpg；读不了返回 null。只在内存和用完就删的临时文件里 */
    fun prepare(bytes: ByteArray): DmDraft? {
        // 安卓按 2 的倍数缩着读，先读大一点再缩到位，免得糊
        val src = runCatching { Plat.impl.decodeImage(bytes, SIDE * 2) }.getOrNull()?.takeIf { it.width > 0 && it.height > 0 } ?: return null
        val k = minOf(1f, SIDE.toFloat() / maxOf(src.width, src.height))
        val w = (src.width * k).toInt().coerceAtLeast(1)
        val h = (src.height * k).toInt().coerceAtLeast(1)
        val img = ImageBitmap(w, h)
        Canvas(img).apply {
            drawRect(Rect(0f, 0f, w.toFloat(), h.toFloat()), Paint().apply { color = Color.White })
            drawImageRect(src, IntOffset.Zero, IntSize(src.width, src.height), IntOffset.Zero, IntSize(w, h), Paint().apply { filterQuality = FilterQuality.High })
        }
        val tmp = File(Plat.impl.cacheDir, "dm_send_${System.nanoTime()}.jpg")
        val jpeg = try { Plat.impl.saveJpeg(img, tmp); tmp.readBytes() } catch (e: Exception) { return null } finally { tmp.delete() }
        return DmDraft(jpeg, img, bytes.size > 3 && bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte())
    }
}

private enum class SendStep { IDLE, UPLOAD, SEND }

/**
 * 发图片前的预览，盖在对话上：点了发送才上传，传好了接着发，每一步都只试一次。
 * 没发成时写明是哪一步；[onDone] 在发出去、或者不知道发没发出去时调，参数是给用户看的话
 */
@Composable internal fun ChatSendPic(peer: DmPeer, draft: DmDraft, onClose: () -> Unit, onDone: (String) -> Unit) {
    val p = c
    var step by remember(draft) { mutableStateOf(SendStep.IDLE) }
    var fail by remember(draft) { mutableStateOf<String?>(null) }
    // 传好了但没发成：再点发送时不用重传
    var up by remember(draft) { mutableStateOf<DmUpload?>(null) }
    var job by remember(draft) { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()

    fun send() {
        if (step != SendStep.IDLE) return
        fail = null
        step = if (up == null) SendStep.UPLOAD else SendStep.SEND
        job = scope.launch {
            try {
                val ref = up ?: Messages.uploadImage(peer.uid, draft.jpeg, draft.img.width, draft.img.height).also { up = it }
                step = SendStep.SEND
                Messages.sendImage(peer.uid, ref)
                onDone(tr("已发送"))
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (step == SendStep.SEND && (e as? SourceError)?.code == ErrCode.TIMEOUT) onDone(e.message.orEmpty())
                else fail = tr(if (step == SendStep.UPLOAD) "图片没传上去，没有发出" else "图片传上去了，但没有发出") + "：${e.message}"
            }
            step = SendStep.IDLE
        }
    }
    // 上传时能取消，什么都不会发出去；已经在发的收不回来，等它有结果
    fun leave() { if (step == SendStep.SEND) return; job?.cancel(); onClose() }
    PageLayer { leave() }
    Column(
        Modifier.fillMaxSize().background(p.page).pointerInput(Unit) { detectTapGestures {} }.padding(horizontal = room.page, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        T(tr("发给") + "「${peer.name}」", 18, w = 800, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxWidth().weight(1f).background(p.k.copy(alpha = .07f)), contentAlignment = Alignment.Center) {
            Image(draft.img, tr("图片"), Modifier.fillMaxSize(), contentScale = ContentScale.Inside)
        }
        val note = fail ?: if (draft.gif) tr("动图发出去是静止的") else null
        if (note != null) T(note, 13, if (fail != null) p.bad else p.s, lines = 4, lh = 1.5f, align = TextAlign.Center, modifier = Modifier.padding(top = 10.dp))
        Spacer(Modifier.height(14.dp))
        Box(Modifier.widthIn(max = 420.dp)) {
            val label = when (step) { SendStep.IDLE -> "发送"; SendStep.UPLOAD -> "正在上传"; SendStep.SEND -> "正在发送" }
            DialogBtns("取消", label, ready = step == SendStep.IDLE, onCancel = { leave() }) { send() }
        }
    }
}

/** 选图按钮：选好以后交给 [onPick]，读不了就提示 */
@Composable internal fun PicBtn(enabled: Boolean, onPick: (DmDraft) -> Unit) {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val pick = Plat.impl.imagePicker { bytes ->
        scope.launch {
            val d = withContext(Dispatchers.IO) { ChatSend.prepare(bytes) }
            if (d == null) nav.toast = "读不了这张图片" else onPick(d)
        }
    }
    LeadBtn(NIcons.image, tr("发图片")) { if (enabled) pick() }
}
