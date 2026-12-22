package cc.catsuki.nekoplay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontFamily
import java.io.File

/**
 * 自定义字体：从本地导入一个 TTF / OTF（含 TTC）文件当界面字体。
 * 文件复制到应用目录 fonts/custom-font，名字存在设置里；恢复默认时删掉文件，字体换回 Inter
 */
object CustomFont {
    var family by mutableStateOf<FontFamily?>(null)
        private set
    var name by mutableStateOf("")
        private set
    private val file get() = File(Plat.impl.filesDir, "fonts/custom-font")
    val has get() = file.isFile

    fun load(): FontFamily? {
        family?.let { return it }
        val f = file
        if (!f.isFile) return null
        name = Plat.prefs("ui").getString("font_custom_name", "") ?: ""
        family = runCatching { Plat.impl.fontFrom(f) }.getOrNull()
        return family
    }

    /** 文件头：TrueType 00010000 / 'true'，OpenType 'OTTO'，字体集 'ttcf' */
    fun looksLikeFont(b: ByteArray): Boolean {
        if (b.size < 64) return false
        val tag = latin1(b, 0, 4)
        return tag == "OTTO" || tag == "true" || tag == "ttcf" || (b[0].toInt() == 0 && b[1].toInt() == 1 && b[2].toInt() == 0 && b[3].toInt() == 0)
    }

    /** 导入：成功返回 null，失败返回给人看的原因 */
    fun import(bytes: ByteArray): String? {
        if (!looksLikeFont(bytes)) return "不是 TTF / OTF 字体文件"
        val f = file
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, "custom-font.tmp")
        runCatching { tmp.writeBytes(bytes) }.getOrElse { return "保存字体失败" }
        val fam = runCatching { Plat.impl.fontFrom(tmp) }.getOrNull()
        if (fam == null) { tmp.delete(); return "这个平台不支持导入字体" }
        f.delete()
        if (!tmp.renameTo(f)) { runCatching { tmp.copyTo(f, overwrite = true); tmp.delete() }.getOrElse { return "保存字体失败" } }
        family = Plat.impl.fontFrom(f) ?: fam
        name = fontName(bytes) ?: "导入的字体"
        Plat.prefs("ui").edit().putString("font_custom_name", name).apply()
        Typo.set(2)
        return null
    }

    fun clear() {
        file.delete()
        family = null; name = ""
        Plat.prefs("ui").edit().putString("font_custom_name", "").apply()
        if (Typo.sans == 2) Typo.set(1)
    }

    // iOS 上没有 java.nio 的字符集，两种编码手动解
    private fun latin1(b: ByteArray, at: Int, len: Int) = buildString { for (i in at until at + len) append((b[i].toInt() and 0xFF).toChar()) }
    private fun utf16be(b: ByteArray, at: Int, len: Int) = buildString {
        var i = at
        while (i + 1 < at + len) { append((((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)).toChar()); i += 2 }
    }

    /** 从 name 表读字体全名（ID 4，没有就用家族名 ID 1）；读不出来返回 null */
    internal fun fontName(b: ByteArray): String? = runCatching {
        fun u16(o: Int) = ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)
        fun u32(o: Int) = (u16(o).toLong() shl 16) or u16(o + 2).toLong()
        val base = if (latin1(b, 0, 4) == "ttcf") u32(12).toInt() else 0
        val n = u16(base + 4)
        val tbl = (0 until n).map { base + 12 + it * 16 }.firstOrNull { latin1(b, it, 4) == "name" } ?: return null
        val off = u32(tbl + 8).toInt()
        val count = u16(off + 2); val strs = off + u16(off + 4)
        val recs = (0 until count).map { off + 6 + it * 12 }
        fun read(id: Int): String? {
            val r = recs.filter { u16(it + 6) == id }.sortedBy { if (u16(it) == 3) 0 else 1 }.firstOrNull() ?: return null
            val len = u16(r + 8); val at = strs + u16(r + 10)
            return if (u16(r) == 3 || u16(r) == 0) utf16be(b, at, len) else latin1(b, at, len)
        }
        (read(4) ?: read(1))?.trim()?.takeIf { it.isNotEmpty() }?.take(40)
    }.getOrNull()
}
