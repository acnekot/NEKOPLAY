package cc.catsuki.nekoplay

import android.content.Context
import android.os.PowerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 要出声但还没出的那一小段（[Engine.busy]：取下一首的地址、等网络）别让手机睡过去。
 * 播放器自己的唤醒锁只管缓冲和出声，切歌时取地址是我们自己在联网，锁着屏 CPU 一睡就停在两首歌中间了。
 * 平时每首歌不到一秒；断网时最多和 [NetRetry] 等的一样久。
 */
internal object AndroidAwake {
    fun start(ctx: Context) {
        val lock = ctx.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nekoplay:next").apply { setReferenceCounted(false) }
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            Engine.busy.collect { on -> runCatching { if (on) lock.acquire(NetRetry.MAX_MS + 60_000L) else if (lock.isHeld) lock.release() } }
        }
    }
}
