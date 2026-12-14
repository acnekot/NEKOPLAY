package cc.catsuki.nekoplay

import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 列表行右边的音质标签（本地音乐、本地下载、WebDAV）：统一写档位（标准 / 较高 / 极高 / 无损 / Hi-Res），不写 MP3、FLAC。
 * 本地文件在后台读一次文件头归档，结果记在内存里；远程文件读不到参数，只按扩展名认出无损。
 */
private val fileTiers = HashMap<String, Int>()

/** 本地文件（file:// 地址或路径）的档位标签；还没读完或读不出返回 null */
@Composable fun rememberFileQuality(src: String?, durationMs: Long): String? {
    val key = src ?: return null
    if (key.startsWith("dav:") || key.startsWith("http")) {
        val ext = key.substringBefore('?').substringAfterLast('/').substringAfterLast('.', "")
        return if (AudioQuality.isLossless(ext)) AudioQuality.name(AudioQuality.tier(ext) ?: AudioQuality.LOSSLESS) else null
    }
    val tier = produceState(fileTiers[key], key) {
        if (value != null) return@produceState
        val t = withContext(Dispatchers.IO) {
            runCatching { if (key.startsWith("file:")) File(java.net.URI(key)) else File(key) }.getOrNull()
                ?.takeIf { it.isFile }?.let { AudioQuality.probeFile(it, durationMs) }
        } ?: -1
        fileTiers[key] = t
        value = t
    }.value
    return tier?.takeIf { it >= 0 }?.let { AudioQuality.name(it) }
}
