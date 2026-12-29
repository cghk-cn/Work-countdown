package com.lapoxa.workcountdown

/** lapoxa.com 色板 */
object Palette {
    const val BG = 0xFFF7F8FA.toInt()
    const val SURFACE = 0xFFFFFFFF.toInt()
    const val INK = 0xFF08090C.toInt()
    const val INK_2 = 0xFF3A3F49.toInt()
    const val MUTED = 0xFF5D636F.toInt()
    const val SOFT = 0xFF868C98.toInt()
    const val LINE = 0xFFE6E8EC.toInt()
    const val TRACK = 0xFFEEF0F3.toInt()
    const val BAND = 0xFFF4F5F7.toInt()
    const val DANGER = 0xFFB85D53.toInt()

    /** 返工時段範本協調色板（低飽和編輯風，唔用螢光色） */
    val TEMPLATE_COLORS = intArrayOf(
        0xFF2B3445.toInt(), // 深岩藍灰
        0xFF4A7C6F.toInt(), // 鼠尾草綠
        0xFFB57C3C.toInt(), // 暖赭黃
        0xFFB85D53.toInt(), // 陶土紅
        0xFF4A6FA5.toInt(), // 霧鋼藍
        0xFF7B5E86.toInt(), // 暮紫灰
        0xFF6F7D4E.toInt(), // 橄欖灰綠
        0xFF8C6F5A.toInt(), // 暖啡灰
    )

    fun templateColor(index: Int): Int =
        TEMPLATE_COLORS[Math.floorMod(index, TEMPLATE_COLORS.size)]

    /** 淡底色（約 12% 疊白，用喺月曆已指派格仔同膠囊底） */
    fun templateTint(index: Int): Int {
        val c = templateColor(index)
        val r = ((c shr 16) and 0xFF)
        val g = ((c shr 8) and 0xFF)
        val b = (c and 0xFF)
        val br = (255 + ((r - 255) * 34) / 255).coerceIn(0, 255)
        val bg = (255 + ((g - 255) * 34) / 255).coerceIn(0, 255)
        val bb = (255 + ((b - 255) * 34) / 255).coerceIn(0, 255)
        return (0xFF shl 24) or (br shl 16) or (bg shl 8) or bb
    }

    /** 淡邊框色（約 28% 疊白） */
    fun templateBorder(index: Int): Int {
        val c = templateColor(index)
        val r = ((c shr 16) and 0xFF)
        val g = ((c shr 8) and 0xFF)
        val b = (c and 0xFF)
        val br = (255 + ((r - 255) * 72) / 255).coerceIn(0, 255)
        val bg = (255 + ((g - 255) * 72) / 255).coerceIn(0, 255)
        val bb = (255 + ((b - 255) * 72) / 255).coerceIn(0, 255)
        return (0xFF shl 24) or (br shl 16) or (bg shl 8) or bb
    }
}
