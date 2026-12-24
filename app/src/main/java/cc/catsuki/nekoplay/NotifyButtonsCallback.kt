package cc.catsuki.nekoplay

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.widget.Toast
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * 播放通知的自定义按钮（#113）：用 Media3 标准的 CommandButton + 自定义会话命令，不依赖厂商私有接口。
 * 系统、蓝牙、手表这些控制端连上来时把命令开放给它们；按钮被点时复用应用里的喜欢、桌面歌词、播放模式逻辑。
 */
@UnstableApi
class NotifyButtonsCallback(private val ctx: Context) : MediaSession.Callback {
    override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
        val cmds = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
            .apply { NotifyButtons.ALL.forEach { add(command(it)) } }.build()
        return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
            .setAvailableSessionCommands(cmds).setMediaButtonPreferences(buttons()).build()
    }

    override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
        val id = customCommand.customAction.removePrefix(PREFIX)
        if (id !in NotifyButtons.ALL) return Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_NOT_SUPPORTED))
        if (id == NotifyButtons.DESK) toggleDesk() else NotifyButtons.run(id)
        session.setMediaButtonPreferences(buttons())
        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
    }

    override fun onMediaButtonEvent(session: MediaSession, controllerInfo: MediaSession.ControllerInfo, intent: Intent): Boolean {
        val ev = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
        }
        if (ev != null && ev.action == KeyEvent.ACTION_DOWN && ev.repeatCount == 0) {
            when (ev.keyCode) {
                KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ->
                    if (HeadsetControl.handleButtonPress()) return true
                KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS ->
                    if (!HeadsetControl.isEnabled) return true
            }
        }
        return super.onMediaButtonEvent(session, controllerInfo, intent)
    }

    /** 打开桌面歌词要悬浮窗权限：没有就提示，并尽量打开授权页（有的系统不让后台开页面，那就只提示） */
    private fun toggleDesk() {
        val on = !DeskLyric.on
        if (on && !Settings.canDrawOverlays(ctx)) {
            Toast.makeText(ctx, tr("要先允许 NEKOPLAY 显示在其他应用上层，才能打开桌面歌词"), Toast.LENGTH_LONG).show()
            runCatching {
                ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            return
        }
        DeskLyric.on = on; DeskLyric.save()
    }

    companion object {
        private const val PREFIX = "cc.catsuki.nekoplay.notify."
        private fun command(id: String) = SessionCommand(PREFIX + id, Bundle.EMPTY)

        /** 按用户选的顺序生成按钮；状态（喜欢、桌面歌词、播放模式）决定图标和文字。
         *  已喜欢用自带的红心图（颜色在图里），系统不给按钮重新上色时就显示红色 */
        fun buttons(): List<CommandButton> = NotifyButtons.chosen.value.map { id ->
            val (icon, name) = when (id) {
                NotifyButtons.LIKE -> if (NotifyButtons.liked()) CommandButton.ICON_HEART_FILLED to "取消喜欢" else CommandButton.ICON_HEART_UNFILLED to "喜欢"
                NotifyButtons.DESK -> if (DeskLyric.on) CommandButton.ICON_SUBTITLES to "关闭桌面歌词" else CommandButton.ICON_SUBTITLES_OFF to "打开桌面歌词"
                else -> when (Now.state.value.mode) {
                    Mode.LOOP_ONE -> CommandButton.ICON_REPEAT_ONE
                    Mode.SHUFFLE -> CommandButton.ICON_SHUFFLE_ON
                    Mode.HEARTBEAT -> CommandButton.ICON_SHUFFLE_STAR
                    else -> CommandButton.ICON_REPEAT_ALL
                } to Now.state.value.mode.label()
            }
            CommandButton.Builder(icon).setDisplayName(tr(name)).setSessionCommand(command(id))
                .apply { if (icon == CommandButton.ICON_HEART_FILLED) setCustomIconResId(R.drawable.notify_heart_red) }
                .setSlots(CommandButton.SLOT_OVERFLOW).build()
        }
    }
}
