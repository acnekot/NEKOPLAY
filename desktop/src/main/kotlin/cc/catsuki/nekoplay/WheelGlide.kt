package cc.catsuki.nekoplay

import kotlin.math.exp

/** 滚轮平滑滚动的手感，调这两个数就行 */
internal object WheelFeel {
    /** 收得快慢。越大越干脆、惯性越短，越小滑得越远越久。22 时一格约 0.16 秒走完九成 */
    const val RESPONSE = 22f
    /** 起步力度，0 到 1。越大一滚就冲出去，越小起步越柔。太大时连续滚会一顿一顿 */
    const val KICK = .35f
}

/**
 * 还没滚完的滚轮距离（单位是「格」），像被阻尼弹簧拉着归零：
 * - 再滚一格只是把剩余距离接长，速度接着走，不会停下来重新起步
 * - 反向滚先扔掉旧方向剩下的，当场掉头
 * - 总距离和滚的格数严格一致，不越界、不回弹
 * 用解析解按实际经过的时间走，60 Hz 和 240 Hz 的轨迹是同一条
 */
internal class WheelGlide {
    /** 还剩几格没滚，正数向下 */
    var left = 0f; private set
    private var v = 0f

    val moving get() = left != 0f

    fun push(notches: Float, speed: Float = 1f) {
        if (left * notches < 0f) stop()
        left += notches
        v -= WheelFeel.KICK * WheelFeel.RESPONSE * speed * notches
    }

    /** 往前走 [dt] 秒，返回这段时间滚了几格 */
    fun step(dt: Float, speed: Float = 1f): Float {
        val w = WheelFeel.RESPONSE * speed
        val e = exp(-w * dt)
        val b = v + w * left
        val next = e * (left + b * dt)
        v = e * (v - w * b * dt)
        return (left - next).also { left = next }
    }

    /** 直接走完，返回剩下的格数 */
    fun finish(): Float = left.also { stop() }

    fun stop() { left = 0f; v = 0f }
}
