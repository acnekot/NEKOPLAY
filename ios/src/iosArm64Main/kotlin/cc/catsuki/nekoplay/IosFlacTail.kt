@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package cc.catsuki.nekoplay

import kotlinx.cinterop.*
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.AVFoundation.*
import platform.Foundation.*
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_queue_create
import platform.posix.pread
import kotlin.coroutines.resume

/** 一次最多给播放器这么多 */
private const val CHUNK = 1L shl 20

/** 一首歌的字节从哪读：在线地址（带上请求头分段要），或者本地文件 */
internal class RangeSource(private val url: NSURL, private val headers: Map<Any?, Any?> = emptyMap<Any?, Any?>()) : FlacTail.Reader {
    val local = url.fileURL

    fun request(from: Long, to: Long): NSMutableURLRequest = NSMutableURLRequest.requestWithURL(url).also { q ->
        headers.forEach { (k, v) -> q.setValue(v as String, forHTTPHeaderField = k as String) }
        q.setValue("bytes=$from-$to", forHTTPHeaderField = "Range")
        // 系统的网址缓存会把同一个地址的分段混在一起
        q.setCachePolicy(NSURLRequestReloadIgnoringLocalCacheData)
    }

    /** 一直开着：放到一半缓存被清掉，已经打开的还能读完 */
    private val handle = if (local) url.path?.let { NSFileHandle.fileHandleForReadingAtPath(it) } else null
    private val size = handle?.seekToEndOfFile()?.toLong() ?: 0L

    /** 读本地文件的一段。pread 不动文件指针，找落点和播放器同时读也不会串 */
    fun file(from: Long, len: Int): ByteArray? {
        val fd = handle?.fileDescriptor ?: return null
        val out = ByteArray(len)
        val n = out.usePinned { pread(fd, it.addressOf(0), len.toULong(), from) }
        return if (n <= 0) null else out.copyOf(n.toInt())
    }

    override suspend fun read(from: Long, len: Int): FlacTail.Part? = if (local) file(from, len)?.let { FlacTail.Part(it, size) } else fetch(from, len)

    private suspend fun fetch(from: Long, len: Int): FlacTail.Part? = suspendCancellableCoroutine { c: CancellableContinuation<FlacTail.Part?> ->
        val task = NSURLSession.sharedSession.dataTaskWithRequest(request(from, from + len - 1)) { data, resp, _ ->
            val http = resp as? NSHTTPURLResponse
            // Content-Range: bytes 0-65535/25593070
            val size = http?.valueForHTTPHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
            val part = if (http?.statusCode?.toInt() == 206 && data != null && size != null) FlacTail.Part(data.toBytes(), size) else null
            NSOperationQueue.mainQueue.addOperationWithBlock { if (c.isActive) c.resume(part) }
        }
        c.invokeOnCancellation { task.cancel() }
        task.resume()
    }

    private fun NSData.toBytes(): ByteArray = if (length == 0uL) ByteArray(0) else bytes!!.readBytes(length.toInt())
}

/**
 * 给系统播放器一份从 [spot] 那一帧开始的 flac（#360）：自己拼的文件头，后面接原文件那一帧到结尾，边要边读。
 * 播放器不会替它续命（代理是弱引用），用的人要一直留着，不用了调 [close]。
 */
internal class IosFlacTail(private val src: RangeSource, private val spot: FlacTail.Spot) :
    NSObject(), AVAssetResourceLoaderDelegateProtocol, NSURLSessionDataDelegateProtocol {
    private val head = spot.prefix
    private val total = head.size + spot.head.size - spot.offset
    /** 播放器的请求和网络回调都在这一条队列上，[jobs] 和 [closed] 只在这里碰 */
    private val queue = dispatch_queue_create("cc.catsuki.nekoplay.flactail", null)
    private val jobs = HashMap<ULong, AVAssetResourceLoadingRequest>()
    private var closed = false
    private val session = NSURLSession.sessionWithConfiguration(NSURLSessionConfiguration.defaultSessionConfiguration, this, NSOperationQueue().also { it.underlyingQueue = queue })

    val asset: AVURLAsset = AVURLAsset(uRL = NSURL.URLWithString("nekotail://song/tail.flac")!!, options = null).also { it.resourceLoader.setDelegate(this, queue) }

    /** 会话作废后再用它发请求会直接闪退，所以和播放器的请求排同一条队，作废后一律不接 */
    fun close() = dispatch_async(queue) { closed = true; session.invalidateAndCancel() }

    @ObjCSignatureOverride
    override fun resourceLoader(resourceLoader: AVAssetResourceLoader, shouldWaitForLoadingOfRequestedResource: AVAssetResourceLoadingRequest): Boolean {
        if (closed) return false
        val r = shouldWaitForLoadingOfRequestedResource
        r.contentInformationRequest?.let { it.contentType = "org.xiph.flac"; it.byteRangeAccessSupported = true; it.contentLength = total }
        val d = r.dataRequest
        if (d == null) { r.finishLoading(); return true }
        val from = d.requestedOffset
        // 给完一段就收尾，播放器还要的话会接着来要；整首一口气塞过去会全占在内存里
        val want = if (d.requestsAllDataToEndOfResource) total - from else d.requestedLength.toLong()
        val to = minOf(total, from + minOf(want, CHUNK))
        if (from < head.size) d.respondWithData(head.copyOfRange(from.toInt(), minOf(head.size.toLong(), to).toInt()).data())
        if (to <= head.size) { r.finishLoading(); return true }
        val a = spot.offset + maxOf(0L, from - head.size)
        if (src.local) {
            val data = src.file(a, (spot.offset + to - head.size - a).toInt())
            if (data != null) { d.respondWithData(data.data()); r.finishLoading() } else r.finishLoadingWithError(NSError.errorWithDomain(NSURLErrorDomain, NSURLErrorFileDoesNotExist, null))
            return true
        }
        val task = session.dataTaskWithRequest(src.request(a, spot.offset + to - head.size - 1))
        jobs[task.taskIdentifier] = r
        task.resume()
        return true
    }

    @ObjCSignatureOverride
    override fun resourceLoader(resourceLoader: AVAssetResourceLoader, didCancelLoadingRequest: AVAssetResourceLoadingRequest) {
        val id = jobs.entries.firstOrNull { it.value == didCancelLoadingRequest }?.key ?: return
        jobs.remove(id)
        session.getAllTasksWithCompletionHandler { all -> all?.forEach { t -> (t as? NSURLSessionTask)?.takeIf { it.taskIdentifier == id }?.cancel() } }
    }

    override fun URLSession(session: NSURLSession, dataTask: NSURLSessionDataTask, didReceiveResponse: NSURLResponse, completionHandler: (NSURLSessionResponseDisposition) -> Unit) {
        // 不是分段的回答（链接过期、服务器改了主意）：数据对不上，不能塞给播放器
        if ((didReceiveResponse as? NSHTTPURLResponse)?.statusCode?.toInt() == 206) completionHandler(NSURLSessionResponseAllow)
        else {
            jobs.remove(dataTask.taskIdentifier)?.finishLoadingWithError(NSError.errorWithDomain(NSURLErrorDomain, NSURLErrorBadServerResponse, null))
            completionHandler(NSURLSessionResponseCancel)
        }
    }

    override fun URLSession(session: NSURLSession, dataTask: NSURLSessionDataTask, didReceiveData: NSData) {
        jobs[dataTask.taskIdentifier]?.dataRequest?.respondWithData(didReceiveData)
    }

    override fun URLSession(session: NSURLSession, task: NSURLSessionTask, didCompleteWithError: NSError?) {
        val r = jobs.remove(task.taskIdentifier) ?: return
        if (didCompleteWithError != null) r.finishLoadingWithError(didCompleteWithError) else r.finishLoading()
    }

    private fun ByteArray.data(): NSData = usePinned { NSData.dataWithBytes(it.addressOf(0), size.toULong()) }
}
