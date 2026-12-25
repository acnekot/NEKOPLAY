package cc.catsuki.nekoplay

import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** 共用 HTTP 客户端：超时统一维护，避免底层模块（如 Plugins）反向依赖 SourceApi。 */
object Http {
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()
}
