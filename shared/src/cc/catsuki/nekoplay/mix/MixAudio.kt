package cc.catsuki.nekoplay.mix

import cc.catsuki.nekoplay.*
import cc.catsuki.nekoplay.Audio
import cc.catsuki.nekoplay.AudioInfo
import cc.catsuki.nekoplay.Engine
import cc.catsuki.nekoplay.Fx
import cc.catsuki.nekoplay.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

/** 混音过渡用的一台播放器：平台在普通 [Audio] 之外再给低音 / 滤波和「主播放器」切换 */
interface MixDeck : Audio {
    /** 低音增益（dB，≤ 0）、高通 / 低通截止（Hz，0 = 关）；过渡期间每帧调用，不在过渡时传 0,0,0 */
    fun setMixFx(lowDb: Float, hpHz: Float, lpHz: Float)
    /** 主播放器：拿通知栏 / 锁屏、系统音频焦点、仪表采样 */
    fun setLead(lead: Boolean) {}
    /** 现在能不能拿来做过渡（比如桌面原生引擎开着却缺第二路管道时不能） */
    val mixable: Boolean get() = true
}

/**
 * 两台播放器拼成一台：对 Engine 来说还是「一次放一首 + 提前排好下一首」。
 * 开了混音过渡时，排下一首不再接在同一台后面，而是在另一台上按 [MixPlan] 的位置备好；
 * 上一首放到过渡起点，两台一起放、按曲线调音量和低音，过了中点把「正在放」换到下一首（发 onAdvanced）。
 */
class MixAudio(private val decks: Array<MixDeck>) : Audio {
    override var listener: Audio.Listener? = null
    private var ai = 0
    private val act get() = decks[ai]
    private val oth get() = decks[1 - ai]
    private var userVol = 1f
    private var curMeta: Track? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var ticker: Job? = null

    /** 另一台上备好的下一首 */
    private class Pending(val meta: Track, val url: String?, val key: String, var plan: MixPlan, var checkedAt: Long = 0)
    private var pending: Pending? = null
    /** 正在过渡：out 是上一首那台的下标 */
    private class Run(val p: Pending, val out: Int, var swapped: Boolean = false, var lastRateAt: Long = 0, var rate: Float = 1f)
    private var run: Run? = null
    private val frame = MixFrame()
    /** 过渡结束后下一首慢慢回到原速 */
    private var settle: Job? = null

    val transitioning: Boolean get() = run != null
    /** 过渡进度 0..1（界面显示用），没在过渡时为 -1 */
    val progress: Float get() = run?.let { r -> ((decks[r.out].livePosition() - r.p.plan.outStart).toFloat() / r.p.plan.lenMs).coerceIn(0f, 1f) } ?: -1f

    init {
        decks.forEachIndexed { i, d -> d.listener = relay(i) }
        decks[0].setLead(true); decks[1].setLead(false)
    }

    private fun relay(i: Int) = object : Audio.Listener {
        override fun onPlaying(p: Boolean) { if (i == ai) listener?.onPlaying(p) }
        override fun onBuffering(b: Boolean) { if (i == ai) listener?.onBuffering(b) }
        override fun onAdvanced() { if (i == ai) { curMeta = null; listener?.onAdvanced() } }
        override fun onEnded() {
            val r = run
            when {
                r != null && i == r.out -> finishRun()
                i == ai && pending != null && r == null -> startNow()
                i == ai -> listener?.onEnded()
            }
        }
        override fun onError(msg: String) = onError(msg, false)
        override fun onError(msg: String, network: Boolean) {
            val r = run
            if (i == ai && (r == null || r.swapped)) { listener?.onError(msg, network); return }
            // 备着或刚进场的下一首出错：撤掉，上一首照常放完，Engine 到时按普通方式切歌
            if (r != null && !r.swapped) abortRun() else if (i != ai) dropPending()
        }
    }

    // ---------- Engine 看到的 Audio ----------
    override fun open(url: String?, cacheKey: String, startMs: Long, autoplay: Boolean, meta: Track) {
        reset(); curMeta = meta; act.open(url, cacheKey, startMs, autoplay, meta); requestAnalysis(meta, url, cacheKey)
    }
    override fun openOnline(url: String, startMs: Long, autoplay: Boolean, meta: Track) {
        reset(); curMeta = meta; act.openOnline(url, startMs, autoplay, meta)
    }
    override fun clearOnline() { reset(); act.clearOnline() }
    override fun play() { act.play(); if (run != null) oth.play() }
    override fun pause() { act.pause(); if (run != null) oth.pause() }
    override fun seek(ms: Long) {
        val r = run
        if (r != null) { if (r.swapped) finishRun() else abortRun() }
        act.seek(ms)
    }
    override val isPlaying get() = act.isPlaying
    override val idle get() = act.idle
    override val position get() = act.position
    override fun livePosition(): Long = act.livePosition()
    override val buffered get() = act.buffered
    override val duration get() = act.duration
    override fun isCached(key: String) = decks[0].isCached(key)
    override fun cacheBytes() = decks[0].cacheBytes()
    override fun clearCache() = decks[0].clearCache()
    override var volume: Float
        get() = userVol
        set(v) { userVol = v; applyGains() }
    override fun info(): AudioInfo? = act.info()
    override fun setRate(speed: Float, pitchLinked: Boolean) {
        if (run != null && (speed != 1f || pitchLinked)) seek(act.position)
        act.setRate(speed, pitchLinked)
    }
    override fun applyFx(fx: Fx) { decks.forEach { it.applyFx(fx) } }
    /** 两台各认各的歌：正在放 / 排着的是这首的那台才会用 */
    override fun setNormGain(trackId: String, db: Float) { decks.forEach { it.setNormGain(trackId, db) } }

    override fun queueNext(url: String?, cacheKey: String, meta: Track) {
        val cur = curMeta ?: Engine.state.value.current
        val plan = cur?.let { MixPlanner.plan(it, meta, act.duration) }
        if (plan == null || run != null || !decks.all { it.mixable }) { act.queueNext(url, cacheKey, meta); return }
        dropPending()
        requestAnalysis(meta, url, cacheKey)
        oth.setMixFx(0f, 0f, 0f)
        oth.volume = 0f
        oth.open(url, cacheKey, plan.inStart, false, meta)
        pending = Pending(meta, url, cacheKey, plan, System.currentTimeMillis())
        tick()
    }
    override fun clearNext() {
        val r = run
        when {
            r != null && !r.swapped -> abortRun()
            r != null -> act.clearNext()
            pending != null -> dropPending()
            else -> act.clearNext()
        }
    }

    // ---------- 过渡 ----------
    private fun requestAnalysis(meta: Track, url: String?, key: String) {
        if (!MixPlanner.on) return
        MixAnalysis.request(meta, url, key)
        // 顺手把队列里的下一首也分析了，编辑页和过渡都要用
        val s = Engine.state.value
        s.queue.getOrNull(s.index + 1)?.let { MixAnalysis.request(it) }
    }

    private fun tick() {
        if (ticker?.isActive == true) return
        ticker = scope.launch {
            while (isActive && (pending != null || run != null)) {
                step()
                delay(if (run != null) 20 else 60)
            }
        }
    }

    private fun step() {
        val r = run
        if (r == null) {
            val p = pending ?: return
            replan(p)
            if (!act.isPlaying) return
            val pos = act.livePosition()
            if (pos >= p.plan.outStart && pos < p.plan.outStart + 1500) begin(p)
            return
        }
        val out = decks[r.out]; val inn = decks[1 - r.out]
        val t = ((out.livePosition() - r.p.plan.outStart).toFloat() / r.p.plan.lenMs)
        if (!r.swapped && t >= r.p.plan.switchAt) swap(r)
        if (t >= 1f) { finishRun(); return }
        applyFrame(r, t)
        phaseLock(r, out, inn, t)
    }

    /** 分析结果晚到 / 逐对设置改了：重算，下一首的起点变了就挪过去 */
    private fun replan(p: Pending) {
        val now = System.currentTimeMillis()
        if (now - p.checkedAt < 500) return
        p.checkedAt = now
        val cur = curMeta ?: Engine.state.value.current ?: return
        val np = MixPlanner.plan(cur, p.meta, act.duration) ?: run { dropPending(); act.queueNext(p.url, p.key, p.meta); return }
        if (np != p.plan) {
            if (np.inStart != p.plan.inStart) oth.seek(np.inStart)
            p.plan = np
        }
    }

    private fun begin(p: Pending) {
        pending = null
        val r = Run(p, ai)
        run = r
        r.rate = p.plan.rateIn
        if (r.rate != 1f) oth.setRate(r.rate)
        applyFrame(r, 0f)
        oth.play()
    }

    /** 上一首没等到过渡起点就放完了（用户拖到了最后）：直接换到下一首 */
    private fun startNow() {
        val p = pending ?: return
        pending = null
        oth.setMixFx(0f, 0f, 0f)
        ai = 1 - ai; leadSwap()
        act.volume = userVol
        act.play()
        listener?.onAdvanced()
    }

    private fun swap(r: Run) {
        r.swapped = true
        ai = 1 - r.out; leadSwap()
        curMeta = r.p.meta
        listener?.onAdvanced()
        // 新的主播放器在放：Engine 的播放状态不能因为换台而闪一下
        listener?.onPlaying(act.isPlaying)
    }

    private fun leadSwap() { oth.setLead(false); act.setLead(true) }

    private fun applyFrame(r: Run, t: Float) {
        MixCurves.frame(r.p.plan.style, t, frame)
        val out = decks[r.out]; val inn = decks[1 - r.out]
        out.volume = userVol * frame.outGain; inn.volume = userVol * frame.inGain
        out.setMixFx(frame.outLow, frame.outHp, frame.outLp)
        inn.setMixFx(frame.inLow, frame.inHp, frame.inLp)
    }

    /**
     * 两台各自起播有几十毫秒的出入：按两边的位置算下一首差了多少，用 ±3% 以内的速度微调追上（像 DJ 推唱盘）。
     * 只在对齐节拍的过渡里做，前 90% 做完，最后留给音量收尾。
     */
    private fun phaseLock(r: Run, out: MixDeck, inn: MixDeck, t: Float) {
        val plan = r.p.plan
        if (!plan.locked || t > 0.9f) return
        val now = System.currentTimeMillis()
        if (now - r.lastRateAt < 300) return
        r.lastRateAt = now
        val outElapsed = (out.livePosition() - plan.outStart).toFloat()
        val inElapsed = (inn.livePosition() - plan.inStart) / plan.rateIn
        val drift = inElapsed - outElapsed // 正数：下一首跑快了
        val fix = (-drift * 0.0008f).coerceIn(-0.03f, 0.03f)
        val want = plan.rateIn * (1f + if (abs(drift) < 8f) 0f else fix)
        if (abs(want - r.rate) > 0.002f) { r.rate = want; inn.setRate(want) }
    }

    private fun finishRun() {
        val r = run ?: return
        run = null
        if (!r.swapped) swap(r)
        val out = decks[r.out]
        out.setMixFx(0f, 0f, 0f)
        out.clearOnline()
        out.setRate(1f)
        out.volume = userVol
        act.setMixFx(0f, 0f, 0f)
        act.volume = userVol
        if (r.rate != 1f) settleRate(r.rate)
    }

    /** 过渡结束后 4 秒内把下一首的速度慢慢放回 1 */
    private fun settleRate(from: Float) {
        settle?.cancel()
        val d = act
        settle = scope.launch {
            val steps = 20
            for (i in 1..steps) { delay(200); d.setRate(from + (1f - from) * i / steps) }
        }
    }

    /** 还没换台就被打断（拖进度、改队列）：下一首退回备好的状态 */
    private fun abortRun() {
        val r = run ?: return
        run = null
        val inn = decks[1 - r.out]
        inn.pause(); inn.setRate(1f); inn.volume = 0f; inn.setMixFx(0f, 0f, 0f); inn.seek(r.p.plan.inStart)
        act.volume = userVol; act.setMixFx(0f, 0f, 0f)
        pending = r.p
        tick()
    }

    private fun dropPending() {
        if (pending == null) return
        pending = null
        oth.clearOnline(); oth.setMixFx(0f, 0f, 0f)
    }

    private fun reset() {
        settle?.cancel()
        val r = run
        if (r != null) {
            run = null
            if (r.swapped) decks[r.out].clearOnline() else { decks[1 - r.out].clearOnline() }
        } else dropPending()
        decks.forEach { it.setMixFx(0f, 0f, 0f); it.setRate(1f) }
        oth.volume = 0f
        act.volume = userVol
    }

    private fun applyGains() {
        val r = run
        if (r == null) { act.volume = userVol; return }
        applyFrame(r, progress)
    }
}
