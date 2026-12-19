package com.minimal.pissh

enum class MouseTrackingMode {
    NONE,
    X10_NORMAL,
    BUTTON_EVENT,
    ANY_EVENT
}

const val MOUSE_BUTTON_LEFT = 0
const val MOUSE_WHEEL_UP = 64
const val MOUSE_WHEEL_DOWN = 65

fun encodeMouseEvent(
    button: Int,
    col1Based: Int,
    row1Based: Int,
    isPress: Boolean,
    sgrMode: Boolean
): ByteArray {
    val safeCol = col1Based.coerceAtLeast(1)
    val safeRow = row1Based.coerceAtLeast(1)
    return if (sgrMode) {
        val suffix = if (isPress) 'M' else 'm'
        "\u001B[<$button;$safeCol;$safeRow$suffix".toByteArray(Charsets.UTF_8)
    } else {
        val cb = (if (isPress) button else 3) + 32
        val cx = safeCol.coerceIn(1, 223) + 32
        val cy = safeRow.coerceIn(1, 223) + 32
        byteArrayOf(
            0x1B,
            '['.code.toByte(),
            'M'.code.toByte(),
            cb.toByte(),
            cx.toByte(),
            cy.toByte()
        )
    }
}
