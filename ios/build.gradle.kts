plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

// 构建信息（提交号、Actions 运行号）：三端共用 ../gradle/build-meta.gradle.kts
apply(from = "../gradle/build-meta.gradle.kts")
val buildMetaDir = extra["buildMetaDir"] as File

kotlin {
    // 真机（arm64）与 Apple Silicon 模拟器（simulatorArm64），最低 iOS 14
    iosArm64 {
        // 官方工具链默认最低 iOS 15，这里压到 14
        compilerOptions { freeCompilerArgs.add("-Xoverride-konan-properties=minVersion.ios=14.0") }
        binaries.executable {
            entryPoint = "cc.catsuki.nekoplay.main"
            baseName = "NEKOPLAY"
            freeCompilerArgs += listOf("-Xbinary=bundleId=cc.catsuki.nekoplay", "-Xoverride-konan-properties=minVersion.ios=14.0")
        }
        // Xcode 工程（iosApp/）用的静态框架：Swift 入口调用 MainViewController()
        binaries.framework {
            baseName = "NekoApp"
            isStatic = true
            freeCompilerArgs += listOf("-Xbinary=bundleId=cc.catsuki.nekoplay.kit", "-Xoverride-konan-properties=minVersion.ios=14.0")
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
