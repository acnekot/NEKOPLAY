package cc.catsuki.nekoplay

/**
 * 构建版本号：<北京日期>.<当天第几个>，对外的版本号仍是 [APP_VERSION]，这个平时不露面，查问题时用来对上是哪天的哪一份包。
 * 打包前由 .github/scripts/canary.py build-number 定好，各平台一样；Canary 和 Nightly 的跟发布页标签里的编号一致。
 * 三个频道各数各的，所以总是和频道一起写
 */
object BuildNumber {
    /** 界面和诊断信息里的写法，如「20261228.3 · Canary」；自己编译的只有日期 */
    val text: String get() = text(BuildMeta.BUILD, BuildMeta.BUILD_KIND, BuildMeta.RUN.isNotEmpty())

    internal fun text(build: String, kind: String, ci: Boolean): String = build + " · " + when (kind) {
        "beta" -> UpdChannel.STABLE.label
        "nightly" -> UpdChannel.BETA.label
        "canary" -> UpdChannel.CANARY.label
        else -> tr(if (ci) "未发布" else "本地构建")
    }

    /** 崩溃记录里的写法，如 canary.20261228.3：崩溃时不能去读语言设置 */
    val raw: String get() = BuildMeta.BUILD_KIND.ifEmpty { "local" } + "." + BuildMeta.BUILD
}
