package cc.catsuki.nekoplay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream

/**
 * 应用内下载更新（安卓、桌面）：
 * - 下到缓存目录的 .part，网络断了自动续传（Range）；每条线路试 2 次，直连不行按 UpdateMirror 换镜像，都不行就停下等用户点「重新下载」
 * - 下完核对大小（GitHub 记录的字节数），资产带 digest 时再核对 SHA-256；对不上就删掉，提示重新下载
 * - 有合适的增量包时先只下有变化的部分，在本机拼出完整的包，不成再下完整的（见 [UpdateDelta]）
 * - 校验通过后交给平台安装：安卓调起系统安装界面，桌面打开安装包（见各平台的 installUpdate）
 * 浏览器下到一半的 apk 装上就闪退，这里保证交给系统的一定是完整的包。
 */
object UpdateDownload {
    sealed interface State {
        val tag: String
        /** 正在下：got / total 字节（total 0 = 不知道总大小）；via：走的镜像，null = GitHub 直连；delta：下的是增量包 */
        data class Running(override val tag: String, val got: Long, val total: Long, val via: String? = null, val delta: Boolean = false) : State
        data class Verifying(override val tag: String) : State
        /** 下好并校验过；hint：交给安装时的提示（如去允许安装未知应用），null 表示已交给系统 */
        data class Ready(override val tag: String, val file: File, val hint: String? = null) : State
        data class Failed(override val tag: String, val msg: String) : State
    }

    /** null = 没在下 */
    var state by mutableStateOf<State?>(null); private set

    /** 测试 / 截图用：直接摆出某个下载状态 */
    internal fun preview(s: State?) { job?.cancel(); job = null; state = s }

    /** 本平台能不能在应用里下载并安装 */
    val supported: Boolean get() = Plat.impl.canInstallUpdate

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private const val TRIES = 2

    private val dir: File get() = File(Plat.impl.cacheDir, "update")

    /** 文件名带上版本号：不同版本的安卓包同名（NEKOPLAY-android-arm64.apk），续传不能接到旧版本的半截上 */
    internal fun fileName(tag: String, asset: String): String =
        (tag + "_" + asset).map { if (it.isLetterOrDigit() || it in "._-") it else '_' }.joinToString("")

    /** 这个版本是不是正在下 / 已下好 */
    fun stateFor(info: Updater.Info): State? = state?.takeIf { it.tag == info.title }

    /** 开始（或重新开始）下载这个版本；已经在下就不重复 */
    fun start(info: Updater.Info) {
        val asset = info.asset ?: return
        val cur = state
        if (cur != null && cur.tag == info.title && (cur is State.Running || cur is State.Verifying)) return
        job?.cancel()
        state = State.Running(info.title, 0, asset.size)
        job = scope.launch { run(info.title, asset) }
    }

    /** 停止下载；半截文件留着，下次接着下 */
    fun cancel() {
        job?.cancel(); job = null
        state = null
    }

    /** 已下好的包再交给系统安装一次（比如刚去允许了安装未知应用） */
    fun install() {
        val s = state as? State.Ready ?: return
        if (!s.file.exists()) { state = State.Failed(s.tag, "安装包不见了，请重新下载"); return }
        state = s.copy(hint = runCatching { Plat.impl.installUpdate(s.file) }.getOrElse { it.message ?: "打不开安装包" })
    }

    private suspend fun run(tag: String, asset: Updater.Asset) {
        val d = dir.apply { mkdirs() }
        val name = fileName(tag, asset.name)
        val out = File(d, name)
        val part = File(d, "$name.part")
        // 别的版本留下的包和半截文件都清掉，缓存里只留这一个
        d.listFiles()?.filter { it.name != name && it.name != part.name }?.forEach { it.delete() }
        try {
            // 上次已经下好的：校验通过就直接装，不用再下
            if (!out.exists() || verify(out, asset) != null) {
                out.delete()
                val made = UpdateDelta.build(asset, d, name, part.length(), { p, f -> download(tag, p, f, 1, true) }) { state = State.Verifying(tag) }
                if (made == null) {
                    download(tag, asset, part, TRIES)?.let { why ->
                        val n = UpdateMirror.routes(asset.url, asset.sha256 != null).size - 1
                        state = State.Failed(tag, "下载失败${if (n > 0) "（直连和 $n 个镜像都试过了）" else ""}：$why"); return
                    }
                    state = State.Verifying(tag)
                    verify(part, asset)?.let { why -> part.delete(); state = State.Failed(tag, why); return }
                }
                val done = made ?: part
                if (!done.renameTo(out)) { done.copyTo(out, true); done.delete() }
                part.delete()
            }
            state = State.Ready(tag, out)
            install()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            state = State.Failed(tag, e.message ?: "下载失败")
        }
    }

    /** 每条线路试 [tries] 次，下完返回 null，都不行返回最后一次的原因 */
    private suspend fun download(tag: String, asset: Updater.Asset, part: File, tries: Int, delta: Boolean = false): String? {
        var lastErr: String? = null
        for (route in UpdateMirror.routes(asset.url, asset.sha256 != null)) {
            for (attempt in 1..tries) {
                currentCoroutineContext().ensureActive()
                lastErr = runCatching { fetch(tag, asset, part, route, delta) }.fold({ null }, { e ->
                    if (e is CancellationException) throw e
                    e.message ?: "网络错误"
                })
                if (lastErr == null) return null
                if (attempt < tries) delay(1500L * attempt)
            }
        }
        return lastErr
    }

    /**
     * 下到 part 里；part 已有一截就带 Range 续传，服务器不认就从头下。
     * 换线路时也接着续传：各线路给的是同一个文件，最后整包再对一次官方 SHA-256，拼错了也装不上。
     */
    private suspend fun fetch(tag: String, asset: Updater.Asset, part: File, route: UpdateMirror.Route, delta: Boolean) {
        var have = if (part.exists()) part.length() else 0L
        if (asset.size > 0 && have > asset.size) { part.delete(); have = 0 }
        if (asset.size > 0 && have == asset.size) return
        val req = Request.Builder().url(route.url).header("User-Agent", "NEKOPLAY/$APP_VERSION")
            .header("Accept", "application/octet-stream")
            .apply { if (have > 0) header("Range", "bytes=$have-") }.build()
        SourceApi.http.newCall(req).execute().use { r ->
            if (r.code == 416) { part.delete(); throw SourceError("续传位置不对，已清掉重下", ErrCode.NETWORK) }
            val via = route.label
            val where = via ?: "GitHub"
            if (!r.isSuccessful) throw SourceError("$where HTTP ${r.code}", ErrCode.NETWORK)
            // 镜像挂掉时常常回一个 200 的网页，别把网页当安装包往下写
            if (r.header("Content-Type").orEmpty().startsWith("text/html")) throw SourceError("$where 返回的是网页，没有安装包", ErrCode.NETWORK)
            val body = r.body ?: throw SourceError("空响应", ErrCode.NETWORK)
            val append = have > 0 && r.code == 206
            if (!append) have = 0
            val len = body.contentLength()
            val total = asset.size.takeIf { it > 0 } ?: if (len > 0) have + len else 0L
            var got = have; var lastMs = 0L
            state = State.Running(tag, got, total, via, delta)
            body.byteStream().use { inp ->
                FileOutputStream(part, append).use { o ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = inp.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n); got += n
                        val now = System.currentTimeMillis()
                        if (now - lastMs >= 100L) { lastMs = now; state = State.Running(tag, got, total, via, delta) }
                    }
                }
            }
            state = State.Running(tag, got, total, via, delta)
            if (len > 0 && got - have < len) throw SourceError("连接中断（${fmtSize(got)} / ${fmtSize(total)}）", ErrCode.NETWORK)
            if (asset.size > 0 && got < asset.size) throw SourceError("连接中断（${fmtSize(got)} / ${fmtSize(asset.size)}）", ErrCode.NETWORK)
        }
    }

    /** 核对大小和 SHA-256：通过返回 null，否则返回给人看的原因 */
    internal fun verify(f: File, asset: Updater.Asset): String? {
        val size = f.length()
        if (asset.size > 0 && size != asset.size) return "安装包大小不对（${fmtSize(size)} / ${fmtSize(asset.size)}），没下完整，请重新下载"
        val want = asset.sha256 ?: return null
        val got = sha256Of(f)
        return if (got == want) null else "安装包校验没通过（SHA-256 不一致），可能已损坏，请重新下载"
    }

    internal fun sha256Of(f: File): String {
        val h = Sha256Stream()
        f.inputStream().use { inp ->
            val buf = ByteArray(256 * 1024)
            while (true) { val n = inp.read(buf); if (n < 0) break; h.update(buf, 0, n) }
        }
        return Sha.hex(h.digest())
    }

    fun fmtSize(b: Long): String = when {
        b >= 1024L * 1024 -> ((b * 10 / (1024 * 1024)) / 10.0).toString() + " MB"
        b >= 1024 -> (b / 1024).toString() + " KB"
        else -> "$b B"
    }
}
