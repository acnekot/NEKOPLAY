package cc.catsuki.nekoplay

import kotlinx.cinterop.*
import platform.AVKit.AVRoutePickerView
import platform.CoreGraphics.CGRectMake
import platform.UIKit.*

/**
 * 系统的 AirPlay / 音频输出选择器（#145）。
 * AVRoutePickerView 本身就是一个按钮，没有「直接弹出」的接口：这里在窗口里放一个几乎透明、不接触摸的，
 * 用户在设备面板点「AirPlay」时替它按一下，弹出的就是系统自己的列表（HomePod、Apple TV、iPhone 本机……）。
 */
object AirPlayPicker {
    private var view: AVRoutePickerView? = null

    fun show() {
        val win = UIApplication.sharedApplication.keyWindow ?: return
        val v = view ?: AVRoutePickerView(frame = CGRectMake(0.0, 0.0, 44.0, 44.0)).also {
            it.prioritizesVideoDevices = false
            it.alpha = 0.02
            it.userInteractionEnabled = false
            view = it
        }
        if (v.superview != win) { v.removeFromSuperview(); win.addSubview(v) }
        // iPad 上系统列表是个气泡，指向这个按钮：放在屏幕下方正中，靠近设备面板
        win.bounds.useContents { v.setFrame(CGRectMake(size.width / 2 - 22.0, size.height - 140.0, 44.0, 44.0)) }
        v.layoutIfNeeded()
        button(v)?.sendActionsForControlEvents(UIControlEventTouchUpInside)
    }

    private fun button(v: UIView): UIButton? {
        if (v is UIButton) return v
        for (s in v.subviews) { button(s as UIView)?.let { return it } }
        return null
    }
}
