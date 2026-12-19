package com.minimal.pissh

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.text.AnnotatedString
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalFeaturesTest {

    @Test
    fun `findSearchMatches handles case insensitivity multiple hits and empty query`() {
        val lines = listOf(
            AnnotatedString("Error: failed to connect"),
            AnnotatedString("retrying error error check"),
            AnnotatedString("all good")
        )

        assertTrue(findSearchMatches(lines, "").isEmpty())

        val matches = findSearchMatches(lines, "error", ignoreCase = true)
        assertEquals(3, matches.size)
        assertEquals(TerminalSearchMatch(0, 0, 5), matches[0])
        assertEquals(TerminalSearchMatch(1, 9, 14), matches[1])
        assertEquals(TerminalSearchMatch(1, 15, 20), matches[2])

        val row1Highlights = getSearchHighlightsForRow(matches, activeMatchIndex = 2, row = 1)
        assertEquals(2, row1Highlights.size)
        assertEquals((9 until 14) to false, row1Highlights[0])
        assertEquals((15 until 20) to true, row1Highlights[1])
    }

    @Test
    fun `encodeMouseEvent produces valid SGR and X10 sequences`() {
        val sgrPress = encodeMouseEvent(MOUSE_BUTTON_LEFT, 12, 5, isPress = true, sgrMode = true)
        assertEquals("\u001B[<0;12;5M", String(sgrPress, Charsets.UTF_8))

        val sgrRelease = encodeMouseEvent(MOUSE_BUTTON_LEFT, 12, 5, isPress = false, sgrMode = true)
        assertEquals("\u001B[<0;12;5m", String(sgrRelease, Charsets.UTF_8))

        val sgrWheelUp = encodeMouseEvent(MOUSE_WHEEL_UP, 3, 4, isPress = true, sgrMode = true)
        assertEquals("\u001B[<64;3;4M", String(sgrWheelUp, Charsets.UTF_8))

        val sgrWheelDown = encodeMouseEvent(MOUSE_WHEEL_DOWN, 3, 4, isPress = true, sgrMode = true)
        assertEquals("\u001B[<65;3;4M", String(sgrWheelDown, Charsets.UTF_8))

        val x10Press = encodeMouseEvent(MOUSE_BUTTON_LEFT, 300, 0, isPress = true, sgrMode = false)
        assertArrayEquals(
            byteArrayOf(0x1B, '['.code.toByte(), 'M'.code.toByte(), 32, (223 + 32).toByte(), 33),
            x10Press
        )
    }

    @Test
    fun `mapHardwareKeyToBytes fixes Ctrl Alt Shift-Tab and arrow modifiers`() {
        // Ctrl+C when Android strips unicodeChar to 0
        val ctrlC = mapHardwareKeyToBytes(
            key = Key.C,
            unicodeChar = 0,
            unmodUnicodeChar = 'c'.code,
            isCtrl = true,
            isAlt = false,
            isShift = false
        )
        assertEquals(HardwareKeyAction.SendCtrl('c'), ctrlC)

        // Alt+B
        val altB = mapHardwareKeyToBytes(
            key = Key.B,
            unicodeChar = 0,
            unmodUnicodeChar = 'b'.code,
            isCtrl = false,
            isAlt = true,
            isShift = false
        )
        assertTrue(altB is HardwareKeyAction.SendRaw)
        assertArrayEquals(byteArrayOf(0x1B, 'b'.code.toByte()), (altB as HardwareKeyAction.SendRaw).bytes)

        // Ctrl+Alt+X
        val ctrlAltX = mapHardwareKeyToBytes(
            key = Key.X,
            unicodeChar = 0,
            unmodUnicodeChar = 0,
            isCtrl = true,
            isAlt = true,
            isShift = false
        )
        assertTrue(ctrlAltX is HardwareKeyAction.SendRaw)
        assertArrayEquals(byteArrayOf(0x1B, 0x18), (ctrlAltX as HardwareKeyAction.SendRaw).bytes)

        // Shift+Tab
        val shiftTab = mapHardwareKeyToBytes(
            key = Key.Tab,
            unicodeChar = 0,
            unmodUnicodeChar = 0,
            isCtrl = false,
            isAlt = false,
            isShift = true
        )
        assertEquals(HardwareKeyAction.SendVt100("\u001B[Z"), shiftTab)

        // Ctrl+Arrow Right & Alt+Arrow Left
        assertEquals(
            HardwareKeyAction.SendVt100("\u001B[1;5C"),
            mapHardwareKeyToBytes(Key.DirectionRight, 0, 0, isCtrl = true, isAlt = false, isShift = false)
        )
        assertEquals(
            HardwareKeyAction.SendVt100("\u001B[1;3D"),
            mapHardwareKeyToBytes(Key.DirectionLeft, 0, 0, isCtrl = false, isAlt = true, isShift = false)
        )
    }
}
