package cc.catsuki.nekoplay

/**
 * 版本指纹的外形：[size]×[size] 格，[at] 是每格画什么。
 * '.' 空着；'B' 普通格子，颜色和深浅都由提交号算；'W' 压成暗部、'H' 压成中间调（翅膀）；'K' 喙、'E' 眼睛、'L' 腿是固定的颜色。
 */
class PrintShape private constructor(art: String?, val size: Int) {
    private val cells: String = art?.filterNot { it.isWhitespace() } ?: "B".repeat(size * size)
    init { require(cells.length == size * size) }

    fun at(i: Int): Char = cells[i]
    fun filled(i: Int): Boolean = cells[i] != '.'

    companion object {
        /** Beta、Nightly 的方块 */
        val SQUARE = PrintShape(null, VersionPrint.SIZE)

        /** Canary 的金丝雀 */
        val CANARY = PrintShape(
            """
        ................
        .........BBBB...
        ........BBBBBB..
        ........BBBEBBK.
        ........BBBBBBKK
        .......BBBBBBB..
        .....BBBBBBBBB..
        ....BWWWWWBBBB..
        ...BWHHHHWWBBB..
        ..TBWWWWWWWBBB..
        .TTTBWHHHWBBB...
        TTT..BWWWBBBB...
        TT.....BBBBB....
        ........L.L.....
        .......LL.LL....
        ................
            """,
            16,
        )
    }
}
