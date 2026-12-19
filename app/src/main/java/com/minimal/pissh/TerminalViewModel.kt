package com.minimal.pissh

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    val terminalType: String = "xterm-256color",
    val startupCommand: String = "",
    val keyId: String? = null,
    val portForwards: List<PortForwardRule> = emptyList()
)

enum class ConnectionStatus {
    DISCONNECTED,
    CONNECTING,
    CONNECTED
}

data class TerminalTabUi(
    val id: Int,
    val profile: HostProfile,
    val title: String,
    val connectionStatus: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    val hasUnreadOutput: Boolean = false,
    val disconnectBannerMessage: String? = null,
    val statusMessage: String? = null,
    val ctrlLatched: Boolean = false,
    val altLatched: Boolean = false,
    val activePortForwards: List<ActivePortForward> = emptyList()
)

internal fun buildUniqueTabTitle(baseLabel: String, existingTitles: Collection<String>): String {
    val base = baseLabel.trim().ifBlank { "Terminal" }
    if (base !in existingTitles) return base
    var suffix = 2
    while ("$base ($suffix)" in existingTitles) {
        suffix++
    }
    return "$base ($suffix)"
}

internal fun nextActiveTabIdAfterClose(
    tabIds: List<Int>,
    closedTabId: Int,
    currentActiveTabId: Int?
): Int? {
    val closedIndex = tabIds.indexOf(closedTabId)
    val remaining = tabIds.filter { it != closedTabId }
    if (remaining.isEmpty()) return null
    if (currentActiveTabId != null && currentActiveTabId != closedTabId && currentActiveTabId in remaining) {
        return currentActiveTabId
    }
    return if (closedIndex >= 0) {
        remaining[closedIndex.coerceAtMost(remaining.lastIndex)]
    } else {
        remaining.last()
    }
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
    val tabs: List<TerminalTabUi> = emptyList(),
    val activeTabId: Int? = null,
    val skipDisconnectConfirm: Boolean = false,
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
    val pendingHostKeyPrompt: HostKeyPrompt? = null,
    val pendingKeyboardInteractivePrompt: KeyboardInteractivePrompt? = null,
    val appUpdate: AppUpdateUiState = AppUpdateUiState(),
    val snippets: List<CommandSnippet> = emptyList(),
    val storedKeys: List<StoredSshKey> = emptyList(),
    val knownHosts: List<KnownHostEntry> = emptyList(),
    val sftp: SftpUiState = SftpUiState(),
    val activePortForwards: List<ActivePortForward> = emptyList(),
    val osc52ClipboardEnabled: Boolean = true,
    val mouseTrackingMode: MouseTrackingMode = MouseTrackingMode.NONE,
    val sgrMouseMode: Boolean = false
) {
    val activeTab: TerminalTabUi?
        get() = activeTabId?.let { id -> tabs.firstOrNull { it.id == id } }

    val connectedTabCount: Int
        get() = tabs.count { it.connectionStatus == ConnectionStatus.CONNECTED }

    val activeProfile: HostProfile
        get() = editingProfile
            ?: (if (isTerminalOpen) activeTab?.profile else null)
            ?: profiles.getOrElse(selectedProfileIndex) {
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
    val isInAltScreen: Boolean,
    val mouseTrackingMode: MouseTrackingMode = MouseTrackingMode.NONE,
    val sgrMouseMode: Boolean = false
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
    private var mouseTrackingMode = MouseTrackingMode.NONE
    private var sgrMouseMode = false
    private var altScrollMode = false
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
    var onClipboardWrite: ((String) -> Unit)? = null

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

    val currentMouseTrackingMode: MouseTrackingMode
        @Synchronized get() = mouseTrackingMode

    val isSgrMouseMode: Boolean
        @Synchronized get() = sgrMouseMode

    val isAltScrollMode: Boolean
        @Synchronized get() = altScrollMode

    val isInAltScreen: Boolean
        @Synchronized get() = inAltScreen

    @Synchronized
    fun captureSnapshot(): TerminalSnapshot = TerminalSnapshot(
        lines = snapshot(),
        cursorRow = cursorRow,
        cursorCol = cursorCol,
        cursorVisible = cursorVisible,
        viewportTop = viewportTop,
        isInAltScreen = inAltScreen,
        mouseTrackingMode = mouseTrackingMode,
        sgrMouseMode = sgrMouseMode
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
        mouseTrackingMode = MouseTrackingMode.NONE
        sgrMouseMode = false
        altScrollMode = false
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
                    } else {
                        val maxOscLen = if (oscKind == ']' && (oscBuffer.length < 3 || oscBuffer.startsWith("52;"))) {
                            131_072
                        } else {
                            256
                        }
                        if (oscBuffer.length < maxOscLen) {
                            oscBuffer.append(ch)
                        }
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
        val oscStr = oscBuffer.toString()
        when {
            oscStr == "10;?" -> onResponse?.invoke("\u001B]10;rgb:e6e6/eded/f3f3$terminator".toByteArray(Charsets.UTF_8))
            oscStr == "11;?" -> onResponse?.invoke("\u001B]11;rgb:0d0d/1111/1717$terminator".toByteArray(Charsets.UTF_8))
            oscStr.startsWith("52;") -> {
                val afterCode = oscStr.substring(3)
                val semi = afterCode.indexOf(';')
                if (semi >= 0) {
                    val payload = afterCode.substring(semi + 1).trim()
                    if (payload.isNotEmpty() && payload != "?") {
                        val decoded = runCatching {
                            java.util.Base64.getMimeDecoder().decode(payload)
                        }.getOrNull()
                        if (decoded != null && decoded.isNotEmpty() && decoded.size <= 65_536) {
                            onClipboardWrite?.invoke(String(decoded, Charsets.UTF_8))
                        }
                    }
                }
            }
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
                                    1000 -> {
                                        mouseTrackingMode = if (enabled) {
                                            MouseTrackingMode.X10_NORMAL
                                        } else if (mouseTrackingMode == MouseTrackingMode.X10_NORMAL) {
                                            MouseTrackingMode.NONE
                                        } else {
                                            mouseTrackingMode
                                        }
                                    }
                                    1002 -> {
                                        mouseTrackingMode = if (enabled) {
                                            MouseTrackingMode.BUTTON_EVENT
                                        } else if (mouseTrackingMode == MouseTrackingMode.BUTTON_EVENT) {
                                            MouseTrackingMode.NONE
                                        } else {
                                            mouseTrackingMode
                                        }
                                    }
                                    1003 -> {
                                        mouseTrackingMode = if (enabled) {
                                            MouseTrackingMode.ANY_EVENT
                                        } else if (mouseTrackingMode == MouseTrackingMode.ANY_EVENT) {
                                            MouseTrackingMode.NONE
                                        } else {
                                            mouseTrackingMode
                                        }
                                    }
                                    1006 -> sgrMouseMode = enabled
                                    1007 -> altScrollMode = enabled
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
                        1000 -> if (mouseTrackingMode == MouseTrackingMode.X10_NORMAL) 1 else 2
                        1002 -> if (mouseTrackingMode == MouseTrackingMode.BUTTON_EVENT) 1 else 2
                        1003 -> if (mouseTrackingMode == MouseTrackingMode.ANY_EVENT) 1 else 2
                        1006 -> if (sgrMouseMode) 1 else 2
                        1007 -> if (altScrollMode) 1 else 2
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
                    mouseTrackingMode = MouseTrackingMode.NONE
                    sgrMouseMode = false
                    altScrollMode = false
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

    private class TabSession(
        val id: Int,
        var profile: HostProfile,
        var title: String,
        val buffer: AnsiTerminalBuffer,
        var connectionStatus: ConnectionStatus = ConnectionStatus.DISCONNECTED,
        var disconnectBannerMessage: String? = null,
        var statusMessage: String? = null,
        var ctrlLatched: Boolean = false,
        var altLatched: Boolean = false,
        var hasUnreadOutput: Boolean = false,
        var lastPtyCols: Int = 80,
        var lastPtyRows: Int = 24,
        var lastPtyWidthPx: Int = 0,
        var lastPtyHeightPx: Int = 0,
        var connectJob: Job? = null,
        var streamCollectJob: Job? = null,
        var disconnectCollectJob: Job? = null,
        var syncFlushJob: Job? = null,
        var frameFlushJob: Job? = null,
        var hostKeyDecision: CompletableDeferred<Boolean>? = null,
        var kbdInteractiveDecision: CompletableDeferred<List<String>?>? = null,
        var activePortForwards: List<ActivePortForward> = emptyList(),
        @Volatile var lastSnapshotPublishNs: Long = 0L,
        val snapshotPublishLock: Any = Any()
    ) {
        fun toUi(): TerminalTabUi = TerminalTabUi(
            id = id,
            profile = profile,
            title = title,
            connectionStatus = connectionStatus,
            hasUnreadOutput = hasUnreadOutput,
            disconnectBannerMessage = disconnectBannerMessage,
            statusMessage = statusMessage,
            ctrlLatched = ctrlLatched,
            altLatched = altLatched,
            activePortForwards = activePortForwards
        )
    }

    private val prefs = application.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val knownHostsFile = File(application.filesDir, "known_hosts")
    private val tabLock = Any()
    private val tabSessions = LinkedHashMap<Int, TabSession>()
    private var nextTabId = 1
    private var pendingConnectionTabId: Int? = null
    private val hostKeyPromptMutex = Mutex()
    private var pendingHostKeyTabId: Int? = null
    private val authPromptMutex = Mutex()
    private var pendingKbdInteractiveTabId: Int? = null
    private var sftpTransferJob: Job? = null

    private val _uiState = MutableStateFlow(TerminalUiState())
    val uiState: StateFlow<TerminalUiState> = _uiState.asStateFlow()

    private var boundService: SshForegroundService? = null

    init {
        val savedFontSize = prefs.getFloat(KEY_FONT_SIZE_SP, 12f)
            .coerceIn(MIN_FONT_SIZE_SP, MAX_FONT_SIZE_SP)
        val savedKeepScreenOn = prefs.getBoolean(KEY_KEEP_SCREEN_ON, false)
        val savedSkipDisconnectConfirm = prefs.getBoolean(KEY_SKIP_DISCONNECT_CONFIRM, false)
        val currentVersion = AppUpdater.getInstalledVersionName(application)
        val savedUpdateRepo = prefs.getString(KEY_GITHUB_UPDATE_REPO, DEFAULT_GITHUB_REPO)
            ?.trim()
            ?.takeIf { isValidGithubRepo(it) }
            ?: DEFAULT_GITHUB_REPO
        val savedAutoCheckUpdates = prefs.getBoolean(KEY_AUTO_CHECK_UPDATES, true)
        val savedOsc52Enabled = prefs.getBoolean(KEY_OSC52_CLIPBOARD_ENABLED, true)

        val dm = application.resources.displayMetrics
        val density = dm.density.coerceAtLeast(1f)
        val fontPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, savedFontSize, dm).coerceAtLeast(10f)
        val approxCharWidthPx = (fontPx * 0.6f).coerceAtLeast(6f)
        val approxCharHeightPx = (fontPx * 1.28f).coerceAtLeast(12f)
        val availWidthPx = (dm.widthPixels - (12f * density).toInt()).coerceAtLeast(200)
        val availHeightPx = (dm.heightPixels - (120f * density).toInt()).coerceAtLeast(200)
        val estCols = (availWidthPx / approxCharWidthPx).toInt().coerceIn(20, 500)
        val estRows = (availHeightPx / approxCharHeightPx).toInt().coerceIn(5, 200)

        _uiState.update {
            it.copy(
                isLoadingProfiles = true,
                fontSizeSp = savedFontSize,
                keepScreenOn = savedKeepScreenOn,
                skipDisconnectConfirm = savedSkipDisconnectConfirm,
                osc52ClipboardEnabled = savedOsc52Enabled,
                ptyCols = estCols,
                ptyRows = estRows,
                ptyWidthPx = availWidthPx,
                ptyHeightPx = availHeightPx,
                appUpdate = it.appUpdate.copy(
                    currentVersion = currentVersion,
                    githubRepo = savedUpdateRepo,
                    autoCheckEnabled = savedAutoCheckUpdates
                )
            )
        }

        viewModelScope.launch(Dispatchers.IO) {
            val loadedProfiles = loadProfiles()
            val lastSelectedId = prefs.getInt(KEY_SELECTED_PROFILE, 0)
            val selectedIdx = loadedProfiles.indexOfFirst { it.id == lastSelectedId }.let { if (it >= 0) it else 0 }
            val loadedSnippets = loadSnippets()
            val loadedKeys = loadStoredKeys()
            val loadedKnownHosts = KnownHostsStore.listKnownHosts(knownHostsFile)
            _uiState.update { state ->
                state.copy(
                    profiles = if (state.profiles.isEmpty()) loadedProfiles else state.profiles,
                    selectedProfileIndex = if (state.profiles.isEmpty()) selectedIdx else state.selectedProfileIndex,
                    isLoadingProfiles = false,
                    snippets = loadedSnippets,
                    storedKeys = loadedKeys,
                    knownHosts = loadedKnownHosts
                )
            }
        }

        viewModelScope.launch(Dispatchers.IO) {
            AppUpdater.cleanupOldUpdateApks(application.cacheDir)
            val hasToken = loadGithubUpdateToken().isNotBlank()
            _uiState.update { state ->
                state.copy(
                    appUpdate = state.appUpdate.copy(hasToken = hasToken)
                )
            }
            val lastCheckMs = prefs.getLong(KEY_LAST_UPDATE_CHECK_MS, 0L)
            val elapsedMs = System.currentTimeMillis() - lastCheckMs
            if (hasToken && savedAutoCheckUpdates && elapsedMs >= AUTO_CHECK_INTERVAL_MS) {
                checkForAppUpdate(silent = true)
            }
        }
    }

    private fun buildTabUiListLocked(): List<TerminalTabUi> = tabSessions.values.map { it.toUi() }

    private fun getActiveTabSession(): TabSession? {
        val activeId = _uiState.value.activeTabId ?: return null
        return synchronized(tabLock) { tabSessions[activeId] }
    }

    private fun getTabSession(tabId: Int): TabSession? =
        synchronized(tabLock) { tabSessions[tabId] }

    private fun publishTabListOnly() {
        val tabsUi = synchronized(tabLock) { buildTabUiListLocked() }
        _uiState.update { state ->
            val activeUi = state.activeTabId?.let { id -> tabsUi.firstOrNull { it.id == id } }
            if (activeUi != null && state.isTerminalOpen) {
                state.copy(
                    tabs = tabsUi,
                    connectionStatus = activeUi.connectionStatus,
                    disconnectBannerMessage = activeUi.disconnectBannerMessage,
                    statusMessage = activeUi.statusMessage,
                    ctrlLatched = activeUi.ctrlLatched,
                    altLatched = activeUi.altLatched,
                    activePortForwards = activeUi.activePortForwards
                )
            } else {
                state.copy(tabs = tabsUi)
            }
        }
    }

    private fun publishTerminalSnapshot(tabId: Int) {
        val session = getTabSession(tabId) ?: return
        synchronized(session.snapshotPublishLock) {
            if (_uiState.value.activeTabId != tabId) return
            val snap = session.buffer.captureSnapshot()
            session.lastSnapshotPublishNs = System.nanoTime()
            val tabsUi = synchronized(tabLock) { buildTabUiListLocked() }
            _uiState.update { state ->
                if (state.activeTabId != tabId) {
                    state.copy(tabs = tabsUi)
                } else {
                    state.copy(
                        tabs = tabsUi,
                        terminalLines = snap.lines,
                        cursorRow = snap.cursorRow,
                        cursorCol = snap.cursorCol,
                        cursorVisible = snap.cursorVisible,
                        viewportTop = snap.viewportTop,
                        isInAltScreen = snap.isInAltScreen,
                        mouseTrackingMode = snap.mouseTrackingMode,
                        sgrMouseMode = snap.sgrMouseMode
                    )
                }
            }
        }
    }

    private fun attachCollectorsForTab(service: SshForegroundService, session: TabSession) {
        val client = service.getClient(session.id) ?: return
        val tabId = session.id

        session.streamCollectJob?.cancel()
        session.streamCollectJob = viewModelScope.launch(Dispatchers.Default) {
            client.incomingBytes.collect { bytes ->
                val inSync = session.buffer.processBytes(bytes)
                val isActive = _uiState.value.activeTabId == tabId && _uiState.value.isTerminalOpen
                if (!isActive) {
                    val shouldNotify = synchronized(tabLock) {
                        if (tabSessions[tabId] === session && !session.hasUnreadOutput) {
                            session.hasUnreadOutput = true
                            true
                        } else {
                            false
                        }
                    }
                    if (shouldNotify) {
                        publishTabListOnly()
                    }
                    return@collect
                }
                if (inSync) {
                    if (session.syncFlushJob?.isActive != true) {
                        session.syncFlushJob = viewModelScope.launch(Dispatchers.Default) {
                            delay(50)
                            publishTerminalSnapshot(tabId)
                        }
                    }
                } else {
                    session.syncFlushJob?.cancel()
                    val elapsedNs = System.nanoTime() - session.lastSnapshotPublishNs
                    if (elapsedNs >= FRAME_INTERVAL_NS) {
                        session.frameFlushJob?.cancel()
                        publishTerminalSnapshot(tabId)
                    } else if (session.frameFlushJob?.isActive != true) {
                        val remainingMs = ((FRAME_INTERVAL_NS - elapsedNs) / 1_000_000L).coerceIn(1L, 16L)
                        session.frameFlushJob = viewModelScope.launch(Dispatchers.Default) {
                            delay(remainingMs)
                            publishTerminalSnapshot(tabId)
                        }
                    }
                }
            }
        }

        session.disconnectCollectJob?.cancel()
        session.disconnectCollectJob = viewModelScope.launch {
            client.disconnectReason.collect { reason ->
                onTabDisconnected(tabId, reason ?: "Remote host closed the connection")
            }
        }
    }

    fun attachService(service: SshForegroundService) {
        boundService = service
        service.onUserDisconnectAllAction = {
            onAllDisconnectedFromNotification()
        }

        val sessions = synchronized(tabLock) { tabSessions.values.toList() }
        for (session in sessions) {
            val client = service.getClient(session.id) ?: continue
            attachCollectorsForTab(service, session)
            if (client.isConnected.value) {
                synchronized(tabLock) {
                    session.connectionStatus = ConnectionStatus.CONNECTED
                    session.disconnectBannerMessage = null
                }
            }
        }
        publishTabListOnly()
        _uiState.value.activeTabId?.let { activeId ->
            if (_uiState.value.isTerminalOpen) {
                publishTerminalSnapshot(activeId)
            }
        }
    }

    private var saveSuccessJob: Job? = null
    private var updateJob: Job? = null

    private fun loadGithubUpdateToken(): String =
        KeyStoreCrypto.decrypt(prefs.getString(KEY_GITHUB_UPDATE_TOKEN, "") ?: "").trim()

    fun openUpdateDialog() {
        _uiState.update { state ->
            state.copy(appUpdate = state.appUpdate.copy(isDialogOpen = true))
        }
    }

    fun dismissUpdateDialog() {
        _uiState.update { state ->
            state.copy(appUpdate = state.appUpdate.copy(isDialogOpen = false))
        }
    }

    fun saveGithubUpdateConfig(repo: String, newToken: String?, autoCheck: Boolean) {
        val normalizedRepo = repo.trim().ifBlank { DEFAULT_GITHUB_REPO }
        if (!isValidGithubRepo(normalizedRepo)) {
            _uiState.update { state ->
                state.copy(
                    appUpdate = state.appUpdate.copy(
                        errorMessage = "Invalid GitHub repository. Use owner/repo format.",
                        statusMessage = null
                    )
                )
            }
            return
        }

        val trimmedNewToken = newToken?.trim().orEmpty()
        try {
            val editor = prefs.edit()
                .putString(KEY_GITHUB_UPDATE_REPO, normalizedRepo)
                .putBoolean(KEY_AUTO_CHECK_UPDATES, autoCheck)
            if (trimmedNewToken.isNotEmpty()) {
                editor.putString(KEY_GITHUB_UPDATE_TOKEN, KeyStoreCrypto.encrypt(trimmedNewToken))
            }
            editor.apply()

            val hasToken = trimmedNewToken.isNotEmpty() || _uiState.value.appUpdate.hasToken
            _uiState.update { state ->
                state.copy(
                    appUpdate = state.appUpdate.copy(
                        githubRepo = normalizedRepo,
                        hasToken = hasToken,
                        autoCheckEnabled = autoCheck,
                        errorMessage = null,
                        statusMessage = "GitHub update settings saved"
                    )
                )
            }
        } catch (e: Exception) {
            _uiState.update { state ->
                state.copy(
                    appUpdate = state.appUpdate.copy(
                        errorMessage = "Failed to save GitHub settings: ${e.message}",
                        statusMessage = null
                    )
                )
            }
        }
    }

    fun clearGithubUpdateToken() {
        updateJob?.cancel()
        updateJob = null
        prefs.edit()
            .remove(KEY_GITHUB_UPDATE_TOKEN)
            .remove(KEY_LAST_UPDATE_CHECK_MS)
            .apply()
        val cacheDir = getApplication<Application>().cacheDir
        viewModelScope.launch(Dispatchers.IO) {
            AppUpdater.cleanupOldUpdateApks(cacheDir)
        }
        _uiState.update { state ->
            state.copy(
                appUpdate = state.appUpdate.copy(
                    hasToken = false,
                    phase = UpdatePhase.IDLE,
                    availableRelease = null,
                    downloadedApkPath = null,
                    downloadedBytes = 0L,
                    totalBytes = 0L,
                    errorMessage = null,
                    statusMessage = "GitHub token removed"
                )
            )
        }
    }

    fun setAutoCheckUpdates(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_CHECK_UPDATES, enabled).apply()
        _uiState.update { state ->
            state.copy(appUpdate = state.appUpdate.copy(autoCheckEnabled = enabled))
        }
    }

    fun checkForAppUpdate(silent: Boolean = false) {
        val currentUpdate = _uiState.value.appUpdate
        if (currentUpdate.phase == UpdatePhase.DOWNLOADING) return
        updateJob?.cancel()

        val repo = currentUpdate.githubRepo.trim().ifBlank { DEFAULT_GITHUB_REPO }
        val currentVersion = currentUpdate.currentVersion.ifBlank {
            AppUpdater.getInstalledVersionName(getApplication())
        }

        updateJob = viewModelScope.launch(Dispatchers.IO) {
            val token = loadGithubUpdateToken()
            if (token.isBlank()) {
                if (!silent) {
                    _uiState.update { state ->
                        state.copy(
                            appUpdate = state.appUpdate.copy(
                                hasToken = false,
                                phase = UpdatePhase.ERROR,
                                errorMessage = "Add a GitHub Personal Access Token to check for updates.",
                                statusMessage = null
                            )
                        )
                    }
                }
                return@launch
            }

            if (!silent) {
                _uiState.update { state ->
                    state.copy(
                        appUpdate = state.appUpdate.copy(
                            hasToken = true,
                            phase = UpdatePhase.CHECKING,
                            errorMessage = null,
                            statusMessage = null
                        )
                    )
                }
            }

            val result = AppUpdater.fetchLatestRelease(repo, token, currentVersion)
            result.onSuccess { release ->
                prefs.edit().putLong(KEY_LAST_UPDATE_CHECK_MS, System.currentTimeMillis()).apply()
                if (isNewerVersion(release.tagName, currentVersion)) {
                    _uiState.update { state ->
                        val sameDownloaded = state.appUpdate.availableRelease?.tagName == release.tagName &&
                            state.appUpdate.downloadedApkPath?.let { File(it).isFile } == true
                        state.copy(
                            appUpdate = state.appUpdate.copy(
                                phase = if (sameDownloaded) UpdatePhase.READY_TO_INSTALL else UpdatePhase.UPDATE_AVAILABLE,
                                availableRelease = release,
                                downloadedApkPath = if (sameDownloaded) state.appUpdate.downloadedApkPath else null,
                                downloadedBytes = if (sameDownloaded) state.appUpdate.downloadedBytes else 0L,
                                totalBytes = if (sameDownloaded) state.appUpdate.totalBytes else release.assetSizeBytes,
                                errorMessage = null,
                                statusMessage = null
                            )
                        )
                    }
                } else if (!silent) {
                    _uiState.update { state ->
                        state.copy(
                            appUpdate = state.appUpdate.copy(
                                phase = UpdatePhase.UP_TO_DATE,
                                availableRelease = release,
                                downloadedApkPath = null,
                                errorMessage = null,
                                statusMessage = "PiSSH v$currentVersion is up to date."
                            )
                        )
                    }
                }
            }.onFailure { error ->
                if (error is CancellationException) throw error
                if (!silent) {
                    _uiState.update { state ->
                        state.copy(
                            appUpdate = state.appUpdate.copy(
                                phase = UpdatePhase.ERROR,
                                errorMessage = error.message ?: "Failed to check for updates.",
                                statusMessage = null
                            )
                        )
                    }
                }
            }
        }
    }

    fun downloadAppUpdate() {
        val currentUpdate = _uiState.value.appUpdate
        val release = currentUpdate.availableRelease ?: return
        if (currentUpdate.phase == UpdatePhase.DOWNLOADING) return
        updateJob?.cancel()

        val cacheDir = getApplication<Application>().cacheDir
        val currentVersion = currentUpdate.currentVersion.ifBlank {
            AppUpdater.getInstalledVersionName(getApplication())
        }

        updateJob = viewModelScope.launch(Dispatchers.IO) {
            val token = loadGithubUpdateToken()
            if (token.isBlank()) {
                _uiState.update { state ->
                    state.copy(
                        appUpdate = state.appUpdate.copy(
                            hasToken = false,
                            phase = UpdatePhase.ERROR,
                            errorMessage = "Add a GitHub Personal Access Token to download updates.",
                            statusMessage = null
                        )
                    )
                }
                return@launch
            }

            _uiState.update { state ->
                state.copy(
                    appUpdate = state.appUpdate.copy(
                        phase = UpdatePhase.DOWNLOADING,
                        downloadedApkPath = null,
                        downloadedBytes = 0L,
                        totalBytes = release.assetSizeBytes,
                        errorMessage = null,
                        statusMessage = null
                    )
                )
            }

            val result = AppUpdater.downloadReleaseApk(
                release = release,
                token = token,
                cacheDir = cacheDir,
                currentVersion = currentVersion,
                onProgress = { downloaded, total ->
                    _uiState.update { state ->
                        state.copy(
                            appUpdate = state.appUpdate.copy(
                                downloadedBytes = downloaded,
                                totalBytes = total
                            )
                        )
                    }
                }
            )

            result.onSuccess { file ->
                val size = file.length()
                _uiState.update { state ->
                    state.copy(
                        appUpdate = state.appUpdate.copy(
                            phase = UpdatePhase.READY_TO_INSTALL,
                            downloadedApkPath = file.absolutePath,
                            downloadedBytes = size,
                            totalBytes = size,
                            errorMessage = null,
                            statusMessage = "Download complete. Ready to install."
                        )
                    )
                }
            }.onFailure { error ->
                if (error is CancellationException) throw error
                _uiState.update { state ->
                    state.copy(
                        appUpdate = state.appUpdate.copy(
                            phase = UpdatePhase.ERROR,
                            downloadedApkPath = null,
                            errorMessage = error.message ?: "Failed to download update.",
                            statusMessage = null
                        )
                    )
                }
            }
        }
    }

    fun cancelAppUpdateDownload() {
        updateJob?.cancel()
        updateJob = null
        val cacheDir = getApplication<Application>().cacheDir
        viewModelScope.launch(Dispatchers.IO) {
            AppUpdater.cleanupOldUpdateApks(cacheDir)
        }
        _uiState.update { state ->
            val nextPhase = if (state.appUpdate.availableRelease != null) {
                UpdatePhase.UPDATE_AVAILABLE
            } else {
                UpdatePhase.IDLE
            }
            state.copy(
                appUpdate = state.appUpdate.copy(
                    phase = nextPhase,
                    downloadedApkPath = null,
                    downloadedBytes = 0L,
                    totalBytes = state.appUpdate.availableRelease?.assetSizeBytes ?: 0L,
                    errorMessage = null,
                    statusMessage = "Download cancelled"
                )
            )
        }
    }

    fun setAppUpdateError(message: String) {
        _uiState.update { state ->
            state.copy(
                appUpdate = state.appUpdate.copy(
                    errorMessage = message,
                    statusMessage = null
                )
            )
        }
    }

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

    // --- OSC 52 Clipboard Sync ---

    fun setOsc52ClipboardEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_OSC52_CLIPBOARD_ENABLED, enabled).apply()
        _uiState.update { it.copy(osc52ClipboardEnabled = enabled) }
    }

    private fun handleRemoteClipboardWrite(text: String) {
        if (!_uiState.value.osc52ClipboardEnabled || text.isEmpty()) return
        viewModelScope.launch(Dispatchers.Main) {
            runCatching {
                val app = getApplication<Application>()
                val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                clipboard?.setPrimaryClip(ClipData.newPlainText("PiSSH Remote", text))
            }
        }
    }

    // --- Command Snippets ---

    private fun loadSnippets(): List<CommandSnippet> {
        if (!prefs.contains(KEY_COMMAND_SNIPPETS)) {
            val defaults = defaultStarterSnippets()
            prefs.edit().putString(KEY_COMMAND_SNIPPETS, serializeSnippets(defaults)).apply()
            return defaults
        }
        return deserializeSnippets(prefs.getString(KEY_COMMAND_SNIPPETS, null))
    }

    fun saveSnippet(snippet: CommandSnippet) {
        val current = _uiState.value.snippets.toMutableList()
        val idx = current.indexOfFirst { it.id == snippet.id }
        if (idx >= 0) {
            current[idx] = snippet
        } else {
            current.add(snippet)
        }
        prefs.edit().putString(KEY_COMMAND_SNIPPETS, serializeSnippets(current)).apply()
        _uiState.update { it.copy(snippets = current) }
    }

    fun deleteSnippet(snippetId: String) {
        val updated = _uiState.value.snippets.filter { it.id != snippetId }
        prefs.edit().putString(KEY_COMMAND_SNIPPETS, serializeSnippets(updated)).apply()
        _uiState.update { it.copy(snippets = updated) }
    }

    fun runSnippet(snippet: CommandSnippet) {
        val activeId = _uiState.value.activeTabId ?: return
        val payload = if (snippet.autoExecute) {
            if (snippet.command.endsWith("\r") || snippet.command.endsWith("\n")) {
                snippet.command
            } else {
                "${snippet.command}\r"
            }
        } else {
            snippet.command
        }
        sendRawBytesForTab(activeId, payload.toByteArray(Charsets.UTF_8))
    }

    // --- SSH Key Vault ---

    private fun loadStoredKeys(): List<StoredSshKey> =
        deserializeStoredKeys(prefs.getString(KEY_SSH_KEY_VAULT, null)) { cipher ->
            KeyStoreCrypto.decrypt(cipher)
        }

    private fun persistStoredKeys(keys: List<StoredSshKey>) {
        val json = serializeStoredKeys(keys) { plain ->
            KeyStoreCrypto.encrypt(plain)
        }
        prefs.edit().putString(KEY_SSH_KEY_VAULT, json).apply()
    }

    fun generateAndSaveEd25519Key(
        name: String,
        passphrase: String,
        comment: String,
        onComplete: (Result<StoredSshKey>) -> Unit = {}
    ) {
        viewModelScope.launch(Dispatchers.Default) {
            val result = SshKeyGenerator.generateEd25519Key(
                name = name,
                passphrase = passphrase,
                comment = comment
            )
            result.onSuccess { newKey ->
                val saveRes = runCatching {
                    val updated = _uiState.value.storedKeys + newKey
                    persistStoredKeys(updated)
                    _uiState.update { it.copy(storedKeys = updated) }
                }
                withContext(Dispatchers.Main) {
                    if (saveRes.isSuccess) {
                        onComplete(Result.success(newKey))
                    } else {
                        onComplete(Result.failure(saveRes.exceptionOrNull() ?: IllegalStateException("Failed to save key.")))
                    }
                }
            }.onFailure { err ->
                withContext(Dispatchers.Main) {
                    onComplete(Result.failure(err))
                }
            }
        }
    }

    fun importAndSaveKey(
        name: String,
        privateKeyPem: String,
        passphrase: String,
        onComplete: (Result<StoredSshKey>) -> Unit = {}
    ) {
        val trimmed = privateKeyPem.trim()
        if (trimmed.isEmpty()) {
            onComplete(Result.failure(IllegalArgumentException("Private key cannot be empty.")))
            return
        }
        viewModelScope.launch(Dispatchers.Default) {
            val info = SshKeyGenerator.inspectPrivateKey(trimmed, passphrase).getOrNull()
            val newKey = StoredSshKey(
                id = java.util.UUID.randomUUID().toString(),
                name = name.trim().ifBlank { "Imported Key" },
                privateKey = trimmed,
                passphrase = passphrase,
                publicKey = info?.publicKey.orEmpty(),
                keyType = info?.keyType.orEmpty().ifBlank { "ssh-key" },
                fingerprintSha256 = info?.fingerprintSha256.orEmpty()
            )
            val saveRes = runCatching {
                val updated = _uiState.value.storedKeys + newKey
                persistStoredKeys(updated)
                _uiState.update { it.copy(storedKeys = updated) }
            }
            withContext(Dispatchers.Main) {
                if (saveRes.isSuccess) {
                    onComplete(Result.success(newKey))
                } else {
                    onComplete(Result.failure(saveRes.exceptionOrNull() ?: IllegalStateException("Failed to save key.")))
                }
            }
        }
    }

    fun saveInlineKeyToVault(name: String, privateKeyPem: String, passphrase: String) {
        importAndSaveKey(name, privateKeyPem, passphrase) { result ->
            result.onSuccess { savedKey ->
                _uiState.update { state ->
                    val updatedEditing = state.editingProfile?.copy(
                        keyId = savedKey.id,
                        authType = AuthType.KEY
                    )
                    state.copy(
                        editingProfile = updatedEditing,
                        saveSuccessMessage = "Saved key \"${savedKey.name}\" to vault",
                        errorMessage = null
                    )
                }
                saveSuccessJob?.cancel()
                saveSuccessJob = viewModelScope.launch {
                    delay(2500)
                    _uiState.update { it.copy(saveSuccessMessage = null) }
                }
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = "Failed to save key: ${err.message}") }
            }
        }
    }

    fun deleteStoredKey(keyId: String) {
        val updatedKeys = _uiState.value.storedKeys.filter { it.id != keyId }
        runCatching { persistStoredKeys(updatedKeys) }
        val updatedProfiles = _uiState.value.profiles.map { profile ->
            if (profile.keyId == keyId) {
                profile.copy(keyId = null).also { runCatching { saveProfileToPrefs(it) } }
            } else {
                profile
            }
        }
        _uiState.update { state ->
            val updatedEditing = if (state.editingProfile?.keyId == keyId) {
                state.editingProfile.copy(keyId = null)
            } else {
                state.editingProfile
            }
            state.copy(
                storedKeys = updatedKeys,
                profiles = updatedProfiles,
                editingProfile = updatedEditing,
                statusMessage = "SSH key removed from vault"
            )
        }
    }

    // --- Known Hosts Manager ---

    fun refreshKnownHosts() {
        viewModelScope.launch(Dispatchers.IO) {
            val entries = KnownHostsStore.listKnownHosts(knownHostsFile)
            _uiState.update { it.copy(knownHosts = entries) }
        }
    }

    fun removeKnownHost(entry: KnownHostEntry) {
        viewModelScope.launch(Dispatchers.IO) {
            KnownHostsStore.removeKnownHost(knownHostsFile, entry)
            val entries = KnownHostsStore.listKnownHosts(knownHostsFile)
            _uiState.update { it.copy(knownHosts = entries) }
        }
    }

    fun clearAllKnownHosts() {
        viewModelScope.launch(Dispatchers.IO) {
            KnownHostsStore.clearKnownHosts(knownHostsFile)
            _uiState.update { it.copy(knownHosts = emptyList()) }
        }
    }

    // --- Keyboard-Interactive Auth ---

    fun respondToKeyboardInteractivePrompt(responses: List<String>?) {
        val deferred = synchronized(tabLock) {
            val targetId = pendingKbdInteractiveTabId
            pendingKbdInteractiveTabId = null
            targetId?.let { tabSessions[it]?.kbdInteractiveDecision }
        }
        deferred?.complete(responses)
        _uiState.update { it.copy(pendingKeyboardInteractivePrompt = null) }
    }

    // --- Local Port Forwarding (-L) ---

    private fun startPortForwardForTab(tabId: Int, rule: PortForwardRule) {
        val client = boundService?.getClient(tabId) ?: return
        viewModelScope.launch {
            val result = client.startLocalPortForward(rule.localPort, rule.remoteHost, rule.remotePort)
            synchronized(tabLock) {
                val session = tabSessions[tabId] ?: return@launch
                val updated = session.activePortForwards.map { pf ->
                    if (pf.rule.id != rule.id) pf
                    else result.fold(
                        onSuccess = { boundPort ->
                            pf.copy(boundLocalPort = boundPort, isActive = true, errorMessage = null)
                        },
                        onFailure = { err ->
                            pf.copy(isActive = false, errorMessage = err.localizedMessage ?: "Failed to start tunnel")
                        }
                    )
                }
                session.activePortForwards = updated
            }
            publishTabListOnly()
        }
    }

    fun togglePortForward(ruleId: String) {
        val session = getActiveTabSession() ?: return
        val tabId = session.id
        val currentPf = synchronized(tabLock) {
            session.activePortForwards.firstOrNull { it.rule.id == ruleId }
        } ?: return
        if (currentPf.isActive) {
            val client = boundService?.getClient(tabId) ?: return
            viewModelScope.launch {
                client.stopLocalPortForward(currentPf.boundLocalPort)
                synchronized(tabLock) {
                    session.activePortForwards = session.activePortForwards.map { pf ->
                        if (pf.rule.id == ruleId) pf.copy(isActive = false, errorMessage = null) else pf
                    }
                }
                publishTabListOnly()
            }
        } else {
            startPortForwardForTab(tabId, currentPf.rule)
        }
    }

    fun addLivePortForward(rule: PortForwardRule, saveToProfile: Boolean) {
        val session = getActiveTabSession() ?: return
        val tabId = session.id
        val error = validatePortForwardRule(rule.localPort, rule.remoteHost, rule.remotePort)
        if (error != null) {
            _uiState.update { it.copy(errorMessage = error) }
            return
        }
        synchronized(tabLock) {
            session.activePortForwards = session.activePortForwards + ActivePortForward(rule = rule)
            if (saveToProfile) {
                session.profile = session.profile.copy(portForwards = session.profile.portForwards + rule)
            }
        }
        if (saveToProfile) {
            val updatedProfile = session.profile
            runCatching { saveProfileToPrefs(updatedProfile) }
            _uiState.update { state ->
                val list = state.profiles.map { if (it.id == updatedProfile.id) updatedProfile else it }
                state.copy(profiles = list)
            }
        }
        publishTabListOnly()
        startPortForwardForTab(tabId, rule)
    }

    fun removePortForward(ruleId: String) {
        val session = getActiveTabSession() ?: return
        val tabId = session.id
        val target = synchronized(tabLock) {
            val existing = session.activePortForwards.firstOrNull { it.rule.id == ruleId }
            session.activePortForwards = session.activePortForwards.filter { it.rule.id != ruleId }
            existing
        } ?: return
        if (target.isActive) {
            val client = boundService?.getClient(tabId)
            viewModelScope.launch {
                client?.stopLocalPortForward(target.boundLocalPort)
            }
        }
        publishTabListOnly()
    }

    // --- SFTP File Browser & Transfers ---

    fun openSftpBrowser() {
        val activeId = _uiState.value.activeTabId ?: return
        val client = boundService?.getClient(activeId) ?: return
        if (!client.isConnected.value) return
        _uiState.update { state ->
            state.copy(
                sftp = state.sftp.copy(
                    isOpen = true,
                    isLoading = true,
                    errorMessage = null,
                    statusMessage = null
                )
            )
        }
        val initialPath = _uiState.value.sftp.currentPath.takeIf { it.isNotBlank() }
        viewModelScope.launch {
            val result = client.sftpListDirectory(initialPath)
            _uiState.update { state ->
                if (!state.sftp.isOpen || state.activeTabId != activeId) return@update state
                result.fold(
                    onSuccess = { (path, entries) ->
                        state.copy(
                            sftp = state.sftp.copy(
                                currentPath = path,
                                entries = entries,
                                isLoading = false,
                                errorMessage = null
                            )
                        )
                    },
                    onFailure = { err ->
                        state.copy(
                            sftp = state.sftp.copy(
                                isLoading = false,
                                errorMessage = err.localizedMessage ?: "Failed to open SFTP directory"
                            )
                        )
                    }
                )
            }
        }
    }

    fun dismissSftpBrowser() {
        _uiState.update { state ->
            state.copy(sftp = state.sftp.copy(isOpen = false, errorMessage = null, statusMessage = null))
        }
    }

    fun sftpNavigateTo(path: String) {
        val activeId = _uiState.value.activeTabId ?: return
        val client = boundService?.getClient(activeId) ?: return
        _uiState.update { state ->
            state.copy(sftp = state.sftp.copy(isLoading = true, errorMessage = null, statusMessage = null))
        }
        viewModelScope.launch {
            val result = client.sftpListDirectory(path)
            _uiState.update { state ->
                if (state.activeTabId != activeId) return@update state
                result.fold(
                    onSuccess = { (resolvedPath, entries) ->
                        state.copy(
                            sftp = state.sftp.copy(
                                currentPath = resolvedPath,
                                entries = entries,
                                isLoading = false,
                                errorMessage = null
                            )
                        )
                    },
                    onFailure = { err ->
                        state.copy(
                            sftp = state.sftp.copy(
                                isLoading = false,
                                errorMessage = err.localizedMessage ?: "Failed to list directory"
                            )
                        )
                    }
                )
            }
        }
    }

    fun sftpNavigateUp() {
        val current = _uiState.value.sftp.currentPath.trimEnd('/')
        if (current.isEmpty() || current == "/") return
        val parent = current.substringBeforeLast('/', missingDelimiterValue = "/").ifBlank { "/" }
        sftpNavigateTo(parent)
    }

    fun sftpRefresh() {
        val current = _uiState.value.sftp.currentPath
        sftpNavigateTo(current)
    }

    fun sftpToggleShowHidden() {
        _uiState.update { state ->
            state.copy(sftp = state.sftp.copy(showHidden = !state.sftp.showHidden))
        }
    }

    fun sftpCreateDirectory(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || trimmed.contains('/')) {
            _uiState.update { it.copy(sftp = it.sftp.copy(errorMessage = "Enter a valid folder name.")) }
            return
        }
        val activeId = _uiState.value.activeTabId ?: return
        val client = boundService?.getClient(activeId) ?: return
        val baseDir = _uiState.value.sftp.currentPath.ifBlank { "/" }
        val target = if (baseDir == "/") "/$trimmed" else "$baseDir/$trimmed"
        viewModelScope.launch {
            val result = client.sftpMakeDir(target)
            result.onSuccess {
                _uiState.update { it.copy(sftp = it.sftp.copy(statusMessage = "Created folder \"$trimmed\"", errorMessage = null)) }
                sftpRefresh()
            }.onFailure { err ->
                _uiState.update { it.copy(sftp = it.sftp.copy(errorMessage = err.localizedMessage ?: "Failed to create folder")) }
            }
        }
    }

    fun sftpDeleteEntry(entry: SftpFileEntry) {
        val activeId = _uiState.value.activeTabId ?: return
        val client = boundService?.getClient(activeId) ?: return
        viewModelScope.launch {
            val result = client.sftpDelete(entry.fullPath, entry.isDirectory)
            result.onSuccess {
                _uiState.update { it.copy(sftp = it.sftp.copy(statusMessage = "Deleted \"${entry.name}\"", errorMessage = null)) }
                sftpRefresh()
            }.onFailure { err ->
                _uiState.update { it.copy(sftp = it.sftp.copy(errorMessage = err.localizedMessage ?: "Failed to delete entry")) }
            }
        }
    }

    fun sftpDownloadFile(entry: SftpFileEntry, destUri: Uri) {
        val activeId = _uiState.value.activeTabId ?: return
        val client = boundService?.getClient(activeId) ?: return
        val resolver = getApplication<Application>().contentResolver
        sftpTransferJob?.cancel()
        sftpTransferJob = viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { state ->
                state.copy(
                    sftp = state.sftp.copy(
                        isTransferring = true,
                        transferLabel = "Downloading ${entry.name}",
                        transferredBytes = 0L,
                        totalBytes = entry.sizeBytes,
                        errorMessage = null,
                        statusMessage = null
                    )
                )
            }
            val result = runCatching {
                resolver.openOutputStream(destUri)?.use { out ->
                    client.sftpDownload(
                        remotePath = entry.fullPath,
                        outputStream = out,
                        totalBytesHint = entry.sizeBytes,
                        onProgress = { done, total ->
                            _uiState.update { state ->
                                state.copy(
                                    sftp = state.sftp.copy(
                                        transferredBytes = done,
                                        totalBytes = total
                                    )
                                )
                            }
                        }
                    ).getOrThrow()
                } ?: error("Unable to open destination file.")
            }
            _uiState.update { state ->
                result.fold(
                    onSuccess = { bytes ->
                        state.copy(
                            sftp = state.sftp.copy(
                                isTransferring = false,
                                transferLabel = "",
                                statusMessage = "Downloaded ${entry.name} (${formatByteSize(bytes)})",
                                errorMessage = null
                            )
                        )
                    },
                    onFailure = { err ->
                        state.copy(
                            sftp = state.sftp.copy(
                                isTransferring = false,
                                transferLabel = "",
                                errorMessage = if (err is CancellationException) "Download cancelled" else (err.localizedMessage ?: "Download failed")
                            )
                        )
                    }
                )
            }
        }
    }

    fun sftpUploadFile(sourceUri: Uri, fileName: String, fileSize: Long) {
        val activeId = _uiState.value.activeTabId ?: return
        val client = boundService?.getClient(activeId) ?: return
        val baseDir = _uiState.value.sftp.currentPath.ifBlank { "/" }
        val safeName = fileName.trim().ifBlank { "upload.bin" }
        val remotePath = if (baseDir == "/") "/$safeName" else "$baseDir/$safeName"
        val resolver = getApplication<Application>().contentResolver
        sftpTransferJob?.cancel()
        sftpTransferJob = viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { state ->
                state.copy(
                    sftp = state.sftp.copy(
                        isTransferring = true,
                        transferLabel = "Uploading $safeName",
                        transferredBytes = 0L,
                        totalBytes = fileSize,
                        errorMessage = null,
                        statusMessage = null
                    )
                )
            }
            val result = runCatching {
                resolver.openInputStream(sourceUri)?.use { input ->
                    client.sftpUpload(
                        inputStream = input,
                        remotePath = remotePath,
                        totalBytes = fileSize,
                        onProgress = { done, total ->
                            _uiState.update { state ->
                                state.copy(
                                    sftp = state.sftp.copy(
                                        transferredBytes = done,
                                        totalBytes = total
                                    )
                                )
                            }
                        }
                    ).getOrThrow()
                } ?: error("Unable to open selected file.")
            }
            _uiState.update { state ->
                result.fold(
                    onSuccess = { bytes ->
                        state.copy(
                            sftp = state.sftp.copy(
                                isTransferring = false,
                                transferLabel = "",
                                statusMessage = "Uploaded $safeName (${formatByteSize(bytes)})",
                                errorMessage = null
                            )
                        )
                    },
                    onFailure = { err ->
                        state.copy(
                            sftp = state.sftp.copy(
                                isTransferring = false,
                                transferLabel = "",
                                errorMessage = if (err is CancellationException) "Upload cancelled" else (err.localizedMessage ?: "Upload failed")
                            )
                        )
                    }
                )
            }
            if (result.isSuccess) {
                sftpRefresh()
            }
        }
    }

    fun cancelSftpTransfer() {
        val activeId = _uiState.value.activeTabId
        activeId?.let { boundService?.getClient(it)?.cancelSftpTransfer() }
        sftpTransferJob?.cancel()
        sftpTransferJob = null
        _uiState.update { state ->
            state.copy(
                sftp = state.sftp.copy(
                    isTransferring = false,
                    transferLabel = "",
                    statusMessage = "Transfer cancelled"
                )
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

    fun setSkipDisconnectConfirm(skip: Boolean) {
        prefs.edit().putBoolean(KEY_SKIP_DISCONNECT_CONFIRM, skip).apply()
        _uiState.update { it.copy(skipDisconnectConfirm = skip) }
    }

    fun respondToHostKeyPrompt(accept: Boolean) {
        val deferred = synchronized(tabLock) {
            val targetId = pendingHostKeyTabId
            pendingHostKeyTabId = null
            targetId?.let { tabSessions[it]?.hostKeyDecision }
        }
        deferred?.complete(accept)
        _uiState.update { it.copy(pendingHostKeyPrompt = null) }
    }

    fun cancelConnect() {
        val pendingId = synchronized(tabLock) { pendingConnectionTabId }
        if (pendingId != null) {
            closeTab(pendingId)
            return
        }
        val activeSession = getActiveTabSession() ?: return
        val tabId = activeSession.id
        val (hostKeyDeferred, kbdDeferred) = synchronized(tabLock) {
            activeSession.connectJob?.cancel()
            activeSession.connectJob = null
            if (pendingHostKeyTabId == tabId) {
                pendingHostKeyTabId = null
            }
            if (pendingKbdInteractiveTabId == tabId) {
                pendingKbdInteractiveTabId = null
            }
            activeSession.connectionStatus = ConnectionStatus.DISCONNECTED
            activeSession.statusMessage = null
            activeSession.disconnectBannerMessage = "Reconnect cancelled"
            val d = activeSession.hostKeyDecision
            activeSession.hostKeyDecision = null
            val k = activeSession.kbdInteractiveDecision
            activeSession.kbdInteractiveDecision = null
            d to k
        }
        hostKeyDeferred?.complete(false)
        kbdDeferred?.complete(null)
        boundService?.getClient(tabId)?.cancelPendingConnect()
        val tabsUi = synchronized(tabLock) { buildTabUiListLocked() }
        _uiState.update { state ->
            state.copy(
                tabs = tabsUi,
                connectionStatus = if (state.activeTabId == tabId) ConnectionStatus.DISCONNECTED else state.connectionStatus,
                connectingProfileId = null,
                pendingHostKeyPrompt = null,
                pendingKeyboardInteractivePrompt = null,
                statusMessage = if (state.activeTabId == tabId) null else state.statusMessage,
                disconnectBannerMessage = if (state.isTerminalOpen && state.activeTabId == tabId) "Reconnect cancelled" else state.disconnectBannerMessage
            )
        }
    }

    fun reconnect() {
        connect(isReconnect = true)
    }

    fun showConnectionsList() {
        _uiState.update {
            it.copy(
                isTerminalOpen = false,
                isEditorOpen = false,
                errorMessage = null,
                statusMessage = null
            )
        }
    }

    fun returnToTerminal(tabId: Int? = null) {
        val targetId = synchronized(tabLock) {
            when {
                tabId != null && tabSessions.containsKey(tabId) -> tabId
                _uiState.value.activeTabId != null && tabSessions.containsKey(_uiState.value.activeTabId) -> _uiState.value.activeTabId
                else -> tabSessions.keys.lastOrNull()
            }
        } ?: return
        selectTab(targetId)
    }

    fun selectTab(tabId: Int) {
        val session = getTabSession(tabId) ?: return
        val currentState = _uiState.value
        val targetCols = currentState.ptyCols
        val targetRows = currentState.ptyRows
        val targetWidthPx = currentState.ptyWidthPx
        val targetHeightPx = currentState.ptyHeightPx

        val needResize = synchronized(tabLock) {
            session.hasUnreadOutput = false
            val changed = session.lastPtyCols != targetCols ||
                session.lastPtyRows != targetRows ||
                session.lastPtyWidthPx != targetWidthPx ||
                session.lastPtyHeightPx != targetHeightPx
            if (changed) {
                session.lastPtyCols = targetCols
                session.lastPtyRows = targetRows
                session.lastPtyWidthPx = targetWidthPx
                session.lastPtyHeightPx = targetHeightPx
            }
            changed
        }

        if (needResize) {
            session.buffer.resize(targetCols, targetRows)
            if (session.connectionStatus == ConnectionStatus.CONNECTED) {
                boundService?.getClient(tabId)?.resizePty(targetCols, targetRows, targetWidthPx, targetHeightPx)
            }
        }

        val snap = session.buffer.captureSnapshot()
        session.lastSnapshotPublishNs = System.nanoTime()
        val (tabsUi, uiSnapshot) = synchronized(tabLock) {
            buildTabUiListLocked() to session.toUi()
        }
        _uiState.update { state ->
            state.copy(
                tabs = tabsUi,
                activeTabId = tabId,
                isTerminalOpen = true,
                isEditorOpen = false,
                connectionStatus = uiSnapshot.connectionStatus,
                disconnectBannerMessage = uiSnapshot.disconnectBannerMessage,
                statusMessage = uiSnapshot.statusMessage,
                ctrlLatched = uiSnapshot.ctrlLatched,
                altLatched = uiSnapshot.altLatched,
                activePortForwards = uiSnapshot.activePortForwards,
                sftp = if (state.activeTabId != tabId) SftpUiState() else state.sftp,
                errorMessage = null,
                terminalLines = snap.lines,
                cursorRow = snap.cursorRow,
                cursorCol = snap.cursorCol,
                cursorVisible = snap.cursorVisible,
                viewportTop = snap.viewportTop,
                isInAltScreen = snap.isInAltScreen,
                mouseTrackingMode = snap.mouseTrackingMode,
                sgrMouseMode = snap.sgrMouseMode
            )
        }
    }

    fun selectAdjacentTab(delta: Int) {
        val targetId = synchronized(tabLock) {
            val ids = tabSessions.keys.toList()
            if (ids.size <= 1) return
            val currentIdx = ids.indexOf(_uiState.value.activeTabId).let { if (it >= 0) it else 0 }
            val nextIdx = ((currentIdx + delta) % ids.size + ids.size) % ids.size
            ids[nextIdx]
        }
        selectTab(targetId)
    }

    fun connectProfileInNewTab(profileId: Int) {
        val profiles = _uiState.value.profiles
        val index = profiles.indexOfFirst { it.id == profileId }
        if (index < 0) return
        val profile = profiles[index]
        _uiState.update { it.copy(selectedProfileIndex = index) }
        connectProfileInternal(profile = profile, openTerminalImmediately = true)
    }

    fun duplicateActiveTab() {
        val activeProfile = getActiveTabSession()?.profile ?: return
        connectProfileInternal(profile = activeProfile, openTerminalImmediately = true)
    }

    fun closeTerminal() {
        val activeId = _uiState.value.activeTabId
        if (activeId != null) {
            closeTab(activeId)
        } else {
            showConnectionsList()
        }
    }

    fun connect(isReconnect: Boolean = false) {
        val state = _uiState.value
        if (isReconnect) {
            val activeSession = getActiveTabSession()
            if (activeSession != null) {
                reconnectTab(activeSession)
                return
            }
        }
        val profile = state.editingProfile ?: state.activeProfile
        connectProfileInternal(profile = profile, openTerminalImmediately = false)
    }

    private fun validateAndBuildAuthMethod(profile: HostProfile): AuthMethod? {
        if (profile.host.isBlank()) {
            _uiState.update {
                it.copy(
                    connectingProfileId = null,
                    errorMessage = "Hostname or Tailscale IP is required."
                )
            }
            return null
        }
        if (profile.username.isBlank()) {
            _uiState.update {
                it.copy(
                    connectingProfileId = null,
                    errorMessage = "Username is required."
                )
            }
            return null
        }

        return when (profile.authType) {
            AuthType.KEY -> {
                if (!profile.keyId.isNullOrBlank()) {
                    val stored = _uiState.value.storedKeys.firstOrNull { it.id == profile.keyId }
                    if (stored == null) {
                        _uiState.update {
                            it.copy(
                                connectingProfileId = null,
                                errorMessage = "Selected vault SSH key was not found. Please pick or import a key."
                            )
                        }
                        return null
                    }
                    AuthMethod.PublicKey(
                        privateKeyPem = stored.privateKey,
                        passphrase = stored.passphrase.takeIf { it.isNotEmpty() }
                    )
                } else {
                    if (profile.privateKey.isBlank()) {
                        _uiState.update {
                            it.copy(
                                connectingProfileId = null,
                                errorMessage = "Please provide an OpenSSH private key (ed25519 or rsa)."
                            )
                        }
                        return null
                    }
                    AuthMethod.PublicKey(
                        privateKeyPem = profile.privateKey,
                        passphrase = profile.passphrase.takeIf { it.isNotEmpty() }
                    )
                }
            }
            AuthType.PASSWORD -> {
                if (profile.password.isEmpty()) {
                    _uiState.update {
                        it.copy(
                            connectingProfileId = null,
                            errorMessage = "Please enter a password."
                        )
                    }
                    return null
                }
                AuthMethod.Password(profile.password)
            }
        }
    }

    private fun connectProfileInternal(profile: HostProfile, openTerminalImmediately: Boolean) {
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

        val authMethod = validateAndBuildAuthMethod(profile) ?: return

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

        val state = _uiState.value
        val updatedProfiles = state.profiles.toMutableList()
        val existingIndex = updatedProfiles.indexOfFirst { it.id == profile.id }
        if (existingIndex >= 0) {
            updatedProfiles[existingIndex] = profile
        } else {
            updatedProfiles.add(profile)
        }

        val cols = state.ptyCols.coerceIn(20, 500)
        val rows = state.ptyRows.coerceIn(5, 200)
        val widthPx = state.ptyWidthPx
        val heightPx = state.ptyHeightPx

        val session: TabSession
        val tabId: Int
        val tabsUi: List<TerminalTabUi>
        synchronized(tabLock) {
            tabId = nextTabId++
            val baseLabel = profile.label.ifBlank { profile.host }
            val title = buildUniqueTabTitle(baseLabel, tabSessions.values.map { it.title })
            val buffer = AnsiTerminalBuffer(maxLines = 2000, initialCols = cols, initialRows = rows).apply {
                onResponse = { responseBytes ->
                    sendRawBytesForTab(tabId, responseBytes)
                }
                onClipboardWrite = { text ->
                    handleRemoteClipboardWrite(text)
                }
            }
            session = TabSession(
                id = tabId,
                profile = profile,
                title = title,
                buffer = buffer,
                connectionStatus = ConnectionStatus.CONNECTING,
                statusMessage = "Connecting to ${profile.username}@${profile.host}:${profile.port}...",
                lastPtyCols = cols,
                lastPtyRows = rows,
                lastPtyWidthPx = widthPx,
                lastPtyHeightPx = heightPx
            )
            tabSessions[tabId] = session
            if (!openTerminalImmediately) {
                pendingConnectionTabId = tabId
            }
            tabsUi = buildTabUiListLocked()
        }

        if (openTerminalImmediately) {
            session.buffer.processText("Connecting to ${profile.username}@${profile.host}:${profile.port}...\r\n")
            val snap = session.buffer.captureSnapshot()
            session.lastSnapshotPublishNs = System.nanoTime()
            _uiState.update {
                it.copy(
                    profiles = updatedProfiles,
                    tabs = tabsUi,
                    activeTabId = tabId,
                    isTerminalOpen = true,
                    isEditorOpen = false,
                    isCreatingNewProfile = false,
                    editingProfile = null,
                    connectionStatus = ConnectionStatus.CONNECTING,
                    connectingProfileId = null,
                    disconnectBannerMessage = null,
                    errorMessage = null,
                    statusMessage = session.statusMessage,
                    ctrlLatched = false,
                    altLatched = false,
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
                    tabs = tabsUi,
                    connectingProfileId = profile.id,
                    errorMessage = null,
                    statusMessage = session.statusMessage
                )
            }
        }

        val client = service.getOrCreateClient(tabId)
        attachCollectorsForTab(service, session)

        launchConnectJob(
            service = service,
            client = client,
            session = session,
            profile = profile,
            authMethod = authMethod,
            cols = cols,
            rows = rows,
            widthPx = widthPx,
            heightPx = heightPx,
            removeOnFailure = !openTerminalImmediately
        )
    }

    private fun reconnectTab(session: TabSession) {
        val service = boundService
        if (service == null) {
            _uiState.update {
                it.copy(
                    disconnectBannerMessage = "SSH background service is still initializing."
                )
            }
            return
        }

        val profile = session.profile
        val authMethod = validateAndBuildAuthMethod(profile) ?: return
        val state = _uiState.value
        val cols = state.ptyCols.coerceIn(20, 500)
        val rows = state.ptyRows.coerceIn(5, 200)
        val widthPx = state.ptyWidthPx
        val heightPx = state.ptyHeightPx
        val tabId = session.id

        val (deferredToCancel, kbdToCancel) = synchronized(tabLock) {
            session.connectJob?.cancel()
            session.syncFlushJob?.cancel()
            session.frameFlushJob?.cancel()
            session.connectionStatus = ConnectionStatus.CONNECTING
            session.disconnectBannerMessage = null
            session.statusMessage = "Reconnecting to ${profile.username}@${profile.host}:${profile.port}..."
            session.lastPtyCols = cols
            session.lastPtyRows = rows
            session.lastPtyWidthPx = widthPx
            session.lastPtyHeightPx = heightPx
            val d = session.hostKeyDecision
            session.hostKeyDecision = null
            val k = session.kbdInteractiveDecision
            session.kbdInteractiveDecision = null
            d to k
        }
        deferredToCancel?.complete(false)
        kbdToCancel?.complete(null)

        val client = service.getOrCreateClient(tabId)
        client.cancelPendingConnect()
        attachCollectorsForTab(service, session)

        session.buffer.resize(cols, rows)
        session.buffer.processText("\r\n--- Reconnecting to ${profile.host}... ---\r\n")
        val snap = session.buffer.captureSnapshot()
        session.lastSnapshotPublishNs = System.nanoTime()
        val tabsUi = synchronized(tabLock) { buildTabUiListLocked() }

        _uiState.update {
            it.copy(
                tabs = tabsUi,
                activeTabId = tabId,
                connectionStatus = ConnectionStatus.CONNECTING,
                isTerminalOpen = true,
                disconnectBannerMessage = null,
                errorMessage = null,
                statusMessage = session.statusMessage,
                terminalLines = snap.lines,
                cursorRow = snap.cursorRow,
                cursorCol = snap.cursorCol,
                cursorVisible = snap.cursorVisible,
                viewportTop = snap.viewportTop,
                isInAltScreen = snap.isInAltScreen
            )
        }

        launchConnectJob(
            service = service,
            client = client,
            session = session,
            profile = profile,
            authMethod = authMethod,
            cols = cols,
            rows = rows,
            widthPx = widthPx,
            heightPx = heightPx,
            removeOnFailure = false
        )
    }

    private fun launchConnectJob(
        service: SshForegroundService,
        client: SshClient,
        session: TabSession,
        profile: HostProfile,
        authMethod: AuthMethod,
        cols: Int,
        rows: Int,
        widthPx: Int,
        heightPx: Int,
        removeOnFailure: Boolean
    ) {
        val tabId = session.id
        val appContext = getApplication<Application>()
        val config = SshConnectionConfig(
            host = profile.host,
            port = profile.port,
            username = profile.username,
            authMethod = authMethod,
            initialCols = cols,
            initialRows = rows,
            initialWidthPx = widthPx,
            initialHeightPx = heightPx,
            ptyType = profile.terminalType,
            knownHostsFile = knownHostsFile,
            hostKeyVerifier = { prompt ->
                runBlocking {
                    try {
                        hostKeyPromptMutex.withLock {
                            val deferred = CompletableDeferred<Boolean>()
                            synchronized(tabLock) {
                                if (tabSessions[tabId] !== session) return@withLock false
                                session.hostKeyDecision = deferred
                                pendingHostKeyTabId = tabId
                            }
                            _uiState.update { it.copy(pendingHostKeyPrompt = prompt) }
                            try {
                                deferred.await()
                            } catch (_: CancellationException) {
                                false
                            } finally {
                                synchronized(tabLock) {
                                    if (session.hostKeyDecision === deferred) {
                                        session.hostKeyDecision = null
                                    }
                                    if (pendingHostKeyTabId == tabId) {
                                        pendingHostKeyTabId = null
                                    }
                                }
                                _uiState.update { it.copy(pendingHostKeyPrompt = null) }
                            }
                        }
                    } catch (_: CancellationException) {
                        false
                    }
                }
            },
            keyboardInteractivePrompter = { prompt ->
                runBlocking {
                    try {
                        authPromptMutex.withLock {
                            val deferred = CompletableDeferred<List<String>?>()
                            synchronized(tabLock) {
                                if (tabSessions[tabId] !== session) return@withLock null
                                session.kbdInteractiveDecision = deferred
                                pendingKbdInteractiveTabId = tabId
                            }
                            _uiState.update { it.copy(pendingKeyboardInteractivePrompt = prompt) }
                            try {
                                deferred.await()
                            } catch (_: CancellationException) {
                                null
                            } finally {
                                synchronized(tabLock) {
                                    if (session.kbdInteractiveDecision === deferred) {
                                        session.kbdInteractiveDecision = null
                                    }
                                    if (pendingKbdInteractiveTabId == tabId) {
                                        pendingKbdInteractiveTabId = null
                                    }
                                }
                                _uiState.update { it.copy(pendingKeyboardInteractivePrompt = null) }
                            }
                        }
                    } catch (_: CancellationException) {
                        null
                    }
                }
            }
        )

        val job = viewModelScope.launch {
            try {
                val result = client.connect(config)
                val stillExists = synchronized(tabLock) { tabSessions[tabId] === session }
                if (!stillExists) {
                    service.removeClient(tabId)
                    return@launch
                }

                result.onSuccess {
                    val sessionLabel = "${session.title} (${profile.host})"
                    service.setSessionLabel(tabId, sessionLabel)
                    val startIntent = Intent(appContext, SshForegroundService::class.java).apply {
                        action = SshForegroundService.ACTION_START_SESSION
                        putExtra(SshForegroundService.EXTRA_TAB_ID, tabId)
                        putExtra(SshForegroundService.EXTRA_HOSTNAME, sessionLabel)
                    }
                    ContextCompat.startForegroundService(appContext, startIntent)

                    val wasPending = synchronized(tabLock) {
                        session.connectionStatus = ConnectionStatus.CONNECTED
                        session.disconnectBannerMessage = null
                        session.statusMessage = null
                        session.hasUnreadOutput = false
                        session.activePortForwards = profile.portForwards.map { ActivePortForward(rule = it) }
                        val pendingMatch = (pendingConnectionTabId == tabId)
                        if (pendingMatch) {
                            pendingConnectionTabId = null
                        }
                        pendingMatch
                    }

                    refreshKnownHosts()

                    if (wasPending) {
                        selectTab(tabId)
                        _uiState.update {
                            it.copy(
                                isEditorOpen = false,
                                isCreatingNewProfile = false,
                                editingProfile = null,
                                connectingProfileId = null,
                                pendingHostKeyPrompt = null,
                                pendingKeyboardInteractivePrompt = null
                            )
                        }
                    } else {
                        publishTabListOnly()
                    }

                    // Auto-start configured local port forwards (-L)
                    for (rule in profile.portForwards) {
                        if (rule.autoStart) {
                            startPortForwardForTab(tabId, rule)
                        }
                    }

                    // Run optional startup command after shell initializes
                    val startupCmd = profile.startupCommand.trim()
                    if (startupCmd.isNotEmpty()) {
                        viewModelScope.launch {
                            delay(250L)
                            if (client.isConnected.value) {
                                client.sendCommand(startupCmd)
                            }
                        }
                    }
                }.onFailure { err ->
                    val message = err.localizedMessage ?: err.javaClass.simpleName
                    if (removeOnFailure) {
                        val (deferred, kbdDeferred) = synchronized(tabLock) {
                            if (pendingConnectionTabId == tabId) {
                                pendingConnectionTabId = null
                            }
                            if (pendingHostKeyTabId == tabId) {
                                pendingHostKeyTabId = null
                            }
                            if (pendingKbdInteractiveTabId == tabId) {
                                pendingKbdInteractiveTabId = null
                            }
                            session.streamCollectJob?.cancel()
                            session.disconnectCollectJob?.cancel()
                            session.syncFlushJob?.cancel()
                            session.frameFlushJob?.cancel()
                            tabSessions.remove(tabId)
                            val d = session.hostKeyDecision
                            session.hostKeyDecision = null
                            val k = session.kbdInteractiveDecision
                            session.kbdInteractiveDecision = null
                            d to k
                        }
                        deferred?.complete(false)
                        kbdDeferred?.complete(null)
                        service.removeClient(tabId)
                        val tabsUi = synchronized(tabLock) { buildTabUiListLocked() }
                        _uiState.update { current ->
                            current.copy(
                                tabs = tabsUi,
                                connectingProfileId = null,
                                statusMessage = null,
                                pendingHostKeyPrompt = null,
                                pendingKeyboardInteractivePrompt = null,
                                errorMessage = "Connection failed: $message"
                            )
                        }
                    } else {
                        val tabsUi = synchronized(tabLock) {
                            if (pendingHostKeyTabId == tabId) {
                                pendingHostKeyTabId = null
                            }
                            if (pendingKbdInteractiveTabId == tabId) {
                                pendingKbdInteractiveTabId = null
                            }
                            session.connectionStatus = ConnectionStatus.DISCONNECTED
                            session.statusMessage = null
                            session.disconnectBannerMessage = "Connection failed: $message"
                            buildTabUiListLocked()
                        }
                        _uiState.update { current ->
                            val isActive = current.activeTabId == tabId && current.isTerminalOpen
                            current.copy(
                                tabs = tabsUi,
                                connectionStatus = if (isActive) ConnectionStatus.DISCONNECTED else current.connectionStatus,
                                connectingProfileId = null,
                                statusMessage = if (isActive) null else current.statusMessage,
                                pendingHostKeyPrompt = null,
                                pendingKeyboardInteractivePrompt = null,
                                disconnectBannerMessage = if (isActive) "Connection failed: $message" else current.disconnectBannerMessage
                            )
                        }
                    }
                }
            } catch (_: CancellationException) {
                // Handled by cancelConnect() / closeTab()
            }
        }

        synchronized(tabLock) {
            if (tabSessions[tabId] === session) {
                session.connectJob = job
            } else {
                job.cancel()
            }
        }
    }

    fun disconnectTab(tabId: Int) {
        closeTab(tabId)
    }

    fun closeTab(tabId: Int) {
        val currentActiveId = _uiState.value.activeTabId
        val nextActiveId: Int?
        val tabsUi: List<TerminalTabUi>
        val removedSession: TabSession?
        val deferredToCancel: CompletableDeferred<Boolean>?
        val kbdDeferredToCancel: CompletableDeferred<List<String>?>?

        synchronized(tabLock) {
            val allIds = tabSessions.keys.toList()
            removedSession = tabSessions.remove(tabId) ?: return
            if (pendingConnectionTabId == tabId) {
                pendingConnectionTabId = null
            }
            if (pendingHostKeyTabId == tabId) {
                pendingHostKeyTabId = null
            }
            if (pendingKbdInteractiveTabId == tabId) {
                pendingKbdInteractiveTabId = null
            }
            // Cancel collectors and jobs BEFORE closing/removing the client so no spurious disconnect banner is emitted
            removedSession.connectJob?.cancel()
            removedSession.streamCollectJob?.cancel()
            removedSession.disconnectCollectJob?.cancel()
            removedSession.syncFlushJob?.cancel()
            removedSession.frameFlushJob?.cancel()
            deferredToCancel = removedSession.hostKeyDecision
            removedSession.hostKeyDecision = null
            kbdDeferredToCancel = removedSession.kbdInteractiveDecision
            removedSession.kbdInteractiveDecision = null

            nextActiveId = nextActiveTabIdAfterClose(allIds, tabId, currentActiveId)
            tabsUi = buildTabUiListLocked()
        }

        deferredToCancel?.complete(false)
        kbdDeferredToCancel?.complete(null)
        if (currentActiveId == tabId) {
            sftpTransferJob?.cancel()
            sftpTransferJob = null
        }
        boundService?.removeClient(tabId)

        if (nextActiveId == null) {
            _uiState.update { state ->
                state.copy(
                    tabs = emptyList(),
                    activeTabId = null,
                    isTerminalOpen = false,
                    connectionStatus = ConnectionStatus.DISCONNECTED,
                    connectingProfileId = if (removedSession?.profile?.id == state.connectingProfileId) null else state.connectingProfileId,
                    ctrlLatched = false,
                    altLatched = false,
                    disconnectBannerMessage = null,
                    statusMessage = null,
                    errorMessage = null,
                    pendingHostKeyPrompt = null,
                    pendingKeyboardInteractivePrompt = null,
                    sftp = SftpUiState(),
                    activePortForwards = emptyList()
                )
            }
        } else if (_uiState.value.isTerminalOpen) {
            selectTab(nextActiveId)
        } else {
            _uiState.update { state ->
                state.copy(
                    tabs = tabsUi,
                    activeTabId = nextActiveId,
                    connectingProfileId = null,
                    pendingHostKeyPrompt = null,
                    pendingKeyboardInteractivePrompt = null
                )
            }
        }
    }

    fun disconnect() {
        val activeId = _uiState.value.activeTabId ?: return
        disconnectTab(activeId)
    }

    fun disconnectAllTabs() {
        val removedSessions: List<TabSession>
        synchronized(tabLock) {
            removedSessions = tabSessions.values.toList()
            tabSessions.clear()
            pendingConnectionTabId = null
            pendingHostKeyTabId = null
            pendingKbdInteractiveTabId = null
            for (session in removedSessions) {
                session.connectJob?.cancel()
                session.streamCollectJob?.cancel()
                session.disconnectCollectJob?.cancel()
                session.syncFlushJob?.cancel()
                session.frameFlushJob?.cancel()
            }
        }
        sftpTransferJob?.cancel()
        sftpTransferJob = null
        for (session in removedSessions) {
            val (d, k) = synchronized(tabLock) {
                val tmp = session.hostKeyDecision
                session.hostKeyDecision = null
                val tmpK = session.kbdInteractiveDecision
                session.kbdInteractiveDecision = null
                tmp to tmpK
            }
            d?.complete(false)
            k?.complete(null)
            boundService?.removeClient(session.id)
        }
        boundService?.disconnectAll()
        _uiState.update { state ->
            state.copy(
                tabs = emptyList(),
                activeTabId = null,
                isTerminalOpen = false,
                connectionStatus = ConnectionStatus.DISCONNECTED,
                connectingProfileId = null,
                ctrlLatched = false,
                altLatched = false,
                disconnectBannerMessage = null,
                statusMessage = null,
                errorMessage = null,
                pendingHostKeyPrompt = null,
                pendingKeyboardInteractivePrompt = null,
                sftp = SftpUiState(),
                activePortForwards = emptyList()
            )
        }
    }

    private fun onTabDisconnected(tabId: Int, reason: String?) {
        val tabsUi: List<TerminalTabUi>
        val activeMatches: Boolean
        synchronized(tabLock) {
            val session = tabSessions[tabId] ?: return
            session.syncFlushJob?.cancel()
            session.frameFlushJob?.cancel()
            session.connectionStatus = ConnectionStatus.DISCONNECTED
            session.ctrlLatched = false
            session.altLatched = false
            session.statusMessage = null
            session.disconnectBannerMessage = reason ?: "Remote host closed the connection"
            session.activePortForwards = session.activePortForwards.map { it.copy(isActive = false) }
            tabsUi = buildTabUiListLocked()
            activeMatches = (_uiState.value.activeTabId == tabId)
        }
        if (activeMatches) {
            sftpTransferJob?.cancel()
            sftpTransferJob = null
        }
        _uiState.update { state ->
            if (activeMatches && state.isTerminalOpen) {
                state.copy(
                    tabs = tabsUi,
                    connectionStatus = ConnectionStatus.DISCONNECTED,
                    ctrlLatched = false,
                    altLatched = false,
                    statusMessage = null,
                    pendingHostKeyPrompt = null,
                    pendingKeyboardInteractivePrompt = null,
                    sftp = SftpUiState(),
                    activePortForwards = state.activePortForwards.map { it.copy(isActive = false) },
                    disconnectBannerMessage = reason ?: "Remote host closed the connection"
                )
            } else {
                state.copy(tabs = tabsUi)
            }
        }
    }

    private fun onAllDisconnectedFromNotification() {
        val tabsUi: List<TerminalTabUi>
        synchronized(tabLock) {
            for (session in tabSessions.values) {
                if (session.connectionStatus != ConnectionStatus.DISCONNECTED) {
                    session.syncFlushJob?.cancel()
                    session.frameFlushJob?.cancel()
                    session.connectionStatus = ConnectionStatus.DISCONNECTED
                    session.ctrlLatched = false
                    session.altLatched = false
                    session.statusMessage = null
                    session.disconnectBannerMessage = "Disconnected from notification"
                    session.activePortForwards = session.activePortForwards.map { it.copy(isActive = false) }
                }
            }
            tabsUi = buildTabUiListLocked()
        }
        sftpTransferJob?.cancel()
        sftpTransferJob = null
        _uiState.update { state ->
            val activeUi = state.activeTabId?.let { id -> tabsUi.firstOrNull { it.id == id } }
            if (activeUi != null && state.isTerminalOpen) {
                state.copy(
                    tabs = tabsUi,
                    connectionStatus = activeUi.connectionStatus,
                    ctrlLatched = activeUi.ctrlLatched,
                    altLatched = activeUi.altLatched,
                    statusMessage = activeUi.statusMessage,
                    disconnectBannerMessage = activeUi.disconnectBannerMessage,
                    pendingHostKeyPrompt = null,
                    pendingKeyboardInteractivePrompt = null,
                    sftp = SftpUiState(),
                    activePortForwards = activeUi.activePortForwards
                )
            } else {
                state.copy(
                    tabs = tabsUi,
                    pendingHostKeyPrompt = null,
                    pendingKeyboardInteractivePrompt = null,
                    sftp = SftpUiState(),
                    activePortForwards = emptyList()
                )
            }
        }
    }

    fun onTerminalGeometryChanged(cols: Int, rows: Int, widthPx: Int, heightPx: Int) {
        val safeCols = cols.coerceIn(20, 500)
        val safeRows = rows.coerceIn(5, 200)
        val current = _uiState.value
        val activeSession = getActiveTabSession()

        if (activeSession == null) {
            if (current.ptyCols != safeCols ||
                current.ptyRows != safeRows ||
                current.ptyWidthPx != widthPx ||
                current.ptyHeightPx != heightPx
            ) {
                _uiState.update {
                    it.copy(
                        ptyCols = safeCols,
                        ptyRows = safeRows,
                        ptyWidthPx = widthPx,
                        ptyHeightPx = heightPx
                    )
                }
            }
            return
        }

        val tabId = activeSession.id
        synchronized(tabLock) {
            activeSession.lastPtyCols = safeCols
            activeSession.lastPtyRows = safeRows
            activeSession.lastPtyWidthPx = widthPx
            activeSession.lastPtyHeightPx = heightPx
        }
        activeSession.buffer.resize(safeCols, safeRows)
        val snap = activeSession.buffer.captureSnapshot()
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
            boundService?.getClient(tabId)?.resizePty(safeCols, safeRows, widthPx, heightPx)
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
        val session = getActiveTabSession() ?: return
        val next = synchronized(tabLock) {
            session.ctrlLatched = !session.ctrlLatched
            session.ctrlLatched
        }
        val tabsUi = synchronized(tabLock) { buildTabUiListLocked() }
        _uiState.update { it.copy(tabs = tabsUi, ctrlLatched = next) }
    }

    fun toggleAltLatch() {
        val session = getActiveTabSession() ?: return
        val next = synchronized(tabLock) {
            session.altLatched = !session.altLatched
            session.altLatched
        }
        val tabsUi = synchronized(tabLock) { buildTabUiListLocked() }
        _uiState.update { it.copy(tabs = tabsUi, altLatched = next) }
    }

    /**
     * Handles single character input from soft or hardware keyboard.
     * Applies latched CTRL and/or ALT modifiers and automatically unlatches them.
     */
    fun onCharacterTyped(char: Char) {
        val session = getActiveTabSession() ?: return
        val (wasCtrl, wasAlt) = synchronized(tabLock) {
            val c = session.ctrlLatched
            val a = session.altLatched
            if (c || a) {
                session.ctrlLatched = false
                session.altLatched = false
            }
            c to a
        }
        if (wasCtrl || wasAlt) {
            val tabsUi = synchronized(tabLock) { buildTabUiListLocked() }
            _uiState.update { it.copy(tabs = tabsUi, ctrlLatched = false, altLatched = false) }
        }
        val bytes = when {
            wasCtrl && wasAlt -> byteArrayOf(0x1B, AnsiTerminalBuffer.computeCtrlByte(char))
            wasCtrl -> byteArrayOf(AnsiTerminalBuffer.computeCtrlByte(char))
            wasAlt -> byteArrayOf(0x1B) + char.toString().toByteArray(Charsets.UTF_8)
            else -> char.toString().toByteArray(Charsets.UTF_8)
        }
        sendRawBytesForTab(session.id, bytes)
    }

    fun sendCtrlSignal(letter: Char) {
        val session = getActiveTabSession() ?: return
        synchronized(tabLock) {
            session.ctrlLatched = false
            session.altLatched = false
        }
        val tabsUi = synchronized(tabLock) { buildTabUiListLocked() }
        _uiState.update { it.copy(tabs = tabsUi, ctrlLatched = false, altLatched = false) }
        val ctrlByte = AnsiTerminalBuffer.computeCtrlByte(letter)
        sendRawBytesForTab(session.id, byteArrayOf(ctrlByte))
    }

    fun sendVt100Sequence(sequence: String) {
        val session = getActiveTabSession() ?: return
        val wasAlt = synchronized(tabLock) {
            val a = session.altLatched
            session.ctrlLatched = false
            session.altLatched = false
            a
        }
        val tabsUi = synchronized(tabLock) { buildTabUiListLocked() }
        _uiState.update { it.copy(tabs = tabsUi, ctrlLatched = false, altLatched = false) }
        val effectiveSeq = if (wasAlt) {
            when (sequence) {
                "\u001B[A" -> "\u001B[1;3A"
                "\u001B[B" -> "\u001B[1;3B"
                "\u001B[C" -> "\u001B[1;3C"
                "\u001B[D" -> "\u001B[1;3D"
                else -> "\u001B$sequence"
            }
        } else if (session.buffer.isApplicationCursorKeys) {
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
        sendRawBytesForTab(session.id, effectiveSeq.toByteArray(Charsets.UTF_8))
    }

    fun sendRawBytes(bytes: ByteArray) {
        val activeId = _uiState.value.activeTabId ?: return
        sendRawBytesForTab(activeId, bytes)
    }

    private fun sendRawBytesForTab(tabId: Int, bytes: ByteArray) {
        val client = boundService?.getClient(tabId) ?: return
        viewModelScope.launch {
            client.sendRaw(bytes)
        }
    }

    fun sendCommand(command: String) {
        val activeId = _uiState.value.activeTabId ?: return
        val client = boundService?.getClient(activeId) ?: return
        viewModelScope.launch {
            client.sendCommand(command)
        }
    }

    fun onPasteText(text: String) {
        if (text.isEmpty()) return
        val session = getActiveTabSession() ?: return
        val normalized = text.replace("\r\n", "\r").replace("\n", "\r")
        val payload = if (session.buffer.isBracketedPaste) {
            "\u001B[200~${normalized.replace("\u001B[201~", "")}\u001B[201~"
        } else {
            normalized
        }
        sendRawBytesForTab(session.id, payload.toByteArray(Charsets.UTF_8))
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
                    terminalType = prefs.getString("${prefix}terminalType", def.terminalType) ?: def.terminalType,
                    startupCommand = prefs.getString("${prefix}startupCommand", "") ?: "",
                    keyId = prefs.getString("${prefix}keyId", null)?.takeIf { it.isNotBlank() },
                    portForwards = deserializePortForwards(prefs.getString("${prefix}portForwards", null))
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
            terminalType = prefs.getString("${prefix}terminalType", defaultDef.terminalType) ?: defaultDef.terminalType,
            startupCommand = prefs.getString("${prefix}startupCommand", "") ?: "",
            keyId = prefs.getString("${prefix}keyId", null)?.takeIf { it.isNotBlank() },
            portForwards = deserializePortForwards(prefs.getString("${prefix}portForwards", null))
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
            .putString("${prefix}startupCommand", profile.startupCommand.trim())
            .putString("${prefix}keyId", profile.keyId?.takeIf { it.isNotBlank() } ?: "")
            .putString("${prefix}portForwards", serializePortForwards(profile.portForwards))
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
        editor.remove("${prefix}startupCommand")
        editor.remove("${prefix}keyId")
        editor.remove("${prefix}portForwards")

        val currentIds = getStoredProfileIds().filter { it != profileId }
        editor.putString(KEY_PROFILE_IDS, currentIds.joinToString(","))
        editor.apply()
    }

    override fun onCleared() {
        val sessions = synchronized(tabLock) {
            val all = tabSessions.values.toList()
            tabSessions.clear()
            pendingConnectionTabId = null
            pendingHostKeyTabId = null
            pendingKbdInteractiveTabId = null
            all
        }
        for (session in sessions) {
            session.hostKeyDecision?.complete(false)
            session.hostKeyDecision = null
            session.kbdInteractiveDecision?.complete(null)
            session.kbdInteractiveDecision = null
            session.connectJob?.cancel()
            session.streamCollectJob?.cancel()
            session.disconnectCollectJob?.cancel()
            session.syncFlushJob?.cancel()
            session.frameFlushJob?.cancel()
        }
        sftpTransferJob?.cancel()
        saveSuccessJob?.cancel()
        updateJob?.cancel()
        super.onCleared()
    }

    companion object {
        private const val PREFS_NAME = "pissh_host_profiles"
        private const val KEY_SELECTED_PROFILE = "selected_profile_index"
        private const val KEY_PROFILE_IDS = "profile_ids"
        private const val KEY_NEXT_PROFILE_ID = "next_profile_id"
        private const val KEY_FONT_SIZE_SP = "terminal_font_size_sp"
        private const val KEY_KEEP_SCREEN_ON = "terminal_keep_screen_on"
        private const val KEY_SKIP_DISCONNECT_CONFIRM = "skip_disconnect_confirm"
        private const val KEY_GITHUB_UPDATE_REPO = "github_update_repo"
        private const val KEY_GITHUB_UPDATE_TOKEN = "github_update_token"
        private const val KEY_AUTO_CHECK_UPDATES = "github_auto_check_updates"
        private const val KEY_LAST_UPDATE_CHECK_MS = "github_last_update_check_ms"
        private const val KEY_COMMAND_SNIPPETS = "command_snippets_json"
        private const val KEY_SSH_KEY_VAULT = "ssh_key_vault_json"
        private const val KEY_OSC52_CLIPBOARD_ENABLED = "osc52_clipboard_enabled"
        private const val AUTO_CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L
        private const val FRAME_INTERVAL_NS = 16_000_000L
        const val MIN_FONT_SIZE_SP = 8f
        const val MAX_FONT_SIZE_SP = 22f
    }
}
