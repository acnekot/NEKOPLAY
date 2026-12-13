pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
// 依赖和插件版本写在 gradle/libs.versions.toml（根目录自动读取，桌面 / iOS 也引用同一份）
dependencyResolutionManagement { repositories { google(); mavenCentral() } }
rootProject.name = "nekoplay-native"
include(":app")
