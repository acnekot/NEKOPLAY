package cc.catsuki.nekoplay

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 官方插件在真实运行环境里跑一遍（QuickJS + 本体接口，和用户装上去时一样）。
 * 插件仓的 smoke-test.mjs 用 Node 模拟本体，查得细但模拟不了 QuickJS 的差异和本体接口真实的行为；
 * 这里补上「装得上、跑得起来、浮窗算得出合法节点树、探测的能力名本体认得」。
 *
 * 插件目录：环境变量 NEKOPLAY_PLUGINS_DIR，没设就找本体仓库旁边的 NEKOPLAY_PLUGINS / nekoplay_plugins；都没有就跳过。
 * 本体 CI 会拉官方插件仓来跑，插件仓 CI 也会拉本体来跑（见两边的 workflow）。
 */
class PluginRepoTest {
    private fun pluginDir(): File? {
        System.getenv("NEKOPLAY_PLUGINS_DIR")?.takeIf { it.isNotBlank() }?.let { return File(it).also { d -> check(d.isDirectory) { "NEKOPLAY_PLUGINS_DIR 不是目录：$d" } } }
        return listOf("NEKOPLAY_PLUGINS", "nekoplay_plugins").map { File(TestEnv.repo.parentFile, it) }.firstOrNull { File(it, "index.json").isFile }
    }

    private val probe = Regex("""nk\.host\.(?:has|level)\(\s*['"]([^'"]+)['"]""")

    private val snap = PluginOverlayRuntime.Snapshot(
        playing = true, track = Track("t1", "测试歌曲 Test Song", "歌手", "专辑", 215_000L, null),
        lines = listOf(LyricLine(0L, "第一句歌词", "first line"), LyricLine(4_000L, "第二句歌词", null), LyricLine(9_000L, "第三句", null)),
        index = 1, posMs = 5_200L,
    )

    @Test fun officialPluginsRunInRealRuntime() = runBlocking<Unit> {
        val dir = pluginDir() ?: run { println("PluginRepoTest：没找到插件目录（设 NEKOPLAY_PLUGINS_DIR），跳过"); return@runBlocking }
        TestEnv.init(); Store.init()  // 音源插件装上后会刷新曲库数据
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".js") }!!.sortedBy { it.name }
        assertTrue(files.isNotEmpty(), "$dir 里没有插件")
        val problems = mutableListOf<String>()
        for (f in files) {
            val text = f.readText()
            fun bad(msg: String) { problems += "${f.name}: $msg" }
            // 能力名本体得认得，'名字@N' 的等级不能超过本体给的（features.levels）
            for (m in probe.findAll(text)) if (PluginFeatures.needsNewerHost(m.groupValues[1])) bad("探测的能力 '${m.groupValues[1]}' 本体不认得或等级不够（拼错了？）")
            val requires = PluginI18n.meta(text)["requires"]?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
            requires.filter { PluginFeatures.needsNewerHost(it) }.takeIf { it.isNotEmpty() }?.let { bad("@requires 写了本体没有的能力或等级 $it") }
            // 只有别的平台才有的能力：桌面端会拒绝安装，这里没法跑
            if (PluginFeatures.missing(requires).isNotEmpty()) { println("PluginRepoTest：${f.name} 要的能力桌面端没有，跳过"); continue }
            val perms = PluginPerms.inspect(text).declared
            val unknownPerms = perms - PluginPerms.ALL.map { it.id }.toSet()
            if (unknownPerms.isNotEmpty()) bad("声明了本体不认得的权限 $unknownPerms")
            val s = try { Plugins.importAll(text) } catch (e: Exception) { bad("装不上：${e.message}"); continue }
            try {
                if (!s.isRunning || s.error != null) { bad("没跑起来：${s.error}"); continue }
                if (s.isSource && s.caps.none { it in setOf("search", "stream", "lyric", "track") }) bad("音源插件没有导出 search / stream / lyric / track 中的任何一个")
                for (spec in PluginExtV4.overlaysOf(s).filter { it.dynamicLayout }) {
                    // 正在放歌（有歌词）和什么都没放两种状态，各按大小两种尺寸算一遍
                    for ((st, base) in listOf("播放中" to snap, "空闲" to PluginOverlayRuntime.Snapshot())) for ((w, h) in listOf(860 to 170, 320 to 96)) {
                        val where = "$st ${w}x$h"
                        val ctx = PluginOverlayRuntime.buildCtx(spec, "init", base.copy(widthDp = w, heightDp = h)).toString()
                        val t0 = System.currentTimeMillis()
                        val r = try { s.call("__overlayLayout", spec.id, ctx) } catch (e: Exception) { bad("浮窗 ${spec.id} 的 layout(ctx) 抛错（$where）：${e.message}"); continue }
                        val ms = System.currentTimeMillis() - t0
                        val tree = when (r) { is JSONObject -> r; is String -> runCatching { JSONObject(r) }.getOrNull(); else -> null }
                        PluginOverlayRuntime.validateTree(tree)?.let { bad("浮窗 ${spec.id} 的节点树不合法（$where）：$it") }
                        if (ms > 1_000) bad("浮窗 ${spec.id} 的 layout(ctx) 用了 ${ms}ms（本体每帧只等 ${PluginOverlayRuntime.timeoutMs}ms）")
                    }
                }
            } finally { Plugins.delete(s.id) }
        }
        println("PluginRepoTest：${files.size} 个插件，来自 $dir")
        if (problems.isNotEmpty()) fail("官方插件在真实运行环境里有 ${problems.size} 个问题：\n  " + problems.joinToString("\n  "))
    }
}
