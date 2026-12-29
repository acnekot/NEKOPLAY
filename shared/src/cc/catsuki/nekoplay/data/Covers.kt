package cc.catsuki.nekoplay

import coil3.disk.DiskCache
import coil3.intercept.Interceptor
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageResult
import coil3.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.Path.Companion.toPath
import java.io.File

/**
 * 图片缓存（封面、头像、主页图）：三个平台共用的大小、位置，和断网时的退路。
 * 播放页的高清封面和列表里的小图是同一张图的不同尺寸，各存各的，都在这一份缓存里，满了先删最久没看过的。
 */
object Covers {
    /** 数据缓存一共留多少 */
    const val TOTAL = 2L shl 30
    /** 其中歌曲缓存的上限（安卓、iOS；电脑版不缓存歌曲）。这个数一直没变过，改小会删掉用户已经缓存的歌 */
    const val SONGS = 1L shl 30
    /** 动态封面 80 MB、资料 32 MB、歌单曲目 32 MB，凑个整 */
    private const val OTHERS = 160L shl 20

    fun limit(songs: Boolean): Long = TOTAL - OTHERS - if (songs) SONGS else 0L

    @kotlin.concurrent.Volatile internal var disk: DiskCache? = null

    /** 各平台建图片加载器时用；[songs]：这个平台有没有歌曲缓存 */
    fun diskCache(dir: File, songs: Boolean): DiskCache =
        DiskCache.Builder().directory(dir.absolutePath.toPath()).maxSizeBytes(limit(songs)).build().also { disk = it }

    private fun has(d: DiskCache, url: String): Boolean = runCatching { d.openSnapshot(url)?.close() != null }.getOrDefault(false)

    /** 这张图存过的别的尺寸，挑最大的 */
    internal fun otherSize(url: String): String? = disk?.let { d -> MediaHeaders.otherSizes(url).firstOrNull { has(d, it) } }

    private fun stored(url: String): ByteArray? = runCatching {
        val d = disk ?: return null
        val s = d.openSnapshot(url) ?: return null
        try { d.fileSystem.read(s.data) { readByteArray() } } finally { s.close() }
    }.getOrNull()?.takeIf { it.isNotEmpty() }

    /** 取图片内容（取色、模糊用，会堵住当前线程）：缓存里有就不联网；联网没拿到再看有没有存过别的尺寸 */
    fun bytes(url: String, px: Int): ByteArray? {
        val u = MediaHeaders.resize(url, px)
        stored(u)?.let { return it }
        val got = runCatching {
            val req = okhttp3.Request.Builder().url(u).apply { MediaHeaders.forUrl(u).forEach { (k, v) -> header(k, v) } }.build()
            SourceApi.http.newCall(req).execute().use { if (it.isSuccessful) it.body?.bytes() else null }
        }.getOrNull()
        return got ?: otherSize(u)?.let(::stored)
    }

    /** 图片没下下来（断网、网差）时，拿存过的别的尺寸顶上，不留空白 */
    val fallback = Interceptor { chain ->
        val r = chain.proceed()
        val url = chain.request.data as? String
        if (r !is ErrorResult || url == null) r
        else withContext(Dispatchers.IO) { otherSize(url) }?.let { alt -> again(chain, alt) } ?: r
    }

    private suspend fun again(chain: Interceptor.Chain, url: String): ImageResult? =
        chain.withRequest(chain.request.newBuilder().data(url).networkCachePolicy(CachePolicy.DISABLED).build()).proceed() as? SuccessResult
}
