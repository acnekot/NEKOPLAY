package cc.catsuki.nekoplay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * 后台保持同步（[SyncHold]）的安卓做法：前台服务加唤醒锁、Wi-Fi 锁。
 *
 * 为什么要单独一个：播放服务只在放歌时是前台服务，暂停十分钟后（没放过歌的话是一开始）就不是了；
 * 安卓 15 起，没有前台服务的应用进后台会被断网，请求报 UnknownHostException，锁屏久了 CPU 也会睡。
 * 通知上写着同步状态或下载进度，点了回播放页。什么时候开、关由 [SyncHold] 定。
 */
class SyncHoldService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var cpu: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val now = SyncHold.state.value
        // 在后台时系统可能不让变成前台服务：那就算了，回到前台会再试
        if (now == null || runCatching { front(now) }.isFailure) { stopSelf(); return START_NOT_STICKY }
        if (cpu == null) {
            lock()
            scope.launch { SyncHold.state.collect { h -> if (h == null) stopSelf() else runCatching { if (h.transfer != type) front(h) else nm.notify(ID, notice(h)) } } }
        }
        return START_NOT_STICKY
    }

    /** 现在是按哪种前台服务开的：下载、上传是数据传输，一起听是播放 */
    private var type: Boolean? = null
    private fun front(h: SyncHold.Hold) {
        val n = notice(h)
        val t = if (h.transfer) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, t) else startForeground(ID, n)
        type = h.transfer
    }

    /** 安卓 15 起数据传输类一天最多 6 小时，到点不停会被系统关掉 */
    override fun onTimeout(startId: Int, fgsType: Int) { stopSelf() }

    @Suppress("DEPRECATION") @android.annotation.SuppressLint("WakelockTimeout")
    private fun lock() {
        // 多久放开由 SyncHold 管，服务一停就放
        cpu = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nekoplay:sync").apply { setReferenceCounted(false); acquire() }
        runCatching {
            wifi = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "nekoplay:sync").apply { setReferenceCounted(false); acquire() }
        }
    }

    private val nm get() = getSystemService(NotificationManager::class.java)

    private fun notice(h: SyncHold.Hold): Notification {
        nm.createNotificationChannel(NotificationChannel(CH, tr("后台同步"), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false); setSound(null, null) })
        return Notification.Builder(this, CH)
            .setSmallIcon(R.mipmap.ic_launcher_mono).setContentTitle(h.title).setContentText(h.text)
            .setContentIntent(MainActivity.openPlayerPendingIntent(this, 101))
            .setOngoing(true).setShowWhen(false).setOnlyAlertOnce(true).build()
    }

    /** 从最近任务里划掉：在放歌就继续，没在放就一起停 */
    override fun onTaskRemoved(rootIntent: Intent?) { if (!Engine.isPlaying) stopSelf() }

    override fun onDestroy() {
        scope.cancel()
        runCatching { cpu?.release() }; runCatching { wifi?.release() }
        cpu = null; wifi = null
        super.onDestroy()
    }

    companion object {
        private const val CH = "sync_hold"
        private const val ID = 7303

        /** 要保持时开服务；那时应用多半在前台，系统允许。没开成的，下次回到前台再试 */
        fun watch(ctx: Context) {
            val app = ctx.applicationContext
            CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
                kotlinx.coroutines.flow.combine(SyncHold.state.map { it != null }, AppLife.foreground) { on, front -> on to front }.distinctUntilChanged()
                    .collect { (on, _) -> if (on) runCatching { app.startService(Intent(app, SyncHoldService::class.java)) } }
            }
        }
    }
}
