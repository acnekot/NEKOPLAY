package cc.catsuki.nekoplay

import java.net.NetworkInterface

/** 桌面端：每 10 秒看一眼网卡和地址，变了就告诉插件（PluginLife.onNetwork）；只在 App 里开，测试不开 */
object DesktopNet {
    fun start() {
        Thread({
            var last = ""
            while (true) {
                runCatching {
                    val ups = NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback && !it.isVirtual }
                        .mapNotNull { n -> n.inetAddresses.toList().filter { !it.isLinkLocalAddress && !it.isLoopbackAddress }.takeIf { it.isNotEmpty() }?.let { n to it } }
                    val sig = ups.joinToString(";") { (n, a) -> n.name + "=" + a.joinToString(",") { it.hostAddress } }
                    // 换了网络：旧地址上留着备用的连接不通了，别拿来发请求
                    if (sig != last && last.isNotEmpty()) Http.client.connectionPool.evictAll()
                    last = sig
                    val kind = ups.firstOrNull()?.first?.let { n -> val s = (n.name + " " + n.displayName).lowercase(); if ("wl" in s || "wi-fi" in s || "wifi" in s || "wireless" in s) "wifi" else "ethernet" } ?: "none"
                    PluginLife.onNetwork(ups.isNotEmpty(), kind, Sha.hex(Sha.sha256(sig.encodeToByteArray())).take(16))
                }
                Thread.sleep(10_000)
            }
        }, "nk-net").apply { isDaemon = true }.start()
    }

    /** 从图片里认二维码（截图、照片都试：先当纯二维码，再仔细找） */
    fun qrText(bytes: ByteArray): String? = runCatching {
        val img = javax.imageio.ImageIO.read(bytes.inputStream()) ?: return null
        val px = img.getRGB(0, 0, img.width, img.height, null, 0, img.width)
        val bmp = com.google.zxing.BinaryBitmap(com.google.zxing.common.HybridBinarizer(com.google.zxing.RGBLuminanceSource(img.width, img.height, px)))
        listOf(mapOf(com.google.zxing.DecodeHintType.PURE_BARCODE to true), mapOf(com.google.zxing.DecodeHintType.TRY_HARDER to true)).firstNotNullOfOrNull { h ->
            runCatching { com.google.zxing.qrcode.QRCodeReader().decode(bmp, h).text }.getOrNull()
        }
    }.getOrNull()
}
