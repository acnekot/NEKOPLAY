// 三端共用的构建信息：生成 BuildMeta.kt（提交号、构建版本号、Actions 运行号、发行渠道），并读出 Version.kt 里的版本号。
// 用法：apply(from = "<仓库根>/gradle/build-meta.gradle.kts")，之后读 extra["buildMetaDir"]（File）和 extra["appVersion"]（String）
val repoRoot: File = generateSequence(projectDir) { it.parentFile }.first { File(it, "shared/src/cc/catsuki/nekoplay/Version.kt").exists() }

fun git(vararg args: String): String? = runCatching {
    providers.exec { commandLine("git", "-C", repoRoot.path, *args) }.standardOutput.asText.get().trim()
}.getOrNull()

val buildMetaDir: File = layout.buildDirectory.dir("generated/buildmeta").get().asFile.also { dir ->
    val sha = System.getenv("GITHUB_SHA") ?: git("rev-parse", "HEAD") ?: ""
    val time = git("log", "-1", "--format=%ct", sha.ifEmpty { "HEAD" })?.toLongOrNull() ?: 0L
    // 发行渠道：只有打 Microsoft Store 包时 CI 才会设 NEKOPLAY_CHANNEL=store，其余一律 direct
    val channel = System.getenv("NEKOPLAY_CHANNEL")?.takeIf { it == "store" } ?: "direct"
    // 构建版本号：<频道>.<北京日期>.<当天第几个>，发布时由 CI 定好（.github/scripts/canary.py build-number）。没有就只写今天的日期
    val today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString().replace("-", "")
    val build = System.getenv("NEKOPLAY_BUILD").orEmpty().ifEmpty { ".$today" }
    require(Regex("""\.\d{8}|(beta|nightly|canary)\.\d{8}\.\d+""").matches(build)) { "NEKOPLAY_BUILD 要写成 频道.日期.序号：$build" }
    // 更新日志里最上面有内容的那一节就是这一包的改动；NOTES_FROM 是它下面那一版。拿不到更新日志时都是空的
    val log = File(repoRoot, "CHANGELOG.md").takeIf { it.exists() }?.readText()?.replace("\r\n", "\n").orEmpty()
    val sections = log.split(Regex("(?m)^(?=## \\[)")).drop(1).map { s -> s.substringAfter("[").substringBefore("]") to s.substringAfter("\n", "") }
    val at = sections.indexOfFirst { (_, body) -> body.lineSequence().any { it.startsWith("- ") } }
    val notesFrom = if (at < 0) "" else sections.drop(at + 1).firstOrNull { (v, _) -> '-' !in v }?.first.orEmpty()
    // 只留小标题和条目。一个字符串常量放不下（上限 65535 字节），切成几段
    val notes = if (at < 0) "" else sections[at].second.lineSequence().filter { it.startsWith("#") || it.trimStart().startsWith("- ") }.joinToString("\n")
    val parts = notes.chunked(8000).joinToString(", ") { p ->
        "\"" + p.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$").replace("\n", "\\n") + "\""
    }
    val f = File(dir, "cc/catsuki/nekoplay/BuildMeta.kt"); f.parentFile.mkdirs()
    val text = "package cc.catsuki.nekoplay\n\n/** 打包时生成，不要手改 */\nobject BuildMeta {\n    const val COMMIT = \"$sha\"\n    /** 提交时间（秒） */\n" +
        "    const val COMMIT_TIME = ${time}L\n    /** 构建版本号和打包的频道，界面上用 [BuildNumber] */\n" +
        "    const val BUILD = \"${build.substringAfter(".")}\"\n    const val BUILD_KIND = \"${build.substringBefore(".")}\"\n" +
        "    const val RUN = \"${System.getenv("GITHUB_RUN_ID") ?: ""}\"\n" +
        "    /** 发行渠道：direct = 官网 / GitHub 直装，store = Microsoft Store */\n    const val CHANNEL = \"$channel\"\n" +
        "    /** 这一包的更新日志，和它是从哪一版改过来的 */\n    val NOTES: String get() = listOf<String>($parts).joinToString(\"\")\n    const val NOTES_FROM = \"$notesFrom\"\n}\n"
    if (!f.exists() || f.readText() != text) f.writeText(text)
}

// 版本号统一写在 shared/…/Version.kt
val appVersion: String = Regex("APP_VERSION = \"([^\"]+)\"").find(File(repoRoot, "shared/src/cc/catsuki/nekoplay/Version.kt").readText())!!.groupValues[1]

extra["buildMetaDir"] = buildMetaDir
extra["appVersion"] = appVersion
extra["repoRoot"] = repoRoot
