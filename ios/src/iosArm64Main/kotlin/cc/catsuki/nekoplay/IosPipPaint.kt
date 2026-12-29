@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package cc.catsuki.nekoplay

import androidx.compose.ui.graphics.Color
import kotlinx.cinterop.useContents
import platform.CoreGraphics.*
import platform.Foundation.*
import platform.UIKit.*

/** 画中画歌词用到的设置（#359）：哪一项变了，下一拍就重画 */
internal data class PipStyle(
    val layout: PipLyricLayout,
    val accent: Color,
    val align: Int,
    val bold: Boolean,
    val alpha: Float,
) {
    companion object {
        fun now() = PipStyle(
            PipLyricState.layout(DeskLyric.size, twoLines = DeskLyric.lineMode != 0),
            PipLyricColor.readable(DeskLyric.COLORS.getOrNull(DeskLyric.colorIdx) ?: ThemePref.accent),
            DeskLyric.align, DeskLyric.bold, DeskLyric.textAlpha,
        )
    }
}

/** 把一帧歌词画进位图 */
internal object PipPaint {
    private const val PAD_X = 36.0

    private fun ui(c: Color, a: Float = 1f) = UIColor.colorWithRed(c.red.toDouble(), c.green.toDouble(), c.blue.toDouble(), a.toDouble())

    fun draw(ctx: CGContextRef, frame: PipLyricFrame, style: PipStyle) {
        val l = style.layout
        val w = l.width.toDouble()
        val h = l.height.toDouble()
        // CoreGraphics 默认原点在左下角；翻转坐标系以便 UIKit NSString 自上而下绘制
        CGContextTranslateCTM(ctx, 0.0, h)
        CGContextScaleCTM(ctx, 1.0, -1.0)
        UIGraphicsPushContext(ctx)
        try {
            // 深色底，浅/深壁纸上均清晰可读
            ui(PipLyricColor.BG).setFill()
            CGContextFillRect(ctx, CGRectMake(0.0, 0.0, w, h))

            val maxW = w - PAD_X * 2.0
            val mainFont = if (style.bold) UIFont.boldSystemFontOfSize(l.main.toDouble()) else UIFont.systemFontOfSize(l.main.toDouble())
            val subFont = UIFont.systemFontOfSize(l.sub.toDouble())
            val mainNs = NSString.create(string = frame.main)
            val baseAttrs = mapOf<Any?, Any?>(
                NSFontAttributeName to mainFont,
                NSForegroundColorAttributeName to UIColor.colorWithWhite(1.0, (if (frame.hasLyrics) 0.45 else 0.72) * style.alpha),
            )
            val hiAttrs = mapOf<Any?, Any?>(
                NSFontAttributeName to mainFont,
                NSForegroundColorAttributeName to ui(style.accent, style.alpha),
            )
            val mainSize = mainNs.sizeWithAttributes(baseAttrs)
            val mw = mainSize.useContents { width }
            val mh = mainSize.useContents { height }

            val hasSub = frame.sub.isNotEmpty()
            // 没有第二行时主句居中；有的话在自己那一行里居中，字体行高和估的不一样也不会压到下一行
            val mainY = if (hasSub) l.top + (l.mainH - mh) / 2.0 else (h - mh) / 2.0
            val shift = PipLyricState.scrollOffset(mw.toFloat(), maxW.toFloat(), frame.progress).toDouble()
            val mainX = if (mw <= maxW) {
                when (style.align) {
                    1 -> PAD_X
                    2 -> w - PAD_X - mw
                    else -> (w - mw) / 2.0
                }
            } else {
                PAD_X - shift
            }

            // 裁切到水平安全区画底字，再按逐字进度裁切画高亮字。唱过的部分不垫底字，调低不透明度时颜色才不会混
            CGContextSaveGState(ctx)
            CGContextClipToRect(ctx, CGRectMake(PAD_X, 0.0, maxW, h))
            val sungW = if (frame.hasLyrics) (mw * frame.progress.toDouble()).coerceIn(0.0, mw) else 0.0
            CGContextSaveGState(ctx)
            CGContextClipToRect(ctx, CGRectMake(mainX + sungW, 0.0, (mw - sungW).coerceAtLeast(0.0), h))
            mainNs.drawAtPoint(CGPointMake(mainX, mainY), withAttributes = baseAttrs)
            CGContextRestoreGState(ctx)
            if (sungW > 0.0) {
                CGContextClipToRect(ctx, CGRectMake(mainX, 0.0, sungW, h))
                mainNs.drawAtPoint(CGPointMake(mainX, mainY), withAttributes = hiAttrs)
            }
            CGContextRestoreGState(ctx)

            if (hasSub) {
                val para = NSMutableParagraphStyle().apply {
                    setAlignment(when (style.align) {
                        1 -> NSTextAlignmentLeft
                        2 -> NSTextAlignmentRight
                        else -> NSTextAlignmentCenter
                    })
                    setLineBreakMode(NSLineBreakByTruncatingTail)
                }
                val subAttrs = mapOf<Any?, Any?>(
                    NSFontAttributeName to subFont,
                    NSForegroundColorAttributeName to UIColor.colorWithWhite(1.0, 0.58 * style.alpha),
                    NSParagraphStyleAttributeName to para,
                )
                NSString.create(string = frame.sub).drawInRect(CGRectMake(PAD_X, l.subTop.toDouble(), maxW, l.subH.toDouble() + 2.0), withAttributes = subAttrs)
            }
        } finally {
            UIGraphicsPopContext()
        }
    }
}
