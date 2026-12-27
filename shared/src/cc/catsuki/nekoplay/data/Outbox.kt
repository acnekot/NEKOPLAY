package cc.catsuki.nekoplay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject

/** 要发出去的东西 */
sealed interface DmWhat {
    data class Text(val text: String) : DmWhat
    data class Share(val kind: String, val id: String, val text: String) : DmWhat
    class Card(val card: JSONObject) : DmWhat

    /** [up] 是传好以后平台给的凭据：传好了但没发成时，再发不用重传 */
    class Pic(val jpeg: ByteArray, val w: Int, val h: Int) : DmWhat { @Volatile var up: DmUpload? = null }
}

/**
 * 用户点了发送的一条。[msg] 是先显示出来的样子；[known] 是点发送时平台列表里已经有的消息，不知道是 null；
 * [me] 是当时登录的账号，换了账号就不再发
 */
data class DmOut(
    val no: Long, val uid: String, val me: String, val what: DmWhat, val msg: DmMsg, val known: Set<String>?, val step: Step = Step.WAITING,
    /** 没发成的原因；[atUpload] 表示图片还没传上去就停了 */
    val error: String = "", val atUpload: Boolean = false, val sentAt: Long = 0,
) {
    /** UNKNOWN：没等到回应，不知道发没发出去 */
    enum class Step { WAITING, UPLOADING, SENDING, SENT, FAILED, UNKNOWN }

    val stuck: Boolean get() = step == Step.FAILED || step == Step.UNKNOWN
}

/**
 * 私信的发件箱：点了发送马上显示，再在后台按点的顺序一条一条发（每个人各排各的）。
 * 每条只试一次，没发成的留着，重发要用户自己点。只在内存里，退出应用就没了。
 */
object Outbox {
    /** 发出去这么久还没在平台列表里认出来，就不再留着自己画的那条 */
    private const val KEEP_MS = 30_000L
    /** 不知道点发送时平台上有哪些消息时，按时间认，留一点两边时钟的误差 */
    private const val SKEW_MS = 60_000L

    /** 和一个人的：[items] 按点发送的先后；[alias] 平台消息 → 原来自己画的那条的 id；[landed] 有结果的次数，变了就该看看平台列表 */
    class Box(val items: List<DmOut> = emptyList(), val alias: Map<String, String> = emptyMap(), val landed: Int = 0)

    /** 界面直接读：和消息列表在同一帧里换，不会有一帧看到两条 */
    var boxes by mutableStateOf<Map<String, Box>>(emptyMap())
        private set
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pumping = HashSet<String>()
    private val waits = HashMap<Long, CompletableDeferred<DmOut?>>()
    private var seq = 0L

    private fun box(uid: String) = boxes[uid] ?: Box()
    private fun put(uid: String, b: Box) { boxes = boxes + (uid to b) }
    private fun find(uid: String, no: Long) = box(uid).items.firstOrNull { it.no == no }
    private fun meOf(uid: String) = PluginStore.accounts.value[Plugins.pidOf(uid)].orEmpty()

    /** 放进发件箱，马上返回；[text]、[card] 是先显示出来的样子。[end] 等它第一次有结果，用户把它撤了是 null */
    @Synchronized fun add(uid: String, what: DmWhat, text: String = "", card: DmCard? = null, known: Set<String>? = null, end: CompletableDeferred<DmOut?>? = null): DmOut {
        val no = ++seq
        val o = DmOut(no, uid, meOf(uid), what, DmMsg("out:$no", true, text, System.currentTimeMillis(), card), known)
        if (end != null) waits[no] = end
        val b = box(uid)
        put(uid, Box(b.items + o, b.alias, b.landed))
        pump(uid)
        return o
    }

    /** 用户点了重发：排到最后 */
    @Synchronized fun retry(o: DmOut, known: Set<String>? = null) {
        val old = find(o.uid, o.no)?.takeIf { it.stuck } ?: return
        val b = box(o.uid)
        val again = old.copy(step = DmOut.Step.WAITING, error = "", atUpload = false, known = known, msg = old.msg.copy(time = System.currentTimeMillis()))
        put(o.uid, Box(b.items.filter { it.no != o.no } + again, b.alias, b.landed))
        pump(o.uid)
    }

    /** 拿掉一条：还没发的就不发了；已经在发的收不回来，返回 false */
    @Synchronized fun remove(o: DmOut): Boolean {
        val cur = find(o.uid, o.no) ?: return true
        if (cur.step == DmOut.Step.SENDING) return false
        val b = box(o.uid)
        put(o.uid, Box(b.items.filter { it.no != o.no }, b.alias, b.landed))
        waits.remove(o.no)?.complete(null)
        return true
    }

    private fun DmOut.isIt(m: DmMsg): Boolean {
        if (!m.mine || (if (known != null) m.id in known else m.time < msg.time - SKEW_MS)) return false
        val c = m.card
        return when (what) {
            is DmWhat.Text -> c == null && m.text.trim() == what.text.trim()
            is DmWhat.Share -> (c is DmCard.Song && c.track.id == what.id) || (c is DmCard.Pl && c.pl.id == what.id)
            is DmWhat.Card -> c is DmCard.Open
            is DmWhat.Pic -> c is DmCard.Pic && !c.sticker
        }
    }

    /** 平台列表里已经有的那几条换成平台的：先发的先认，一条只认一次。[askedAt] 是去问列表的时间 */
    @Synchronized fun settle(uid: String, msgs: List<DmMsg>, askedAt: Long) {
        val b = boxes[uid]?.takeIf { it.items.isNotEmpty() } ?: return
        val left = msgs.filter { it.id !in b.alias }.sortedBy { it.time }.toMutableList()
        val alias = LinkedHashMap(b.alias)
        val items = b.items.filter { o ->
            // 正在发的也认：列表有时比回应先到。但要确定那条是新的
            val could = o.step == DmOut.Step.SENT || o.step == DmOut.Step.UNKNOWN || (o.step == DmOut.Step.SENDING && o.known != null)
            val hit = if (could) left.firstOrNull { o.isIt(it) } else null
            if (hit != null) { left -= hit; alias[hit.id] = o.msg.id }
            hit == null && !(o.step == DmOut.Step.SENT && askedAt - o.sentAt > KEEP_MS)
        }
        if (items.size == b.items.size) return
        while (alias.size > 60) alias.remove(alias.keys.first())
        put(uid, Box(items, alias, b.landed))
    }

    @Synchronized private fun next(uid: String): DmOut? =
        box(uid).items.firstOrNull { it.step == DmOut.Step.WAITING } ?: run { pumping -= uid; null }

    private fun pump(uid: String) {
        if (!pumping.add(uid)) return
        scope.launch { while (true) work(next(uid) ?: break) }
    }

    /** 往下走一步；这条被用户撤掉了返回 false */
    @Synchronized private fun step(o: DmOut, to: DmOut.Step, error: String = "", atUpload: Boolean = false): Boolean {
        val b = box(o.uid)
        val end = to == DmOut.Step.SENT || to == DmOut.Step.FAILED || to == DmOut.Step.UNKNOWN
        val new = (find(o.uid, o.no) ?: o).copy(step = to, error = error, atUpload = atUpload, sentAt = if (end) System.currentTimeMillis() else 0)
        val there = b.items.any { it.no == o.no }
        put(o.uid, Box(b.items.map { if (it.no == o.no) new else it }, b.alias, if (end && to != DmOut.Step.FAILED) b.landed + 1 else b.landed))
        if (end) waits.remove(o.no)?.complete(new)
        return there
    }

    private suspend fun work(o: DmOut) {
        val w = o.what
        try {
            if (meOf(o.uid) != o.me) { step(o, DmOut.Step.FAILED, "已经换了账号"); return }
            if (w is DmWhat.Pic && w.up == null) {
                if (!step(o, DmOut.Step.UPLOADING)) return
                try { w.up = Messages.uploadImage(o.uid, w.jpeg, w.w, w.h) }
                catch (e: CancellationException) { throw e }
                catch (e: Throwable) { step(o, DmOut.Step.FAILED, e.message.orEmpty(), atUpload = true); return }
            }
            if (!step(o, DmOut.Step.SENDING)) return
            when (w) {
                is DmWhat.Text -> Messages.send(o.uid, w.text)
                is DmWhat.Share -> Messages.share(o.uid, w.kind, w.id, w.text)
                is DmWhat.Card -> Messages.sendCard(o.uid, w.card)
                is DmWhat.Pic -> Messages.sendImage(o.uid, w.up!!)
            }
            step(o, DmOut.Step.SENT)
        } catch (e: CancellationException) { throw e }
        catch (e: Throwable) {
            step(o, if ((e as? SourceError)?.code == ErrCode.TIMEOUT) DmOut.Step.UNKNOWN else DmOut.Step.FAILED, e.message.orEmpty())
        }
    }

    @Synchronized fun reset() { boxes = emptyMap(); waits.values.forEach { it.complete(null) }; waits.clear() }
}
