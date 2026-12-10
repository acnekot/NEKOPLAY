package java.net

/** 共享代码按 JVM 的异常类型区分网络超时（PluginNet、JsErr）；iOS 上只需要这个类型存在 */
open class SocketTimeoutException(message: String? = null) : java.io.IOException(message)
