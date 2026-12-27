package cc.catsuki.nekoplay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject

/**
 * 插件的应用内悬浮窗（ui.float）：nk.ui.float({ title, sub, cover, tone, status, open }) 放上去，nk.ui.float(null) 收掉。
 * 长什么样、放哪、拖动和收起都由本体管，插件只给内容；点了打开 open（写法同 nk.ui.open，只能是自己的页面）。
 * 每个插件一个，同时只显示最后放上来的那个；插件停了、关了就没了。
 */
object PluginFloats {
    data class Item(val pid: String, val title: String, val sub: String, val cover: String?, val tone: String, val status: String, val open: String) {
        /** 收起后还显示的几个字：不正常时说怎么了 */
        val brief get() = if (tone.isNotEmpty() && tone != "ok" && status.isNotEmpty()) status else sub.ifEmpty { status }
    }

    var items by mutableStateOf(emptyList<Item>())
        private set

    fun put(pid: String, json: String) {
        val o = runCatching { JSONObject(json) }.getOrNull()
        if (o == null || o.length() == 0) { drop(pid); return }
        val open = o.optString("open")
        val item = Item(
            pid, o.optString("title").take(80), o.optString("sub").take(24), o.optString("cover").takeIf { it.startsWith("http://") || it.startsWith("https://") },
            o.optString("tone").takeIf { it in QueueSlots.Status.TONES }.orEmpty(), o.optString("status").take(8),
            open.takeIf { it == "plugin:$pid" || it.startsWith("plugin:$pid/") } ?: "plugin:$pid",
        )
        synchronized(this) { items = if (items.any { it.pid == pid }) items.map { if (it.pid == pid) item else it } else items + item }
    }

    fun drop(pid: String) = synchronized(this) { if (items.any { it.pid == pid }) items = items.filter { it.pid != pid } }

    /** 现在该显示的；用户正看着它自己的页面时不用 */
    fun shown(top: Page?): Item? = items.lastOrNull()?.takeIf { (top as? Page.PluginPage)?.id != it.pid }
}
