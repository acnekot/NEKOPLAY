plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// 生成 BuildMeta.kt 并读出 shared/…/Version.kt 里的版本号（三端共用）
apply(from = "../gradle/build-meta.gradle.kts")
val buildMetaDir = extra["buildMetaDir"] as File
val appVersion = extra["appVersion"] as String

android {
    namespace = "cc.catsuki.nekoplay"
    compileSdk = 37
    defaultConfig {
        applicationId = "cc.catsuki.nekoplay.native"
        minSdk = 26
        targetSdk = 36
        versionCode = appVersion.split('.').map { it.toInt() }.let { (a, b, c) -> a * 10000 + b * 100 + c }   // 0.5.0 → 500
        versionName = appVersion
    }
    // 正式签名：环境变量里有密钥库就用（GitHub Actions 从 Secrets 解出来），没有就退回 debug 签名
    val ks = System.getenv("NEKOPLAY_KEYSTORE")?.let { file(it) }?.takeIf { it.exists() }
    if (ks != null) signingConfigs.create("release") {
        storeFile = ks; storePassword = System.getenv("NEKOPLAY_KEYSTORE_PASS")
        keyAlias = System.getenv("NEKOPLAY_KEY_ALIAS"); keyPassword = System.getenv("NEKOPLAY_KEY_PASS")
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName(if (ks != null) "release" else "debug")
        }
    }
    buildFeatures { compose = true }
    // AGP 9.3 的 K2 Lint 分析器扫描 .gradle.kts 会触发 findCompiledFirSymbol 崩溃，跳过 release 构建里的 lintVital
    lint { checkReleaseBuilds = false }
    // 共用代码（界面、接口、播放队列）在 ../shared，桌面版也用同一份
    sourceSets["main"].kotlin.srcDir("../shared/src")
    sourceSets["main"].kotlin.srcDir("../jvm/src")   // 用到 iOS 没有的 JVM 类，只有安卓和桌面共用
    sourceSets["main"].kotlin.srcDir(buildMetaDir)
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    splits { abi { isEnable = true; reset(); include("arm64-v8a", "armeabi-v7a"); isUniversalApk = false } }
}
dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.session)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.coil.gif)
    implementation(libs.okhttp)
    implementation(libs.zxing.core)
    implementation(libs.quickjs)
    implementation(libs.coroutines.android)
}
