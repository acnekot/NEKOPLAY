package cc.catsuki.nekoplay

/**
 * 版本号只在这里改：安卓 / 桌面 / iOS 的打包脚本都从这一行读。
 * 0.1 Tauri 网页版 → 0.2 Flutter / 原生试验 → 0.3 Compose 原生版 → 0.4 QQ 音乐、酷狗 → 0.5 插件系统 → 0.7 插件接口 v3（冻结）与皮肤工坊 → 0.8 听歌识曲与插件底座接口
 */
const val APP_VERSION = "0.8.6"

/** 1.0 之前的版本都是 Alpha：只看主版本号，和更新通道无关，1.0.0 的预发布不算；认不出的版本号也不算 */
fun isAlpha(version: String = APP_VERSION): Boolean = version.removePrefix("v").substringBefore('.').toIntOrNull() == 0
