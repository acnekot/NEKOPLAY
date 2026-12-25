import org.gradle.api.tasks.testing.TestDescriptor
import org.gradle.api.tasks.testing.TestListener
import org.gradle.api.tasks.testing.TestResult
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.util.concurrent.ConcurrentHashMap

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.ktlint)
}

// 生成 BuildMeta.kt 并读出 shared/…/Version.kt 里的版本号（三端共用）
apply(from = "../gradle/build-meta.gradle.kts")
val buildMetaDir = extra["buildMetaDir"] as File
val appVersion = extra["appVersion"] as String

kotlin {
    jvmToolchain(21)
    // 和安卓版共用同一份代码
    sourceSets["main"].kotlin.srcDir("../shared/src")
    sourceSets["main"].kotlin.srcDir(buildMetaDir)
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(libs.compose.mp.foundation)
    implementation(libs.compose.mp.ui)
    implementation(libs.compose.mp.runtime)
    implementation(libs.coroutines.swing)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.okhttp)
    implementation(libs.orgjson)
    implementation(libs.zxing.core)
    implementation(libs.jna)
    implementation(libs.quickjs)
    testImplementation(kotlin("test"))
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.coroutines.test)
    // 属性测试：随机生成输入并自动缩小反例（只用于测试，不进安装包）
    testImplementation(libs.kotest.property)
    // Compose 界面测试（runComposeUiTest：模拟触屏 / 鼠标点击，只用于测试）
    testImplementation(libs.compose.mp.ui.test)
    // 内嵌网页：Windows 用系统 WebView2；Linux 用 JavaFX WebView；macOS 不打包 JavaFX（避开与 Skiko Metal 冲突且省 42MB）
    val os = System.getProperty("os.name").lowercase()
    val arm = System.getProperty("os.arch") in listOf("aarch64", "arm64")
    val fx = if ("linux" in os) (if (arm) "linux-aarch64" else "linux") else null
    val fxVer = libs.versions.javafx.get()
    for (m in listOf("base", "graphics", "controls", "media", "web", "swing")) {
        if (fx != null) implementation("org.openjfx:javafx-$m:$fxVer:$fx")
        else compileOnly("org.openjfx:javafx-$m:$fxVer:win")   // Windows / macOS 只用于编译，不打进安装包
    }
}

// Windows 安装包和 macOS 要求主版本号 ≥ 1：这两个平台用 1.次版本.修订（0.5.0 → 1.5.0），程序里显示的仍是真实版本号
val installerVersion = appVersion.split('.').let { (_, b, c) -> "1.$b.$c" }
compose.desktop {
    application {
        mainClass = "cc.catsuki.nekoplay.MainKt"
        // 全桌面端统一低停顿 G1GC + 禁止 AWT 擦白底 + Skiko 三缓冲与 64MB 纹理缓存，彻底消除 Windows 拖窗闪白与 GC 掉帧
        val mac = System.getProperty("os.name").lowercase().contains("mac")
        jvmArgs += listOf(
            "-Xms48m", "-Xmx384m",
            "-XX:+UseG1GC", "-XX:MaxGCPauseMillis=10",
            "-XX:ReservedCodeCacheSize=64m", "-XX:MaxMetaspaceSize=128m",
            "-Dsun.awt.noerasebackground=true",
            "-Djna.encoding=UTF-8",
            "-Dskiko.vsync.enabled=true", "-Dskiko.buffering=TRIPLE",
            "-Dskiko.gpu.resourceCacheLimit=67108864",
        ) + if (mac) {
            listOf(
                "-Dskiko.rendering.macos.waitForPreviousFrameVsyncOnRedrawImmediately=false",
                // MacObjC.nsWindow 从 AWT 的 peer 里读 NSWindow 指针（桌面歌词点击穿透、拖窗口等要用）
                "--add-opens=java.desktop/java.awt=ALL-UNNAMED",
                "--add-opens=java.desktop/sun.lwawt=ALL-UNNAMED",
                "--add-opens=java.desktop/sun.lwawt.macosx=ALL-UNNAMED",
            )
        } else emptyList()
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe, TargetFormat.Dmg, TargetFormat.Deb) // AppImage 和 dmg 共用输出目录会冲突；免安装版另外打 zip
            packageName = "NEKOPLAY"
            packageVersion = appVersion
            description = "NEKOPLAY music player" // 安装包元数据用英文：WiX 默认代码页处理不了中文
            vendor = "acnekot"
            modules("jdk.unsupported", "jdk.management", "jdk.jsobject", "jdk.xml.dom", "jdk.charsets") // jdk.management：性能浮窗读 CPU；jdk.charsets：CD-Text 的 GBK / Shift-JIS
            // 播放内核 libmpv：打包时放进 resources/<系统>/（由 GitHub Actions 下载），装好就能直接播放
            appResourcesRootDir.set(project.layout.projectDirectory.dir("resources"))
            windows {
                packageVersion = installerVersion
                menu = true
                menuGroup = "NEKOPLAY"
                shortcut = true
                dirChooser = true
                perUserInstall = true
                upgradeUuid = "8f2a6c3e-5b1d-4e7a-9c40-3d2f1a6b7e91"
                iconFile.set(project.file("icons/icon.ico"))
            }
            macOS {
                packageVersion = installerVersion
                dmgPackageVersion = installerVersion
                bundleID = "cc.catsuki.nekoplay"
                iconFile.set(project.file("icons/icon.icns"))
                // 听歌识曲要用麦克风（#34）：没有这项说明，macOS 不弹授权、只录到静音
                // macOS 15 起连局域网设备（DLNA 搜设备、控制音箱）要「本地网络」授权，没有这项说明时授权框不写用途
                infoPlist {
                    extraKeysRawXml = "<key>NSMicrophoneUsageDescription</key><string>听歌识曲时录一段声音，识别是哪首歌</string>" +
                        "<key>NSLocalNetworkUsageDescription</key><string>搜索并控制局域网里的 DLNA 音箱、电视，把歌投过去播放</string>"
                }
            }
            linux { iconFile.set(project.file("icons/icon.png")) }
        }
    }
}

// 代码风格：ktlint 按 ../.editorconfig 的规则检查桌面壳、单测和 ../shared/src（本地可跑 ./gradlew ktlintCheck / ktlintFormat）
ktlint {
    version.set(libs.versions.ktlintCli)
    verbose.set(true)
    filter { exclude { it.file.path.replace('\\', '/').contains("/build/") } }
}

// 架构守门测试：校验单向分层（界面层以外的共享文件禁止依赖 ui）与单文件行数上限（≤ 400）
val ARCH_MAX_COL = 200
val archBaselineFile = rootDir.parentFile.resolve("shared/arch-baseline.txt")
val archCjkText = Regex("""\bT\("[^"]*[\u4e00-\u9fff]""")
/** 每个 shared 文件：[超长行数, 未翻译 T("中文") 数] */
fun archStyleCounts(root: File): Map<String, List<Int>> = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.associate { f ->
    val lines = f.readLines()
    f.relativeTo(root).invariantSeparatorsPath to listOf(lines.count { it.length > ARCH_MAX_COL }, lines.sumOf { l -> archCjkText.findAll(l).count() })
}.filterValues { it[0] > 0 || it[1] > 0 }.toSortedMap()

tasks.register("archBaseline") {
    group = "verification"
    description = "Rewrite shared/arch-baseline.txt with the current long-line / untranslated-text counts."
    doLast {
        val root = rootDir.parentFile.resolve("shared/src/cc/catsuki/nekoplay")
        val c = archStyleCounts(root)
        archBaselineFile.writeText("# archCheck 规范基线：文件=超长行(>$ARCH_MAX_COL 字符)数,未翻译 T(\"中文\")数 —— 只允许减少，改善后运行 ./gradlew archBaseline 更新\n" +
            c.entries.joinToString("\n") { "${it.key}=${it.value[0]},${it.value[1]}" } + "\n")
        println("archBaseline: ${c.size} files, ${c.values.sumOf { it[0] }} long lines, ${c.values.sumOf { it[1] }} untranslated literals")
    }
}

tasks.register("archCheck") {
    group = "verification"
    description = "Verify layer boundaries (no reverse UI deps in core/data/player) and warn on shared files over 400 lines."
    doLast {
        val sharedRoot = rootDir.parentFile.resolve("shared/src/cc/catsuki/nekoplay")
        val errors = mutableListOf<String>()
        // 纯翻译词典文件（I18n*Dict.kt）豁免 400 行上限，避免为了凑行数硬拆导致后合并词条覆盖前面译文
        sharedRoot.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { f ->
            if (f.name.startsWith("I18n") && f.name.endsWith("Dict.kt")) return@forEach
            val lines = f.readLines()
            if (lines.size > 400) logger.warn("${f.relativeTo(sharedRoot)}: ${lines.size} lines (> 400)")
        }
        // 分层守门默认检查全部共享文件：新文件不用登记就自动受检。只有界面层（ui/、skin/ 和下面登记的界面文件）可以依赖界面
        val uiDirs = listOf("ui/", "skin/")
        val uiFiles = setOf(
            "Bg.kt", "DeskLyric.kt", "DeskLyricHit.kt", "EngineScrub.kt", "Fm.kt", "HomeCards.kt", "HomeLayout.kt",
            "LyricCard.kt", "LyricClock.kt", "LyricOffset.kt", "Monet.kt", "Plat.kt", "PlayerLayout.kt", "PluginUi.kt",
            "Root.kt", "Tuning.kt", "Wide.kt",
            "meters/MeterMobile.kt", "meters/MeterSpectrum.kt", "meters/MeterTimeViews.kt", "meters/MeterViews.kt",
        )
        val sharedFiles = sharedRoot.walkTopDown().filter { it.isFile && it.extension == "kt" }.map { it.relativeTo(sharedRoot).invariantSeparatorsPath }.toList()
        uiFiles.filter { it !in sharedFiles }.forEach { errors += "archCheck: uiFiles lists missing file $it; remove it from desktop/build.gradle.kts" }
        val nonUiFiles = sharedFiles.filter { f -> f !in uiFiles && uiDirs.none { f.startsWith(it) } }
        val uiSymRegex = Regex("""\b(UiPref|ThemePref|Look|Monet|LocalNav|SheetSpec|SheetItem|SwitchRow|NavRow|SetLine)\b""")
        // 剥离注释与字符串字面量后再检查 UI 符号，线性扫描避免正则回溯栈溢出
        fun stripCommentsAndStrings(src: String): String {
            val sb = StringBuilder(src.length)
            var i = 0
            while (i < src.length) {
                val ch = src[i]
                val nx = if (i + 1 < src.length) src[i + 1] else '\u0000'
                when {
                    ch == '/' && nx == '/' -> {
                        while (i < src.length && src[i] != '\n') i++
                        sb.append(' ')
                    }
                    ch == '/' && nx == '*' -> {
                        i += 2
                        while (i + 1 < src.length && !(src[i] == '*' && src[i + 1] == '/')) {
                            if (src[i] == '\n') sb.append('\n')
                            i++
                        }
                        i = (i + 2).coerceAtMost(src.length)
                        sb.append(' ')
                    }
                    ch == '"' && i + 2 < src.length && src[i + 1] == '"' && src[i + 2] == '"' -> {
                        i += 3
                        while (i + 2 < src.length && !(src[i] == '"' && src[i + 1] == '"' && src[i + 2] == '"')) {
                            if (src[i] == '\n') sb.append('\n')
                            i++
                        }
                        i = (i + 3).coerceAtMost(src.length)
                        sb.append(' ')
                    }
                    ch == '"' -> {
                        i++
                        while (i < src.length && src[i] != '"') { i += if (src[i] == '\\') 2 else 1 }
                        if (i < src.length) i++
                        sb.append(' ')
                    }
                    else -> { sb.append(ch); i++ }
                }
            }
            return sb.toString()
        }
        for (name in nonUiFiles) {
            val f = sharedRoot.resolve(name)
            val text = f.readText()
            text.lines().forEachIndexed { idx, line ->
                if (line.startsWith("import cc.catsuki.nekoplay.ui.") ||
                    line.startsWith("import androidx.compose.ui.") ||
                    line.startsWith("import androidx.compose.foundation.") ||
                    line.startsWith("import androidx.compose.material")) {
                    errors += "$name:${idx + 1} forbidden UI import: $line"
                }
            }
            val codeOnly = stripCommentsAndStrings(text)
            if ("@Composable" in codeOnly) errors += "$name contains @Composable"
            uiSymRegex.findAll(codeOnly).map { it.value }.distinct().forEach { sym ->
                errors += "$name references UI symbol '$sym'"
            }
        }
        // 核心单例单向依赖守门：Engine -> Store -> SourceApi -> Plugins
        val coreOrder = "Engine -> Store -> SourceApi -> Plugins"
        val coreForbidden = mapOf(
            "Plugins.kt" to listOf("SourceApi", "Store", "Engine"),
            "SourceApi.kt" to listOf("Store", "Engine"),
            "Store.kt" to listOf("Engine"),
        )
        for ((file, forbidden) in coreForbidden) {
            val f = sharedRoot.resolve(file)
            if (!f.exists()) {
                errors += "archCheck: missing core file $file"
                continue
            }
            val symRegex = Regex("""\b(${forbidden.joinToString("|")})\b""")
            stripCommentsAndStrings(f.readText()).lines().forEachIndexed { idx, line ->
                symRegex.findAll(line).map { it.value }.distinct().forEach { sym ->
                    errors += "$file:${idx + 1} forbidden core reference '$sym' (expected direction: $coreOrder)"
                }
            }
        }
        // 代码规范棘轮：超长行（> 200 字符）与 T("中文") 未走 tr() 的数量，每个文件不得超过基线；存量只减不增
        val baseline = archBaselineFile.takeIf { it.exists() }?.readLines()?.filter { "=" in it && !it.startsWith("#") }
            ?.associate { l -> l.substringBefore('=') to l.substringAfter('=').split(',').map { it.trim().toInt() } } ?: emptyMap()
        val now = archStyleCounts(sharedRoot)
        var shrunk = 0
        now.forEach { (file, cnt) ->
            val base = baseline[file] ?: listOf(0, 0)
            if (cnt[0] > base[0]) errors += "$file: ${cnt[0]} lines > $ARCH_MAX_COL chars (baseline ${base[0]}); wrap new long lines"
            if (cnt[1] > base[1]) errors += "$file: ${cnt[1]} untranslated T(\"中文\") literals (baseline ${base[1]}); wrap new text with tr()"
            if (cnt[0] < base[0] || cnt[1] < base[1]) shrunk++
        }
        if (shrunk > 0) println("archCheck: $shrunk file(s) improved below baseline — run ./gradlew archBaseline to lock in the gains.")
        if (errors.isNotEmpty()) {
            throw GradleException("Architecture check failed (${errors.size} violations):\n" + errors.joinToString("\n") { "  - $it" })
        }
        println("archCheck PASSED: ${nonUiFiles.size} non-UI files free of UI deps, style counts within baseline.")
    }
}

// 单元测试：用临时目录作为 user.home，避免影响本机 NEKOPLAY 数据
tasks.test {
    useJUnitPlatform()
    val home = layout.buildDirectory.dir("test-home").get().asFile
    // 顺手建好 Music 目录：LocalMusicPage 渲染且本地列表为空时会扫 user.home/Music，避免分片后抛出未捕获异常
    doFirst { home.deleteRecursively(); File(home, "Music").mkdirs() }
    systemProperty("user.home", home.absolutePath)
    systemProperty("nekoplay.repo", rootDir.parentFile.absolutePath)
    // 和正式运行一样关掉 Compose 自带的滚轮动画（SmoothWheel 接管）。它只在第一次滚动时读一次，得在启动参数里给
    systemProperty("compose.scrolling.smooth.enabled", "false")
    // PluginRepoTest 读的官方插件目录：目录或里面的插件变了要重跑，不能当成 up-to-date
    val pluginsDir = System.getenv("NEKOPLAY_PLUGINS_DIR").orEmpty()
    inputs.property("pluginsDir", pluginsDir)
    if (pluginsDir.isNotEmpty()) inputs.files(fileTree(pluginsDir) { include("*.js", "index.json") }).withPropertyName("plugins")
    // CI 并行分片（-PtestShard=1/3）：按测试类名（去 $ 内部类后缀）哈希稳定分组，各平台结果一致
    val shardSpec = providers.gradleProperty("testShard").orNull
    inputs.property("testShard", shardSpec.orEmpty())
    if (shardSpec != null) {
        val parts = shardSpec.split('/')
        val shardIndex = parts.getOrNull(0)?.toIntOrNull()
        val shardTotal = parts.getOrNull(1)?.toIntOrNull()
        if (parts.size != 2 || shardIndex == null || shardTotal == null || shardTotal < 1 || shardIndex !in 1..shardTotal) {
            throw GradleException("Invalid -PtestShard='$shardSpec': expected '<index>/<total>' with 1 <= index <= total (e.g. 1/3)")
        }
        val target = shardIndex - 1
        // 实测 Linux 第 3 片集中了 FmPageTest / WidePlayerTest / LyricFarBlurTest / PlayerExitTest 等重测试，
        // 3 分片时把几条重测试均衡挪到较轻的片，压低最慢片耗时并保持跨平台确定性
        val shardOverrides = if (shardTotal == 3) {
            mapOf(
                "WidePlayerTest" to 1,
                "LyricFarBlurTest" to 1,
                "MeterSpectrumTest" to 1,
                "PlayerExitTest" to 0,
            )
        } else {
            emptyMap()
        }
        exclude { details ->
            if (details.isDirectory || !details.name.endsWith(".class")) return@exclude false
            val cls = details.name.removeSuffix(".class").substringBefore('$')
            val bucket = shardOverrides[cls] ?: Math.floorMod(cls.hashCode(), shardTotal)
            bucket != target
        }
    }
    val classDurations = ConcurrentHashMap<String, Long>()
    addTestOutputListener { desc, ev ->
        if (desc.className?.endsWith(".PluginRepoTest") == true) print(ev.message)
    }
    addTestListener(
        object : TestListener {
            override fun beforeSuite(suite: TestDescriptor) {}
            override fun beforeTest(testDescriptor: TestDescriptor) {}
            override fun afterTest(testDescriptor: TestDescriptor, result: TestResult) {}
            override fun afterSuite(suite: TestDescriptor, result: TestResult) {
                val cls = suite.className
                if (cls != null && suite.parent != null) {
                    classDurations[cls.substringAfterLast('.')] = result.endTime - result.startTime
                }
                if (suite.parent == null) {
                    val tag = shardSpec ?: "all"
                    println(
                        "testShard=$tag summary: ${classDurations.size} classes, " +
                            "${result.testCount} tests (${result.successfulTestCount} passed, " +
                            "${result.failedTestCount} failed, ${result.skippedTestCount} skipped)",
                    )
                    val top = classDurations.entries.sortedByDescending { it.value }.take(10)
                    if (top.isNotEmpty()) {
                        println("testShard=$tag slowest 10 classes:")
                        top.forEach { (name, ms) -> println("  ${"%.2f".format(ms / 1000.0)}s  $name") }
                    }
                }
            }
        },
    )
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
