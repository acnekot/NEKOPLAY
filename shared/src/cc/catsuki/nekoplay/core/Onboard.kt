package cc.catsuki.nekoplay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 新手向导（首次打开时的四步设置：欢迎 → 外观 → 音乐从哪来 → 播放页和歌词）的状态，界面在 ui/Onboarding.kt。
 * 只在全新安装第一次打开时自动出现，每一步都能跳过；设置 → 关于 → 新手向导可以再走一遍（只看和改，不重置任何设置）。
 */
object Onboard {
    const val STEPS = 4
    private const val DONE = "onboard_done"
    private const val PENDING = "onboard_pending"
    /** 判断是不是全新安装要看的偏好分区：界面设置、插件订阅、播放队列与收藏、更新记录 */
    private val FRESH_GROUPS = listOf("ui", "plugins", "store", "update")

    var showing by mutableStateOf(false); private set
    var step by mutableIntStateOf(0); private set
    /** 这次是全新安装自动弹出的：结束后安卓再去要通知权限，不和向导抢第一屏 */
    private var askNotify = false
    /** 从向导跳去别的页面（备份恢复、WebDAV、插件登录）时记下页面栈深度：用户退回到这层之前先把向导藏起来 */
    var awayDepth by mutableIntStateOf(0); private set
    var awayPage: Page? = null; private set

    /** 全部偏好分区都是空的才算全新安装；升级上来的老用户总会有一些设置或队列 */
    internal fun isFresh(groups: List<Set<String>>): Boolean = groups.all { it.isEmpty() }

    /** 启动时在读设置之前调用：全新安装记下「向导没走完」，中途退出应用下次还接着出现 */
    fun decide() {
        val ui = Plat.prefs("ui")
        when {
            ui.getBoolean(DONE, false) -> return
            ui.getBoolean(PENDING, false) -> Unit
            isFresh(FRESH_GROUPS.map { Plat.prefs(it).all().keys }) -> ui.edit().putBoolean(PENDING, true).apply()
            else -> { ui.edit().putBoolean(DONE, true).apply(); return }
        }
        step = 0; askNotify = true; showing = true
    }

    /** 设置 → 关于 → 新手向导：从第一步再走一遍 */
    fun open() { step = 0; clearAway(); showing = true }

    fun next() { if (step < STEPS - 1) step++ else finish() }
    fun prev() { if (step > 0) step-- }

    /** 走完或跳过：以后不再自动出现 */
    fun finish() {
        showing = false; step = 0; clearAway()
        Plat.prefs("ui").edit().putBoolean(DONE, true).remove(PENDING).apply()
    }

    fun away(depth: Int, page: Page) { awayDepth = depth; awayPage = page }
    fun clearAway() { awayDepth = 0; awayPage = null }
    /** 跳出去的页面还开着：向导先藏起来 */
    fun hiddenFor(stackSize: Int): Boolean = awayDepth > 0 && stackSize >= awayDepth

    /** 设置重读一遍（从备份恢复之后）：从向导去恢复备份的，恢复完向导就算走完了 */
    fun onPrefsReloaded() { if (showing && awayPage == Page.Backup) finish() }

    /** 向导结束后要不要补一次通知权限申请（只问一次） */
    fun takeNotifyAsk(): Boolean = (askNotify && !showing).also { if (it) askNotify = false }
}
