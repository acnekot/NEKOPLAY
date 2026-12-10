package cc.catsuki.nekoplay

import org.json.JSONObject

/**
 * 插件名字 / 简介 / 详情的多语言（能力名 meta.i18n）。
 *
 * 头注释在原来的字段后面加语言：`// @name:en Foo`、`// @desc:ja …`、`// @details:zh-TW …`（可多行）。
 * 订阅 index.json 的条目可带 `"i18n": { "en": { "name": …, "desc": …, "details": … } }`。
 * 按当前界面语言依次找：完整语言（zh-TW）→ 主语言（zh）→ 不带语言的原文。
 * 旧本体的头注释解析不认带冒号的键，会直接忽略这些行，所以加了也不影响旧版本。
 */
object PluginI18n {
    /** 可带语言后缀的字段 */
    val KEYS = listOf("name", "desc", "details")
    private val line = Regex("""^\s*//\s*@(\w+(?::[A-Za-z]{2,3}(?:-[A-Za-z0-9]{2,8})?)?)\s+(.+)$""", RegexOption.MULTILINE)

    /** 头注释里的信息（前 4000 字），键原样保留；带语言的键是「字段:语言」 */
    fun meta(text: String): Map<String, String> = line.findAll(text.take(4000)).associate { it.groupValues[1] to it.groupValues[2].trim() }

    /** 当前语言的查找顺序，小写 */
    fun chain(lang: String = I18n.active): List<String> = lang.lowercase().let { listOf(it, it.substringBefore('-')).distinct() }

    /** 头注释里某个字段的当前语言版本，没有就用不带语言的原文 */
    fun pick(meta: Map<String, String>, key: String, lang: String = I18n.active): String? {
        if (meta.keys.none { it.startsWith("$key:") }) return meta[key]
        val tagged = meta.filterKeys { it.startsWith("$key:") }.mapKeys { it.key.substringAfter(':').lowercase() }
        return chain(lang).firstNotNullOfOrNull { tagged[it] } ?: meta[key]
    }

    /** 多行 @details：当前语言有就只用那一组，没有用不带语言的那组 */
    fun details(text: String, lang: String = I18n.active): String {
        val all = Regex("""^\s*//\s*@details(?::([A-Za-z]{2,3}(?:-[A-Za-z0-9]{2,8})?))?\s+(.+)$""", RegexOption.MULTILINE).findAll(text.take(8000))
            .map { it.groupValues[1].lowercase() to it.groupValues[2].trim() }.toList()
        val tag = chain(lang).firstOrNull { t -> all.any { it.first == t } } ?: ""
        return all.filter { it.first == tag }.joinToString("\n") { it.second }
    }

    /** 订阅条目的 i18n 对象 → 语言（小写）→ 字段 → 文字 */
    fun fromJson(o: JSONObject?): Map<String, Map<String, String>> {
        if (o == null) return emptyMap()
        return o.keys().asSequence().mapNotNull { lang ->
            val v = o.optJSONObject(lang) ?: return@mapNotNull null
            lang.lowercase() to KEYS.mapNotNull { k -> v.optString(k).takeIf { it.isNotBlank() }?.let { k to it } }.toMap()
        }.filter { it.second.isNotEmpty() }.toMap()
    }

    /** 订阅条目某个字段的当前语言版本 */
    fun pickSub(i18n: Map<String, Map<String, String>>, key: String, fallback: String, lang: String = I18n.active): String =
        chain(lang).firstNotNullOfOrNull { i18n[it]?.get(key) } ?: fallback
}
