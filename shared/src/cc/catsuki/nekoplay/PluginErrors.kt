package cc.catsuki.nekoplay

import com.dokar.quickjs.binding.ObjectBindingScope
import kotlinx.coroutines.CancellationException

/**
 * 插件拿到的错误码（e.code）。文字照旧给人看，插件按错误码分支处理，换了界面语言也不受影响。
 * 只增不减；文档见 docs/plugin-api.md「错误码」。
 */
object ErrCode {
    const val PERMISSION = "permission_denied"
    const val UNSUPPORTED = "unsupported"
    const val INVALID = "invalid_argument"
    const val NOT_FOUND = "not_found"
    const val LIMIT = "limit_exceeded"
    const val NETWORK = "network"
    const val NOT_PAIRED = "not_paired"
    const val LOGIN = "login_required"
    const val BUSY = "busy"
    const val FAILED = "failed"
    const val INTERNAL = "internal"
    const val ABORTED = "aborted"
    const val TIMEOUT = "timeout"
    val ALL = listOf(PERMISSION, UNSUPPORTED, INVALID, NOT_FOUND, LIMIT, NETWORK, NOT_PAIRED, LOGIN, BUSY, FAILED, INTERNAL, ABORTED, TIMEOUT)
}

/** 交给脚本的错误：文字前面带上错误码，JS 那层的 __fixErr 拆出来放到 e.code（本体自己显示的报错文字不受影响） */
internal object JsErr {
    private const val MARK = '\u0001'
    fun code(e: Throwable): String = when (e) {
        is SourceError -> e.code
        is kotlinx.coroutines.TimeoutCancellationException, is java.net.SocketTimeoutException -> ErrCode.TIMEOUT
        is java.io.IOException -> ErrCode.NETWORK
        else -> ErrCode.INTERNAL
    }
    fun mark(e: Throwable): String = "$MARK${code(e)}$MARK${e.message ?: e.toString()}"
}

internal class PluginFacingError(marked: String) : Exception(marked)

/** 代替 DSL 的 function：宿主函数里抛出的错误都带上错误码再交给脚本 */
internal fun ObjectBindingScope.fn(name: String, block: (Array<Any?>) -> Any?) = function<Any?>(name) { args ->
    try { block(args) } catch (e: CancellationException) { throw e } catch (e: PluginFacingError) { throw e } catch (e: Exception) { throw PluginFacingError(JsErr.mark(e)) }
}
