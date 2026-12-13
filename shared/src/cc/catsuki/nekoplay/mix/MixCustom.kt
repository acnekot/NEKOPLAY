package cc.catsuki.nekoplay.mix

import cc.catsuki.nekoplay.*
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/** 曲线上的一个点：t 是过渡进度 0..1，v 是 0..1（音量就是增益；低音 1 = 原样、0 = 切掉；滤波 0 = 不滤、1 = 滤到头） */
data class MixPt(val t: Float, val v: Float)

/** 手动拉过的一条曲线：点按 t 递增，首点 t = 0、尾点 t = 1，中间按直线连 */
data class MixLine(val pts: List<MixPt>) {
    fun at(t: Float): Float {
        if (pts.isEmpty()) return 0f
        if (t <= pts.first().t) return pts.first().v
        for (k in 1 until pts.size) {
            val a = pts[k - 1]; val b = pts[k]
            if (t <= b.t) return if (b.t - a.t < 1e-6f) b.v else a.v + (b.v - a.v) * (t - a.t) / (b.t - a.t)
        }
        return pts.last().v
    }
    fun json(): JSONArray = JSONArray().apply { pts.forEach { put(r3(it.t)); put(r3(it.v)) } }
    companion object {
        private fun r3(x: Float) = (x * 1000).toInt() / 1000.0
        fun from(a: JSONArray?): MixLine? {
            if (a == null || a.length() < 4) return null
            val pts = (0 until a.length() / 2).map { MixPt(a.optDouble(2 * it).toFloat().coerceIn(0f, 1f), a.optDouble(2 * it + 1).toFloat().coerceIn(0f, 1f)) }
            if (pts.any { it.t.isNaN() || it.v.isNaN() }) return null
            return MixLine(pts.sortedBy { it.t })
        }
    }
}

/**
 * 一段过渡里手动拉过的曲线，按编号存：0 上一首音量、1 下一首音量、2 上一首低音、3 下一首低音、4 滤波。
 * 没拉过的那条照旧按选的类型算。
 */
data class MixCustom(val lines: Map<Int, MixLine> = emptyMap()) {
    fun json(): JSONObject = JSONObject().apply { lines.forEach { (k, l) -> put(k.toString(), l.json()) } }
    fun without(vararg ids: Int): MixCustom? = MixCustom(lines - ids.toSet()).takeIf { it.lines.isNotEmpty() }
    companion object {
        fun from(o: JSONObject?): MixCustom? {
            if (o == null) return null
            val m = HashMap<Int, MixLine>()
            o.keys().forEach { k -> val id = k.toIntOrNull(); if (id != null && id in MixLines.ALL) MixLine.from(o.optJSONArray(k))?.let { m[id] = it } }
            return MixCustom(m).takeIf { m.isNotEmpty() }
        }
    }
}

object MixLines {
    const val OUT_VOL = 0; const val IN_VOL = 1; const val OUT_BASS = 2; const val IN_BASS = 3; const val FILTER = 4
    val ALL = 0..4
    /** 编辑页每种可拉的曲线对应的编号 */
    val VOL = listOf(OUT_VOL, IN_VOL); val BASS = listOf(OUT_BASS, IN_BASS); val FILT = listOf(FILTER)
    /** 曲线点最多几个（取样简化后） */
    private const val MAX_PTS = 8

    /** 这条线画在下面那首（下一首）的半边 */
    fun bottom(id: Int, s: MixStyle) = id == IN_VOL || id == IN_BASS || (id == FILTER && s.filter == MixFilter.WASH)

    /** 从一帧里读出某条线的值（0..1） */
    fun value(f: MixFrame, id: Int): Float = when (id) {
        OUT_VOL -> f.outGain; IN_VOL -> f.inGain
        OUT_BASS -> 1f - f.outLow / MixCurves.CUT_DB; IN_BASS -> 1f - f.inLow / MixCurves.CUT_DB
        else -> f.filt
    }

    /** 某条线现在的点：拉过就是拉过的，没拉过就按类型算出来再简化成几个拐点（形状基本不变） */
    fun line(s: MixStyle, id: Int): MixLine = s.curves?.lines?.get(id) ?: sample(s, id)

    fun sample(s: MixStyle, id: Int): MixLine {
        val base = s.copy(curves = null)
        val f = MixFrame()
        val n = 64
        val all = (0..n).map { k -> val t = k / n.toFloat(); MixCurves.frame(base, t, f); MixPt(t, value(f, id)) }
        // 简化：从首尾两点开始，每次补上离当前折线最远的那个点，直到误差够小或点够多
        val keep = mutableListOf(0, n)
        while (keep.size < MAX_PTS) {
            val cur = MixLine(keep.map { all[it] })
            var worst = -1; var err = 0.02f
            for (k in 1 until n) { val e = abs(cur.at(all[k].t) - all[k].v); if (e > err) { err = e; worst = k } }
            if (worst < 0) break
            keep += worst; keep.sort()
        }
        return MixLine(keep.map { all[it] })
    }

    /** 拉动第 [idx] 个点到 (t, v)：首尾只能上下动，中间的点不越过左右邻居 */
    fun move(s: MixStyle, id: Int, idx: Int, t: Float, v: Float): MixStyle {
        val pts = line(s, id).pts.toMutableList()
        if (idx !in pts.indices) return s
        val nt = when (idx) {
            0 -> 0f; pts.lastIndex -> 1f
            else -> t.coerceIn(pts[idx - 1].t + 0.01f, pts[idx + 1].t - 0.01f)
        }
        pts[idx] = MixPt(nt, v.coerceIn(0f, 1f))
        val m = (s.curves?.lines ?: emptyMap()) + (id to MixLine(pts))
        return s.copy(preset = MixPreset.CUSTOM, curves = MixCustom(m))
    }

    /** 把这几条线还原成按类型算 */
    fun reset(s: MixStyle, ids: List<Int>): MixStyle = s.copy(curves = s.curves?.without(*ids.toIntArray()))
}
