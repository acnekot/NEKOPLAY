package cc.catsuki.nekoplay

import cc.catsuki.nekoplay.Plat
import kotlinx.coroutines.runBlocking
import java.io.File
import javax.swing.SwingUtilities

/** 测试环境：桌面平台实现 + 临时用户目录（build.gradle.kts 里把 user.home 指到 build/test-home） */
object TestEnv {
    /** 仓库根目录 */
    val repo: File by lazy { File(System.getProperty("nekoplay.repo") ?: "..").absoluteFile }

    private var ready = false
    @Synchronized fun init() {
        if (ready) return
        Plat.impl = DesktopPlat()
        AppGraph.current.wireCore()
        // 很多插件测试导入或删除音源后会触发 Store.refreshAll()；单测分片后前面可能还没有其它测试调过 Store.init()，这里一并初始化避免 Store.dir 未就绪
        Store.init()
        ready = true
    }

    /**
     * 开机初始化，从 [state] 这个播放状态开始。别的测试存在磁盘上的队列先清掉：[Boot.initFast] 会恢复上次的队列并去打开那首歌，
     * 测试机器上没有播放内核，过一会儿就冒出「无法播放」的提示条，正好盖在要比对的画面上。
     */
    fun boot(state: PlayState) {
        init(); Store.init()
        Store.saveQueue(emptyList(), 0, 0); runBlocking { Store.awaitWrites() }
        Boot.initFast()
        Engine.state.value = state
        // 之前的测试可能还有歌没打开完：报错都在界面线程上写，等它处理完手头这件再清；之后的因为歌已经换了，不会再报
        SwingUtilities.invokeAndWait {}
        Engine.error.value = null; Engine.notice.value = null
    }
}

/** 测试用：导入并授予脚本声明的全部权限（相当于用户在确认框里全部同意） */
suspend fun Plugins.importAll(text: String): JsSource = import(text, PluginPerms.inspect(text).declared, "file")
