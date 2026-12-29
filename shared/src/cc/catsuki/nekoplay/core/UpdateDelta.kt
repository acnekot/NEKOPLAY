package cc.catsuki.nekoplay

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File

/**
 * 增量更新：只下有变化的部分，和本机装着的安装包拼成这次发布的完整安装包。
 * 拼出来的和发布的一个字节都不差才算数：核对官方给的 SHA-256，再看签名和本机装着的一样。
 * 没有对应本机这一版的增量包、下不到、空间不够、拼不出来、核对不上，都返回 null，由 [UpdateDownload] 接着下完整的包。
 * 增量包由打包流程生成（.github/scripts/patch.py），名字里带着旧安装包 SHA-256 的前 12 位；拼的代码见 jvm/…/UpdatePatch.kt。
 */
internal object UpdateDelta {
    /** [name] 是不是升到 [asset] 这个安装包的增量包 */
    fun fits(asset: String, name: String): Boolean = name.startsWith("$asset.from-") && name.endsWith(".patch")

    /** 从 SHA-256 是 [sha] 的旧安装包升上来用哪个 */
    fun pick(asset: Updater.Asset, sha: String): Updater.Asset? = asset.patches.firstOrNull { it.name == "${asset.name}.from-${sha.take(12)}.patch" }

    /**
     * @param have 完整的包已经下了多少：剩下的比增量包还小就接着下完整的
     * @param download 下载一个文件，成功返回 null
     * @param onBuild 下好了，开始拼
     */
    suspend fun build(
        asset: Updater.Asset, dir: File, name: String, have: Long, download: suspend (Updater.Asset, File) -> String?, onBuild: () -> Unit,
    ): File? {
        if (asset.sha256 == null || asset.patches.isEmpty()) return null
        // 名字每次不一样：取消后马上重来时，上一次的收尾不会删掉这一次的文件
        val id = System.nanoTime().toString(36)
        val patch = File(dir, "$name.$id.patch"); val work = File(dir, "$name.$id.old"); val out = File(dir, "$name.$id.new")
        var ok = false
        try {
            val base = Plat.impl.installedPackage ?: return null
            val sha = UpdateDownload.sha256Of(base)
            val p = pick(asset, sha) ?: return null
            if (asset.size > 0 && p.size >= asset.size - have) return null
            download(p, patch)?.let { throw SourceError(it, ErrCode.NETWORK) }
            val ctx = currentCoroutineContext()
            ctx.ensureActive(); onBuild()
            UpdateDownload.verify(patch, p)?.let { throw SourceError(it, ErrCode.NETWORK) }
            Plat.impl.applyUpdatePatch(base, sha, patch, out, work) { ctx.ensureActive() }
            UpdateDownload.verify(out, asset)?.let { throw SourceError(it, ErrCode.UNSUPPORTED) }
            if (!Plat.impl.signedLikeInstalled(out)) throw SourceError("拼出来的安装包签名和本机的不一样", ErrCode.UNSUPPORTED)
            ctx.ensureActive()
            ok = true
            return out
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // 内存不够（OutOfMemoryError）也一样改下完整的
            Debug.swallowed("增量更新", e)
            return null
        } finally {
            patch.delete(); work.delete()
            if (!ok) out.delete()
        }
    }
}
