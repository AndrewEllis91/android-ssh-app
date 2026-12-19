package com.minimal.pissh

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnsiTerminalBufferTest {

    @Test
    fun `strips Raspberry Pi bash OSC window title and preserves text`() {
        val buffer = AnsiTerminalBuffer()
        val rawPrompt = "\u001B]0;pi@raspberrypi: ~\u0007\u001B[01;32mpi@raspberrypi\u001B[00m:\u001B[01;34m~\u001B[00m$ ls -la\r\ntotal 32"
        val lines = buffer.appendBytes(rawPrompt.toByteArray(Charsets.UTF_8))

        assertEquals(listOf("pi@raspberrypi:~$ ls -la", "total 32"), lines.map { it.text })
    }

    @Test
    fun `handles carriage return progress overwrites and backspace erase`() {
        val buffer = AnsiTerminalBuffer()
        buffer.appendBytes("Downloading 10%\rDownloading 100%\r\n".toByteArray(Charsets.UTF_8))
        val lines = buffer.appendBytes("docker pss\b\u001B[K".toByteArray(Charsets.UTF_8))

        assertEquals(listOf("Downloading 100%", "docker ps"), lines.map { it.text })
    }

    @Test
    fun `handles CSI 2J and bash Ctrl+L clear screen sequences`() {
        val buffer = AnsiTerminalBuffer()
        buffer.appendBytes("line 1\r\nline 2\r\n".toByteArray(Charsets.UTF_8))
        val linesAfter2J = buffer.appendBytes("\u001B[2J\u001B[Htop - 22:00:00".toByteArray(Charsets.UTF_8))
        assertEquals(listOf("top - 22:00:00"), linesAfter2J.map { it.text })
    }

    @Test
    fun `does not wipe previous command output when zsh sends CSI J on new prompt`() {
        val buffer = AnsiTerminalBuffer()
        buffer.appendBytes("command output line 1\r\ncommand output line 2\r\n".toByteArray(Charsets.UTF_8))
        val lines = buffer.appendBytes("pi@host$ \u001B[J".toByteArray(Charsets.UTF_8))
        assertEquals(listOf("command output line 1", "command output line 2", "pi@host$ "), lines.map { it.text })
    }

    @Test
    fun `parses zsh autosuggestion grey color and standard prompt colors`() {
        val buffer = AnsiTerminalBuffer()
        // Prompt in green + blue, and autosuggestion in color 8 (faint grey)
        val promptAndSuggestion = "\u001B[32mpi\u001B[m@\u001B[34mhost\u001B[m$ git st\u001B[38;5;8matus\u001B[m"
        val lines = buffer.appendBytes(promptAndSuggestion.toByteArray(Charsets.UTF_8))
        assertEquals("pi@host$ git status", lines[0].text)
        val atusSpan = lines[0].spanStyles.find { it.start == "pi@host$ git st".length }
        assertNotNull(atusSpan)
        assertEquals(FaintTerminalFgColor, atusSpan?.item?.color)
    }

    @Test
    fun `decodes multi-byte UTF-8 characters split across TCP packet boundaries`() {
        val buffer = AnsiTerminalBuffer()
        // '─' is U+2500 -> UTF-8 bytes: 0xE2, 0x94, 0x80
        val packet1 = byteArrayOf('A'.code.toByte(), 0xE2.toByte(), 0x94.toByte())
        val packet2 = byteArrayOf(0x80.toByte(), 'B'.code.toByte())

        buffer.appendBytes(packet1)
        val lines = buffer.appendBytes(packet2)
        assertEquals(listOf("A─B"), lines.map { it.text })
    }

    @Test
    fun `computes ASCII control codes from latched CTRL character`() {
        assertEquals(0x03.toByte(), AnsiTerminalBuffer.computeCtrlByte('c'))
        assertEquals(0x03.toByte(), AnsiTerminalBuffer.computeCtrlByte('C'))
        assertEquals(0x04.toByte(), AnsiTerminalBuffer.computeCtrlByte('d'))
        assertEquals(0x1A.toByte(), AnsiTerminalBuffer.computeCtrlByte('z'))
    }

    @Test
    fun `tracks cursor row and column as characters and newlines are processed`() {
        val buffer = AnsiTerminalBuffer()
        assertEquals(0, buffer.currentCursorRow)
        assertEquals(0, buffer.currentCursorCol)
        assertTrue(buffer.isCursorVisible)

        buffer.appendBytes("pi@raspberrypi:~$ ".toByteArray(Charsets.UTF_8))
        assertEquals(0, buffer.currentCursorRow)
        assertEquals(18, buffer.currentCursorCol)

        buffer.appendBytes("ls\r\n".toByteArray(Charsets.UTF_8))
        assertEquals(1, buffer.currentCursorRow)
        assertEquals(0, buffer.currentCursorCol)
    }

    @Test
    fun `handles cursor back and forward movement within a line`() {
        val buffer = AnsiTerminalBuffer()
        buffer.appendBytes("echo hello".toByteArray(Charsets.UTF_8))
        assertEquals(10, buffer.currentCursorCol)

        // Move cursor back 5 characters (CSI 5 D)
        buffer.appendBytes("\u001B[5D".toByteArray(Charsets.UTF_8))
        assertEquals(5, buffer.currentCursorCol)

        // Move cursor forward 2 characters (CSI 2 C)
        buffer.appendBytes("\u001B[2C".toByteArray(Charsets.UTF_8))
        assertEquals(7, buffer.currentCursorCol)

        // Move cursor to column 3 (CSI 3 G -> 0-based col 2)
        buffer.appendBytes("\u001B[3G".toByteArray(Charsets.UTF_8))
        assertEquals(2, buffer.currentCursorCol)
    }

    @Test
    fun `handles cursor up and down for multi-line block of text navigation and editing`() {
        val buffer = AnsiTerminalBuffer()
        buffer.appendBytes("first line\r\nsecond line\r\nthird line".toByteArray(Charsets.UTF_8))
        assertEquals(2, buffer.currentCursorRow)
        assertEquals(10, buffer.currentCursorCol)

        // Move cursor up 2 lines (CSI 2 A)
        buffer.appendBytes("\u001B[2A".toByteArray(Charsets.UTF_8))
        assertEquals(0, buffer.currentCursorRow)

        // Move cursor to beginning of line (col 0) and edit
        buffer.appendBytes("\rEDITED ".toByteArray(Charsets.UTF_8))
        val lines = buffer.snapshot()
        assertEquals("EDITED ine", lines[0].text)

        // Move cursor down 1 line (CSI 1 B)
        buffer.appendBytes("\u001B[1B".toByteArray(Charsets.UTF_8))
        assertEquals(1, buffer.currentCursorRow)
    }

    @Test
    fun `handles DEC cursor visibility mode 25h and 25l`() {
        val buffer = AnsiTerminalBuffer()
        assertTrue(buffer.isCursorVisible)

        // Hide cursor (CSI ? 25 l)
        buffer.appendBytes("\u001B[?25l".toByteArray(Charsets.UTF_8))
        assertFalse(buffer.isCursorVisible)

        // Show cursor (CSI ? 25 h)
        buffer.appendBytes("\u001B[?25h".toByteArray(Charsets.UTF_8))
        assertTrue(buffer.isCursorVisible)
    }

    @Test
    fun `handles cursor save and restore with ESC 7 and 8`() {
        val buffer = AnsiTerminalBuffer()
        buffer.appendBytes("hello\r\nworld".toByteArray(Charsets.UTF_8))
        assertEquals(1, buffer.currentCursorRow)
        assertEquals(5, buffer.currentCursorCol)

        // Save cursor position (ESC 7)
        buffer.appendBytes("\u001B7".toByteArray(Charsets.UTF_8))

        // Move to line 0, col 0
        buffer.appendBytes("\u001B[1A\r".toByteArray(Charsets.UTF_8))
        assertEquals(0, buffer.currentCursorRow)
        assertEquals(0, buffer.currentCursorCol)

        // Restore cursor position (ESC 8)
        buffer.appendBytes("\u001B8".toByteArray(Charsets.UTF_8))
        assertEquals(1, buffer.currentCursorRow)
        assertEquals(5, buffer.currentCursorCol)
    }

    @Test
    fun `buildLineWithCursor renders block cursor at end of line and inverts existing character`() {
        val cursorColor = Color(0xFF58A6FF)
        val cursorTextColor = Color(0xFF0D1117)

        // 1. Cursor at end of line
        val lineAtEnd = AnnotatedString("pi@raspberrypi:~$ ")
        val renderedAtEnd = buildLineWithCursor(lineAtEnd, cursorCol = 18, cursorColor = cursorColor, cursorTextColor = cursorTextColor)
        assertEquals("pi@raspberrypi:~$ █", renderedAtEnd.text)
        val endCursorSpan = renderedAtEnd.spanStyles.find { it.start == 18 && it.end == 19 }
        assertNotNull(endCursorSpan)
        assertEquals(cursorColor, endCursorSpan?.item?.color)

        // 2. Cursor in middle of line on non-space character
        val lineMid = AnnotatedString("echo hello")
        val renderedMid = buildLineWithCursor(lineMid, cursorCol = 5, cursorColor = cursorColor, cursorTextColor = cursorTextColor)
        assertEquals("echo hello", renderedMid.text)
        val midCursorSpan = renderedMid.spanStyles.find { it.start == 5 && it.end == 6 }
        assertNotNull(midCursorSpan)
        assertEquals(cursorColor, midCursorSpan?.item?.background)
        assertEquals(cursorTextColor, midCursorSpan?.item?.color)
        assertEquals(FontWeight.Bold, midCursorSpan?.item?.fontWeight)

        // 3. Cursor on a space character
        val renderedSpace = buildLineWithCursor(lineMid, cursorCol = 4, cursorColor = cursorColor, cursorTextColor = cursorTextColor)
        assertEquals("echo█hello", renderedSpace.text)
        val spaceCursorSpan = renderedSpace.spanStyles.find { it.start == 4 && it.end == 5 }
        assertNotNull(spaceCursorSpan)
        assertEquals(cursorColor, spaceCursorSpan?.item?.color)
    }

    @Test
    fun `handles VT100 delayed auto-wrap without double-wrapping exact width divider lines`() {
        val buffer = AnsiTerminalBuffer(initialCols = 55, initialRows = 50)
        val divider = "─".repeat(55)
        // Exact 55-col divider followed by \r\n should stay on 1 row, not wrap into 2 rows
        val lines = buffer.appendBytes("$divider\r\n> jhfjf\r\n$divider".toByteArray(Charsets.UTF_8))
        assertEquals(listOf(divider, "> jhfjf", divider), lines.map { it.text })
        assertEquals(2, buffer.currentCursorRow)
        assertEquals(54, buffer.currentCursorCol)
    }

    @Test
    fun `wraps lines exceeding terminal width and keeps relative cursor-up math aligned`() {
        val buffer = AnsiTerminalBuffer(initialCols = 20, initialRows = 10)
        // 30 chars on a 20-col terminal wraps into row 0 (20 chars) and row 1 (10 chars)
        buffer.appendBytes(("A".repeat(20) + "B".repeat(10)).toByteArray(Charsets.UTF_8))
        assertEquals(1, buffer.currentCursorRow)
        assertEquals(10, buffer.currentCursorCol)

        // Moving up 1 row returns to row 0
        val lines = buffer.appendBytes("\u001B[1A\rX".toByteArray(Charsets.UTF_8))
        assertEquals(0, buffer.currentCursorRow)
        assertEquals("X" + "A".repeat(19), lines[0].text)
        assertEquals("B".repeat(10), lines[1].text)
    }

    @Test
    fun `handles TUI redraw cycles with CSI J, CSI B, and CSI 2K without cursor drift`() {
        val buffer = AnsiTerminalBuffer(initialCols = 55, initialRows = 50)
        val border = "─".repeat(55)
        // Frame 1: draw top border, input prompt, bottom border, blank line (via CSI B), and footer, then move cursor up to prompt
        val frame1 = "$border\r\n> j\r\n$border\r\n\u001B[1BGemini 3.8 Flash\u001B[3A\u001B[4G"
        buffer.appendBytes(frame1.toByteArray(Charsets.UTF_8))
        assertEquals(1, buffer.currentCursorRow)
        assertEquals(3, buffer.currentCursorCol)

        // Frame 2: TUI moves to top of block, erases to end of screen (CSI J), and redraws with CSI B for blank line
        val frame2 = "\u001B[1A\r\u001B[J$border\r\n> jh\r\n$border\r\n\u001B[1BGemini 3.8 Flash\u001B[3A\u001B[5G"
        val lines = buffer.appendBytes(frame2.toByteArray(Charsets.UTF_8))
        assertEquals(listOf(border, "> jh", border, "", "Gemini 3.8 Flash"), lines.map { it.text })
        assertEquals(1, buffer.currentCursorRow)
        assertEquals(4, buffer.currentCursorCol)

        // CSI 2K erases line without resetting cursorCol
        buffer.appendBytes("\u001B[2K".toByteArray(Charsets.UTF_8))
        assertEquals(4, buffer.currentCursorCol)
    }

    @Test
    fun `parses 24-bit TrueColor foreground and background without triggering faint or reset codes`() {
        val buffer = AnsiTerminalBuffer()
        // TrueColor fg (255, 128, 0) and TrueColor bg (20, 40, 60) — note '2' and '0' inside RGB params!
        val seq = "\u001B[38;2;255;128;0;48;2;20;40;60mLogo\u001B[0m"
        val lines = buffer.appendBytes(seq.toByteArray(Charsets.UTF_8))
        assertEquals("Logo", lines[0].text)
        val span = lines[0].spanStyles.firstOrNull()
        assertNotNull(span)
        assertEquals(Color(255, 128, 0), span?.item?.color)
        assertEquals(Color(20, 40, 60), span?.item?.background)
    }

    @Test
    fun `replies to DSR 6n cursor position query and supports alternate screen buffer`() {
        val buffer = AnsiTerminalBuffer(initialCols = 55, initialRows = 50)
        var dsrReply: String? = null
        buffer.onResponse = { bytes -> dsrReply = String(bytes, Charsets.UTF_8) }

        buffer.appendBytes("shell line 1\r\npi$ ".toByteArray(Charsets.UTF_8))
        buffer.appendBytes("\u001B[6n".toByteArray(Charsets.UTF_8))
        assertEquals("\u001B[2;5R", dsrReply)

        // Enter alternate screen (?1049h), draw TUI, then exit (?1049l) and verify shell history restored
        val altLines = buffer.appendBytes("\u001B[?1049h\u001B[Hhtop running".toByteArray(Charsets.UTF_8))
        assertTrue(buffer.isInAltScreen)
        assertEquals(listOf("htop running"), altLines.map { it.text })

        val restoredLines = buffer.appendBytes("\u001B[?1049l".toByteArray(Charsets.UTF_8))
        assertFalse(buffer.isInAltScreen)
        assertEquals(listOf("shell line 1", "pi$ "), restoredLines.map { it.text })
        assertEquals(1, buffer.currentCursorRow)
        assertEquals(4, buffer.currentCursorCol)
    }

    @Test
    fun `ignores Kitty keyboard protocol and modifyOtherKeys without triggering SCORC or SGR`() {
        val buffer = AnsiTerminalBuffer(initialCols = 60, initialRows = 24)
        // Save cursor at (0, 0) implicitly, then move to row 5, col 10
        buffer.appendBytes("\u001B[6;11H".toByteArray(Charsets.UTF_8))
        assertEquals(5, buffer.currentCursorRow)
        assertEquals(10, buffer.currentCursorCol)

        // Kitty keyboard protocol sequences (>1u, =1;1u, <u, ?u) and modifyOtherKeys (>4;2m)
        buffer.appendBytes("\u001B[>1u\u001B[=1;1u\u001B[<u\u001B[?u\u001B[>4;2mTyped".toByteArray(Charsets.UTF_8))
        assertEquals(5, buffer.currentCursorRow)
        assertEquals(15, buffer.currentCursorCol)
        assertEquals("Typed", buffer.snapshot()[5].text.trim())

        // modifyOtherKeys >4;2m must not apply underline or faint SGR
        val span = buffer.snapshot()[5].spanStyles.firstOrNull { it.item.textDecoration == TextDecoration.Underline || it.item.color == FaintTerminalFgColor }
        assertEquals(null, span)
    }

    @Test
    fun `bare LF preserves column while CRLF and LNM reset column to zero`() {
        val buffer = AnsiTerminalBuffer(initialCols = 40, initialRows = 10)
        buffer.appendBytes("ABCDE\nFG".toByteArray(Charsets.UTF_8))
        assertEquals(1, buffer.currentCursorRow)
        assertEquals(7, buffer.currentCursorCol)
        assertEquals("     FG", buffer.snapshot()[1].text)

        // Enable LNM (CSI 20 h): bare LF resets column to 0
        buffer.appendBytes("\u001B[20h\nHI".toByteArray(Charsets.UTF_8))
        assertEquals(2, buffer.currentCursorRow)
        assertEquals(2, buffer.currentCursorCol)
        assertEquals("HI", buffer.snapshot()[2].text)

        // Disable LNM (CSI 20 l)
        buffer.appendBytes("\u001B[20l\r\nJK".toByteArray(Charsets.UTF_8))
        assertEquals(3, buffer.currentCursorRow)
        assertEquals(2, buffer.currentCursorCol)
    }

    @Test
    fun `alt screen resize shrinks lines to rows so stale bottom rows cannot linger`() {
        val buffer = AnsiTerminalBuffer(initialCols = 60, initialRows = 40)
        buffer.appendBytes("\u001B[?1049h".toByteArray(Charsets.UTF_8))
        buffer.appendBytes("\u001B[38;1H> stale input".toByteArray(Charsets.UTF_8))
        assertEquals(38, buffer.snapshot().size)

        // Soft keyboard opens, shrinking viewport from 40 to 20 rows
        buffer.resize(60, 20)
        val snap = buffer.captureSnapshot()
        assertEquals(20, snap.lines.size)
        assertEquals(0, snap.viewportTop)
        assertTrue(snap.cursorRow in 0 until 20)
    }

    @Test
    fun `cursor movement clamps to viewport and scroll region without climbing into scrollback`() {
        val buffer = AnsiTerminalBuffer(initialCols = 40, initialRows = 5)
        // Generate 8 lines so viewportTop moves to 3 (rows 3..7 visible)
        for (i in 0..7) {
            buffer.appendBytes("line$i".toByteArray(Charsets.UTF_8))
            if (i < 7) buffer.appendBytes("\r\n".toByteArray(Charsets.UTF_8))
        }
        assertEquals(3, buffer.currentViewportTop)
        assertEquals(7, buffer.currentCursorRow)

        // CSI 99 A and CSI 99 F must stop at viewportTop (3), not climb into scrollback (0..2)
        buffer.appendBytes("\u001B[99A".toByteArray(Charsets.UTF_8))
        assertEquals(3, buffer.currentCursorRow)
        buffer.appendBytes("\u001B[99F".toByteArray(Charsets.UTF_8))
        assertEquals(3, buffer.currentCursorRow)
        assertEquals(0, buffer.currentCursorCol)

        // CSI 999 B / E / H / d must clamp to viewportTop + rows - 1 (row 7) and not allocate runaway lines
        buffer.appendBytes("\u001B[999B".toByteArray(Charsets.UTF_8))
        assertEquals(7, buffer.currentCursorRow)
        assertEquals(8, buffer.snapshot().size)

        buffer.appendBytes("\u001B[999;1H".toByteArray(Charsets.UTF_8))
        assertEquals(7, buffer.currentCursorRow)
        assertEquals(8, buffer.snapshot().size)

        buffer.appendBytes("\u001B[999d".toByteArray(Charsets.UTF_8))
        assertEquals(7, buffer.currentCursorRow)
        assertEquals(8, buffer.snapshot().size)
    }

    @Test
    fun `CSI 2J preserves scrollback and cursor position while CSI 3J clears scrollback`() {
        val buffer = AnsiTerminalBuffer(initialCols = 40, initialRows = 5)
        for (i in 0..6) {
            buffer.appendBytes("hist$i".toByteArray(Charsets.UTF_8))
            if (i < 6) buffer.appendBytes("\r\n".toByteArray(Charsets.UTF_8))
        }
        assertEquals(2, buffer.currentViewportTop)
        // Move cursor to viewport row 2, col 4 (absolute row 4, col 4)
        buffer.appendBytes("\u001B[3;5H".toByteArray(Charsets.UTF_8))
        assertEquals(4, buffer.currentCursorRow)
        assertEquals(4, buffer.currentCursorCol)

        // CSI 2J clears visible viewport without moving cursor and keeps scrollback lines 0..1
        buffer.appendBytes("\u001B[2J".toByteArray(Charsets.UTF_8))
        assertEquals(4, buffer.currentCursorRow)
        assertEquals(4, buffer.currentCursorCol)
        assertEquals(2, buffer.currentViewportTop)
        val after2J = buffer.snapshot().map { it.text }
        assertEquals("hist0", after2J[0])
        assertEquals("hist1", after2J[1])

        // CSI 3J clears scrollback above viewportTop
        buffer.appendBytes("\u001B[3J".toByteArray(Charsets.UTF_8))
        assertEquals(0, buffer.currentViewportTop)
        assertEquals(2, buffer.currentCursorRow)
    }

    @Test
    fun `parses ISO-8613-6 colon SGR subparameters without resetting style`() {
        val buffer = AnsiTerminalBuffer()
        val seq = "\u001B[38:2::255:128:0;48:2::20:40:60;4:3;58:2::10:20:30mStyled\u001B[0m"
        val lines = buffer.appendBytes(seq.toByteArray(Charsets.UTF_8))
        assertEquals("Styled", lines[0].text)
        val span = lines[0].spanStyles.firstOrNull()
        assertNotNull(span)
        assertEquals(Color(255, 128, 0), span?.item?.color)
        assertEquals(Color(20, 40, 60), span?.item?.background)
        assertEquals(TextDecoration.Underline, span?.item?.textDecoration)
    }

    @Test
    fun `handles CSI b REP to repeat preceding graphic character`() {
        val buffer = AnsiTerminalBuffer(initialCols = 40, initialRows = 10)
        val lines = buffer.appendBytes("─\u001B[9b".toByteArray(Charsets.UTF_8))
        assertEquals("─".repeat(10), lines[0].text)
        assertEquals(10, buffer.currentCursorCol)
    }

    @Test
    fun `handles wide BMP and supplementary emojis cleanly and strips pad on selection extract`() {
        val buffer = AnsiTerminalBuffer(initialCols = 20, initialRows = 5)
        // '✨' (width 2) + '🤖' (width 2) + 'A'
        val lines = buffer.appendBytes("✨🤖A".toByteArray(Charsets.UTF_8))
        assertEquals(5, buffer.currentCursorCol)
        val extracted = TerminalSelection(0, 0, 0, 4).extractText(lines)
        assertEquals("✨🤖A", extracted)

        // Wide char at col 19 (last column of 20-col terminal) wraps cleanly onto next row
        buffer.appendBytes("\r\n".toByteArray(Charsets.UTF_8))
        val wrapped = buffer.appendBytes("${"a".repeat(19)}🤖".toByteArray(Charsets.UTF_8))
        assertEquals("a".repeat(19), wrapped[1].text)
        assertEquals("🤖", wrapped[2].text)
        assertEquals(2, buffer.currentCursorRow)
        assertEquals(2, buffer.currentCursorCol)
    }

    @Test
    fun `replies to DECRQM, DA2, XTWINOPS 18t, OSC 10 and 11, and tracks bracketed paste`() {
        val buffer = AnsiTerminalBuffer(initialCols = 80, initialRows = 24)
        val replies = mutableListOf<String>()
        buffer.onResponse = { bytes -> replies.add(String(bytes, Charsets.UTF_8)) }

        buffer.appendBytes("\u001B[?2026h\u001B[?2026\$p".toByteArray(Charsets.UTF_8))
        buffer.appendBytes("\u001B[>c".toByteArray(Charsets.UTF_8))
        buffer.appendBytes("\u001B[18t".toByteArray(Charsets.UTF_8))
        buffer.appendBytes("\u001B]10;?\u0007".toByteArray(Charsets.UTF_8))
        buffer.appendBytes("\u001B]11;?\u001B\\".toByteArray(Charsets.UTF_8))
        buffer.appendBytes("\u001B[?2004h".toByteArray(Charsets.UTF_8))

        assertTrue(buffer.isBracketedPaste)
        assertEquals(
            listOf(
                "\u001B[?2026;1\$y",
                "\u001B[>0;10;1c",
                "\u001B[8;24;80t",
                "\u001B]10;rgb:e6e6/eded/f3f3\u0007",
                "\u001B]11;rgb:0d0d/1111/1717\u001B\\"
            ),
            replies
        )

        buffer.appendBytes("\u001B[?2004l".toByteArray(Charsets.UTF_8))
        assertFalse(buffer.isBracketedPaste)
    }

    @Test
    fun `simulates agy TUI session with probes, resize shrink, sync output, and typed echo`() {
        val buffer = AnsiTerminalBuffer(initialCols = 50, initialRows = 30)
        val replies = mutableListOf<String>()
        buffer.onResponse = { bytes -> replies.add(String(bytes, Charsets.UTF_8)) }

        // Startup: alt-screen, Kitty keyboard protocol, modifyOtherKeys, bracketed paste, capability queries
        buffer.appendBytes(
            ("\u001B[?1049h\u001B[?2004h\u001B[>1u\u001B[>4;2m" +
                "\u001B[>c\u001B[18t\u001B[?2026\$p").toByteArray(Charsets.UTF_8)
        )
        assertTrue(buffer.isInAltScreen)
        assertEquals(3, replies.size)

        // Draw initial 30-row TUI with prompt box at row 28
        val border = "─".repeat(50)
        buffer.appendBytes(
            ("\u001B[?2026h\u001B[2J\u001B[H✨ agy TUI" +
                "\u001B[28;1H$border\r\n> \u001B[30;1H$border\u001B[29;3H\u001B[?2026l").toByteArray(Charsets.UTF_8)
        )
        assertEquals(28, buffer.currentCursorRow)
        assertEquals(2, buffer.currentCursorCol)

        // Soft keyboard opens -> resize to 16 rows, then TUI redraws inside 16 rows
        buffer.resize(50, 16)
        assertEquals(16, buffer.captureSnapshot().lines.size)

        // TUI uses bare \n (cud1) and REP '─' after SIGWINCH redraw, then user types "hello"
        buffer.appendBytes(
            ("\u001B[?2026h\u001B[2J\u001B[H✨ agy TUI" +
                "\u001B[14;1H─\u001B[49b\n\r> hello\u001B[16;1H─\u001B[49b\u001B[15;8H\u001B[?2026l").toByteArray(Charsets.UTF_8)
        )
        val snap = buffer.captureSnapshot()
        assertEquals(16, snap.lines.size)
        assertEquals(0, snap.viewportTop)
        assertEquals(border, snap.lines[13].text)
        assertEquals("> hello", snap.lines[14].text)
        assertEquals(border, snap.lines[15].text)
        assertEquals(14, snap.cursorRow)
        assertEquals(7, snap.cursorCol)
    }

    @Test
    fun `evicts oldest scrollback lines at O(1) once maxLines is exceeded`() {
        val buffer = AnsiTerminalBuffer(maxLines = 10, initialCols = 40, initialRows = 5)
        for (i in 0 until 25) {
            buffer.appendBytes("row$i".toByteArray(Charsets.UTF_8))
            if (i < 24) buffer.appendBytes("\r\n".toByteArray(Charsets.UTF_8))
        }
        val snap = buffer.captureSnapshot()
        assertEquals(10, snap.lines.size)
        assertEquals((15..24).map { "row$it" }, snap.lines.map { it.text })
        assertEquals(9, snap.cursorRow)
        assertEquals(5, snap.viewportTop)
    }

    @Test
    fun `handles omitted and colon CSI parameters cleanly without allocations`() {
        val buffer = AnsiTerminalBuffer(initialCols = 40, initialRows = 10)
        buffer.appendBytes("\u001B[5;10H".toByteArray(Charsets.UTF_8))
        assertEquals(4, buffer.currentCursorRow)
        assertEquals(9, buffer.currentCursorCol)

        // Omitted first parameter defaults row to 1 (0-based 0), column to 5 (0-based 4)
        buffer.appendBytes("\u001B[;5H".toByteArray(Charsets.UTF_8))
        assertEquals(0, buffer.currentCursorRow)
        assertEquals(4, buffer.currentCursorCol)

        // Colon subparameters in CSI coordinates stop at ':'
        buffer.appendBytes("\u001B[3:9;4:2H".toByteArray(Charsets.UTF_8))
        assertEquals(2, buffer.currentCursorRow)
        assertEquals(3, buffer.currentCursorCol)

        // Empty CSI H resets to (0, 0)
        buffer.appendBytes("\u001B[H".toByteArray(Charsets.UTF_8))
        assertEquals(0, buffer.currentCursorRow)
        assertEquals(0, buffer.currentCursorCol)
    }

    @Test
    fun `prepareTerminalLine separates backgrounds, box glyphs, and foreground text runs`() {
        val buffer = AnsiTerminalBuffer(initialCols = 40, initialRows = 10)
        val line = buffer.appendBytes("\u001B[32;44m─hi\u001B[0m".toByteArray(Charsets.UTF_8)).first()
        val prepared = prepareTerminalLine(line, DefaultTerminalFgColor)

        assertEquals(listOf(BgRectRun(0, 3, Color(0xFF58A6FF))), prepared.bgRuns)
        assertEquals(listOf(BoxGlyphRun(0, '─', Color(0xFF3FB950))), prepared.boxGlyphs)
        assertEquals(1, prepared.textRuns.size)
        assertEquals(1, prepared.textRuns[0].startCol)
        assertEquals("hi", prepared.textRuns[0].text.text)
        assertTrue(prepared.textRuns[0].text.spanStyles.all { it.item.background == Color.Unspecified })
        assertEquals(Color(0xFF3FB950), prepared.textRuns[0].text.spanStyles.first().item.color)
    }

    @Test
    fun `tracks mouse tracking modes SGR alt scroll DECRQM and resets cleanly`() {
        val responses = mutableListOf<String>()
        val buffer = AnsiTerminalBuffer(initialCols = 80, initialRows = 24).apply {
            onResponse = { bytes -> responses.add(String(bytes, Charsets.UTF_8)) }
        }

        assertEquals(MouseTrackingMode.NONE, buffer.currentMouseTrackingMode)
        assertFalse(buffer.isSgrMouseMode)
        assertFalse(buffer.isAltScrollMode)

        buffer.processText("\u001B[?1000;1006;1007h")
        assertEquals(MouseTrackingMode.X10_NORMAL, buffer.currentMouseTrackingMode)
        assertTrue(buffer.isSgrMouseMode)
        assertTrue(buffer.isAltScrollMode)

        buffer.processText("\u001B[?1000\$p\u001B[?1006\$p")
        assertTrue(responses.contains("\u001B[?1000;1\$y"))
        assertTrue(responses.contains("\u001B[?1006;1\$y"))

        buffer.processText("\u001B[?1002h")
        assertEquals(MouseTrackingMode.BUTTON_EVENT, buffer.currentMouseTrackingMode)
        buffer.processText("\u001B[?1003h")
        assertEquals(MouseTrackingMode.ANY_EVENT, buffer.currentMouseTrackingMode)

        // DECSTR soft reset clears mouse modes
        buffer.processText("\u001B[!p")
        assertEquals(MouseTrackingMode.NONE, buffer.currentMouseTrackingMode)
        assertFalse(buffer.isSgrMouseMode)
        assertFalse(buffer.isAltScrollMode)

        // Re-enable then full clear()
        buffer.processText("\u001B[?1000;1006h")
        buffer.clear()
        assertEquals(MouseTrackingMode.NONE, buffer.currentMouseTrackingMode)
        assertFalse(buffer.isSgrMouseMode)
    }

    @Test
    fun `handles OSC 52 clipboard writes with BEL ST large payloads and ignores reads and bad base64`() {
        val writes = mutableListOf<String>()
        val buffer = AnsiTerminalBuffer().apply {
            onClipboardWrite = { writes.add(it) }
        }

        // BEL terminator
        val helloB64 = java.util.Base64.getEncoder().encodeToString("hello world".toByteArray(Charsets.UTF_8))
        buffer.processText("\u001B]52;c;$helloB64\u0007")
        assertEquals(listOf("hello world"), writes)

        // ST terminator + payload larger than 256 bytes
        val longText = "PiSSH-OSC52-".repeat(40)
        val longB64 = java.util.Base64.getEncoder().encodeToString(longText.toByteArray(Charsets.UTF_8))
        buffer.processText("\u001B]52;c;$longB64\u001B\\")
        assertEquals(2, writes.size)
        assertEquals(longText, writes[1])

        // Ignore read query (?) and invalid base64
        buffer.processText("\u001B]52;c;?\u0007")
        buffer.processText("\u001B]52;c;!!!not-base64!!!\u0007")
        assertEquals(2, writes.size)
    }
}
