plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

// 生成 BuildMeta.kt 并读出 shared/…/Version.kt 里的版本号（三端共用）
apply(from = "../gradle/build-meta.gradle.kts")
val buildMetaDir = extra["buildMetaDir"] as File

// 链接时发现库里有调用对不上（类被同名类顶掉、库版本不配套）就直接编译失败，
// 免得悄悄换成运行时抛 IrLinkageError。0.8.3 iPad 一启动就闪退就是这么来的（#134）
val linkCheck = "-Xpartial-linkage-loglevel=ERROR"

kotlin {
    // 真机（arm64）与 Apple Silicon 模拟器（simulatorArm64），最低 iOS 14
    iosArm64 {
        // 官方工具链默认最低 iOS 15，这里压到 14
        compilerOptions { freeCompilerArgs.add("-Xoverride-konan-properties=minVersion.ios=14.0") }
        binaries.executable {
            entryPoint = "cc.catsuki.nekoplay.main"
            baseName = "NEKOPLAY"
            freeCompilerArgs += listOf("-Xbinary=bundleId=cc.catsuki.nekoplay", "-Xoverride-konan-properties=minVersion.ios=14.0", linkCheck)
        }
        // Xcode 工程（iosApp/）用的静态框架：Swift 入口调用 MainViewController()
        binaries.framework {
            baseName = "NekoApp"
            isStatic = true
            freeCompilerArgs += listOf("-Xbinary=bundleId=cc.catsuki.nekoplay.kit", "-Xoverride-konan-properties=minVersion.ios=14.0", linkCheck)
        }
    }
    iosSimulatorArm64 {
        binaries.framework {
            baseName = "NekoApp"
            isStatic = true
            freeCompilerArgs += listOf("-Xbinary=bundleId=cc.catsuki.nekoplay.kit")
        }
    }
    sourceSets {
        val commonMain by getting {
            // 和安卓 / 桌面共用同一份界面与逻辑代码
            kotlin.srcDir("../shared/src")
            kotlin.srcDir(buildMetaDir)
            kotlin.srcDir("src/iosArm64Main/kotlin")
            dependencies {
                implementation(libs.compose.mp.runtime)
                implementation(libs.compose.mp.foundation)
                implementation(libs.compose.mp.ui)
                implementation(libs.coroutines.core)
                implementation(libs.coil.compose)
                implementation(libs.coil.network.ktor3)
                // 真的 okio（Coil 也在用）：自己不能再写同名的 okio 类，否则链接时顶掉库里的类，一启动就闪退（#134）
                implementation(libs.okio)
                implementation(libs.ktor.client.darwin)
                implementation(libs.quickjs)
            }
        }
        val iosArm64Main by getting {
            kotlin.setSrcDirs(emptyList<File>())
        }
        all { languageSettings.optIn("kotlinx.cinterop.ExperimentalForeignApi"); languageSettings.optIn("kotlinx.cinterop.BetaInteropApi") }
    }
}
