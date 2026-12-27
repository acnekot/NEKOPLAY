package cc.catsuki.nekoplay

import org.json.JSONObject

// 「一起听」插件页面上的字，ListenTogetherTest 和 SelfRoomTest 共用。
// 0.7.0 起分成首页（自建、网易云两栏）和房间页（几个标签），以前只有播放列表上面的一块。

private fun texts(n: JSONObject): List<String> = listOf("text", "title", "sub", "label", "trailing").mapNotNull { n.optString(it).ifEmpty { null } } +
    listOf("header", "footer").mapNotNull { n.optJSONObject(it) }.flatMap(::texts) +
    listOf("children", "options").mapNotNull { n.optJSONArray(it) }.flatMap { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.flatMap(::texts) }

/** 某一页上的字；[route] 同 ctx.route */
internal suspend fun JsSource.pageText(route: String = ""): String = texts(call("render", JSONObject().put("route", route)) as JSONObject).joinToString("\n")

/** 是不是有单独页面的版本 */
internal suspend fun JsSource.hasPages(): Boolean = (call("render", JSONObject().put("route", "")) as JSONObject).optString("type") == "page"

/** 能看到的全部 */
internal suspend fun JsSource.allText(): String = if (!hasPages()) pageText() else listOf("", "room/list", "room/people", "room/more").map { pageText(it) }.joinToString("\n")
