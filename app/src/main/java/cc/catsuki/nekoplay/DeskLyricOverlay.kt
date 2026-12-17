package cc.catsuki.nekoplay

import android.app.Activity
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.hardware.input.InputManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * 手机桌面歌词（#53）：在其他应用上层显示正在播放的歌词，和电脑版共用开关、外观设置和经典样式。
 * 有歌、开关开着、有「显示在其他应用上层」权限时显示；可选回到本应用时先收起。
 * 锁定后点击穿透，通知栏放一条「已锁定，点按解锁」。
 */
object AndroidDeskLyric : DeskLyricHost {
    private const val CH = "desk_lyric"
    private const val ID = 7302
    const val ACTION_UNLOCK = "cc.catsuki.nekoplay.DESK_LYRIC_UNLOCK"
    const val ACTION_CLOSE = "cc.catsuki.nekoplay.DESK_LYRIC_CLOSE"

    /** 和插件长连接共用（PluginSessions 按它判断前后台） */
    private val inApp get() = AppLife.foreground
    private val shown = MutableStateFlow(false)
    private var started = 0
    private var win: DeskLyricWindow? = null

    fun start(ctx: Context) {
        val app = ctx.applicationContext as Application
        inApp.value = false
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) { started++; inApp.value = true }
            override fun onActivityStopped(a: Activity) { started = (started - 1).coerceAtLeast(0); inApp.value = started > 0 }
            override fun onActivityCreated(a: Activity, s: Bundle?) {}
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, s: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val wanted = combine(
            snapshotFlow { (Features.on("desk") && DeskLyric.on) to DeskLyric.hideInApp },
            Now.state.map { it.current != null }.distinctUntilChanged(),
            inApp,
        ) { (on, hide), hasTrack, visible -> on && hasTrack && !(hide && visible) }
        // 权限只能查不能听：每次条件变化（包括从系统设置回来）都重查一次
        scope.launch { wanted.collect { show(app, it && Settings.canDrawOverlays(app)) } }
        scope.launch { combine(shown, snapshotFlow { DeskLyric.locked }) { s, l -> s && l }.distinctUntilChanged().collect { lockNotice(app, it) } }
    }

    private fun show(ctx: Context, on: Boolean) {
        if (on && win == null) win = DeskLyricWindow(ctx).takeIf { it.show() }
        else if (!on) { win?.hide(); win = null }
        shown.value = win != null
    }

    /** 锁定后歌词点不到了：通知栏给一个解锁入口 */
    private fun lockNotice(ctx: Context, on: Boolean) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (!on) { nm.cancel(ID); return }
        nm.createNotificationChannel(NotificationChannel(CH, tr("桌面歌词"), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false); setSound(null, null) })
        fun pi(action: String, code: Int) = PendingIntent.getBroadcast(ctx, code, Intent(ctx, DeskLyricReceiver::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(ctx, CH)
            .setSmallIcon(R.mipmap.ic_launcher_mono).setContentTitle(tr("桌面歌词已锁定")).setContentText(tr("点按这里解锁"))
            .setContentIntent(pi(ACTION_UNLOCK, 1)).setOngoing(true).setShowWhen(false).setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, tr("关闭桌面歌词"), pi(ACTION_CLOSE, 2)).build())
            .build()
        runCatching { nm.notify(ID, n) }
    }

    @Composable override fun toggler(): (Boolean) -> Boolean {
        val c = LocalContext.current
        val main = remember { Handler(Looper.getMainLooper()) }
        val turnOn = remember { { DeskLyric.on = true; DeskLyric.save() } }
        val perm = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            // 有些系统刚回来时还查不到新授权，稍后再看一次
            if (Settings.canDrawOverlays(c)) turnOn() else main.postDelayed({ if (Settings.canDrawOverlays(c)) turnOn() }, 600)
        }
        return remember(perm) {
            { on ->
                if (on && !Settings.canDrawOverlays(c)) {
                    runCatching { perm.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + c.packageName))) }
                    false
                } else { DeskLyric.on = on; DeskLyric.save(); true }
            }
        }
    }
}

/** 通知栏上的「解锁」「关闭」 */
class DeskLyricReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.action) {
            AndroidDeskLyric.ACTION_UNLOCK -> DeskLyric.locked = false
            AndroidDeskLyric.ACTION_CLOSE -> DeskLyric.on = false
            else -> return
        }
        DeskLyric.save()
        Snapshot.sendApplyNotifications()
    }
}

/**
 * 悬浮歌词窗口：上下拖动换位置；点一下出现控制条，几秒不动自动收起。
 * 平时窗口只占歌词文字那一块（外面留一点边），别处的点击照常落到下面的应用；控制条出现时窗口变回横向铺满的一整条。
 * 里面的界面始终按整条来排版，窗口变小时只是把它挪一挪、裁掉外面。
 */
private class DeskLyricWindow(private val ctx: Context) {
    private val wm = ctx.getSystemService(WindowManager::class.java)
    private val owner = OverlayOwner()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var view: DragFrame? = null
    /** 整条（歌词 + 控制条）顶边在屏幕上的 y；窗口缩小时窗口的 y 是它加上歌词的偏移 */
    private var base = DeskLyric.y
    /** 歌词在整条里的区域；null = 整条 */
    private val hit = mutableStateOf<androidx.compose.ui.geometry.Rect?>(null)
    private val lp = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, FLAGS, PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START; x = 0; y = DeskLyric.y
        // 竖屏时系统默认把悬浮窗挡在刘海/状态栏下面；放开后歌词能拖到屏幕最上沿
        if (Build.VERSION.SDK_INT >= 30) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        else if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        // 按整块屏幕定位：默认会躲开系统栏，别的应用全屏收起状态栏时原点跟着上移，歌词就往上跳一截
        if (Build.VERSION.SDK_INT >= 30) fitInsetsTypes = 0
    }

    fun show(): Boolean {
        // 别在 ComposeView.apply 里调叫 Content() 的函数：会解析成 ComposeView.Content()，自己调自己直到栈溢出
        val compose = ComposeView(ctx).apply { setContent { NekoTheme { LyricBar() } } }
        val v = DragFrame(ctx, ::screenW, { base }, ::moveTo, { DeskLyric.y = base; DeskLyric.save() }, ::place).apply {
            setViewTreeLifecycleOwner(owner); setViewTreeSavedStateRegistryOwner(owner)
            addView(compose)
        }
        owner.start()
        applyLock(DeskLyric.locked)
        // 旧版存的位置是从状态栏下沿算的，改成从屏幕顶上算后补上状态栏高度（只换算一次）
        val pf = ctx.getSharedPreferences("desk_lyric_window", Context.MODE_PRIVATE)
        if (!pf.getBoolean("screenY", false)) {
            if (DeskLyric.y >= 0) { base = DeskLyric.y + statusBarH(); DeskLyric.y = base; DeskLyric.save() }
            pf.edit().putBoolean("screenY", true).apply()
        }
        if (DeskLyric.y < 0) base = defaultY()
        lp.y = base
        if (runCatching { wm.addView(v, lp) }.isFailure) { owner.stop(); return false }
        view = v
        scope.launch { snapshotFlow { DeskLyric.locked }.collect { applyLock(it); update() } }
        // 「回正」：回到默认位置
        scope.launch { snapshotFlow { DeskLyric.resetRev }.collect { if (DeskLyric.y < 0) { base = defaultY(); place() } } }
        scope.launch { snapshotFlow { hit.value }.collect { place() } }
        // 转屏或改了字号后别跑出屏幕
        compose.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> val y = clamp(base); if (y != base) { base = y; place() } }
        return true
    }

    fun hide() {
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        view?.let { runCatching { wm.removeView(it) } }; view = null
        owner.stop()
    }

    /** 整块屏幕的宽高（含状态栏和导航栏）；displayMetrics 在有的机型上不算状态栏 */
    private fun screenW() = if (Build.VERSION.SDK_INT >= 30) wm.maximumWindowMetrics.bounds.width() else ctx.resources.displayMetrics.widthPixels
    private fun screenH() = if (Build.VERSION.SDK_INT >= 30) wm.maximumWindowMetrics.bounds.height() else ctx.resources.displayMetrics.heightPixels
    private fun defaultY() = (screenH() * .62f).toInt()
    @android.annotation.SuppressLint("DiscouragedApi", "InternalInsetResource")
    private fun statusBarH() = ctx.resources.getIdentifier("status_bar_height", "dimen", "android").takeIf { it > 0 }?.let { ctx.resources.getDimensionPixelSize(it) } ?: 0
    private fun clamp(y: Int): Int {
        val h = view?.getChildAt(0)?.measuredHeight ?: 0
        return y.coerceIn(0, (screenH() - h).coerceAtLeast(0))
    }
    private fun moveTo(y: Int) { base = clamp(y); place() }

    /** 按歌词区域摆窗口：有区域就只占那一块（四周多留 8dp），没有就铺满一整条 */
    private fun place() {
        val v = view ?: return
        val c = v.getChildAt(0) ?: return
        val r = hit.value
        val pad = (DESK_HIT_PAD_DP * ctx.resources.displayMetrics.density).toInt()
        v.full = r == null || v.fullW <= 0 || c.measuredHeight <= 0
        val nw: Int; val nh: Int; val nx: Int; val ny: Int
        if (v.full || r == null) {
            nw = WindowManager.LayoutParams.MATCH_PARENT; nh = WindowManager.LayoutParams.WRAP_CONTENT; nx = 0; ny = base
        } else {
            val l = (r.left.toInt() - pad).coerceIn(0, v.fullW - 1); val t = (r.top.toInt() - pad).coerceIn(0, c.measuredHeight - 1)
            val rt = (r.right.toInt() + pad).coerceIn(l + 1, v.fullW); val b = (r.bottom.toInt() + pad).coerceIn(t + 1, c.measuredHeight)
            nw = rt - l; nh = b - t; nx = l; ny = base + t
        }
        v.syncTranslation()
        if (lp.width != nw || lp.height != nh || lp.x != nx || lp.y != ny) {
            lp.width = nw; lp.height = nh; lp.x = nx; lp.y = ny
            update()
        }
    }
    private fun update() { view?.let { runCatching { wm.updateViewLayout(it, lp) } } }

    /** 锁定：点击穿透。安卓 12 起穿透的悬浮窗要足够透明，系统才把点击交给下面的应用 */
    private fun applyLock(locked: Boolean) {
        lp.flags = if (locked) FLAGS or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else FLAGS
        lp.alpha = if (locked && Build.VERSION.SDK_INT >= 31) ctx.getSystemService(InputManager::class.java).maximumObscuringOpacityForTouch else 1f
    }

    @Composable private fun LyricBar() {
        var hover by remember { mutableStateOf(false) }
        var touch by remember { mutableIntStateOf(0) }
        var lines by remember { mutableIntStateOf(1) }
        LaunchedEffect(hover, touch) { if (hover) { delay(4000); hover = false } }
        val h = with(LocalDensity.current) {
            val main = (DeskLyric.size * 1.45f).sp.toDp() * lines.coerceIn(1, 2)
            val sub = if (DeskLyric.lineMode != 0) 2.dp + (DeskLyric.size * .52f * 1.45f).sp.toDp() else 0.dp
            56.dp + main + sub
        }
        // 选了插件的桌面歌词样式（比如类 QQ 音乐样式）：按插件的 layout(ctx) 画，高度用插件声明的默认高度（#112）
        val spec = DeskLyric.activePluginOverlay()
        if (spec != null) { PluginBar(spec, hover, { hover = !hover }) { touch++ }; return }
        Box(Modifier.fillMaxWidth().height(h)
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial); touch++ } }
            .pointerInput(Unit) { detectTapGestures { hover = !hover } }) {
            DeskLyricView(hover = hover, compact = true, onMainLines = { lines = it }, onHitRect = { hit.value = it }) { DeskLyric.on = false; DeskLyric.save() }
        }
    }

    /** 插件样式：整条都能点（点一下出 / 收控制按钮），插件画不出来时退回经典样式，插件恢复后不自动切回 */
    @Composable private fun PluginBar(spec: PluginExtV4.OverlaySpec, hover: Boolean, onTap: () -> Unit, onTouch: () -> Unit) {
        LaunchedEffect(spec.fullKey) { hit.value = null }
        BoxWithConstraints(Modifier.fillMaxWidth().height(spec.defaultHeight.coerceIn(80, 260).dp)
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial); onTouch() } }
            .pointerInput(Unit) { detectTapGestures { onTap() } }) {
            val state = rememberOverlayTreeState(spec, maxWidth.value.toInt(), maxHeight.value.toInt())
            LaunchedEffect(state.fallback) { if (state.fallback && DeskLyric.styleKey == spec.fullKey) { DeskLyric.styleKey = ""; DeskLyric.save() } }
            state.tree?.let { t -> PluginOverlayTreeContent(spec, t, hover, DeskLyric.locked) { act -> dispatchPluginExtAction(spec.pid, act, null, spec.id) } }
        }
    }

    companion object {
        const val FLAGS = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
    }
}

/**
 * 拖动用屏幕坐标算：窗口跟着手指走时，用窗口内坐标会互相抵消。
 * 手指上下移动超过系统的判定距离才算拖动，点按照常交给里面的歌词和按钮。
 */
private class DragFrame(
    ctx: Context, private val screenWidthOf: () -> Int, private val startOf: () -> Int,
    private val onMove: (Int) -> Unit, private val onEnd: () -> Unit, private val onReset: () -> Unit,
) : FrameLayout(ctx) {
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private var downY = 0f
    private var startY = 0
    private var dragging = false
    private val loc = IntArray(2)
    /** 窗口是不是横向铺满的一整条；铺满时记下宽度，缩小后里面的界面仍按这个宽度排版 */
    var full = true
    var fullW = screenWidthOf()

    private val preDraw = android.view.ViewTreeObserver.OnPreDrawListener { syncTranslation(); true }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); viewTreeObserver.addOnPreDrawListener(preDraw) }
    override fun onDetachedFromWindow() { viewTreeObserver.removeOnPreDrawListener(preDraw); super.onDetachedFromWindow() }

    /** 按窗口当前真实的屏幕坐标抵消偏移，避免 updateViewLayout 异步生效前文字先跳走一两帧 */
    fun syncTranslation() {
        val c = getChildAt(0) ?: return
        if (!isAttachedToWindow) return
        getLocationOnScreen(loc)
        val tx = -loc[0].toFloat()
        val ty = (startOf() - loc[1]).toFloat()
        if (c.translationX != tx) c.translationX = tx
        if (c.translationY != ty) c.translationY = ty
    }

    override fun onMeasure(ws: Int, hs: Int) {
        val c = getChildAt(0) ?: return super.onMeasure(ws, hs)
        val sw = screenWidthOf()
        if (sw > 0) fullW = sw else if (fullW <= 0) fullW = MeasureSpec.getSize(ws)
        c.measure(MeasureSpec.makeMeasureSpec(fullW, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val h = if (MeasureSpec.getMode(hs) == MeasureSpec.EXACTLY) MeasureSpec.getSize(hs) else minOf(c.measuredHeight, MeasureSpec.getSize(hs))
        setMeasuredDimension(if (full) fullW else MeasureSpec.getSize(ws), h)
    }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        getChildAt(0)?.let { it.layout(0, 0, it.measuredWidth, it.measuredHeight) }
        syncTranslation()
    }

    /** 转屏：先变回整条，量出新宽度后歌词会报新的区域 */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration?) { super.onConfigurationChanged(newConfig); full = true; fullW = screenWidthOf(); onReset() }

    /** 按下和移动都先在这里看一眼：里面的歌词没接按下事件时，后续事件不会再经过拦截 */
    private fun track(e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downY = e.rawY; dragging = false; startY = startOf() }
            MotionEvent.ACTION_MOVE -> if (!dragging && kotlin.math.abs(e.rawY - downY) > slop) dragging = true
        }
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean { track(e); return dragging }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        track(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (dragging) onMove(startY + (e.rawY - downY).toInt())
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { if (dragging) onEnd(); dragging = false }
        }
        return true
    }
}
