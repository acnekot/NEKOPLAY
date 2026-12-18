package cc.catsuki.nekoplay

import android.Manifest
import android.content.ComponentName
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture

class MainActivity : ComponentActivity() {
    companion object {
        const val ACTION_OPEN_PLAYER = "cc.catsuki.nekoplay.OPEN_PLAYER"
        /** 桌面图标快捷方式：进听歌识曲并开始听（#44） */
        const val ACTION_RECOGNIZE = "cc.catsuki.nekoplay.RECOGNIZE"
        fun openPlayerPendingIntent(ctx: android.content.Context, reqCode: Int): android.app.PendingIntent {
            val intent = android.content.Intent(ctx, MainActivity::class.java).apply {
                action = ACTION_OPEN_PLAYER
                flags = android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            return android.app.PendingIntent.getActivity(
                ctx, reqCode, intent,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
            )
        }
    }

    private var controller: ListenableFuture<MediaController>? = null

    override fun onCreate(s: Bundle?) {
        if (s == null) Perf.markLaunch()
        super.onCreate(s)
        enableEdgeToEdge()
        // 新手向导开着时先不弹通知权限，等向导走完再问（见下面 setContent 里）
        if (Build.VERSION.SDK_INT >= 33 && !Onboard.showing) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        AndroidPlat.attachFrameMetrics(window, this)
        if (s == null) { Perf.start(); CrashLog.uiStart() }
        val restored = s != null
        if (!SafeMode.active) afterBoot(restored)
        setContent {
            if (SafeMode.active) cc.catsuki.nekoplay.ui.SafeModePage { (application as App).boot(); afterBoot(restored); connect() }
            else {
                NekoTheme { Root() }
                val onboarding = Onboard.showing
                LaunchedEffect(onboarding) {
                    if (Build.VERSION.SDK_INT >= 33 && Onboard.takeNotifyAsk()) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
                }
            }
        }
        handleIntent(intent)
    }

    /** 初始化完成后主界面要做的（安全模式里要等用户选了启动方式） */
    private fun afterBoot(restored: Boolean) {
        // 进程被回收后界面带着保存的状态重建时 s 不为空，但内存里的歌单、日推已经没了，也要刷新
        if (Store.needsRefreshOnCreate(restored)) Store.refreshAll()
        updateShortcuts()
    }

    /** 长按桌面图标的「听歌识曲」（#44）：功能开着、有麦克风才放；文字跟应用里选的语言 */
    private fun updateShortcuts() {
        if (android.os.Build.VERSION.SDK_INT < 25) return
        val sm = getSystemService(android.content.pm.ShortcutManager::class.java) ?: return
        runCatching {
            if (!Features.on("recog") || Plat.impl.mic == null) { sm.removeDynamicShortcuts(listOf("recognize")); return }
            sm.dynamicShortcuts = listOf(
                android.content.pm.ShortcutInfo.Builder(this, "recognize")
                    .setShortLabel(tr("听歌识曲")).setLongLabel(tr("听歌识曲：认出正在放的歌"))
                    .setIcon(android.graphics.drawable.Icon.createWithResource(this, R.drawable.sc_recognize))
                    .setIntent(android.content.Intent(this, MainActivity::class.java).setAction(ACTION_RECOGNIZE))
                    .build()
            )
        }
    }

    override fun onNewIntent(i: android.content.Intent) { super.onNewIntent(i); setIntent(i); handleIntent(i) }
    /** 处理外部跳回（登录回调 / 点击通知栏直接进入播放页） */
    private fun handleIntent(i: android.content.Intent?) {
        if (i?.action == ACTION_OPEN_PLAYER) PlayerBus.open()
        if (i?.action == ACTION_RECOGNIZE) { RecognizeBus.open(); i.action = null }
        i?.dataString?.takeIf { it.startsWith("nekoplay:") || "ptlogin2.qq.com/jump" in it }?.let { DeepLink.url.value = it }
    }

    override fun onStart() {
        super.onStart()
        if (!SafeMode.active) connect()
    }

    /** 连上播放服务：通知栏、锁屏和耳机按键靠它（安全模式里播放器还没初始化，等启动后再连） */
    private fun connect() {
        if (controller != null) return
        controller = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlaybackService::class.java))).buildAsync()
    }

    override fun onStop() {
        // 用户自己离开界面：还没撑到「启动成功」也不算打不开
        CrashLog.left()
        if (!SafeMode.active) Engine.savePosition()
        controller?.let { MediaController.releaseFuture(it) }
        controller = null
        super.onStop()
    }
}

