// 三端共用的构建信息：生成 BuildMeta.kt（提交号、Actions 运行号、发行渠道），并读出 Version.kt 里的版本号。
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
    val f = File(dir, "cc/catsuki/nekoplay/BuildMeta.kt"); f.parentFile.mkdirs()
    val text = "package cc.catsuki.nekoplay\n\n/** 打包时生成，不要手改 */\nobject BuildMeta {\n    const val COMMIT = \"$sha\"\n    /** 提交时间（秒） */\n" +
        "    const val COMMIT_TIME = ${time}L\n    const val RUN = \"${System.getenv("GITHUB_RUN_ID") ?: ""}\"\n" +
        "    /** 发行渠道：direct = 官网 / GitHub 直装，store = Microsoft Store */\n    const val CHANNEL = \"$channel\"\n}\n"
    if (!f.exists() || f.readText() != text) f.writeText(text)
}

// 版本号统一写在 shared/…/Version.kt
val appVersion: String = Regex("APP_VERSION = \"([^\"]+)\"").find(File(repoRoot, "shared/src/cc/catsuki/nekoplay/Version.kt").readText())!!.groupValues[1]

extra["buildMetaDir"] = buildMetaDir
extra["appVersion"] = appVersion
extra["repoRoot"] = repoRoot
