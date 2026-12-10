package cc.catsuki.nekoplay

import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * 控制远端会话时交给 MediaSession 的播放器（#57）：通知栏、锁屏、耳机键、蓝牙和手表看到的是那台设备，
 * 按键经 [Ctl] 转给插件；本机播放器不动。切回本机时 [PlaybackService] 换回本机播放器。
 */
@UnstableApi
class RemoteSessionPlayer : SimpleBasePlayer(Looper.getMainLooper()) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    init { scope.launch { combine(Now.state, Remote.active) { a, b -> a to b }.collect { invalidateState() } } }

    private val cmds = Player.Commands.Builder().addAll(
        Player.COMMAND_PLAY_PAUSE, Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_PREVIOUS,
        Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
        Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_METADATA, Player.COMMAND_GET_TIMELINE, Player.COMMAND_RELEASE,
    ).build()

    override fun getState(): State {
        val a = Remote.active.value
        val st = a?.state
        val t = st?.current
        val b = State.Builder().setAvailableCommands(cmds)
        if (a == null || t == null) return b.setPlaybackState(Player.STATE_IDLE).build()
        val meta = MediaMetadata.Builder().setTitle(t.title).setArtist(t.artist).setAlbumTitle(t.album)
            .setSubtitle("${t.artist} · ${a.name}" + if (!a.connected) " · " + tr("已断开") else "")
            .setArtworkUri(t.cover?.let { android.net.Uri.parse(MediaHeaders.resize(it, 512)) }).build()
        val item = MediaItem.Builder().setMediaId(t.id).setMediaMetadata(meta).build()
        val dur = if (a.duration > 0) a.duration else t.durationMs
        return b.setPlaylist(listOf(MediaItemData.Builder(a.key + "/" + t.id).setMediaItem(item)
                .setDurationUs(if (dur > 0) dur * 1000 else C.TIME_UNSET).setIsSeekable(dur > 0).build()))
            .setCurrentMediaItemIndex(0)
            // 只放一项：设成列表循环，系统才会显示「上一首 / 下一首」
            .setRepeatMode(Player.REPEAT_MODE_ALL)
            .setPlaybackState(if (st.loading) Player.STATE_BUFFERING else Player.STATE_READY)
            .setPlayWhenReady(st.playing, Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE)
            .setContentPositionMs { Remote.active.value?.posNow() ?: 0L }
            .build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        if (playWhenReady != Now.isPlaying) { if (playWhenReady) Ctl.toggle() else Ctl.pause() }
        return Futures.immediateVoidFuture()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        when (seekCommand) {
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> Ctl.next()
            Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> Ctl.prev()
            else -> if (positionMs != C.TIME_UNSET) Ctl.seek(positionMs)
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleRelease(): ListenableFuture<*> { scope.cancel(); return Futures.immediateVoidFuture() }
}
