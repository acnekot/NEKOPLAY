package cc.catsuki.nekoplay

/**
 * 手动切音质后核对实际拿到的档位（插件可能悄悄降档，比如没会员时要无损给的是极高）。
 * 只在用户自己切档后提醒一次，平时切歌不打扰。
 */
internal object QualityCheck {
    enum class Kind { ONLINE, LOCAL, DOWNLOADED }

    /** 要提醒的话；拿到的档位不低于选中的（或认不出档位的在线歌）返回 null */
    fun message(target: Int, actual: Int?, kind: Kind = Kind.ONLINE): String? = when (kind) {
        Kind.LOCAL -> tr("本地文件，音质不能切换").takeIf { actual != target }
        Kind.DOWNLOADED -> tr("已下载的歌按下载时的音质播放").takeIf { actual != target }
        Kind.ONLINE -> if (actual != null && actual < target) tr("音质已回退：") + AudioQuality.name(target) + " → " + AudioQuality.name(actual) else null
    }

    /** 用着流量且设了流量音质时，选择音质改的是 Wi-Fi 档位，这首不会变 */
    fun cellMessage(cell: Int): String = tr("正在用流量，按流量音质播放：") + AudioQuality.name(cell)
}
