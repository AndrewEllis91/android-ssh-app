package com.minimal.pissh

import android.app.Application
import android.content.Context
import android.content.Intent
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.TypedValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class AuthType {
    KEY,
    PASSWORD
}

data class HostProfile(
    val id: Int,
    val label: String,
    val host: String,
    val port: Int = 22,
    val username: String = "pi",
    val authType: AuthType = AuthType.KEY,
    val password: String = "",
    val privateKey: String = "",
    val passphrase: String = "",
    val terminalType: String = "xterm-256color"
)

enum class ConnectionStatus {
    DISCONNECTED,
    CONNECTING,
    CONNECTED
}

data class TerminalUiState(
    val profiles: List<HostProfile> = emptyList(),
    val isLoadingProfiles: Boolean = false,
    val selectedProfileIndex: Int = 0,
    val isEditorOpen: Boolean = false,
    val isCreatingNewProfile: Boolean = false,
    val editingProfile: HostProfile? = null,
    val connectingProfileId: Int? = null,
    val connectionStatus: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    val isTerminalOpen: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val disconnectBannerMessage: String? = null,
    val saveSuccessMessage: String? = null,
    val terminalLines: List<AnnotatedString> = listOf(AnnotatedString("")),
    val cursorRow: Int = 0,
    val cursorCol: Int = 0,
    val cursorVisible: Boolean = true,
    val fontSizeSp: Float = 12f,
    val ctrlLatched: Boolean = false,
    val altLatched: Boolean = false,
    val keepScreenOn: Boolean = false,
    val ptyCols: Int = 80,
    val ptyRows: Int = 24,
    val ptyWidthPx: Int = 0,
    val ptyHeightPx: Int = 0,
    val viewportTop: Int = 0,
    val isInAltScreen: Boolean = false,
    val pendingHostKeyPrompt: HostKeyPrompt? = null
) {
    val activeProfile: HostProfile
        get() = editingProfile ?: profiles.getOrElse(selectedProfileIndex) {
            HostProfile(0, "New Connection", "", 22, "pi", AuthType.KEY)
        }
}

/**
 * Hardware-backed AES-GCM helper using AndroidKeyStore with in-memory key caching.
 */
object KeyStoreCrypto {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "PiSshProfileMasterKey"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val ENCRYPTED_PREFIX = "enc:v1:"

    @Volatile
    private var cachedSecretKey: SecretKey? = null

    fun encrypt(plainText: String): String {
        if (plainText.isEmpty()) return ""
        val firstAttempt = runCatching {
            encryptWithKey(plainText, getOrCreateSecretKey(forceReload = false))
        }
        if (firstAttempt.isSuccess) return firstAttempt.getOrThrow()
        return runCatching {
            encryptWithKey(plainText, getOrCreateSecretKey(forceReload = true))
        }.getOrElse { error ->
            throw SecurityException("Unable to encrypt credential with AndroidKeyStore", error)
        }
    }

    fun decrypt(cipherText: String): String {
        if (cipherText.isEmpty()) return ""
        if (!cipherText.startsWith(ENCRYPTED_PREFIX)) return cipherText
        val rawBase64 = cipherText.removePrefix(ENCRYPTED_PREFIX)
        val firstAttempt = runCatching {
            decryptWithKey(rawBase64, getOrCreateSecretKey(forceReload = false))
        }
        if (firstAttempt.isSuccess) return firstAttempt.getOrThrow()
        return runCatching {
            decryptWithKey(rawBase64, getOrCreateSecretKey(forceReload = true))
        }.getOrDefault("")
    }

    private fun encryptWithKey(plainText: String, key: SecretKey): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(1 + iv.size + encrypted.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(encrypted, 0, combined, 1 + iv.size, encrypted.size)
        return ENCRYPTED_PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decryptWithKey(rawBase64: String, key: SecretKey): String {
        val combined = Base64.decode(rawBase64, Base64.NO_WRAP)
        val ivSize = combined[0].toInt() and 0xFF
        val iv = combined.copyOfRange(1, 1 + ivSize)
        val payload = combined.copyOfRange(1 + ivSize, combined.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        return String(cipher.doFinal(payload), Charsets.UTF_8)
    }

    @Synchronized
    private fun getOrCreateSecretKey(forceReload: Boolean): SecretKey {
        if (!forceReload) {
            cachedSecretKey?.let { return it }
        }
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) {
            cachedSecretKey = existing.secretKey
            return existing.secretKey
        }
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey().also { cachedSecretKey = it }
    }
}

val DefaultTerminalFgColor = Color(0xFFE6EDF3)
val DefaultTerminalBgColor = Color(0xFF0D1117)
val FaintTerminalFgColor = Color(0xFF6E7681) // Grey for zsh autosuggestions
internal const val WIDE_CHAR_PAD: Char = '\u200B'

data class TerminalSnapshot(
    val lines: List<AnnotatedString>,
    val cursorRow: Int,
    val cursorCol: Int,
    val cursorVisible: Boolean,
    val viewportTop: Int,
    val isInAltScreen: Boolean
)

data class AnsiStyle(
    val color: Color = DefaultTerminalFgColor,
    val background: Color = Color.Unspecified,
    val bold: Boolean = false,
    val faint: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val inverse: Boolean = false,
    val strikethrough: Boolean = false
)

val DefaultAnsiStyle = AnsiStyle()

class TerminalLine(
    val chars: StringBuilder = StringBuilder(128),
    val styles: ArrayList<AnsiStyle> = ArrayList(128),
    var isDirty: Boolean = true,
    var cachedAnnotatedString: AnnotatedString? = null
) {
    fun markDirty() {
        isDirty = true
    }

    fun copyFrom(other: TerminalLine) {
        chars.setLength(0)
        chars.append(other.chars)
        styles.clear()
        styles.addAll(other.styles)
        isDirty = true
        cachedAnnotatedString = null
    }

    fun getAnnotatedString(): AnnotatedString {
        if (isDirty || cachedAnnotatedString == null) {
            cachedAnnotatedString = AnsiTerminalBuffer.buildAnnotatedString(chars, styles)
            isDirty = false
        }
        return cachedAnnotatedString!!
    }
}

/**
 * Stateful UTF-8 and VT100/ANSI/xterm escape sequence processor.
 * Supports 16-color, 256-color, 24-bit TrueColor foreground & background, inverse video,
 * VT100 delayed auto-wrap (DECAWM), viewport-relative addressing, scroll regions (DECSTBM),
 * alternate screen buffer (?1049h/?1049l), synchronized output (?2026h/?2026l), and DSR replies.
 */
class AnsiTerminalBuffer(
    private val maxLines: Int = 2000,
    initialCols: Int = 80,
    initialRows: Int = 24
) {

    private enum class ParserState {
        NORMAL,
        ESC,
        CSI,
        OSC,
        OSC_ESC,
        CHARSET
    }

    private val utf8Decoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPLACE)
        .onUnmappableCharacter(CodingErrorAction.REPLACE)

    private var leftoverBytes = ByteArray(0)
    private var decodeCharBuffer = CharBuffer.allocate(4096)
    private var state = ParserState.NORMAL
    private val csiParams = StringBuilder(256)

    private val lines = ArrayDeque<TerminalLine>(maxLines).apply {
        add(TerminalLine())
    }
    private var cols = initialCols.coerceIn(20, 500)
    private var rows = initialRows.coerceIn(5, 200)
    private var viewportTop = 0
    private var scrollTop = 0
    private var scrollBottom = rows - 1

    private var cursorRow = 0
    private var cursorCol = 0
    private var cursorVisible = true
    private var autoWrapMode = true
    private var pendingWrap = false
    private var applicationCursorKeys = false
    private var synchronizedOutput = false
    private var lineFeedMode = false
    private var originMode = false
    private var bracketedPasteMode = false
    private var savedCursorRow = 0
    private var savedCursorCol = 0
    private var savedStyle = DefaultAnsiStyle
    private var savedOriginMode = false
    private var savedAutoWrapMode = true
    private var savedPendingWrap = false
    private var currentStyle = DefaultAnsiStyle
    private var lastGraphicCodePoint: Int? = null
    private var oscKind: Char = ']'
    private val oscBuffer = StringBuilder(256)

    // Alternate screen buffer state (?1049h / ?47h / ?1047h)
    private var inAltScreen = false
    private val mainScreenLines = ArrayList<TerminalLine>()
    private var mainCursorRow = 0
    private var mainCursorCol = 0
    private var mainViewportTop = 0
    private var mainSavedCursorRow = 0
    private var mainSavedCursorCol = 0
    private var mainSavedStyle = DefaultAnsiStyle
    private var mainSavedOriginMode = false
    private var mainSavedAutoWrapMode = true
    private var mainSavedPendingWrap = false
    private var mainStyle = DefaultAnsiStyle
    private var mainOriginMode = false
    private var mainAutoWrapMode = true
    private var mainPendingWrap = false

    var onResponse: ((ByteArray) -> Unit)? = null

    val currentCursorRow: Int
        @Synchronized get() = cursorRow

    val currentCursorCol: Int
        @Synchronized get() = cursorCol

    val currentViewportTop: Int
        @Synchronized get() = viewportTop

    val isCursorVisible: Boolean
        @Synchronized get() = cursorVisible

    val isSynchronizedOutput: Boolean
        @Synchronized get() = synchronizedOutput

    val isApplicationCursorKeys: Boolean
        @Synchronized get() = applicationCursorKeys

    val isBracketedPaste: Boolean
        @Synchronized get() = bracketedPasteMode

    val isInAltScreen: Boolean
        @Synchronized get() = inAltScreen

    @Synchronized
    fun captureSnapshot(): TerminalSnapshot = TerminalSnapshot(
        lines = snapshot(),
        cursorRow = cursorRow,
        cursorCol = cursorCol,
        cursorVisible = cursorVisible,
        viewportTop = viewportTop,
        isInAltScreen = inAltScreen
    )

    @Synchronized
    fun resize(newCols: Int, newRows: Int) {
        val safeCols = newCols.coerceIn(20, 500)
        val safeRows = newRows.coerceIn(5, 200)
        if (cols == safeCols && rows == safeRows) return
        cols = safeCols
        rows = safeRows
        scrollTop = 0
        scrollBottom = rows - 1
        pendingWrap = false
        if (!inAltScreen) {
            if (cursorRow >= viewportTop + rows) {
                viewportTop = (cursorRow - rows + 1).coerceAtLeast(0)
            }
            val maxViewportTop = (lines.size - rows).coerceAtLeast(0)
            if (viewportTop > maxViewportTop) {
                viewportTop = maxViewportTop
            }
            if (viewportTop > cursorRow) {
                viewportTop = cursorRow.coerceAtLeast(0)
            }
        } else {
            viewportTop = 0
            while (lines.size > rows) {
                lines.removeLast()
            }
            cursorRow = cursorRow.coerceIn(0, rows - 1)
        }
        cursorCol = cursorCol.coerceIn(0, cols - 1)
    }

    private fun getOrCreateLine(row: Int): TerminalLine {
        val safeRow = row.coerceAtLeast(0)
        while (lines.size <= safeRow) {
            lines.add(TerminalLine())
        }
        return lines[safeRow]
    }

    private fun updateViewportForCursor() {
        if (!inAltScreen && cursorRow >= viewportTop + rows) {
            viewportTop = cursorRow - rows + 1
        }
    }

    private fun trimScrollbackIfNeeded() {
        if (inAltScreen) {
            while (lines.size > rows) {
                lines.removeLast()
            }
            cursorRow = cursorRow.coerceIn(0, (rows - 1).coerceAtLeast(0))
            return
        }
        while (lines.size > maxLines) {
            lines.removeFirst()
            cursorRow = (cursorRow - 1).coerceAtLeast(0)
            viewportTop = (viewportTop - 1).coerceAtLeast(0)
        }
    }

    @Synchronized
    fun processBytes(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return synchronizedOutput

        val combined = if (leftoverBytes.isEmpty()) {
            bytes
        } else {
            ByteArray(leftoverBytes.size + bytes.size).also {
                System.arraycopy(leftoverBytes, 0, it, 0, leftoverBytes.size)
                System.arraycopy(bytes, 0, it, leftoverBytes.size, bytes.size)
            }
        }

        val byteBuffer = ByteBuffer.wrap(combined)
        val neededChars = combined.size * 2
        if (decodeCharBuffer.capacity() < neededChars) {
            decodeCharBuffer = CharBuffer.allocate(neededChars)
        } else {
            decodeCharBuffer.clear()
        }
        utf8Decoder.decode(byteBuffer, decodeCharBuffer, false)
        decodeCharBuffer.flip()

        leftoverBytes = if (byteBuffer.hasRemaining()) {
            ByteArray(byteBuffer.remaining()).also { byteBuffer.get(it) }
        } else {
            ByteArray(0)
        }

        processChars(decodeCharBuffer)
        return synchronizedOutput
    }

    @Synchronized
    fun appendBytes(bytes: ByteArray): List<AnnotatedString> {
        processBytes(bytes)
        return snapshot()
    }

    @Synchronized
    fun processText(text: String): List<AnnotatedString> {
        processChars(CharBuffer.wrap(text))
        return snapshot()
    }

    @Synchronized
    fun clear(): List<AnnotatedString> {
        lines.clear()
        lines.add(TerminalLine())
        mainScreenLines.clear()
        inAltScreen = false
        viewportTop = 0
        scrollTop = 0
        scrollBottom = rows - 1
        cursorRow = 0
        cursorCol = 0
        cursorVisible = true
        autoWrapMode = true
        pendingWrap = false
        applicationCursorKeys = false
        synchronizedOutput = false
        lineFeedMode = false
        originMode = false
        bracketedPasteMode = false
        savedCursorRow = 0
        savedCursorCol = 0
        savedStyle = DefaultAnsiStyle
        savedOriginMode = false
        savedAutoWrapMode = true
        savedPendingWrap = false
        mainCursorRow = 0
        mainCursorCol = 0
        mainViewportTop = 0
        mainSavedCursorRow = 0
        mainSavedCursorCol = 0
        mainSavedStyle = DefaultAnsiStyle
        mainSavedOriginMode = false
        mainSavedAutoWrapMode = true
        mainSavedPendingWrap = false
        mainOriginMode = false
        mainAutoWrapMode = true
        mainPendingWrap = false
        mainStyle = DefaultAnsiStyle
        currentStyle = DefaultAnsiStyle
        lastGraphicCodePoint = null
        oscKind = ']'
        oscBuffer.setLength(0)
        state = ParserState.NORMAL
        csiParams.setLength(0)
        leftoverBytes = ByteArray(0)
        decodeCharBuffer.clear()
        utf8Decoder.reset()
        return snapshot()
    }

    @Synchronized
    fun snapshot(): List<AnnotatedString> {
        if (lines.isEmpty()) return listOf(AnnotatedString(""))
        val result = ArrayList<AnnotatedString>(lines.size)
        for (i in 0 until lines.size) {
            result.add(lines[i].getAnnotatedString())
        }
        return result
    }

    private fun processChars(chars: CharSequence) {
        var i = 0
        while (i < chars.length) {
            val ch = chars[i]
            when (state) {
                ParserState.NORMAL -> {
                    if (ch.code < 0x20 || ch == '\u007F') {
                        handleNormalChar(ch)
                        i++
                    } else if (Character.isHighSurrogate(ch) && i + 1 < chars.length && Character.isLowSurrogate(chars[i + 1])) {
                        val cp = Character.toCodePoint(ch, chars[i + 1])
                        writeCodePoint(cp)
                        i += 2
                    } else {
                        writeCodePoint(ch.code)
                        i++
                    }
                }
                ParserState.ESC -> {
                    handleEscChar(ch)
                    i++
                }
                ParserState.CSI -> {
                    handleCsiChar(ch)
                    i++
                }
                ParserState.OSC -> {
                    if (ch == '\u0007' || ch == '\u009C') {
                        handleOscComplete(if (ch == '\u0007') "\u0007" else "\u001B\\")
                        state = ParserState.NORMAL
                    } else if (ch == '\u001B') {
                        state = ParserState.OSC_ESC
                    } else if (oscBuffer.length < 256) {
                        oscBuffer.append(ch)
                    }
                    i++
                }
                ParserState.OSC_ESC -> {
                    if (ch == '\\') {
                        handleOscComplete("\u001B\\")
                        state = ParserState.NORMAL
                    } else if (ch != '\u001B') {
                        state = ParserState.OSC
                    }
                    i++
                }
                ParserState.CHARSET -> {
                    state = ParserState.NORMAL
                    i++
                }
            }
        }
    }

    private fun handleOscComplete(terminator: String) {
        if (oscKind != ']') return
        when (oscBuffer.toString()) {
            "10;?" -> onResponse?.invoke("\u001B]10;rgb:e6e6/eded/f3f3$terminator".toByteArray(Charsets.UTF_8))
            "11;?" -> onResponse?.invoke("\u001B]11;rgb:0d0d/1111/1717$terminator".toByteArray(Charsets.UTF_8))
        }
    }

    private fun handleNormalChar(ch: Char) {
        when (ch) {
            '\u001B' -> state = ParserState.ESC
            '\r' -> {
                pendingWrap = false
                cursorCol = 0
            }
            '\n', '\u000B', '\u000C' -> {
                pendingWrap = false
                advanceLineFeed()
                if (lineFeedMode) {
                    cursorCol = 0
                }
            }
            '\b' -> {
                pendingWrap = false
                if (cursorCol > 0) cursorCol--
            }
            '\t' -> {
                pendingWrap = false
                val spaces = 8 - (cursorCol % 8)
                val targetCol = (cursorCol + spaces).coerceAtMost(cols - 1)
                while (cursorCol < targetCol) {
                    writeCodePoint(' '.code)
                }
            }
            '\u0007', '\u000E', '\u000F', '\u007F' -> Unit // Ignore bell, shift-in/out, and DEL
            else -> {
                if (ch >= ' ') {
                    writeCodePoint(ch.code)
                }
            }
        }
    }

    private fun charDisplayWidth(codePoint: Int): Int {
        if (codePoint < 0x20 || codePoint in 0x7F..0x9F) return 0
        if (codePoint in 0x200B..0x200F ||
            codePoint in 0xFE00..0xFE0F ||
            codePoint == 0xFEFF ||
            codePoint in 0xE0100..0xE01EF
        ) {
            return 0
        }
        val type = Character.getType(codePoint).toByte()
        if (type == Character.NON_SPACING_MARK ||
            type == Character.ENCLOSING_MARK ||
            type == Character.FORMAT
        ) {
            return 0
        }
        if (codePoint in 0x1100..0x115F ||
            codePoint in 0x231A..0x231B ||
            codePoint in 0x23E9..0x23F3 ||
            codePoint in 0x23F8..0x23FA ||
            codePoint in 0x25FD..0x25FE ||
            codePoint in 0x2614..0x2615 ||
            codePoint in 0x2648..0x2653 ||
            codePoint == 0x267F ||
            codePoint == 0x2693 ||
            codePoint == 0x26A1 ||
            codePoint in 0x26AA..0x26AB ||
            codePoint in 0x26BD..0x26BE ||
            codePoint in 0x26C4..0x26C5 ||
            codePoint == 0x26CE ||
            codePoint == 0x26D4 ||
            codePoint == 0x26EA ||
            codePoint in 0x26F2..0x26F3 ||
            codePoint == 0x26F5 ||
            codePoint == 0x26FA ||
            codePoint == 0x26FD ||
            codePoint == 0x2705 ||
            codePoint in 0x270A..0x270B ||
            codePoint == 0x2728 ||
            codePoint == 0x274C ||
            codePoint == 0x274E ||
            codePoint in 0x2753..0x2755 ||
            codePoint == 0x2757 ||
            codePoint in 0x2795..0x2797 ||
            codePoint == 0x27B0 ||
            codePoint == 0x27BF ||
            codePoint in 0x2B1B..0x2B1C ||
            codePoint == 0x2B50 ||
            codePoint == 0x2B55 ||
            codePoint in 0x2E80..0x303E ||
            codePoint in 0x3041..0x33FF ||
            codePoint in 0x3400..0x4DBF ||
            codePoint in 0x4E00..0xA4CF ||
            codePoint in 0xA960..0xA97F ||
            codePoint in 0xAC00..0xD7A3 ||
            codePoint in 0xF900..0xFAFF ||
            codePoint in 0xFE10..0xFE19 ||
            codePoint in 0xFE30..0xFE6F ||
            codePoint in 0xFF01..0xFF60 ||
            codePoint in 0xFFE0..0xFFE6 ||
            codePoint in 0x1F000..0x1FAFF ||
            codePoint in 0x20000..0x3FFFD
        ) {
            return 2
        }
        return 1
    }

    private fun clearWideCharOverlap(line: TerminalLine, col: Int) {
        if (col !in 0 until line.chars.length) return
        val existing = line.chars[col]
        if (existing == WIDE_CHAR_PAD || Character.isLowSurrogate(existing)) {
            line.chars.setCharAt(col, ' ')
            if (col < line.styles.size) line.styles[col] = DefaultAnsiStyle
            if (col - 1 >= 0) {
                line.chars.setCharAt(col - 1, ' ')
                if (col - 1 < line.styles.size) line.styles[col - 1] = DefaultAnsiStyle
            }
        } else if (Character.isHighSurrogate(existing) ||
            (col + 1 < line.chars.length && line.chars[col + 1] == WIDE_CHAR_PAD)
        ) {
            line.chars.setCharAt(col, ' ')
            if (col < line.styles.size) line.styles[col] = DefaultAnsiStyle
            if (col + 1 < line.chars.length) {
                line.chars.setCharAt(col + 1, ' ')
                if (col + 1 < line.styles.size) line.styles[col + 1] = DefaultAnsiStyle
            }
        }
    }

    private fun writeCodePoint(codePoint: Int) {
        val width = charDisplayWidth(codePoint)
        if (width == 0) return

        lastGraphicCodePoint = codePoint

        if (pendingWrap && autoWrapMode) {
            pendingWrap = false
            advanceLineFeed()
            cursorCol = 0
        }

        if (width == 2 && autoWrapMode && cursorCol >= cols - 1) {
            val prevLine = getOrCreateLine(cursorRow)
            if (cols - 1 < prevLine.chars.length) {
                prevLine.markDirty()
                clearWideCharOverlap(prevLine, cols - 1)
                prevLine.chars.setCharAt(cols - 1, ' ')
                if (cols - 1 < prevLine.styles.size) {
                    prevLine.styles[cols - 1] = DefaultAnsiStyle
                }
            }
            advanceLineFeed()
            cursorCol = 0
        }

        val line = getOrCreateLine(cursorRow)
        line.markDirty()
        val writeCol = if (autoWrapMode) {
            if (width == 2) cursorCol.coerceAtMost((cols - 2).coerceAtLeast(0)) else cursorCol.coerceAtMost(cols - 1)
        } else {
            cursorCol
        }

        while (line.chars.length < writeCol) {
            line.chars.append(' ')
            line.styles.add(DefaultAnsiStyle)
        }

        clearWideCharOverlap(line, writeCol)
        if (width == 2) {
            clearWideCharOverlap(line, writeCol + 1)
        }

        if (Character.isSupplementaryCodePoint(codePoint)) {
            if (width == 2) {
                val high = Character.highSurrogate(codePoint)
                val low = Character.lowSurrogate(codePoint)
                while (line.chars.length < writeCol + 2) {
                    line.chars.append(' ')
                    line.styles.add(DefaultAnsiStyle)
                }
                line.chars.setCharAt(writeCol, high)
                line.styles[writeCol] = currentStyle
                line.chars.setCharAt(writeCol + 1, low)
                line.styles[writeCol + 1] = currentStyle
            } else {
                // Keep 1-column supplementary glyphs aligned to the 1-char-per-cell grid
                val fallback = '\uFFFD'
                if (writeCol < line.chars.length) {
                    line.chars.setCharAt(writeCol, fallback)
                    line.styles[writeCol] = currentStyle
                } else {
                    line.chars.append(fallback)
                    line.styles.add(currentStyle)
                }
            }
        } else {
            val ch = codePoint.toChar()
            if (writeCol < line.chars.length) {
                line.chars.setCharAt(writeCol, ch)
                line.styles[writeCol] = currentStyle
            } else {
                line.chars.append(ch)
                line.styles.add(currentStyle)
            }
            if (width == 2) {
                if (writeCol + 1 < line.chars.length) {
                    line.chars.setCharAt(writeCol + 1, WIDE_CHAR_PAD)
                    line.styles[writeCol + 1] = currentStyle
                } else {
                    line.chars.append(WIDE_CHAR_PAD)
                    line.styles.add(currentStyle)
                }
            }
        }

        if (autoWrapMode && writeCol + width >= cols) {
            cursorCol = cols - 1
            pendingWrap = true
        } else {
            cursorCol = writeCol + width
        }
    }

    private fun advanceLineFeed() {
        val hasCustomScrollRegion = scrollTop > 0 || scrollBottom < rows - 1
        val bottomRow = viewportTop + scrollBottom
        if (cursorRow == bottomRow) {
            if (inAltScreen || hasCustomScrollRegion) {
                scrollRegionUp(1)
            } else {
                cursorRow++
                getOrCreateLine(cursorRow)
                updateViewportForCursor()
                trimScrollbackIfNeeded()
            }
        } else if (cursorRow < viewportTop + rows - 1) {
            cursorRow++
            getOrCreateLine(cursorRow)
        }
    }

    private fun reverseLineFeed() {
        pendingWrap = false
        val topRow = viewportTop + scrollTop
        if (cursorRow == topRow) {
            scrollRegionDown(1)
        } else if (cursorRow > viewportTop) {
            cursorRow--
        }
    }

    private fun scrollRegionUp(count: Int) {
        val top = (viewportTop + scrollTop).coerceAtLeast(0)
        val bottom = (viewportTop + scrollBottom).coerceAtLeast(top)
        getOrCreateLine(bottom)
        val n = count.coerceIn(1, bottom - top + 1)
        repeat(n) {
            if (top < lines.size) {
                lines.removeAt(top)
            }
            val insertIdx = bottom.coerceAtMost(lines.size)
            lines.add(insertIdx, TerminalLine())
        }
    }

    private fun scrollRegionDown(count: Int) {
        val top = (viewportTop + scrollTop).coerceAtLeast(0)
        val bottom = (viewportTop + scrollBottom).coerceAtLeast(top)
        getOrCreateLine(bottom)
        val n = count.coerceIn(1, bottom - top + 1)
        repeat(n) {
            if (bottom < lines.size) {
                lines.removeAt(bottom)
            }
            val insertIdx = top.coerceAtMost(lines.size)
            lines.add(insertIdx, TerminalLine())
        }
    }

    private fun saveCursorState() {
        savedCursorRow = cursorRow - viewportTop
        savedCursorCol = cursorCol
        savedStyle = currentStyle
        savedOriginMode = originMode
        savedAutoWrapMode = autoWrapMode
        savedPendingWrap = pendingWrap
    }

    private fun restoreCursorState() {
        originMode = savedOriginMode
        autoWrapMode = savedAutoWrapMode
        currentStyle = savedStyle
        cursorRow = (viewportTop + savedCursorRow).coerceIn(viewportTop, viewportTop + rows - 1)
        getOrCreateLine(cursorRow)
        cursorCol = savedCursorCol.coerceIn(0, cols - 1)
        pendingWrap = savedPendingWrap
    }

    private fun enterAltScreen(saveCursor: Boolean = true, clearAlt: Boolean = true) {
        if (inAltScreen) {
            if (clearAlt) {
                lines.clear()
                lines.add(TerminalLine())
                viewportTop = 0
                scrollTop = 0
                scrollBottom = rows - 1
                cursorRow = 0
                cursorCol = 0
                pendingWrap = false
            }
            return
        }
        inAltScreen = true
        mainScreenLines.clear()
        for (line in lines) {
            mainScreenLines.add(TerminalLine().apply { copyFrom(line) })
        }
        mainCursorRow = cursorRow
        mainCursorCol = cursorCol
        mainViewportTop = viewportTop
        mainSavedCursorRow = savedCursorRow
        mainSavedCursorCol = savedCursorCol
        mainSavedStyle = savedStyle
        mainSavedOriginMode = savedOriginMode
        mainSavedAutoWrapMode = savedAutoWrapMode
        mainSavedPendingWrap = savedPendingWrap
        mainStyle = currentStyle
        mainOriginMode = originMode
        mainAutoWrapMode = autoWrapMode
        mainPendingWrap = pendingWrap

        if (saveCursor) {
            saveCursorState()
        }

        if (clearAlt) {
            lines.clear()
            lines.add(TerminalLine())
            cursorRow = 0
            cursorCol = 0
            pendingWrap = false
        } else {
            cursorRow = (cursorRow - viewportTop).coerceIn(0, rows - 1)
            cursorCol = cursorCol.coerceIn(0, cols - 1)
        }
        viewportTop = 0
        scrollTop = 0
        scrollBottom = rows - 1
        originMode = false
    }

    private fun exitAltScreen(restoreCursor: Boolean = true) {
        if (!inAltScreen) return
        inAltScreen = false
        lines.clear()
        if (mainScreenLines.isEmpty()) {
            lines.add(TerminalLine())
        } else {
            for (line in mainScreenLines) {
                lines.add(line)
            }
        }
        mainScreenLines.clear()
        viewportTop = mainViewportTop.coerceIn(0, (lines.size - 1).coerceAtLeast(0))
        scrollTop = 0
        scrollBottom = rows - 1
        originMode = mainOriginMode
        autoWrapMode = mainAutoWrapMode
        savedCursorRow = mainSavedCursorRow
        savedCursorCol = mainSavedCursorCol
        savedStyle = mainSavedStyle
        savedOriginMode = mainSavedOriginMode
        savedAutoWrapMode = mainSavedAutoWrapMode
        savedPendingWrap = mainSavedPendingWrap
        if (restoreCursor) {
            cursorRow = mainCursorRow.coerceAtLeast(0)
            getOrCreateLine(cursorRow)
            cursorCol = mainCursorCol.coerceIn(0, cols - 1)
            currentStyle = mainStyle
            pendingWrap = mainPendingWrap
        } else {
            cursorRow = (viewportTop + cursorRow).coerceAtLeast(0)
            getOrCreateLine(cursorRow)
            cursorCol = cursorCol.coerceIn(0, cols - 1)
            pendingWrap = false
        }
    }

    private fun handleEscChar(ch: Char) {
        when (ch) {
            '[' -> {
                csiParams.setLength(0)
                state = ParserState.CSI
            }
            ']', 'P', '_', '^', 'X' -> {
                oscKind = ch
                oscBuffer.setLength(0)
                state = ParserState.OSC
            }
            '(', ')', '*', '+' -> state = ParserState.CHARSET
            '7' -> {
                saveCursorState()
                state = ParserState.NORMAL
            }
            '8' -> {
                restoreCursorState()
                state = ParserState.NORMAL
            }
            'D' -> {
                // IND (Index): Move cursor down 1 line keeping column
                pendingWrap = false
                advanceLineFeed()
                state = ParserState.NORMAL
            }
            'E' -> {
                // NEL (Next Line): Move cursor down 1 line and to column 0
                pendingWrap = false
                advanceLineFeed()
                cursorCol = 0
                state = ParserState.NORMAL
            }
            'M' -> {
                // RI (Reverse Index): Move cursor up 1 line, scrolling down if at top margin
                reverseLineFeed()
                state = ParserState.NORMAL
            }
            'c' -> {
                // Full terminal reset (RIS)
                clear()
            }
            else -> state = ParserState.NORMAL
        }
    }

    private fun parseCsiParam(paramStr: String, index: Int, default: Int): Int {
        if (paramStr.isEmpty()) return default
        val len = paramStr.length
        var pos = 0
        var partIdx = 0
        while (partIdx < index) {
            val semi = paramStr.indexOf(';', pos)
            if (semi < 0) return default
            pos = semi + 1
            partIdx++
        }
        if (pos >= len) return default
        val ch0 = paramStr[pos]
        if (ch0 == ';' || ch0 == ':') return default
        var acc = 0L
        var sawDigit = false
        var i = pos
        while (i < len) {
            val c = paramStr[i]
            if (c == ';' || c == ':') break
            if (c !in '0'..'9') return default
            sawDigit = true
            acc = acc * 10 + (c - '0')
            if (acc > Int.MAX_VALUE) return default
            i++
        }
        return if (sawDigit) acc.toInt() else default
    }

    private inline fun forEachCsiPart(paramStr: String, action: (start: Int, end: Int) -> Unit) {
        var start = 0
        val len = paramStr.length
        while (start <= len) {
            var end = start
            while (end < len && paramStr[end] != ';') end++
            action(start, end)
            start = end + 1
        }
    }

    private fun parseDecimalRange(str: String, start: Int, end: Int): Int? {
        if (start >= end) return null
        var acc = 0L
        for (i in start until end) {
            val c = str[i]
            if (c !in '0'..'9') return null
            acc = acc * 10 + (c - '0')
            if (acc > Int.MAX_VALUE) return null
        }
        return acc.toInt()
    }

    private fun handleCsiChar(ch: Char) {
        if (ch == '\u001B') {
            // Interrupted CSI sequence: start new ESC sequence immediately
            csiParams.setLength(0)
            state = ParserState.ESC
            return
        }
        if (ch.code in 0x40..0x7E) {
            val rawParams = csiParams.toString()
            val prefix: Char? = if (rawParams.isNotEmpty() && rawParams[0] in charArrayOf('<', '=', '>', '?')) {
                rawParams[0]
            } else {
                null
            }
            var idx = if (prefix != null) 1 else 0
            val bodyStart = idx
            while (idx < rawParams.length && (rawParams[idx] in '0'..'9' || rawParams[idx] == ';' || rawParams[idx] == ':')) {
                idx++
            }
            val paramStr = rawParams.substring(bodyStart, idx)
            val interStart = idx
            while (idx < rawParams.length && rawParams[idx].code in 0x20..0x2F) {
                idx++
            }
            val intermediates = rawParams.substring(interStart, idx)

            if (idx != rawParams.length) {
                state = ParserState.NORMAL
                return
            }

            when {
                prefix == null && intermediates.isEmpty() -> {
                    when (ch) {
                        'm' -> handleSgr(paramStr)
                        'A' -> {
                            pendingWrap = false
                            val count = parseCsiParam(paramStr, 0, 1).coerceAtLeast(1)
                            val minRow = if (cursorRow >= viewportTop + scrollTop) viewportTop + scrollTop else viewportTop
                            cursorRow = (cursorRow - count).coerceAtLeast(minRow)
                        }
                        'B', 'e' -> {
                            pendingWrap = false
                            val count = parseCsiParam(paramStr, 0, 1).coerceAtLeast(1)
                            val maxRow = if (cursorRow <= viewportTop + scrollBottom) {
                                viewportTop + scrollBottom
                            } else {
                                viewportTop + rows - 1
                            }
                            cursorRow = (cursorRow + count).coerceAtMost(maxRow)
                            getOrCreateLine(cursorRow)
                        }
                        'C', 'a' -> {
                            pendingWrap = false
                            val count = parseCsiParam(paramStr, 0, 1).coerceAtLeast(1)
                            cursorCol = (cursorCol + count).coerceAtMost(cols - 1)
                        }
                        'D' -> {
                            pendingWrap = false
                            val count = parseCsiParam(paramStr, 0, 1).coerceAtLeast(1)
                            cursorCol = (cursorCol - count).coerceAtLeast(0)
                        }
                        'E' -> {
                            pendingWrap = false
                            val count = parseCsiParam(paramStr, 0, 1).coerceAtLeast(1)
                            val maxRow = if (cursorRow <= viewportTop + scrollBottom) {
                                viewportTop + scrollBottom
                            } else {
                                viewportTop + rows - 1
                            }
                            cursorRow = (cursorRow + count).coerceAtMost(maxRow)
                            getOrCreateLine(cursorRow)
                            cursorCol = 0
                        }
                        'F' -> {
                            pendingWrap = false
                            val count = parseCsiParam(paramStr, 0, 1).coerceAtLeast(1)
                            val minRow = if (cursorRow >= viewportTop + scrollTop) viewportTop + scrollTop else viewportTop
                            cursorRow = (cursorRow - count).coerceAtLeast(minRow)
                            cursorCol = 0
                        }
                        'G', '`' -> {
                            pendingWrap = false
                            cursorCol = (parseCsiParam(paramStr, 0, 1).coerceAtLeast(1) - 1).coerceIn(0, cols - 1)
                        }
                        'd' -> {
                            pendingWrap = false
                            val maxRelRow = if (originMode) (scrollBottom - scrollTop).coerceAtLeast(0) else rows - 1
                            val relRow = (parseCsiParam(paramStr, 0, 1).coerceAtLeast(1) - 1).coerceIn(0, maxRelRow)
                            val baseRow = viewportTop + if (originMode) scrollTop else 0
                            cursorRow = baseRow + relRow
                            getOrCreateLine(cursorRow)
                        }
                        'H', 'f' -> {
                            pendingWrap = false
                            val maxRelRow = if (originMode) (scrollBottom - scrollTop).coerceAtLeast(0) else rows - 1
                            val baseRow = viewportTop + if (originMode) scrollTop else 0
                            val relRow = (parseCsiParam(paramStr, 0, 1).coerceAtLeast(1) - 1).coerceIn(0, maxRelRow)
                            val col = (parseCsiParam(paramStr, 1, 1).coerceAtLeast(1) - 1).coerceIn(0, cols - 1)
                            cursorRow = baseRow + relRow
                            getOrCreateLine(cursorRow)
                            cursorCol = col
                        }
                        'I' -> {
                            // CHT: Cursor Horizontal Tabulation
                            pendingWrap = false
                            val count = parseCsiParam(paramStr, 0, 1).coerceAtLeast(1)
                            repeat(count) {
                                val nextStop = ((cursorCol / 8) + 1) * 8
                                cursorCol = nextStop.coerceAtMost(cols - 1)
                            }
                        }
                        'Z' -> {
                            // CBT: Cursor Backward Tabulation
                            pendingWrap = false
                            val count = parseCsiParam(paramStr, 0, 1).coerceAtLeast(1)
                            repeat(count) {
                                if (cursorCol > 0) {
                                    cursorCol = (((cursorCol - 1) / 8) * 8).coerceAtLeast(0)
                                }
                            }
                        }
                        'b' -> {
                            // REP: Repeat preceding graphic character
                            val cp = lastGraphicCodePoint
                            if (cp != null) {
                                val count = parseCsiParam(paramStr, 0, 1).coerceIn(1, cols * 2)
                                repeat(count) {
                                    writeCodePoint(cp)
                                }
                            }
                        }
                        'J' -> {
                            pendingWrap = false
                            when (parseCsiParam(paramStr, 0, 0)) {
                                2 -> {
                                    val bg = currentStyle.background
                                    if (bg != Color.Unspecified) {
                                        val bceStyle = AnsiStyle(background = bg)
                                        for (r in viewportTop until viewportTop + rows) {
                                            val line = getOrCreateLine(r)
                                            line.markDirty()
                                            line.chars.setLength(0)
                                            line.styles.clear()
                                            repeat(cols) {
                                                line.chars.append(' ')
                                                line.styles.add(bceStyle)
                                            }
                                        }
                                        while (lines.size > viewportTop + rows) {
                                            lines.removeLast()
                                        }
                                    } else if (inAltScreen) {
                                        lines.clear()
                                        lines.add(TerminalLine())
                                    } else {
                                        while (lines.size > viewportTop) {
                                            lines.removeLast()
                                        }
                                        if (lines.size <= viewportTop) {
                                            lines.add(TerminalLine())
                                        }
                                    }
                                    // Per ECMA-48 / VT100 spec, ED 2 does NOT move cursorRow or cursorCol
                                }
                                3 -> {
                                    // Erase scrollback buffer above viewportTop
                                    if (!inAltScreen && viewportTop > 0) {
                                        val toRemove = viewportTop.coerceAtMost(lines.size)
                                        repeat(toRemove) {
                                            lines.removeFirst()
                                        }
                                        cursorRow = (cursorRow - toRemove).coerceAtLeast(0)
                                        viewportTop = (viewportTop - toRemove).coerceAtLeast(0)
                                        if (lines.isEmpty()) {
                                            lines.add(TerminalLine())
                                        }
                                    }
                                }
                                1 -> {
                                    // Erase from start of screen (viewportTop) up to cursor inclusive
                                    val bg = currentStyle.background
                                    val bceStyle = if (bg == Color.Unspecified) DefaultAnsiStyle else AnsiStyle(background = bg)
                                    for (r in viewportTop until cursorRow.coerceAtMost(lines.size)) {
                                        val rLine = lines[r]
                                        rLine.markDirty()
                                        rLine.chars.setLength(0)
                                        rLine.styles.clear()
                                        if (bg != Color.Unspecified) {
                                            repeat(cols) {
                                                rLine.chars.append(' ')
                                                rLine.styles.add(bceStyle)
                                            }
                                        }
                                    }
                                    if (cursorRow < lines.size) {
                                        val line = lines[cursorRow]
                                        line.markDirty()
                                        if (cursorCol + 1 < line.chars.length) {
                                            clearWideCharOverlap(line, cursorCol + 1)
                                        }
                                        if (bg != Color.Unspecified) {
                                            val limit = (cursorCol + 1).coerceAtMost(cols)
                                            while (line.chars.length < limit) {
                                                line.chars.append(' ')
                                                line.styles.add(DefaultAnsiStyle)
                                            }
                                            for (c in 0 until limit) {
                                                line.chars.setCharAt(c, ' ')
                                                line.styles[c] = bceStyle
                                            }
                                        } else {
                                            val limit = (cursorCol + 1).coerceAtMost(line.chars.length)
                                            for (c in 0 until limit) {
                                                line.chars.setCharAt(c, ' ')
                                                if (c < line.styles.size) {
                                                    line.styles[c] = bceStyle
                                                }
                                            }
                                        }
                                    }
                                }
                                else -> {
                                    // 0 or empty: Erase from cursor to end of screen (preserving scrollback above cursorRow)
                                    val bg = currentStyle.background
                                    if (bg != Color.Unspecified) {
                                        val line = getOrCreateLine(cursorRow)
                                        line.markDirty()
                                        val startCol = cursorCol.coerceIn(0, cols)
                                        if (startCol < line.chars.length) {
                                            clearWideCharOverlap(line, startCol)
                                        }
                                        while (line.chars.length < cols) {
                                            line.chars.append(' ')
                                            line.styles.add(DefaultAnsiStyle)
                                        }
                                        val bceStyle = AnsiStyle(background = bg)
                                        for (c in startCol until cols) {
                                            line.chars.setCharAt(c, ' ')
                                            line.styles[c] = bceStyle
                                        }
                                        for (r in (cursorRow + 1) until (viewportTop + rows)) {
                                            val rLine = getOrCreateLine(r)
                                            rLine.markDirty()
                                            rLine.chars.setLength(0)
                                            rLine.styles.clear()
                                            repeat(cols) {
                                                rLine.chars.append(' ')
                                                rLine.styles.add(bceStyle)
                                            }
                                        }
                                        while (lines.size > viewportTop + rows) {
                                            lines.removeLast()
                                        }
                                    } else if (cursorRow < lines.size) {
                                        val line = lines[cursorRow]
                                        line.markDirty()
                                        if (cursorCol < line.chars.length) {
                                            clearWideCharOverlap(line, cursorCol)
                                            line.chars.setLength(cursorCol)
                                            while (line.styles.size > cursorCol) {
                                                line.styles.removeAt(line.styles.size - 1)
                                            }
                                        }
                                        while (lines.size > cursorRow + 1) {
                                            lines.removeLast()
                                        }
                                    }
                                }
                            }
                        }
                        'K' -> {
                            pendingWrap = false
                            val mode = parseCsiParam(paramStr, 0, 0)
                            val bg = currentStyle.background
                            if (cursorRow < lines.size || bg != Color.Unspecified) {
                                val line = getOrCreateLine(cursorRow)
                                line.markDirty()
                                val bceStyle = if (bg == Color.Unspecified) DefaultAnsiStyle else AnsiStyle(background = bg)
                                when (mode) {
                                    0 -> {
                                        if (cursorCol < line.chars.length) {
                                            clearWideCharOverlap(line, cursorCol)
                                        }
                                        if (bg != Color.Unspecified) {
                                            val startCol = cursorCol.coerceIn(0, cols)
                                            while (line.chars.length < cols) {
                                                line.chars.append(' ')
                                                line.styles.add(DefaultAnsiStyle)
                                            }
                                            for (c in startCol until cols) {
                                                line.chars.setCharAt(c, ' ')
                                                line.styles[c] = bceStyle
                                            }
                                        } else if (cursorCol < line.chars.length) {
                                            line.chars.setLength(cursorCol)
                                            while (line.styles.size > cursorCol) {
                                                line.styles.removeAt(line.styles.size - 1)
                                            }
                                        }
                                    }
                                    1 -> {
                                        if (cursorCol + 1 < line.chars.length) {
                                            clearWideCharOverlap(line, cursorCol + 1)
                                        }
                                        if (bg != Color.Unspecified) {
                                            val limit = (cursorCol + 1).coerceAtMost(cols)
                                            while (line.chars.length < limit) {
                                                line.chars.append(' ')
                                                line.styles.add(DefaultAnsiStyle)
                                            }
                                            for (col in 0 until limit) {
                                                line.chars.setCharAt(col, ' ')
                                                line.styles[col] = bceStyle
                                            }
                                        } else {
                                            val limit = (cursorCol + 1).coerceAtMost(line.chars.length)
                                            for (col in 0 until limit) {
                                                line.chars.setCharAt(col, ' ')
                                                if (col < line.styles.size) {
                                                    line.styles[col] = bceStyle
                                                }
                                            }
                                        }
                                    }
                                    2 -> {
                                        line.chars.setLength(0)
                                        line.styles.clear()
                                        if (bg != Color.Unspecified) {
                                            repeat(cols) {
                                                line.chars.append(' ')
                                                line.styles.add(bceStyle)
                                            }
                                        }
                                        // Per VT100/ECMA-48 spec, EL 2 does NOT move cursorCol
                                    }
                                }
                            }
                        }
                        '@' -> {
                            // ICH: Insert blank characters at cursor
                            pendingWrap = false
                            val count = parseCsiParam(paramStr, 0, 1).coerceAtLeast(1)
                            if (cursorRow < lines.size) {
                                val line = lines[cursorRow]
                                line.markDirty()
                                clearWideCharOverlap(line, cursorCol)
                                while (line.chars.length < cursorCol) {
                                    line.chars.append(' ')
                                    line.styles.add(DefaultAnsiStyle)
                                }
                                val blankStyle = if (currentStyle.background == Color.Unspecified) {
                                    DefaultAnsiStyle
                                } else {
                                    AnsiStyle(background = currentStyle.background)
                                }
                                repeat(count) {
                                    line.chars.insert(cursorCol, ' ')
                                    line.styles.add(cursorCol, blankStyle)
                                }
                                if (line.chars.length > cols) {
                                    clearWideCharOverlap(line, cols)
                                    line.chars.setLength(cols)
                                    while (line.styles.size > cols) {
                                        line.styles.removeAt(line.styles.size - 1)
                                    }
                                }
                            }
                        }
                        'P' -> {
                            // DCH: Delete characters at cursor
                            pendingWrap = false
                            val count = parseCsiParam(paramStr, 0, 1).coerceAtLeast(1)
                            if (cursorRow < lines.size) {
                                val line = lines[cursorRow]
                                line.markDirty()
                                if (cursorCol < line.chars.length) {
                                    val end = (cursorCol + count).coerceAtMost(line.chars.length)
                                    clearWideCharOverlap(line, cursorCol)
                                    if (end > cursorCol) {
                                        clearWideCharOverlap(line, end - 1)
                                    }
                                    line.chars.delete(cursorCol, end)
                                    for (k in cursorCol until end) {
                                        if (cursorCol < line.styles.size) {
                                            line.styles.removeAt(cursorCol)
                                        }
                                    }
                                }
                            }
                        }
                        'X' -> {
                            // ECH: Erase characters in place without moving cursor
                            pendingWrap = false
                            val count = parseCsiParam(paramStr, 0, 1).coerceAtLeast(1)
                            val line = getOrCreateLine(cursorRow)
                            line.markDirty()
                            val endCol = (cursorCol + count).coerceAtMost(cols)
                            clearWideCharOverlap(line, cursorCol)
                            if (endCol > cursorCol) {
                                clearWideCharOverlap(line, endCol - 1)
                            }
                            while (line.chars.length < endCol) {
                                line.chars.append(' ')
                                line.styles.add(DefaultAnsiStyle)
                            }
                            val blankStyle = if (currentStyle.background == Color.Unspecified) {
                                DefaultAnsiStyle
                            } else {
                                AnsiStyle(background = currentStyle.background)
                            }
                            for (c in cursorCol until endCol) {
                                line.chars.setCharAt(c, ' ')
                                line.styles[c] = blankStyle
                            }
                        }
                        'L' -> {
                            // IL: Insert blank lines at cursor row inside scroll region
                            pendingWrap = false
                            val regionTop = viewportTop + scrollTop
                            val regionBottom = viewportTop + scrollBottom
                            if (cursorRow in regionTop..regionBottom) {
                                val count = parseCsiParam(paramStr, 0, 1).coerceAtLeast(1)
                                getOrCreateLine(regionBottom)
                                repeat(count.coerceAtMost(regionBottom - cursorRow + 1)) {
                                    if (regionBottom < lines.size) {
                                        lines.removeAt(regionBottom)
                                    }
                                    lines.add(cursorRow.coerceAtMost(lines.size), TerminalLine())
                                }
                                cursorCol = 0
                            }
                        }
                        'M' -> {
                            // DL: Delete lines at cursor row inside scroll region
                            pendingWrap = false
                            val regionTop = viewportTop + scrollTop
                            val regionBottom = viewportTop + scrollBottom
                            if (cursorRow in regionTop..regionBottom) {
                                val count = parseCsiParam(paramStr, 0, 1).coerceAtLeast(1)
                                getOrCreateLine(regionBottom)
                                repeat(count.coerceAtMost(regionBottom - cursorRow + 1)) {
                                    if (cursorRow < lines.size) {
                                        lines.removeAt(cursorRow)
                                    }
                                    lines.add(regionBottom.coerceAtMost(lines.size), TerminalLine())
                                }
                                cursorCol = 0
                            }
                        }
                        'S' -> {
                            // SU: Scroll up
                            pendingWrap = false
                            val count = parseCsiParam(paramStr, 0, 1).coerceAtLeast(1)
                            scrollRegionUp(count)
                        }
                        'T' -> {
                            // SD: Scroll down
                            pendingWrap = false
                            val count = parseCsiParam(paramStr, 0, 1).coerceAtLeast(1)
                            scrollRegionDown(count)
                        }
                        'r' -> {
                            // DECSTBM: Set top and bottom margins
                            pendingWrap = false
                            if (paramStr.isEmpty()) {
                                scrollTop = 0
                                scrollBottom = rows - 1
                                cursorRow = viewportTop + if (originMode) scrollTop else 0
                                getOrCreateLine(cursorRow)
                                cursorCol = 0
                            } else {
                                val top = (parseCsiParam(paramStr, 0, 1).coerceAtLeast(1) - 1).coerceIn(0, rows - 1)
                                val bottom = (parseCsiParam(paramStr, 1, rows).coerceAtLeast(1) - 1).coerceIn(0, rows - 1)
                                if (top < bottom) {
                                    scrollTop = top
                                    scrollBottom = bottom
                                    cursorRow = viewportTop + if (originMode) scrollTop else 0
                                    getOrCreateLine(cursorRow)
                                    cursorCol = 0
                                }
                            }
                        }
                        's' -> {
                            saveCursorState()
                        }
                        'u' -> {
                            restoreCursorState()
                        }
                        'h', 'l' -> {
                            val enabled = (ch == 'h')
                            forEachCsiPart(paramStr) { start, end ->
                                if (parseDecimalRange(paramStr, start, end) == 20) {
                                    lineFeedMode = enabled
                                }
                            }
                        }
                        'n' -> {
                            // DSR: Device Status Report
                            when (paramStr) {
                                "5" -> onResponse?.invoke("\u001B[0n".toByteArray(Charsets.UTF_8))
                                "6" -> {
                                    val base = if (originMode) viewportTop + scrollTop else viewportTop
                                    val reportRow = (cursorRow - base + 1).coerceIn(1, rows)
                                    val reportCol = (cursorCol + 1).coerceIn(1, cols)
                                    onResponse?.invoke("\u001B[${reportRow};${reportCol}R".toByteArray(Charsets.UTF_8))
                                }
                            }
                        }
                        'c' -> {
                            // DA1: Primary Device Attributes
                            if (paramStr.isEmpty() || paramStr == "0") {
                                onResponse?.invoke("\u001B[?1;2c".toByteArray(Charsets.UTF_8))
                            }
                        }
                        't' -> {
                            // XTWINOPS: Report window size in characters (18t)
                            if (paramStr == "18") {
                                onResponse?.invoke("\u001B[8;${rows};${cols}t".toByteArray(Charsets.UTF_8))
                            }
                        }
                    }
                }
                prefix == '?' && intermediates.isEmpty() -> {
                    when (ch) {
                        'h', 'l' -> {
                            val enabled = (ch == 'h')
                            forEachCsiPart(paramStr) { start, end ->
                                when (parseDecimalRange(paramStr, start, end)) {
                                    1 -> applicationCursorKeys = enabled
                                    6 -> {
                                        originMode = enabled
                                        pendingWrap = false
                                        cursorRow = viewportTop + if (originMode) scrollTop else 0
                                        getOrCreateLine(cursorRow)
                                        cursorCol = 0
                                    }
                                    7 -> autoWrapMode = enabled
                                    25 -> cursorVisible = enabled
                                    47 -> {
                                        if (enabled) enterAltScreen(saveCursor = false, clearAlt = false)
                                        else exitAltScreen(restoreCursor = false)
                                    }
                                    1047 -> {
                                        if (enabled) enterAltScreen(saveCursor = false, clearAlt = true)
                                        else exitAltScreen(restoreCursor = false)
                                    }
                                    1048 -> {
                                        if (enabled) saveCursorState() else restoreCursorState()
                                    }
                                    1049 -> {
                                        if (enabled) enterAltScreen(saveCursor = true, clearAlt = true)
                                        else exitAltScreen(restoreCursor = true)
                                    }
                                    2004 -> bracketedPasteMode = enabled
                                    2026 -> synchronizedOutput = enabled
                                }
                            }
                        }
                    }
                }
                prefix == '?' && intermediates == "$" && ch == 'p' -> {
                    // DECRQM: Request DEC Private Mode
                    val mode = parseCsiParam(paramStr, 0, 0)
                    val status = when (mode) {
                        1 -> if (applicationCursorKeys) 1 else 2
                        6 -> if (originMode) 1 else 2
                        7 -> if (autoWrapMode) 1 else 2
                        25 -> if (cursorVisible) 1 else 2
                        47, 1047, 1049 -> if (inAltScreen) 1 else 2
                        2004 -> if (bracketedPasteMode) 1 else 2
                        2026 -> if (synchronizedOutput) 1 else 2
                        else -> 0
                    }
                    onResponse?.invoke("\u001B[?${mode};${status}\$y".toByteArray(Charsets.UTF_8))
                }
                prefix == '>' && intermediates.isEmpty() && ch == 'c' -> {
                    // DA2: Secondary Device Attributes
                    if (paramStr.isEmpty() || paramStr == "0") {
                        onResponse?.invoke("\u001B[>0;10;1c".toByteArray(Charsets.UTF_8))
                    }
                }
                prefix == null && intermediates == "!" && ch == 'p' -> {
                    // DECSTR: Soft Terminal Reset
                    cursorVisible = true
                    originMode = false
                    autoWrapMode = true
                    pendingWrap = false
                    applicationCursorKeys = false
                    lineFeedMode = false
                    bracketedPasteMode = false
                    scrollTop = 0
                    scrollBottom = rows - 1
                    currentStyle = DefaultAnsiStyle
                    savedCursorRow = 0
                    savedCursorCol = 0
                    savedStyle = DefaultAnsiStyle
                    savedOriginMode = false
                    savedAutoWrapMode = true
                    savedPendingWrap = false
                }
            }
            state = ParserState.NORMAL
        } else {
            if (csiParams.length < 256) {
                csiParams.append(ch)
            }
        }
    }

    private fun handleSgr(params: String) {
        if (params.isEmpty() || params == "0") {
            currentStyle = DefaultAnsiStyle
            return
        }
        val tokens = params.split(';')
        var i = 0
        while (i < tokens.size) {
            val token = tokens[i]
            if (token.isEmpty()) {
                currentStyle = DefaultAnsiStyle
                i++
                continue
            }
            if (token.contains(':')) {
                val sub = token.split(':')
                when (sub[0].toIntOrNull()) {
                    4 -> {
                        val uMode = sub.getOrNull(1)?.toIntOrNull() ?: 1
                        currentStyle = currentStyle.copy(underline = uMode != 0)
                    }
                    38 -> {
                        when (sub.getOrNull(1)) {
                            "5" -> {
                                val colorIdx = sub.getOrNull(2)?.toIntOrNull()
                                if (colorIdx != null) {
                                    currentStyle = currentStyle.copy(color = parse256Color(colorIdx))
                                }
                            }
                            "2" -> {
                                val rgbStart = if (sub.size >= 6) 3 else 2
                                if (sub.size >= rgbStart + 3) {
                                    val r = (sub[rgbStart].toIntOrNull() ?: 0).coerceIn(0, 255)
                                    val g = (sub[rgbStart + 1].toIntOrNull() ?: 0).coerceIn(0, 255)
                                    val b = (sub[rgbStart + 2].toIntOrNull() ?: 0).coerceIn(0, 255)
                                    currentStyle = currentStyle.copy(color = Color(r, g, b))
                                }
                            }
                        }
                    }
                    48 -> {
                        when (sub.getOrNull(1)) {
                            "5" -> {
                                val colorIdx = sub.getOrNull(2)?.toIntOrNull()
                                if (colorIdx != null) {
                                    currentStyle = currentStyle.copy(background = parse256Color(colorIdx))
                                }
                            }
                            "2" -> {
                                val rgbStart = if (sub.size >= 6) 3 else 2
                                if (sub.size >= rgbStart + 3) {
                                    val r = (sub[rgbStart].toIntOrNull() ?: 0).coerceIn(0, 255)
                                    val g = (sub[rgbStart + 1].toIntOrNull() ?: 0).coerceIn(0, 255)
                                    val b = (sub[rgbStart + 2].toIntOrNull() ?: 0).coerceIn(0, 255)
                                    currentStyle = currentStyle.copy(background = Color(r, g, b))
                                }
                            }
                        }
                    }
                    // 58:... underline color subparams are intentionally ignored without resetting style
                }
                i++
                continue
            }
            val code = token.toIntOrNull()
            if (code == null) {
                i++
                continue
            }
            when (code) {
                0 -> currentStyle = DefaultAnsiStyle
                1 -> currentStyle = currentStyle.copy(bold = true)
                2 -> {
                    val newFg = if (currentStyle.color == DefaultTerminalFgColor) FaintTerminalFgColor else currentStyle.color
                    currentStyle = currentStyle.copy(faint = true, color = newFg)
                }
                3 -> currentStyle = currentStyle.copy(italic = true)
                4 -> currentStyle = currentStyle.copy(underline = true)
                7 -> currentStyle = currentStyle.copy(inverse = true)
                9 -> currentStyle = currentStyle.copy(strikethrough = true)
                22 -> {
                    val restoredFg = if (currentStyle.faint && currentStyle.color == FaintTerminalFgColor) {
                        DefaultTerminalFgColor
                    } else {
                        currentStyle.color
                    }
                    currentStyle = currentStyle.copy(bold = false, faint = false, color = restoredFg)
                }
                23 -> currentStyle = currentStyle.copy(italic = false)
                24 -> currentStyle = currentStyle.copy(underline = false)
                27 -> currentStyle = currentStyle.copy(inverse = false)
                29 -> currentStyle = currentStyle.copy(strikethrough = false)
                30 -> currentStyle = currentStyle.copy(color = Color(0xFF484F58))
                31 -> currentStyle = currentStyle.copy(color = Color(0xFFF85149))
                32 -> currentStyle = currentStyle.copy(color = Color(0xFF3FB950))
                33 -> currentStyle = currentStyle.copy(color = Color(0xFFD29922))
                34 -> currentStyle = currentStyle.copy(color = Color(0xFF58A6FF))
                35 -> currentStyle = currentStyle.copy(color = Color(0xFFBC8CFF))
                36 -> currentStyle = currentStyle.copy(color = Color(0xFF39C5CF))
                37 -> currentStyle = currentStyle.copy(color = Color(0xFFE6EDF3))
                39 -> currentStyle = currentStyle.copy(color = if (currentStyle.faint) FaintTerminalFgColor else DefaultTerminalFgColor)
                40 -> currentStyle = currentStyle.copy(background = Color(0xFF484F58))
                41 -> currentStyle = currentStyle.copy(background = Color(0xFFF85149))
                42 -> currentStyle = currentStyle.copy(background = Color(0xFF3FB950))
                43 -> currentStyle = currentStyle.copy(background = Color(0xFFD29922))
                44 -> currentStyle = currentStyle.copy(background = Color(0xFF58A6FF))
                45 -> currentStyle = currentStyle.copy(background = Color(0xFFBC8CFF))
                46 -> currentStyle = currentStyle.copy(background = Color(0xFF39C5CF))
                47 -> currentStyle = currentStyle.copy(background = Color(0xFFE6EDF3))
                49 -> currentStyle = currentStyle.copy(background = Color.Unspecified)
                90 -> currentStyle = currentStyle.copy(color = FaintTerminalFgColor) // Bright Black / Grey (zsh-autosuggestions)
                91 -> currentStyle = currentStyle.copy(color = Color(0xFFFF7B72))
                92 -> currentStyle = currentStyle.copy(color = Color(0xFF56D364))
                93 -> currentStyle = currentStyle.copy(color = Color(0xFFE3B341))
                94 -> currentStyle = currentStyle.copy(color = Color(0xFF79C0FF))
                95 -> currentStyle = currentStyle.copy(color = Color(0xFFD2A8FF))
                96 -> currentStyle = currentStyle.copy(color = Color(0xFF56D4DD))
                97 -> currentStyle = currentStyle.copy(color = Color(0xFFFFFFFF))
                100 -> currentStyle = currentStyle.copy(background = FaintTerminalFgColor)
                101 -> currentStyle = currentStyle.copy(background = Color(0xFFFF7B72))
                102 -> currentStyle = currentStyle.copy(background = Color(0xFF56D364))
                103 -> currentStyle = currentStyle.copy(background = Color(0xFFE3B341))
                104 -> currentStyle = currentStyle.copy(background = Color(0xFF79C0FF))
                105 -> currentStyle = currentStyle.copy(background = Color(0xFFD2A8FF))
                106 -> currentStyle = currentStyle.copy(background = Color(0xFF56D4DD))
                107 -> currentStyle = currentStyle.copy(background = Color(0xFFFFFFFF))
                38 -> {
                    val mode = tokens.getOrNull(i + 1)
                    if (mode == "5" && i + 2 < tokens.size) {
                        val colorIdx = tokens[i + 2].toIntOrNull() ?: 0
                        currentStyle = currentStyle.copy(color = parse256Color(colorIdx))
                        i += 2
                    } else if (mode == "2" && i + 4 < tokens.size) {
                        val r = (tokens[i + 2].toIntOrNull() ?: 0).coerceIn(0, 255)
                        val g = (tokens[i + 3].toIntOrNull() ?: 0).coerceIn(0, 255)
                        val b = (tokens[i + 4].toIntOrNull() ?: 0).coerceIn(0, 255)
                        currentStyle = currentStyle.copy(color = Color(r, g, b))
                        i += 4
                    }
                }
                48 -> {
                    val mode = tokens.getOrNull(i + 1)
                    if (mode == "5" && i + 2 < tokens.size) {
                        val colorIdx = tokens[i + 2].toIntOrNull() ?: 0
                        currentStyle = currentStyle.copy(background = parse256Color(colorIdx))
                        i += 2
                    } else if (mode == "2" && i + 4 < tokens.size) {
                        val r = (tokens[i + 2].toIntOrNull() ?: 0).coerceIn(0, 255)
                        val g = (tokens[i + 3].toIntOrNull() ?: 0).coerceIn(0, 255)
                        val b = (tokens[i + 4].toIntOrNull() ?: 0).coerceIn(0, 255)
                        currentStyle = currentStyle.copy(background = Color(r, g, b))
                        i += 4
                    }
                }
                58 -> {
                    val mode = tokens.getOrNull(i + 1)
                    if (mode == "5" && i + 2 < tokens.size) {
                        i += 2
                    } else if (mode == "2" && i + 4 < tokens.size) {
                        i += 4
                    }
                }
            }
            i++
        }
    }

    private fun parse256Color(n: Int): Color {
        return when (n) {
            0 -> Color(0xFF0D1117)
            1 -> Color(0xFFF85149)
            2 -> Color(0xFF3FB950)
            3 -> Color(0xFFD29922)
            4 -> Color(0xFF58A6FF)
            5 -> Color(0xFFBC8CFF)
            6 -> Color(0xFF39C5CF)
            7 -> Color(0xFFE6EDF3)
            8 -> FaintTerminalFgColor // Color 8 = Grey (zsh-autosuggestions)
            9 -> Color(0xFFFF7B72)
            10 -> Color(0xFF56D364)
            11 -> Color(0xFFE3B341)
            12 -> Color(0xFF79C0FF)
            13 -> Color(0xFFD2A8FF)
            14 -> Color(0xFF56D4DD)
            15 -> Color(0xFFFFFFFF)
            in 16..231 -> {
                val idx = n - 16
                val r = ((idx / 36) * 51).coerceIn(0, 255)
                val g = (((idx % 36) / 6) * 51).coerceIn(0, 255)
                val b = ((idx % 6) * 51).coerceIn(0, 255)
                Color(r, g, b)
            }
            in 232..255 -> {
                val gray = (8 + (n - 232) * 10).coerceIn(0, 255)
                Color(gray, gray, gray)
            }
            else -> DefaultTerminalFgColor
        }
    }

    companion object {
        fun buildAnnotatedString(chars: CharSequence, styles: List<AnsiStyle>): AnnotatedString {
            if (chars.isEmpty()) return AnnotatedString("")
            val builder = AnnotatedString.Builder(chars.toString())
            var spanStart = 0
            var currentSpanStyle: AnsiStyle? = null

            for (i in 0 until chars.length) {
                val style = if (i < styles.size) styles[i] else DefaultAnsiStyle
                if (style != currentSpanStyle) {
                    if (currentSpanStyle != null && currentSpanStyle != DefaultAnsiStyle) {
                        builder.addStyle(
                            toSpanStyle(currentSpanStyle),
                            spanStart,
                            i
                        )
                    }
                    spanStart = i
                    currentSpanStyle = style
                }
            }
            if (currentSpanStyle != null && currentSpanStyle != DefaultAnsiStyle) {
                builder.addStyle(
                    toSpanStyle(currentSpanStyle),
                    spanStart,
                    chars.length
                )
            }
            return builder.toAnnotatedString()
        }

        private fun toSpanStyle(style: AnsiStyle): SpanStyle {
            val baseFg = if (style.faint && style.color == DefaultTerminalFgColor) {
                FaintTerminalFgColor
            } else {
                style.color
            }
            val baseBg = style.background
            val effectiveFg = if (style.inverse) {
                if (baseBg != Color.Unspecified) baseBg else DefaultTerminalBgColor
            } else {
                baseFg
            }
            val effectiveBg = if (style.inverse) {
                baseFg
            } else {
                baseBg
            }
            val decorations = buildList {
                if (style.underline) add(TextDecoration.Underline)
                if (style.strikethrough) add(TextDecoration.LineThrough)
            }
            val textDecoration = if (decorations.isEmpty()) {
                TextDecoration.None
            } else {
                TextDecoration.combine(decorations)
            }
            return SpanStyle(
                color = effectiveFg,
                background = effectiveBg,
                fontWeight = if (style.bold) FontWeight.Bold else FontWeight.Normal,
                fontStyle = if (style.italic) FontStyle.Italic else FontStyle.Normal,
                textDecoration = textDecoration
            )
        }

        /**
         * Converts a typed character to its ASCII control code (char.code - 64) when CTRL is latched.
         */
        fun computeCtrlByte(char: Char): Byte {
            val upperCode = char.uppercaseChar().code
            return if (upperCode in 64..95) {
                (upperCode - 64).toByte()
            } else {
                (char.code and 0x1F).toByte()
            }
        }
    }
}

class TerminalViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = application.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val terminalBuffer = AnsiTerminalBuffer(maxLines = 2000).apply {
        onResponse = { responseBytes ->
            sendRawBytes(responseBytes)
        }
    }

    private val _uiState = MutableStateFlow(TerminalUiState())
    val uiState: StateFlow<TerminalUiState> = _uiState.asStateFlow()

    private var boundService: SshForegroundService? = null
    private var streamCollectJob: Job? = null
    private var disconnectCollectJob: Job? = null
    private var syncFlushJob: Job? = null
    private var frameFlushJob: Job? = null
    private var connectJob: Job? = null
    private var hostKeyDecision: CompletableDeferred<Boolean>? = null
    private val snapshotPublishLock = Any()
    @Volatile
    private var lastSnapshotPublishNs = 0L

    init {
        val savedFontSize = prefs.getFloat(KEY_FONT_SIZE_SP, 12f)
            .coerceIn(MIN_FONT_SIZE_SP, MAX_FONT_SIZE_SP)
        val savedKeepScreenOn = prefs.getBoolean(KEY_KEEP_SCREEN_ON, false)

        val dm = application.resources.displayMetrics
        val density = dm.density.coerceAtLeast(1f)
        val fontPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, savedFontSize, dm).coerceAtLeast(10f)
        val approxCharWidthPx = (fontPx * 0.6f).coerceAtLeast(6f)
        val approxCharHeightPx = (fontPx * 1.28f).coerceAtLeast(12f)
        val availWidthPx = (dm.widthPixels - (12f * density).toInt()).coerceAtLeast(200)
        val availHeightPx = (dm.heightPixels - (120f * density).toInt()).coerceAtLeast(200)
        val estCols = (availWidthPx / approxCharWidthPx).toInt().coerceIn(20, 500)
        val estRows = (availHeightPx / approxCharHeightPx).toInt().coerceIn(5, 200)
        terminalBuffer.resize(estCols, estRows)

        _uiState.update {
            it.copy(
                isLoadingProfiles = true,
                fontSizeSp = savedFontSize,
                keepScreenOn = savedKeepScreenOn,
                ptyCols = estCols,
                ptyRows = estRows,
                ptyWidthPx = availWidthPx,
                ptyHeightPx = availHeightPx
            )
        }

        viewModelScope.launch(Dispatchers.IO) {
            val loadedProfiles = loadProfiles()
            val lastSelectedId = prefs.getInt(KEY_SELECTED_PROFILE, 0)
            val selectedIdx = loadedProfiles.indexOfFirst { it.id == lastSelectedId }.let { if (it >= 0) it else 0 }
            _uiState.update { state ->
                state.copy(
                    profiles = if (state.profiles.isEmpty()) loadedProfiles else state.profiles,
                    selectedProfileIndex = if (state.profiles.isEmpty()) selectedIdx else state.selectedProfileIndex,
                    isLoadingProfiles = false
                )
            }
        }
    }

    private fun publishTerminalSnapshot() {
        synchronized(snapshotPublishLock) {
            val snap = terminalBuffer.captureSnapshot()
            lastSnapshotPublishNs = System.nanoTime()
            _uiState.update {
                it.copy(
                    terminalLines = snap.lines,
                    cursorRow = snap.cursorRow,
                    cursorCol = snap.cursorCol,
                    cursorVisible = snap.cursorVisible,
                    viewportTop = snap.viewportTop,
                    isInAltScreen = snap.isInAltScreen
                )
            }
        }
    }

    fun attachService(service: SshForegroundService) {
        boundService = service
        service.onUserDisconnectAction = {
            onDisconnected("Disconnected from notification")
        }

        streamCollectJob?.cancel()
        streamCollectJob = viewModelScope.launch(Dispatchers.Default) {
            service.sshClient.incomingBytes.collect { bytes ->
                val inSync = terminalBuffer.processBytes(bytes)
                if (inSync) {
                    if (syncFlushJob?.isActive != true) {
                        syncFlushJob = viewModelScope.launch(Dispatchers.Default) {
                            delay(50)
                            publishTerminalSnapshot()
                        }
                    }
                } else {
                    syncFlushJob?.cancel()
                    val elapsedNs = System.nanoTime() - lastSnapshotPublishNs
                    if (elapsedNs >= FRAME_INTERVAL_NS) {
                        frameFlushJob?.cancel()
                        publishTerminalSnapshot()
                    } else if (frameFlushJob?.isActive != true) {
                        val remainingMs = ((FRAME_INTERVAL_NS - elapsedNs) / 1_000_000L).coerceIn(1L, 16L)
                        frameFlushJob = viewModelScope.launch(Dispatchers.Default) {
                            delay(remainingMs)
                            publishTerminalSnapshot()
                        }
                    }
                }
            }
        }

        disconnectCollectJob?.cancel()
        disconnectCollectJob = viewModelScope.launch {
            service.sshClient.disconnectReason.collect { reason ->
                onDisconnected(reason ?: "Remote host closed the connection")
            }
        }

        if (service.sshClient.isConnected.value) {
            val snap = terminalBuffer.captureSnapshot()
            _uiState.update {
                it.copy(
                    connectionStatus = ConnectionStatus.CONNECTED,
                    isTerminalOpen = true,
                    disconnectBannerMessage = null,
                    terminalLines = snap.lines,
                    cursorRow = snap.cursorRow,
                    cursorCol = snap.cursorCol,
                    cursorVisible = snap.cursorVisible,
                    viewportTop = snap.viewportTop,
                    isInAltScreen = snap.isInAltScreen
                )
            }
        }
    }

    private var saveSuccessJob: Job? = null

    fun startCreateProfile() {
        val nextId = getNextProfileId()
        val newProfile = HostProfile(
            id = nextId,
            label = "",
            host = "",
            port = 22,
            username = "pi",
            authType = AuthType.KEY
        )
        _uiState.update {
            it.copy(
                isEditorOpen = true,
                isCreatingNewProfile = true,
                editingProfile = newProfile,
                errorMessage = null,
                statusMessage = null
            )
        }
    }

    fun startEditProfile(profileId: Int) {
        val profiles = _uiState.value.profiles
        val index = profiles.indexOfFirst { it.id == profileId }
        val targetProfile = if (index >= 0) profiles[index] else return
        saveSuccessJob?.cancel()
        _uiState.update {
            it.copy(
                selectedProfileIndex = index,
                isEditorOpen = true,
                isCreatingNewProfile = false,
                editingProfile = targetProfile.copy(),
                errorMessage = null,
                statusMessage = null,
                saveSuccessMessage = null
            )
        }
    }

    fun closeEditor() {
        _uiState.update {
            it.copy(
                isEditorOpen = false,
                isCreatingNewProfile = false,
                editingProfile = null,
                errorMessage = null
            )
        }
    }

    fun deleteProfile(profileId: Int) {
        deleteProfileFromPrefs(profileId)
        _uiState.update { state ->
            val updatedList = state.profiles.filter { it.id != profileId }
            val newIndex = if (updatedList.isEmpty()) 0 else state.selectedProfileIndex.coerceIn(0, updatedList.lastIndex)
            state.copy(
                profiles = updatedList,
                selectedProfileIndex = newIndex,
                isEditorOpen = false,
                isCreatingNewProfile = false,
                editingProfile = null,
                statusMessage = "Connection deleted",
                errorMessage = null
            )
        }
    }

    fun moveProfile(fromIndex: Int, toIndex: Int) {
        val currentList = _uiState.value.profiles.toMutableList()
        if (fromIndex !in currentList.indices || toIndex !in currentList.indices || fromIndex == toIndex) return
        val item = currentList.removeAt(fromIndex)
        currentList.add(toIndex, item)
        prefs.edit().putString(KEY_PROFILE_IDS, currentList.joinToString(",") { it.id.toString() }).apply()
        _uiState.update { state ->
            val targetId = state.activeProfile.id
            val newSelected = currentList.indexOfFirst { it.id == targetId }.let {
                if (it >= 0) it else 0
            }
            state.copy(
                profiles = currentList,
                selectedProfileIndex = newSelected
            )
        }
    }

    fun moveProfileUp(profileId: Int) {
        val list = _uiState.value.profiles
        val idx = list.indexOfFirst { it.id == profileId }
        if (idx > 0) {
            moveProfile(idx, idx - 1)
        }
    }

    fun moveProfileDown(profileId: Int) {
        val list = _uiState.value.profiles
        val idx = list.indexOfFirst { it.id == profileId }
        if (idx in 0 until list.lastIndex) {
            moveProfile(idx, idx + 1)
        }
    }

    fun connectProfile(profileId: Int) {
        val profiles = _uiState.value.profiles
        val index = profiles.indexOfFirst { it.id == profileId }
        if (index >= 0) {
            _uiState.update {
                it.copy(
                    selectedProfileIndex = index,
                    connectingProfileId = profileId
                )
            }
            connect()
        }
    }

    fun selectProfile(index: Int) {
        val profiles = _uiState.value.profiles
        if (index !in profiles.indices) return
        saveSuccessJob?.cancel()
        prefs.edit().putInt(KEY_SELECTED_PROFILE, profiles[index].id).apply()
        _uiState.update {
            it.copy(
                selectedProfileIndex = index,
                errorMessage = null,
                statusMessage = null,
                saveSuccessMessage = null
            )
        }
    }

    fun updateActiveProfile(transform: (HostProfile) -> HostProfile) {
        _uiState.update { state ->
            if (state.editingProfile != null) {
                state.copy(editingProfile = transform(state.editingProfile), errorMessage = null)
            } else {
                val currentList = state.profiles.toMutableList()
                val idx = state.selectedProfileIndex
                if (idx in currentList.indices) {
                    currentList[idx] = transform(currentList[idx])
                }
                state.copy(profiles = currentList, errorMessage = null)
            }
        }
    }

    fun saveActiveProfile(): Boolean {
        return try {
            val state = _uiState.value
            val profileToSave = state.editingProfile ?: state.activeProfile
            saveProfileToPrefs(profileToSave)
            val updatedList = state.profiles.toMutableList()
            val existingIndex = updatedList.indexOfFirst { it.id == profileToSave.id }
            if (existingIndex >= 0) {
                updatedList[existingIndex] = profileToSave
            } else {
                updatedList.add(profileToSave)
            }
            val newIndex = updatedList.indexOfFirst { it.id == profileToSave.id }.coerceAtLeast(0)
            val labelText = profileToSave.label.ifBlank { "Host ${profileToSave.id + 1}" }
            _uiState.update {
                it.copy(
                    profiles = updatedList,
                    selectedProfileIndex = newIndex,
                    isEditorOpen = false,
                    isCreatingNewProfile = false,
                    editingProfile = null,
                    saveSuccessMessage = "Saved profile \"$labelText\"",
                    errorMessage = null
                )
            }
            saveSuccessJob?.cancel()
            saveSuccessJob = viewModelScope.launch {
                delay(2500)
                _uiState.update { it.copy(saveSuccessMessage = null) }
            }
            true
        } catch (e: Exception) {
            _uiState.update { it.copy(errorMessage = "Failed to save profile: ${e.message}") }
            false
        }
    }

    fun dismissSaveSuccess() {
        saveSuccessJob?.cancel()
        _uiState.update { it.copy(saveSuccessMessage = null) }
    }

    fun setErrorMessage(message: String?) {
        _uiState.update { it.copy(errorMessage = message) }
    }

    fun respondToHostKeyPrompt(accept: Boolean) {
        hostKeyDecision?.complete(accept)
        _uiState.update { it.copy(pendingHostKeyPrompt = null) }
    }

    fun cancelConnect() {
        hostKeyDecision?.complete(false)
        hostKeyDecision = null
        connectJob?.cancel()
        connectJob = null
        boundService?.sshClient?.cancelPendingConnect()
        _uiState.update { state ->
            state.copy(
                connectionStatus = ConnectionStatus.DISCONNECTED,
                connectingProfileId = null,
                pendingHostKeyPrompt = null,
                statusMessage = null,
                disconnectBannerMessage = if (state.isTerminalOpen) "Reconnect cancelled" else null
            )
        }
    }

    fun reconnect() {
        connect(isReconnect = true)
    }

    fun closeTerminal() {
        cancelConnect()
        _uiState.update {
            it.copy(
                isTerminalOpen = false,
                disconnectBannerMessage = null,
                errorMessage = null,
                statusMessage = null
            )
        }
    }

    fun connect(isReconnect: Boolean = false) {
        val service = boundService
        if (service == null) {
            _uiState.update {
                it.copy(
                    connectingProfileId = null,
                    errorMessage = "SSH background service is still initializing. Try again.",
                    disconnectBannerMessage = if (it.isTerminalOpen) "SSH background service is still initializing." else null
                )
            }
            return
        }

        val state = _uiState.value
        val profile = state.editingProfile ?: state.activeProfile
        if (profile.host.isBlank()) {
            _uiState.update {
                it.copy(
                    connectingProfileId = null,
                    errorMessage = "Hostname or Tailscale IP is required."
                )
            }
            return
        }
        if (profile.username.isBlank()) {
            _uiState.update {
                it.copy(
                    connectingProfileId = null,
                    errorMessage = "Username is required."
                )
            }
            return
        }

        val authMethod = when (profile.authType) {
            AuthType.KEY -> {
                if (profile.privateKey.isBlank()) {
                    _uiState.update {
                        it.copy(
                            connectingProfileId = null,
                            errorMessage = "Please provide an OpenSSH private key (ed25519 or rsa)."
                        )
                    }
                    return
                }
                AuthMethod.PublicKey(
                    privateKeyPem = profile.privateKey,
                    passphrase = profile.passphrase.takeIf { it.isNotEmpty() }
                )
            }
            AuthType.PASSWORD -> {
                if (profile.password.isEmpty()) {
                    _uiState.update {
                        it.copy(
                            connectingProfileId = null,
                            errorMessage = "Please enter a password."
                        )
                    }
                    return
                }
                AuthMethod.Password(profile.password)
            }
        }

        // Persist profile on connect
        val saveResult = runCatching { saveProfileToPrefs(profile) }
        if (saveResult.isFailure) {
            _uiState.update {
                it.copy(
                    connectingProfileId = null,
                    errorMessage = "Failed to encrypt credentials: ${saveResult.exceptionOrNull()?.message}"
                )
            }
            return
        }
        val updatedProfiles = state.profiles.toMutableList()
        val existingIndex = updatedProfiles.indexOfFirst { it.id == profile.id }
        if (existingIndex >= 0) {
            updatedProfiles[existingIndex] = profile
        } else {
            updatedProfiles.add(profile)
        }

        hostKeyDecision?.complete(false)
        hostKeyDecision = null
        connectJob?.cancel()
        service.sshClient.cancelPendingConnect()
        syncFlushJob?.cancel()
        frameFlushJob?.cancel()

        if (isReconnect) {
            terminalBuffer.processText("\r\n--- Reconnecting to ${profile.host}... ---\r\n")
            val snap = terminalBuffer.captureSnapshot()
            _uiState.update {
                it.copy(
                    profiles = updatedProfiles,
                    connectingProfileId = profile.id,
                    connectionStatus = ConnectionStatus.CONNECTING,
                    isTerminalOpen = true,
                    disconnectBannerMessage = null,
                    errorMessage = null,
                    statusMessage = "Reconnecting to ${profile.username}@${profile.host}:${profile.port}...",
                    terminalLines = snap.lines,
                    cursorRow = snap.cursorRow,
                    cursorCol = snap.cursorCol,
                    cursorVisible = snap.cursorVisible,
                    viewportTop = snap.viewportTop,
                    isInAltScreen = snap.isInAltScreen
                )
            }
        } else {
            _uiState.update {
                it.copy(
                    profiles = updatedProfiles,
                    connectingProfileId = profile.id,
                    connectionStatus = ConnectionStatus.CONNECTING,
                    disconnectBannerMessage = null,
                    errorMessage = null,
                    statusMessage = "Connecting to ${profile.username}@${profile.host}:${profile.port}...",
                    terminalLines = terminalBuffer.clear(),
                    cursorRow = terminalBuffer.currentCursorRow,
                    cursorCol = terminalBuffer.currentCursorCol,
                    cursorVisible = terminalBuffer.isCursorVisible,
                    viewportTop = terminalBuffer.currentViewportTop,
                    isInAltScreen = terminalBuffer.isInAltScreen
                )
            }
        }

        val appContext = getApplication<Application>()
        val knownHostsFile = File(appContext.filesDir, "known_hosts")
        val config = SshConnectionConfig(
            host = profile.host,
            port = profile.port,
            username = profile.username,
            authMethod = authMethod,
            initialCols = state.ptyCols,
            initialRows = state.ptyRows,
            initialWidthPx = state.ptyWidthPx,
            initialHeightPx = state.ptyHeightPx,
            ptyType = profile.terminalType,
            knownHostsFile = knownHostsFile,
            hostKeyVerifier = { prompt ->
                val deferred = CompletableDeferred<Boolean>()
                hostKeyDecision = deferred
                _uiState.update { it.copy(pendingHostKeyPrompt = prompt) }
                try {
                    runBlocking { deferred.await() }
                } catch (_: CancellationException) {
                    false
                } finally {
                    if (hostKeyDecision === deferred) {
                        hostKeyDecision = null
                    }
                    _uiState.update { it.copy(pendingHostKeyPrompt = null) }
                }
            }
        )

        connectJob = viewModelScope.launch {
            try {
                val result = service.sshClient.connect(config)
                result.onSuccess {
                    val startIntent = Intent(appContext, SshForegroundService::class.java).apply {
                        action = SshForegroundService.ACTION_START_SESSION
                        putExtra(SshForegroundService.EXTRA_HOSTNAME, "${profile.label} (${profile.host})")
                    }
                    ContextCompat.startForegroundService(appContext, startIntent)
                    _uiState.update {
                        it.copy(
                            connectionStatus = ConnectionStatus.CONNECTED,
                            isTerminalOpen = true,
                            isEditorOpen = false,
                            isCreatingNewProfile = false,
                            editingProfile = null,
                            connectingProfileId = null,
                            disconnectBannerMessage = null,
                            statusMessage = null,
                            errorMessage = null,
                            pendingHostKeyPrompt = null
                        )
                    }
                }.onFailure { err ->
                    val message = err.localizedMessage ?: err.javaClass.simpleName
                    _uiState.update { current ->
                        val inTerminal = isReconnect || current.isTerminalOpen
                        current.copy(
                            connectionStatus = ConnectionStatus.DISCONNECTED,
                            connectingProfileId = null,
                            statusMessage = null,
                            pendingHostKeyPrompt = null,
                            disconnectBannerMessage = if (inTerminal) "Reconnect failed: $message" else null,
                            errorMessage = if (inTerminal) null else "Connection failed: $message"
                        )
                    }
                }
            } catch (_: CancellationException) {
                // Handled by cancelConnect()
            }
        }
    }

    fun disconnect() {
        connectJob?.cancel()
        connectJob = null
        boundService?.sshClient?.disconnect()
        boundService?.stopSessionForeground()
        onDisconnected(reason = null, closeTerminalView = true)
    }

    private fun onDisconnected(reason: String?, closeTerminalView: Boolean = false) {
        syncFlushJob?.cancel()
        frameFlushJob?.cancel()
        _uiState.update { state ->
            val keepTerminalVisible = !closeTerminalView && state.isTerminalOpen
            state.copy(
                connectionStatus = ConnectionStatus.DISCONNECTED,
                isTerminalOpen = keepTerminalVisible,
                connectingProfileId = null,
                ctrlLatched = false,
                altLatched = false,
                statusMessage = null,
                pendingHostKeyPrompt = null,
                disconnectBannerMessage = if (keepTerminalVisible) (reason ?: "Remote host closed the connection") else null,
                errorMessage = if (keepTerminalVisible) null else reason
            )
        }
    }

    fun onTerminalGeometryChanged(cols: Int, rows: Int, widthPx: Int, heightPx: Int) {
        val safeCols = cols.coerceIn(20, 500)
        val safeRows = rows.coerceIn(5, 200)
        terminalBuffer.resize(safeCols, safeRows)
        val snap = terminalBuffer.captureSnapshot()
        val current = _uiState.value
        val geometryChanged = current.ptyCols != safeCols ||
            current.ptyRows != safeRows ||
            current.ptyWidthPx != widthPx ||
            current.ptyHeightPx != heightPx
        if (!geometryChanged &&
            current.viewportTop == snap.viewportTop &&
            current.cursorRow == snap.cursorRow &&
            current.cursorCol == snap.cursorCol &&
            current.terminalLines.size == snap.lines.size
        ) {
            return
        }
        _uiState.update {
            it.copy(
                ptyCols = safeCols,
                ptyRows = safeRows,
                ptyWidthPx = widthPx,
                ptyHeightPx = heightPx,
                terminalLines = snap.lines,
                cursorRow = snap.cursorRow,
                cursorCol = snap.cursorCol,
                cursorVisible = snap.cursorVisible,
                viewportTop = snap.viewportTop,
                isInAltScreen = snap.isInAltScreen
            )
        }
        if (geometryChanged) {
            boundService?.sshClient?.resizePty(safeCols, safeRows, widthPx, heightPx)
        }
    }

    fun updateFontSize(newSizeSp: Float) {
        val clamped = newSizeSp.coerceIn(MIN_FONT_SIZE_SP, MAX_FONT_SIZE_SP)
        prefs.edit().putFloat(KEY_FONT_SIZE_SP, clamped).apply()
        _uiState.update { it.copy(fontSizeSp = clamped) }
    }

    fun toggleKeepScreenOn() {
        val next = !_uiState.value.keepScreenOn
        prefs.edit().putBoolean(KEY_KEEP_SCREEN_ON, next).apply()
        _uiState.update { it.copy(keepScreenOn = next) }
    }

    fun toggleCtrlLatch() {
        _uiState.update { it.copy(ctrlLatched = !it.ctrlLatched) }
    }

    fun toggleAltLatch() {
        _uiState.update { it.copy(altLatched = !it.altLatched) }
    }

    /**
     * Handles single character input from soft or hardware keyboard.
     * Applies latched CTRL and/or ALT modifiers and automatically unlatches them.
     */
    fun onCharacterTyped(char: Char) {
        val state = _uiState.value
        val wasCtrl = state.ctrlLatched
        val wasAlt = state.altLatched
        if (wasCtrl || wasAlt) {
            _uiState.update { it.copy(ctrlLatched = false, altLatched = false) }
        }
        val bytes = when {
            wasCtrl && wasAlt -> byteArrayOf(0x1B, AnsiTerminalBuffer.computeCtrlByte(char))
            wasCtrl -> byteArrayOf(AnsiTerminalBuffer.computeCtrlByte(char))
            wasAlt -> byteArrayOf(0x1B) + char.toString().toByteArray(Charsets.UTF_8)
            else -> char.toString().toByteArray(Charsets.UTF_8)
        }
        sendRawBytes(bytes)
    }

    fun sendCtrlSignal(letter: Char) {
        _uiState.update { it.copy(ctrlLatched = false, altLatched = false) }
        val ctrlByte = AnsiTerminalBuffer.computeCtrlByte(letter)
        sendRawBytes(byteArrayOf(ctrlByte))
    }

    fun sendVt100Sequence(sequence: String) {
        val wasAlt = _uiState.value.altLatched
        _uiState.update { it.copy(ctrlLatched = false, altLatched = false) }
        val effectiveSeq = if (wasAlt) {
            when (sequence) {
                "\u001B[A" -> "\u001B[1;3A"
                "\u001B[B" -> "\u001B[1;3B"
                "\u001B[C" -> "\u001B[1;3C"
                "\u001B[D" -> "\u001B[1;3D"
                else -> "\u001B$sequence"
            }
        } else if (terminalBuffer.isApplicationCursorKeys) {
            when (sequence) {
                "\u001B[A" -> "\u001BOA"
                "\u001B[B" -> "\u001BOB"
                "\u001B[C" -> "\u001BOC"
                "\u001B[D" -> "\u001BOD"
                "\u001B[H" -> "\u001BOH"
                "\u001B[F" -> "\u001BOF"
                else -> sequence
            }
        } else {
            sequence
        }
        sendRawBytes(effectiveSeq.toByteArray(Charsets.UTF_8))
    }

    fun sendRawBytes(bytes: ByteArray) {
        val client = boundService?.sshClient ?: return
        viewModelScope.launch {
            client.sendRaw(bytes)
        }
    }

    fun sendCommand(command: String) {
        val client = boundService?.sshClient ?: return
        viewModelScope.launch {
            client.sendCommand(command)
        }
    }

    fun onPasteText(text: String) {
        if (text.isEmpty()) return
        val normalized = text.replace("\r\n", "\r").replace("\n", "\r")
        val payload = if (terminalBuffer.isBracketedPaste) {
            "\u001B[200~${normalized.replace("\u001B[201~", "")}\u001B[201~"
        } else {
            normalized
        }
        sendRawBytes(payload.toByteArray(Charsets.UTF_8))
    }

    private fun getNextProfileId(): Int {
        val currentMax = _uiState.value.profiles.maxOfOrNull { it.id } ?: -1
        val storedNext = prefs.getInt(KEY_NEXT_PROFILE_ID, currentMax + 1)
        val nextId = maxOf(currentMax + 1, storedNext)
        prefs.edit().putInt(KEY_NEXT_PROFILE_ID, nextId + 1).apply()
        return nextId
    }

    private fun getStoredProfileIds(): List<Int> {
        val raw = prefs.getString(KEY_PROFILE_IDS, null) ?: return emptyList()
        return raw.split(",").mapNotNull { it.trim().toIntOrNull() }
    }

    private fun loadProfiles(): List<HostProfile> {
        val storedIds = getStoredProfileIds()
        if (prefs.contains(KEY_PROFILE_IDS)) {
            return storedIds.mapNotNull { id ->
                loadProfileById(id)
            }
        }

        // Migration or first launch
        val defaults = listOf(
            HostProfile(0, "Pi (Tailscale)", "raspberrypi", 22, "pi", AuthType.KEY),
            HostProfile(1, "Pi (Local LAN)", "192.168.1.100", 22, "pi", AuthType.KEY),
            HostProfile(2, "Pi #2 (Tailscale)", "100.100.100.100", 22, "pi", AuthType.PASSWORD),
            HostProfile(3, "Custom Host", "", 22, "pi", AuthType.KEY)
        )

        val loaded = defaults.mapNotNull { def ->
            val prefix = "profile_${def.id}_"
            val hasCustomData = prefs.contains("${prefix}host") || prefs.contains("${prefix}label")
            val host = prefs.getString("${prefix}host", def.host) ?: def.host
            val label = prefs.getString("${prefix}label", def.label) ?: def.label

            // Filter out blank custom host if user never configured it
            if (!hasCustomData && def.id == 3 && host.isBlank()) {
                null
            } else {
                val authName = prefs.getString("${prefix}authType", def.authType.name) ?: def.authType.name
                val authType = runCatching { AuthType.valueOf(authName) }.getOrDefault(def.authType)
                HostProfile(
                    id = def.id,
                    label = label,
                    host = host,
                    port = prefs.getInt("${prefix}port", def.port),
                    username = prefs.getString("${prefix}username", def.username) ?: def.username,
                    authType = authType,
                    password = KeyStoreCrypto.decrypt(prefs.getString("${prefix}password", "") ?: ""),
                    privateKey = KeyStoreCrypto.decrypt(prefs.getString("${prefix}privateKey", "") ?: ""),
                    passphrase = KeyStoreCrypto.decrypt(prefs.getString("${prefix}passphrase", "") ?: ""),
                    terminalType = prefs.getString("${prefix}terminalType", def.terminalType) ?: def.terminalType
                )
            }
        }

        val ids = loaded.map { it.id }
        prefs.edit()
            .putString(KEY_PROFILE_IDS, ids.joinToString(","))
            .putInt(KEY_NEXT_PROFILE_ID, (ids.maxOrNull() ?: -1) + 1)
            .apply()

        return loaded
    }

    private fun loadProfileById(id: Int): HostProfile? {
        val prefix = "profile_${id}_"
        val hasCustomData = prefs.contains("${prefix}host") || prefs.contains("${prefix}label")
        if (!hasCustomData && id !in 0..2) {
            return null
        }
        val defaultDef = when (id) {
            0 -> HostProfile(0, "Pi (Tailscale)", "raspberrypi", 22, "pi", AuthType.KEY)
            1 -> HostProfile(1, "Pi (Local LAN)", "192.168.1.100", 22, "pi", AuthType.KEY)
            2 -> HostProfile(2, "Pi #2 (Tailscale)", "100.100.100.100", 22, "pi", AuthType.PASSWORD)
            else -> HostProfile(id, "Host ${id + 1}", "", 22, "pi", AuthType.KEY)
        }

        val authName = prefs.getString("${prefix}authType", defaultDef.authType.name) ?: defaultDef.authType.name
        val authType = runCatching { AuthType.valueOf(authName) }.getOrDefault(defaultDef.authType)

        return HostProfile(
            id = id,
            label = prefs.getString("${prefix}label", defaultDef.label) ?: defaultDef.label,
            host = prefs.getString("${prefix}host", defaultDef.host) ?: defaultDef.host,
            port = prefs.getInt("${prefix}port", defaultDef.port),
            username = prefs.getString("${prefix}username", defaultDef.username) ?: defaultDef.username,
            authType = authType,
            password = KeyStoreCrypto.decrypt(prefs.getString("${prefix}password", "") ?: ""),
            privateKey = KeyStoreCrypto.decrypt(prefs.getString("${prefix}privateKey", "") ?: ""),
            passphrase = KeyStoreCrypto.decrypt(prefs.getString("${prefix}passphrase", "") ?: ""),
            terminalType = prefs.getString("${prefix}terminalType", defaultDef.terminalType) ?: defaultDef.terminalType
        )
    }

    private fun saveProfileToPrefs(profile: HostProfile) {
        val prefix = "profile_${profile.id}_"
        val editor = prefs.edit()
            .putString("${prefix}label", profile.label.trim())
            .putString("${prefix}host", profile.host.trim())
            .putInt("${prefix}port", profile.port.coerceIn(1, 65535))
            .putString("${prefix}username", profile.username.trim())
            .putString("${prefix}authType", profile.authType.name)
            .putString("${prefix}password", KeyStoreCrypto.encrypt(profile.password))
            .putString("${prefix}privateKey", KeyStoreCrypto.encrypt(profile.privateKey))
            .putString("${prefix}passphrase", KeyStoreCrypto.encrypt(profile.passphrase))
            .putString("${prefix}terminalType", profile.terminalType.ifBlank { "xterm-256color" })
            .putInt(KEY_SELECTED_PROFILE, profile.id)

        val currentIds = getStoredProfileIds().toMutableList()
        if (!currentIds.contains(profile.id)) {
            currentIds.add(profile.id)
            editor.putString(KEY_PROFILE_IDS, currentIds.joinToString(","))
        }
        editor.apply()
    }

    private fun deleteProfileFromPrefs(profileId: Int) {
        val prefix = "profile_${profileId}_"
        val editor = prefs.edit()
        editor.remove("${prefix}label")
        editor.remove("${prefix}host")
        editor.remove("${prefix}port")
        editor.remove("${prefix}username")
        editor.remove("${prefix}authType")
        editor.remove("${prefix}password")
        editor.remove("${prefix}privateKey")
        editor.remove("${prefix}passphrase")
        editor.remove("${prefix}terminalType")

        val currentIds = getStoredProfileIds().filter { it != profileId }
        editor.putString(KEY_PROFILE_IDS, currentIds.joinToString(","))
        editor.apply()
    }

    override fun onCleared() {
        hostKeyDecision?.complete(false)
        hostKeyDecision = null
        connectJob?.cancel()
        streamCollectJob?.cancel()
        disconnectCollectJob?.cancel()
        syncFlushJob?.cancel()
        frameFlushJob?.cancel()
        saveSuccessJob?.cancel()
        super.onCleared()
    }

    companion object {
        private const val PREFS_NAME = "pissh_host_profiles"
        private const val KEY_SELECTED_PROFILE = "selected_profile_index"
        private const val KEY_PROFILE_IDS = "profile_ids"
        private const val KEY_NEXT_PROFILE_ID = "next_profile_id"
        private const val KEY_FONT_SIZE_SP = "terminal_font_size_sp"
        private const val KEY_KEEP_SCREEN_ON = "terminal_keep_screen_on"
        private const val FRAME_INTERVAL_NS = 16_000_000L
        const val MIN_FONT_SIZE_SP = 8f
        const val MAX_FONT_SIZE_SP = 22f
    }
}
