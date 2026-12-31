package cc.catsuki.nekoplay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 设置 → 尝鲜功能：还在试的功能先放这里，每个单独开关，默认全关；关着时应用里看不到它的任何入口。
 *
 * 两种加法：
 * - 本体里的功能：在 [ALL] 加一行，用到的地方判断 `Labs.on(id)`；
 * - 插件里的功能：注册对象里写 `settings: [{ section: 'labs', key, type: 'switch', title }]`，开关直接出现在这一页，不用改本体。
 *
 * 和 [Features] 的区别：那边是稳定功能，默认开，存的是「关掉了哪些」；这里存「打开了哪些」，
 * 以后新加的条目对老用户也是关着的。转正时从 [ALL] 删掉，存着的旧 id 不认就行。
 */
object Labs {
    /**
     * [cap] 是音源插件要实现的方法名：装着的插件都没有时开关照样能开，但会提示先更新插件；不靠插件的留空。
     * [opts] 是这个功能自己的小选项，功能打开时才列在它下面，同样默认关；用到的地方也判断 `Labs.on(选项 id)`，功能关着时一律是关。
     * [supported] 为 false 的平台不列出来。
     */
    class Lab(val id: String, val name: String, val cap: String = "", val opts: List<Opt> = emptyList(), val supported: () -> Boolean = { true })
    class Opt(val id: String, val name: String)

    private val ALL = listOf(
        Lab("recent", "账号最近播放", cap = "recentPlays"),
        Lab("cloudUp", "云盘上传", cap = "cloudUpload"),
        Lab(Messages.LAB, "私信", cap = "messageThreads"),
        Lab(Chorus.LAB, "副歌标记", cap = "songChorus", opts = listOf(Opt(Chorus.START_ONLY, "只显示起点"))),
        Lab("motionCover", "动态封面", cap = "dynamicCover") { Plat.impl.supportsLoopVideo },
        Lab(
            "themeDress",
            "主题装扮（唱片样式）",
            opts = listOf(
                Opt("discSnow", "初情雨音 · 冰晶唱片"),
                Opt("discGlitter", "闪粉唱片"),
                Opt("discMarble", "大理石唱片"),
                Opt("discClear", "透明唱片"),
            ),
        ),
    )

    /** 测试用：临时换一套条目 */
    internal var testList by mutableStateOf<List<Lab>?>(null)

    val list get() = (testList ?: ALL).filter { it.supported() }
    private var enabled by mutableStateOf(setOf<String>())

    fun on(id: String): Boolean = id in enabled && list.any { l -> l.id == id || (l.id in enabled && l.opts.any { it.id == id }) }

    fun set(id: String, v: Boolean) {
        enabled = if (v) enabled + id else enabled - id
        Plat.prefs("ui").edit().putStringSet("labsOn", enabled).apply()
    }

    fun load() { enabled = Plat.prefs("ui").getStringSet("labsOn", null) ?: emptySet() }
}
