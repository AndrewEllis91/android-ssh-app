package com.minimal.pissh

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TerminalScreen(
    uiState: TerminalUiState,
    onToggleKeepScreenOn: () -> Unit,
    onToggleCtrlLatch: () -> Unit,
    onToggleAltLatch: () -> Unit,
    onUpdateFontSize: (Float) -> Unit,
    onTerminalGeometryChanged: (cols: Int, rows: Int, widthPx: Int, heightPx: Int) -> Unit,
    onCharacterTyped: (Char) -> Unit,
    onSendVt100: (String) -> Unit,
    onSendCtrlSignal: (Char) -> Unit,
    onSendRawBytes: (ByteArray) -> Unit,
    onPasteText: (String) -> Unit,
    onReconnect: () -> Unit,
    onCancelConnect: () -> Unit,
    onCloseTerminal: () -> Unit,
    onMinimizeToBackground: () -> Unit,
    onDisconnect: () -> Unit,
    onSelectTab: (Int) -> Unit = {},
    onCloseTab: (Int) -> Unit = { onCloseTerminal() },
    onDisconnectTab: (Int) -> Unit = { onDisconnect() },
    onDisconnectAllTabs: () -> Unit = { onDisconnect() },
    onConnectProfileInNewTab: (Int) -> Unit = {},
    onDuplicateActiveTab: () -> Unit = {},
    onShowConnections: () -> Unit = onCloseTerminal,
    onSetSkipDisconnectConfirm: (Boolean) -> Unit = {},
    onSelectAdjacentTab: (Int) -> Unit = {},
    onSetOsc52ClipboardEnabled: (Boolean) -> Unit = {},
    onRunSnippet: (CommandSnippet) -> Unit = {},
    onSaveSnippet: (CommandSnippet) -> Unit = {},
    onDeleteSnippet: (String) -> Unit = {},
    onOpenSftp: () -> Unit = {},
    onDismissSftp: () -> Unit = {},
    onSftpNavigateTo: (String) -> Unit = {},
    onSftpNavigateUp: () -> Unit = {},
    onSftpRefresh: () -> Unit = {},
    onSftpToggleShowHidden: () -> Unit = {},
    onSftpCreateDirectory: (String) -> Unit = {},
    onSftpDeleteEntry: (SftpFileEntry) -> Unit = {},
    onSftpDownloadFile: (SftpFileEntry, android.net.Uri) -> Unit = { _, _ -> },
    onSftpUploadFile: (android.net.Uri, String, Long) -> Unit = { _, _, _ -> },
    onCancelSftpTransfer: () -> Unit = {},
    onTogglePortForward: (String) -> Unit = {},
    onAddLivePortForward: (PortForwardRule, Boolean) -> Unit = { _, _ -> },
    onRemovePortForward: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }
    val searchFocusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    val textMeasurer = rememberTextMeasurer(cacheSize = 256)

    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var selection by remember { mutableStateOf<TerminalSelection?>(null) }
    var showContextMenu by remember { mutableStateOf(false) }
    var contextMenuOffset by remember { mutableStateOf(DpOffset.Zero) }
    var tabPendingDisconnect by remember { mutableStateOf<TerminalTabUi?>(null) }
    var showLeaveDialog by remember { mutableStateOf(false) }
    var showNewTabPicker by remember { mutableStateOf(false) }
    var showToolsMenu by remember { mutableStateOf(false) }
    var showSnippetsSheet by remember { mutableStateOf(false) }
    var showPortForwardsSheet by remember { mutableStateOf(false) }
    var isSearchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var activeMatchIndex by remember { mutableStateOf(0) }

    val searchMatches = remember(uiState.terminalLines, searchQuery, isSearchOpen) {
        if (!isSearchOpen || searchQuery.isEmpty()) emptyList()
        else findSearchMatches(uiState.terminalLines, searchQuery)
    }

    LaunchedEffect(searchMatches.size) {
        if (searchMatches.isEmpty()) {
            activeMatchIndex = 0
        } else if (activeMatchIndex >= searchMatches.size) {
            activeMatchIndex = searchMatches.lastIndex
        }
    }

    LaunchedEffect(isSearchOpen) {
        if (isSearchOpen) {
            runCatching { searchFocusRequester.requestFocus() }
        }
    }

    val activeTab = uiState.activeTab

    // Sentinel TextFieldValue with a leading zero-width space and cursor fixed at index 1.
    // Uses neverEqualPolicy() so resetting to the sentinel always resets the IME buffer.
    var softInputValue by remember {
        mutableStateOf(
            TextFieldValue(text = "\u200B", selection = TextRange(1)),
            policy = neverEqualPolicy()
        )
    }

    // Draw-phase terminal cursor blink state (reading .value inside Canvas avoids recomposing every 500ms)
    val cursorBlinkState = remember { mutableStateOf(true) }

    LaunchedEffect(
        uiState.activeTabId,
        uiState.cursorRow,
        uiState.cursorCol,
        uiState.terminalLines.size,
        uiState.terminalLines.lastOrNull(),
        uiState.connectionStatus
    ) {
        if (uiState.connectionStatus != ConnectionStatus.CONNECTED) {
            cursorBlinkState.value = false
        } else {
            cursorBlinkState.value = true
            while (true) {
                delay(500)
                cursorBlinkState.value = !cursorBlinkState.value
            }
        }
    }

    val density = LocalDensity.current
    val lineHeightSp = (uiState.fontSizeSp * 1.28f)
    val terminalTextStyle = remember(uiState.fontSizeSp) {
        TextStyle(
            fontFamily = FontFamily.Monospace,
            fontSize = uiState.fontSizeSp.sp,
            lineHeight = lineHeightSp.sp,
            color = Color(0xFFE6EDF3)
        )
    }

    val cellMetrics = remember(uiState.fontSizeSp, density) {
        val sampleLayout = textMeasurer.measure(
            text = "M".repeat(100),
            style = terminalTextStyle,
            softWrap = false,
            maxLines = 1
        )
        val widthPx = (sampleLayout.size.width / 100f).coerceAtLeast(4f)
        val heightPx = sampleLayout.size.height.toFloat().coerceAtLeast(8f)
        widthPx to heightPx
    }
    val charWidthPx = cellMetrics.first
    val charHeightPx = cellMetrics.second
    val rowHeightPx = ceil(charHeightPx)
    val charHeightDp = with(density) { rowHeightPx.toDp() }

    var hasReportedInitialGeometry by remember { mutableStateOf(false) }

    // Dynamically measure monospace cell dimensions and notify SSH PTY (SIGWINCH)
    LaunchedEffect(viewportSize, charWidthPx, rowHeightPx) {
        if (viewportSize.width > 0 && viewportSize.height > 0) {
            if (hasReportedInitialGeometry) {
                // Debounce rapid resize events during soft keyboard (IME) animations
                delay(100)
            }
            val cols = (viewportSize.width / charWidthPx).toInt().coerceAtLeast(20)
            val rows = (viewportSize.height / rowHeightPx).toInt().coerceAtLeast(5)
            hasReportedInitialGeometry = true
            onTerminalGeometryChanged(cols, rows, viewportSize.width, viewportSize.height)
        }
    }

    // Track whether the user has manually scrolled up in main scrollback
    val isAtBottom by remember(uiState.viewportTop, uiState.terminalLines.size) {
        derivedStateOf {
            val visible = listState.layoutInfo.visibleItemsInfo
            if (visible.isEmpty() || uiState.terminalLines.isEmpty()) {
                true
            } else {
                listState.firstVisibleItemIndex >= uiState.viewportTop ||
                    visible.last().index >= (uiState.terminalLines.size - 2).coerceAtLeast(0)
            }
        }
    }
    var isUserScrolledUp by remember { mutableStateOf(false) }

    LaunchedEffect(listState.isScrollInProgress, isAtBottom, uiState.isInAltScreen) {
        if (uiState.isInAltScreen || isAtBottom) {
            isUserScrolledUp = false
        } else if (listState.isScrollInProgress) {
            isUserScrolledUp = true
        }
    }

    // Keep the active terminal viewport anchored to the buffer's viewportTop (or row 0 in alt screen).
    // Auto-scroll is paused while a text selection is active, search is open, or the user scrolled up to inspect history.
    LaunchedEffect(
        uiState.isInAltScreen,
        uiState.viewportTop,
        uiState.terminalLines.size,
        uiState.cursorRow,
        viewportSize.height,
        selection == null,
        isUserScrolledUp,
        isSearchOpen
    ) {
        if (selection != null || isSearchOpen) return@LaunchedEffect
        if (!uiState.isInAltScreen && isUserScrolledUp) return@LaunchedEffect
        if (uiState.terminalLines.isNotEmpty()) {
            val lastIdx = uiState.terminalLines.lastIndex
            if (uiState.isInAltScreen) {
                listState.scrollToItem(0)
            } else {
                val targetTop = uiState.viewportTop.coerceIn(0, lastIdx)
                listState.scrollToItem(targetTop)
            }
        }
    }

    LaunchedEffect(isSearchOpen, activeMatchIndex, searchMatches) {
        if (isSearchOpen && searchMatches.isNotEmpty()) {
            val targetRow = searchMatches[activeMatchIndex.coerceIn(0, searchMatches.lastIndex)].row
            if (!uiState.isInAltScreen) {
                isUserScrolledUp = true
                listState.animateScrollToItem(targetRow.coerceIn(0, (uiState.terminalLines.size - 1).coerceAtLeast(0)))
            }
        }
    }

    // Clear selection if terminal buffer is cleared or shrinks below the selected range
    LaunchedEffect(uiState.terminalLines.size) {
        val currentSelection = selection ?: return@LaunchedEffect
        if (uiState.terminalLines.isEmpty() || currentSelection.fromRow > uiState.terminalLines.lastIndex) {
            selection = null
            showContextMenu = false
        }
    }

    // Reset transient selection/scroll state when switching between terminal tabs
    LaunchedEffect(uiState.activeTabId) {
        selection = null
        showContextMenu = false
        isUserScrolledUp = false
        if (uiState.terminalLines.isNotEmpty()) {
            val target = if (uiState.isInAltScreen) {
                0
            } else {
                uiState.viewportTop.coerceIn(0, uiState.terminalLines.lastIndex)
            }
            listState.scrollToItem(target)
        }
    }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    val currentUiState by rememberUpdatedState(uiState)
    val currentCharWidthPx by rememberUpdatedState(charWidthPx)
    val currentRowHeightPx by rememberUpdatedState(rowHeightPx)
    val currentOnUpdateFontSize by rememberUpdatedState(onUpdateFontSize)
    val currentOnSendRawBytes by rememberUpdatedState(onSendRawBytes)
    val currentOnSendVt100 by rememberUpdatedState(onSendVt100)

    // Anchor coordinates for the initial word selected on long-press
    var dragAnchorRow by remember { mutableStateOf(0) }
    var dragAnchorWordStart by remember { mutableStateOf(0) }
    var dragAnchorWordEnd by remember { mutableStateOf(0) }

    fun snapToBottomOnInput() {
        if (isUserScrolledUp) {
            isUserScrolledUp = false
        }
    }

    // Back-gesture handling:
    // 1. Dismiss search bar first
    // 2. Dismiss selection/menu
    // 3. When any tab is connected, confirm leaving vs keeping sessions running in background
    // 4. When disconnected, close sole tab or return to connections list
    BackHandler(enabled = isSearchOpen) {
        isSearchOpen = false
        searchQuery = ""
        activeMatchIndex = 0
    }
    BackHandler(enabled = !isSearchOpen && (selection != null || showContextMenu)) {
        showContextMenu = false
        selection = null
    }
    BackHandler(enabled = !isSearchOpen && selection == null && !showContextMenu && uiState.connectedTabCount > 0) {
        showLeaveDialog = true
    }
    BackHandler(enabled = !isSearchOpen && selection == null && !showContextMenu && uiState.connectedTabCount == 0) {
        if (uiState.tabs.size <= 1) {
            activeTab?.let { onCloseTab(it.id) } ?: onCloseTerminal()
        } else {
            onShowConnections()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0D1117))
            .imePadding()
            .navigationBarsPadding()
            .onPreviewKeyEvent { event ->
                handleHardwareKeyEvent(
                    event = event,
                    onCharacterTyped = { ch -> snapToBottomOnInput(); onCharacterTyped(ch) },
                    onSendVt100 = { seq -> snapToBottomOnInput(); onSendVt100(seq) },
                    onSendCtrlSignal = { sig -> snapToBottomOnInput(); onSendCtrlSignal(sig) },
                    onSendRawBytes = { bytes -> snapToBottomOnInput(); onSendRawBytes(bytes) },
                    hasSelection = selection != null,
                    onSelectAdjacentTab = onSelectAdjacentTab,
                    onCopySelection = {
                        val text = selection?.extractText(uiState.terminalLines)
                        if (!text.isNullOrEmpty()) {
                            copyToClipboard(context, text)
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                                Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
                            }
                            selection = null
                            showContextMenu = false
                        }
                    },
                    onPaste = {
                        val pasted = getClipboardText(context)
                        if (!pasted.isNullOrEmpty()) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            snapToBottomOnInput()
                            onPasteText(pasted)
                            selection = null
                            showContextMenu = false
                        }
                    }
                )
            }
    ) {
        // Top Bar: Transforms into Material 3 Selection Action Bar when text is selected
        if (selection != null) {
            val selectedText = remember(selection, uiState.terminalLines) {
                selection?.extractText(uiState.terminalLines) ?: ""
            }
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = { selection = null; showContextMenu = false }) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Cancel selection",
                            tint = Color(0xFFC9D1D9)
                        )
                    }
                },
                title = {
                    Text(
                        text = "${selectedText.length} chars selected",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFFE6EDF3)
                    )
                },
                actions = {
                    // Copy selection action
                    IconButton(
                        onClick = {
                            if (selectedText.isNotEmpty()) {
                                copyToClipboard(context, selectedText)
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                                    Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
                                }
                                selection = null
                                showContextMenu = false
                            }
                        }
                    ) {
                        Icon(
                            imageVector = AppIcons.ContentCopy,
                            contentDescription = "Copy",
                            tint = Color(0xFF58A6FF)
                        )
                    }
                    // Select All action
                    IconButton(
                        onClick = {
                            if (uiState.terminalLines.isNotEmpty()) {
                                val lastLineIdx = uiState.terminalLines.lastIndex
                                val lastCol = (uiState.terminalLines[lastLineIdx].text.length - 1).coerceAtLeast(0)
                                selection = TerminalSelection(0, 0, lastLineIdx, lastCol)
                            }
                        }
                    ) {
                        Icon(
                            imageVector = AppIcons.SelectAll,
                            contentDescription = "Select All",
                            tint = Color(0xFFC9D1D9)
                        )
                    }
                    // Paste action (check metadata only so Android 12+ doesn't spam paste toasts during recomposition)
                    if (hasClipboardText(context)) {
                        IconButton(
                            onClick = {
                                val clipboardText = getClipboardText(context)
                                if (!clipboardText.isNullOrEmpty()) {
                                    snapToBottomOnInput()
                                    onPasteText(clipboardText)
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                selection = null
                                showContextMenu = false
                            }
                        ) {
                            Icon(
                                imageVector = AppIcons.ContentPaste,
                                contentDescription = "Paste",
                                tint = Color(0xFF3FB950)
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color(0xFF161B22)
                )
            )
        } else {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        keyboardController?.hide()
                        onShowConnections()
                    }) {
                        Icon(
                            imageVector = AppIcons.Dns,
                            contentDescription = "Connections",
                            tint = Color(0xFFC9D1D9)
                        )
                    }
                },
                title = {
                    Column {
                        Text(
                            text = activeTab?.title ?: uiState.activeProfile.label.ifBlank { uiState.activeProfile.host },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFFE6EDF3),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${uiState.activeProfile.username}@${uiState.activeProfile.host} • ${uiState.ptyCols}×${uiState.ptyRows} • ${formatFontSize(uiState.fontSizeSp)}sp",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF8B949E),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                actions = {
                    // Scrollback Search Toggle
                    IconButton(
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            isSearchOpen = !isSearchOpen
                            if (!isSearchOpen) {
                                searchQuery = ""
                                activeMatchIndex = 0
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = "Search scrollback",
                            tint = if (isSearchOpen) Color(0xFF58A6FF) else Color(0xFFC9D1D9)
                        )
                    }

                    // Tools Menu (Snippets, SFTP, Port Forwarding, Keep Screen On, OSC 52)
                    Box {
                        IconButton(onClick = { showToolsMenu = !showToolsMenu }) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = "Terminal tools",
                                tint = Color(0xFFC9D1D9)
                            )
                        }
                        val isConnected = uiState.connectionStatus == ConnectionStatus.CONNECTED
                        val activeTunnelCount = uiState.activePortForwards.count { it.isActive }
                        DropdownMenu(
                            expanded = showToolsMenu,
                            onDismissRequest = { showToolsMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Command Snippets") },
                                leadingIcon = {
                                    Icon(AppIcons.Code, contentDescription = null, modifier = Modifier.size(18.dp))
                                },
                                onClick = {
                                    showToolsMenu = false
                                    keyboardController?.hide()
                                    showSnippetsSheet = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("SFTP File Browser") },
                                leadingIcon = {
                                    Icon(AppIcons.Folder, contentDescription = null, modifier = Modifier.size(18.dp))
                                },
                                enabled = isConnected,
                                onClick = {
                                    showToolsMenu = false
                                    keyboardController?.hide()
                                    onOpenSftp()
                                }
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (activeTunnelCount > 0) "Port Forwarding ($activeTunnelCount)"
                                        else "Port Forwarding"
                                    )
                                },
                                leadingIcon = {
                                    Icon(AppIcons.SwapHoriz, contentDescription = null, modifier = Modifier.size(18.dp))
                                },
                                enabled = isConnected,
                                onClick = {
                                    showToolsMenu = false
                                    keyboardController?.hide()
                                    showPortForwardsSheet = true
                                }
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("Keep Screen On") },
                                trailingIcon = {
                                    Checkbox(checked = uiState.keepScreenOn, onCheckedChange = null)
                                },
                                onClick = {
                                    showToolsMenu = false
                                    onToggleKeepScreenOn()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("OSC 52 Clipboard Sync") },
                                trailingIcon = {
                                    Checkbox(checked = uiState.osc52ClipboardEnabled, onCheckedChange = null)
                                },
                                onClick = {
                                    showToolsMenu = false
                                    onSetOsc52ClipboardEnabled(!uiState.osc52ClipboardEnabled)
                                }
                            )
                        }
                    }

                    // Disconnect / Close Action
                    TextButton(
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            val targetTab = activeTab
                            if (uiState.connectionStatus == ConnectionStatus.CONNECTED && targetTab != null) {
                                if (uiState.skipDisconnectConfirm) {
                                    onDisconnectTab(targetTab.id)
                                } else {
                                    tabPendingDisconnect = targetTab
                                }
                            } else if (targetTab != null) {
                                onCloseTab(targetTab.id)
                            } else {
                                onCloseTerminal()
                            }
                        }
                    ) {
                        Text(
                            text = if (uiState.connectionStatus == ConnectionStatus.CONNECTED) "Disconnect" else "Close",
                            color = Color(0xFFF85149),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color(0xFF161B22)
                )
            )
        }

        // Scrollback Search Bar
        if (isSearchOpen) {
            Surface(
                color = Color(0xFF161B22),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = {
                                searchQuery = it
                                activeMatchIndex = 0
                            },
                            singleLine = true,
                            textStyle = TextStyle(
                                color = Color(0xFFE6EDF3),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 13.sp
                            ),
                            cursorBrush = SolidColor(Color(0xFF58A6FF)),
                            decorationBox = { inner ->
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(Color(0xFF0D1117), RoundedCornerShape(8.dp))
                                        .border(1.dp, Color(0xFF30363D), RoundedCornerShape(8.dp))
                                        .padding(horizontal = 10.dp, vertical = 7.dp)
                                ) {
                                    if (searchQuery.isEmpty()) {
                                        Text(
                                            text = "Search scrollback...",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color(0xFF6E7681)
                                        )
                                    }
                                    inner()
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .focusRequester(searchFocusRequester)
                        )
                        Text(
                            text = if (searchMatches.isEmpty()) "0/0" else "${activeMatchIndex + 1}/${searchMatches.size}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = Color(0xFF8B949E),
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                        IconButton(
                            onClick = {
                                if (searchMatches.isNotEmpty()) {
                                    activeMatchIndex = (activeMatchIndex - 1 + searchMatches.size) % searchMatches.size
                                }
                            },
                            enabled = searchMatches.isNotEmpty(),
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.KeyboardArrowUp,
                                contentDescription = "Previous match",
                                tint = if (searchMatches.isNotEmpty()) Color(0xFFC9D1D9) else Color(0xFF484F58)
                            )
                        }
                        IconButton(
                            onClick = {
                                if (searchMatches.isNotEmpty()) {
                                    activeMatchIndex = (activeMatchIndex + 1) % searchMatches.size
                                }
                            },
                            enabled = searchMatches.isNotEmpty(),
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.KeyboardArrowDown,
                                contentDescription = "Next match",
                                tint = if (searchMatches.isNotEmpty()) Color(0xFFC9D1D9) else Color(0xFF484F58)
                            )
                        }
                        IconButton(
                            onClick = {
                                isSearchOpen = false
                                searchQuery = ""
                                activeMatchIndex = 0
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close search",
                                tint = Color(0xFFC9D1D9),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    HorizontalDivider(color = Color(0xFF30363D), thickness = 1.dp)
                }
            }
        }

        // Persistent Tab Bar for easy switching and launching new SSH sessions
        if (uiState.tabs.isNotEmpty()) {
            TerminalTabBar(
                tabs = uiState.tabs,
                activeTabId = uiState.activeTabId,
                onSelectTab = { tabId ->
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onSelectTab(tabId)
                },
                onCloseTabRequest = { tab ->
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    if (tab.connectionStatus == ConnectionStatus.CONNECTED && !uiState.skipDisconnectConfirm) {
                        tabPendingDisconnect = tab
                    } else if (tab.connectionStatus == ConnectionStatus.CONNECTED) {
                        onDisconnectTab(tab.id)
                    } else {
                        onCloseTab(tab.id)
                    }
                },
                onAddTabClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    keyboardController?.hide()
                    if (uiState.profiles.isEmpty() && activeTab == null) {
                        onShowConnections()
                    } else {
                        showNewTabPicker = true
                    }
                }
            )
        }

        // In-terminal Disconnect / Reconnecting Banner (preserves scrollback for reading/copying)
        if (uiState.connectionStatus == ConnectionStatus.CONNECTING) {
            Surface(
                color = Color(0xFF1C2533),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = Color(0xFF58A6FF)
                    )
                    Text(
                        text = uiState.statusMessage ?: "Reconnecting...",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color(0xFFE6EDF3),
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onCancelConnect) {
                        Text("Cancel", color = Color(0xFFF85149), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        } else if (uiState.connectionStatus == ConnectionStatus.DISCONNECTED) {
            Surface(
                color = Color(0xFF2D1619),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = uiState.disconnectBannerMessage ?: "Disconnected",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color(0xFFFFB4AB),
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onReconnect) {
                        Text("Reconnect", color = Color(0xFF58A6FF), fontWeight = FontWeight.Bold)
                    }
                    TextButton(onClick = {
                        activeTab?.let { onCloseTab(it.id) } ?: onCloseTerminal()
                    }) {
                        Text("Close", color = Color(0xFFC9D1D9))
                    }
                }
            }
        }

        // Monospace Terminal Output Canvas with Gestures (Pinch-to-Zoom, Long-Press Selection, Drag)
        var pendingZoomFontSize by remember { mutableStateOf(uiState.fontSizeSp) }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 4.dp)
                .onSizeChanged { viewportSize = it }
                .pointerInput(Unit) {
                    detectTerminalGestures(
                        onZoomStart = {
                            pendingZoomFontSize = currentUiState.fontSizeSp
                        },
                        onZoom = { zoom ->
                            if (zoom != 1f) {
                                pendingZoomFontSize = (pendingZoomFontSize * zoom).coerceIn(
                                    TerminalViewModel.MIN_FONT_SIZE_SP,
                                    TerminalViewModel.MAX_FONT_SIZE_SP
                                )
                                val snapped = (pendingZoomFontSize * 2f).roundToInt() / 2f
                                if (snapped != currentUiState.fontSizeSp) {
                                    currentOnUpdateFontSize(snapped)
                                }
                            }
                        },
                        isMouseTracking = {
                            currentUiState.connectionStatus == ConnectionStatus.CONNECTED &&
                                currentUiState.mouseTrackingMode != MouseTrackingMode.NONE
                        },
                        isInAltScreen = { currentUiState.isInAltScreen },
                        rowHeightPx = { currentRowHeightPx },
                        onMouseTap = { offset ->
                            val state = currentUiState
                            val col = ((offset.x / currentCharWidthPx).toInt() + 1).coerceIn(1, state.ptyCols.coerceAtLeast(1))
                            val row = ((offset.y / currentRowHeightPx).toInt() + 1).coerceIn(1, state.ptyRows.coerceAtLeast(1))
                            val sgr = state.sgrMouseMode
                            currentOnSendRawBytes(encodeMouseEvent(MOUSE_BUTTON_LEFT, col, row, isPress = true, sgrMode = sgr))
                            currentOnSendRawBytes(encodeMouseEvent(MOUSE_BUTTON_LEFT, col, row, isPress = false, sgrMode = sgr))
                        },
                        onAltScrollSteps = { steps, offset ->
                            val state = currentUiState
                            if (state.connectionStatus != ConnectionStatus.CONNECTED) return@detectTerminalGestures
                            val count = abs(steps).coerceIn(1, 5)
                            if (state.mouseTrackingMode != MouseTrackingMode.NONE) {
                                val button = if (steps > 0) MOUSE_WHEEL_UP else MOUSE_WHEEL_DOWN
                                val col = ((offset.x / currentCharWidthPx).toInt() + 1).coerceIn(1, state.ptyCols.coerceAtLeast(1))
                                val row = ((offset.y / currentRowHeightPx).toInt() + 1).coerceIn(1, state.ptyRows.coerceAtLeast(1))
                                val sgr = state.sgrMouseMode
                                repeat(count) {
                                    currentOnSendRawBytes(encodeMouseEvent(button, col, row, isPress = true, sgrMode = sgr))
                                }
                            } else if (state.isInAltScreen) {
                                val seq = if (steps > 0) "\u001B[A" else "\u001B[B"
                                repeat(count) {
                                    currentOnSendVt100(seq)
                                }
                            }
                        },
                        onTap = {
                            if (showContextMenu) {
                                showContextMenu = false
                            } else if (selection != null) {
                                selection = null
                            } else {
                                focusRequester.requestFocus()
                                keyboardController?.show()
                            }
                        },
                        onLongPressStart = { offset ->
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            keyboardController?.hide()
                            val lines = currentUiState.terminalLines
                            val pos = findPositionFromOffset(offset, listState, currentCharWidthPx, lines.size)
                            if (pos != null) {
                                val (row, col) = pos
                                val lineText = lines.getOrNull(row)?.text ?: ""
                                if (lineText.isNotBlank()) {
                                    val (wStart, wEnd) = findWordBoundary(lineText, col)
                                    dragAnchorRow = row
                                    dragAnchorWordStart = wStart
                                    dragAnchorWordEnd = wEnd
                                    selection = TerminalSelection(row, wStart, row, wEnd)
                                } else {
                                    dragAnchorRow = row
                                    dragAnchorWordStart = col
                                    dragAnchorWordEnd = col
                                    selection = null
                                }
                            }
                        },
                        onDrag = { offset ->
                            val lines = currentUiState.terminalLines
                            val pos = findPositionFromOffset(offset, listState, currentCharWidthPx, lines.size)
                            if (pos != null) {
                                val (row, col) = pos
                                selection = extendWordSelection(
                                    anchorRow = dragAnchorRow,
                                    anchorWordStart = dragAnchorWordStart,
                                    anchorWordEnd = dragAnchorWordEnd,
                                    dragRow = row,
                                    dragCol = col
                                )
                            }
                        },
                        onDragEnd = { offset ->
                            val xDp = with(density) { offset.x.toDp() }
                            val yDp = with(density) { offset.y.toDp() }
                            contextMenuOffset = DpOffset(xDp, yDp)
                            showContextMenu = true
                        }
                    )
                }
        ) {
            LazyColumn(
                state = listState,
                userScrollEnabled = !uiState.isInAltScreen,
                modifier = Modifier.fillMaxSize()
            ) {
                itemsIndexed(uiState.terminalLines) { index, line ->
                    val isCursorRow = (index == uiState.cursorRow) && uiState.cursorVisible
                    val selectedColRange = selection?.getSelectedColRange(index, line.text.length)
                    val searchHighlights = if (isSearchOpen && searchMatches.isNotEmpty()) {
                        getSearchHighlightsForRow(searchMatches, activeMatchIndex, index)
                    } else {
                        emptyList()
                    }

                    TerminalLineRow(
                        line = line,
                        textMeasurer = textMeasurer,
                        textStyle = terminalTextStyle,
                        charWidthPx = charWidthPx,
                        charHeightDp = charHeightDp,
                        isCursorRow = isCursorRow,
                        cursorCol = uiState.cursorCol,
                        isCursorBlinkVisible = { cursorBlinkState.value },
                        selectedColRange = selectedColRange,
                        searchHighlights = searchHighlights
                    )
                }
            }

            // Floating "Jump to Bottom" pill when scrolled up in scrollback
            if (!uiState.isInAltScreen && isUserScrolledUp && selection == null && uiState.terminalLines.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color(0xFF1F6FEB),
                    contentColor = Color.White,
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(12.dp)
                        .clickable {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            isUserScrolledUp = false
                            coroutineScope.launch {
                                val target = uiState.viewportTop.coerceIn(0, uiState.terminalLines.lastIndex)
                                listState.scrollToItem(target)
                            }
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.ArrowDownward,
                            contentDescription = "Jump to bottom",
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Bottom",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            // Floating Context Menu on Long Press
            DropdownMenu(
                expanded = showContextMenu,
                onDismissRequest = { showContextMenu = false },
                offset = contextMenuOffset
            ) {
                if (selection != null) {
                    val textToCopy = remember(selection, uiState.terminalLines) {
                        selection?.extractText(uiState.terminalLines) ?: ""
                    }
                    if (textToCopy.isNotEmpty()) {
                        DropdownMenuItem(
                            text = { Text("Copy (${textToCopy.length})") },
                            onClick = {
                                copyToClipboard(context, textToCopy)
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                                    Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
                                }
                                selection = null
                                showContextMenu = false
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = AppIcons.ContentCopy,
                                    contentDescription = "Copy"
                                )
                            }
                        )
                    }
                }

                val hasClip = remember(showContextMenu) { hasClipboardText(context) }
                if (hasClip) {
                    DropdownMenuItem(
                        text = { Text("Paste") },
                        onClick = {
                            val clipboardText = getClipboardText(context)
                            if (!clipboardText.isNullOrEmpty()) {
                                snapToBottomOnInput()
                                onPasteText(clipboardText)
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            selection = null
                            showContextMenu = false
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = AppIcons.ContentPaste,
                                contentDescription = "Paste"
                            )
                        }
                    )
                }

                DropdownMenuItem(
                    text = { Text("Select All") },
                    onClick = {
                        if (uiState.terminalLines.isNotEmpty()) {
                            val lastLineIdx = uiState.terminalLines.lastIndex
                            val lastCol = (uiState.terminalLines[lastLineIdx].text.length - 1).coerceAtLeast(0)
                            selection = TerminalSelection(0, 0, lastLineIdx, lastCol)
                        }
                        showContextMenu = false
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = AppIcons.SelectAll,
                            contentDescription = "Select All"
                        )
                    }
                )
            }

            // Invisible BasicTextField to capture soft-keyboard characters & Backspace
            BasicTextField(
                value = softInputValue,
                onValueChange = { newValue ->
                    val currentText = newValue.text
                    snapToBottomOnInput()
                    if (!currentText.contains('\u200B')) {
                        // Soft keyboard Backspace deleted the sentinel character
                        onSendRawBytes(byteArrayOf(0x7F))
                    } else {
                        val added = currentText.replace("\u200B", "")
                        if (added.length > 1 && !uiState.ctrlLatched && !uiState.altLatched) {
                            onSendRawBytes(added.replace('\n', '\r').toByteArray(Charsets.UTF_8))
                        } else {
                            for (ch in added) {
                                if (ch == '\n' || ch == '\r') {
                                    onSendRawBytes(byteArrayOf(0x0D))
                                } else {
                                    onCharacterTyped(ch)
                                }
                            }
                        }
                    }
                    softInputValue = TextFieldValue(text = "\u200B", selection = TextRange(1))
                },
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrect = false,
                    keyboardType = KeyboardType.Ascii,
                    imeAction = ImeAction.Send
                ),
                keyboardActions = KeyboardActions(
                    onSend = { snapToBottomOnInput(); onSendRawBytes(byteArrayOf(0x0D)) },
                    onDone = { snapToBottomOnInput(); onSendRawBytes(byteArrayOf(0x0D)) }
                ),
                cursorBrush = SolidColor(Color.Transparent),
                textStyle = TextStyle(fontSize = 1.sp, color = Color.Transparent),
                modifier = Modifier
                    .height(1.dp)
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
            )
        }

        // Touch Accessory Bar above Soft Keyboard
        TouchAccessoryBar(
            ctrlLatched = uiState.ctrlLatched,
            altLatched = uiState.altLatched,
            hasSelection = selection != null,
            onToggleCtrl = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onToggleCtrlLatch()
            },
            onToggleAlt = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onToggleAltLatch()
            },
            onCopyOrSelect = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                if (selection != null) {
                    val text = selection?.extractText(uiState.terminalLines) ?: ""
                    if (text.isNotEmpty()) {
                        copyToClipboard(context, text)
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                            Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
                        }
                    }
                    selection = null
                    showContextMenu = false
                } else {
                    val lines = uiState.terminalLines
                    if (lines.isEmpty()) return@TouchAccessoryBar
                    keyboardController?.hide()
                    val targetRow = (uiState.cursorRow.coerceIn(0, lines.lastIndex) downTo 0)
                        .firstOrNull { lines[it].text.isNotBlank() }
                        ?: uiState.cursorRow.coerceIn(0, lines.lastIndex)
                    val lineText = lines.getOrNull(targetRow)?.text ?: ""
                    if (lineText.isNotBlank()) {
                        val firstNonSpace = lineText.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
                        val lastNonSpace = lineText.indexOfLast { !it.isWhitespace() }.coerceAtLeast(firstNonSpace)
                        selection = TerminalSelection(targetRow, firstNonSpace, targetRow, lastNonSpace)
                    } else {
                        selection = TerminalSelection(targetRow, 0, targetRow, 0)
                    }
                }
            },
            onSendVt100 = { seq ->
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                snapToBottomOnInput()
                onSendVt100(seq)
            },
            onSendChar = { ch ->
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                snapToBottomOnInput()
                onCharacterTyped(ch)
            },
            onSendCtrlSignal = { sig ->
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                snapToBottomOnInput()
                onSendCtrlSignal(sig)
            },
            onPaste = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                val pasted = getClipboardText(context)
                if (!pasted.isNullOrEmpty()) {
                    snapToBottomOnInput()
                    onPasteText(pasted)
                    selection = null
                    showContextMenu = false
                }
            },
            onOpenSnippets = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                keyboardController?.hide()
                showSnippetsSheet = true
            },
            onShowKeyboard = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                focusRequester.requestFocus()
                keyboardController?.show()
            }
        )
    }

    val disconnectTarget = tabPendingDisconnect
    if (disconnectTarget != null) {
        var dontShowAgain by remember(disconnectTarget.id) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { tabPendingDisconnect = null },
            title = { Text("Disconnect Session?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Close the active SSH session to ${disconnectTarget.title}?")
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { dontShowAgain = !dontShowAgain }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = dontShowAgain,
                            onCheckedChange = { dontShowAgain = it }
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Don't show this again",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (dontShowAgain) {
                            onSetSkipDisconnectConfirm(true)
                        }
                        val id = disconnectTarget.id
                        tabPendingDisconnect = null
                        onDisconnectTab(id)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Disconnect")
                }
            },
            dismissButton = {
                TextButton(onClick = { tabPendingDisconnect = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showLeaveDialog) {
        val multipleConnected = uiState.connectedTabCount > 1
        AlertDialog(
            onDismissRequest = { showLeaveDialog = false },
            title = {
                Text(if (multipleConnected) "${uiState.connectedTabCount} Active SSH Sessions" else "Active SSH Session")
            },
            text = {
                Text(
                    if (multipleConnected) {
                        "Keep your SSH sessions running in the background, return to Connections, or disconnect all now?"
                    } else {
                        "Keep the SSH session running in the background, return to Connections, or disconnect now?"
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showLeaveDialog = false
                        onMinimizeToBackground()
                    }
                ) {
                    Text("Keep Running")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    TextButton(onClick = { showLeaveDialog = false }) {
                        Text("Cancel")
                    }
                    TextButton(onClick = {
                        showLeaveDialog = false
                        onShowConnections()
                    }) {
                        Text("Connections")
                    }
                    TextButton(
                        onClick = {
                            showLeaveDialog = false
                            onDisconnectAllTabs()
                        }
                    ) {
                        Text(
                            text = if (multipleConnected) "Disconnect All" else "Disconnect",
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        )
    }

    if (showNewTabPicker) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val openCountsByProfileId = remember(uiState.tabs) {
            uiState.tabs.groupingBy { it.profile.id }.eachCount()
        }
        ModalBottomSheet(
            onDismissRequest = { showNewTabPicker = false },
            sheetState = sheetState,
            containerColor = Color(0xFF161B22),
            contentColor = Color(0xFFE6EDF3)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Open New Terminal Tab",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFFE6EDF3)
                )

                if (activeTab != null) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFF21262D),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                showNewTabPicker = false
                                onDuplicateActiveTab()
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.ContentCopy,
                                contentDescription = null,
                                tint = Color(0xFF58A6FF),
                                modifier = Modifier.size(18.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Duplicate Current Session",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFFE6EDF3)
                                )
                                Text(
                                    text = "${activeTab.profile.username}@${activeTab.profile.host}:${activeTab.profile.port}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = Color(0xFF8B949E),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                if (uiState.profiles.isNotEmpty()) {
                    HorizontalDivider(color = Color(0xFF30363D))
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 280.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(uiState.profiles, key = { it.id }) { profile ->
                            val openCount = openCountsByProfileId[profile.id] ?: 0
                            val canConnect = profile.host.isNotBlank() && profile.username.isNotBlank()
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0xFF0D1117),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = canConnect) {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        showNewTabPicker = false
                                        onConnectProfileInNewTab(profile.id)
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = AppIcons.Terminal,
                                        contentDescription = null,
                                        tint = if (canConnect) Color(0xFF3FB950) else Color(0xFF484F58),
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = profile.label.ifBlank { profile.host.ifBlank { "Host ${profile.id + 1}" } },
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = if (canConnect) Color(0xFFE6EDF3) else Color(0xFF6E7681),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${profile.username}@${profile.host.ifBlank { "no host" }}:${profile.port}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = Color(0xFF8B949E),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (openCount > 0) {
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = Color(0xFF1A3A27)
                                        ) {
                                            Text(
                                                text = "$openCount open",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Color(0xFF3FB950),
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = Color(0xFF30363D))
                OutlinedButton(
                    onClick = {
                        showNewTabPicker = false
                        onShowConnections()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = AppIcons.Dns,
                        contentDescription = null,
                        tint = Color(0xFFC9D1D9),
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Manage / Add Connections", color = Color(0xFFE6EDF3))
                }
            }
        }
    }

    if (showSnippetsSheet) {
        SnippetsBottomSheet(
            snippets = uiState.snippets,
            activeProfileId = activeTab?.profile?.id,
            activeProfileLabel = activeTab?.title ?: "Current Host",
            onDismiss = { showSnippetsSheet = false },
            onRunSnippet = { snippet ->
                snapToBottomOnInput()
                onRunSnippet(snippet)
            },
            onSaveSnippet = onSaveSnippet,
            onDeleteSnippet = onDeleteSnippet
        )
    }

    if (uiState.sftp.isOpen) {
        SftpBrowserBottomSheet(
            sftp = uiState.sftp,
            onDismiss = onDismissSftp,
            onNavigateTo = onSftpNavigateTo,
            onNavigateUp = onSftpNavigateUp,
            onRefresh = onSftpRefresh,
            onToggleShowHidden = onSftpToggleShowHidden,
            onCreateDirectory = onSftpCreateDirectory,
            onDeleteEntry = onSftpDeleteEntry,
            onDownloadFile = onSftpDownloadFile,
            onUploadFile = onSftpUploadFile,
            onCancelTransfer = onCancelSftpTransfer,
            onInsertPath = { path ->
                val escaped = if (path.contains(' ')) "'${path.replace("'", "'\\''")}'" else path
                snapToBottomOnInput()
                onSendRawBytes(escaped.toByteArray(Charsets.UTF_8))
            }
        )
    }

    if (showPortForwardsSheet) {
        PortForwardsBottomSheet(
            forwards = uiState.activePortForwards,
            onDismiss = { showPortForwardsSheet = false },
            onToggleForward = onTogglePortForward,
            onAddForward = onAddLivePortForward,
            onRemoveForward = onRemovePortForward
        )
    }
}

@Composable
private fun TerminalTabBar(
    tabs: List<TerminalTabUi>,
    activeTabId: Int?,
    onSelectTab: (Int) -> Unit,
    onCloseTabRequest: (TerminalTabUi) -> Unit,
    onAddTabClick: () -> Unit
) {
    val tabListState = rememberLazyListState()
    val activeIndex = tabs.indexOfFirst { it.id == activeTabId }

    LaunchedEffect(activeIndex, tabs.size) {
        if (activeIndex >= 0) {
            tabListState.animateScrollToItem(activeIndex)
        }
    }

    Surface(
        color = Color(0xFF161B22),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 6.dp, end = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                LazyRow(
                    state = tabListState,
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    items(tabs, key = { it.id }) { tab ->
                        TerminalTabChip(
                            tab = tab,
                            isActive = tab.id == activeTabId,
                            onSelect = { onSelectTab(tab.id) },
                            onClose = { onCloseTabRequest(tab) }
                        )
                    }
                }

                // Pinned '+' button to open a new terminal tab
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(32.dp)
                        .background(Color(0xFF21262D), RoundedCornerShape(8.dp))
                        .border(1.dp, Color(0xFF30363D), RoundedCornerShape(8.dp))
                        .clickable(onClick = onAddTabClick)
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "New tab",
                        tint = Color(0xFFC9D1D9),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            HorizontalDivider(color = Color(0xFF30363D), thickness = 1.dp)
        }
    }
}

@Composable
private fun TerminalTabChip(
    tab: TerminalTabUi,
    isActive: Boolean,
    onSelect: () -> Unit,
    onClose: () -> Unit
) {
    val bgColor = if (isActive) Color(0xFF0D1117) else Color(0xFF21262D)
    val borderColor = if (isActive) Color(0xFF58A6FF) else Color(0xFF30363D)
    val textColor = if (isActive) Color(0xFFE6EDF3) else Color(0xFF8B949E)

    Row(
        modifier = Modifier
            .height(32.dp)
            .background(bgColor, RoundedCornerShape(8.dp))
            .border(1.dp, borderColor, RoundedCornerShape(8.dp))
            .clickable(onClick = onSelect)
            .padding(start = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        when (tab.connectionStatus) {
            ConnectionStatus.CONNECTED -> {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .background(Color(0xFF3FB950), CircleShape)
                )
            }
            ConnectionStatus.CONNECTING -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(9.dp),
                    strokeWidth = 1.5.dp,
                    color = Color(0xFF58A6FF)
                )
            }
            ConnectionStatus.DISCONNECTED -> {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .background(Color(0xFFF85149), CircleShape)
                )
            }
        }

        Text(
            text = tab.title,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 136.dp)
        )

        if (!isActive && tab.hasUnreadOutput) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(Color(0xFF58A6FF), CircleShape)
            )
        }

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(22.dp)
                .clickable(onClick = onClose)
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Close ${tab.title}",
                tint = if (isActive) Color(0xFF8B949E) else Color(0xFF6E7681),
                modifier = Modifier.size(13.dp)
            )
        }
    }
}

private fun formatFontSize(sizeSp: Float): String {
    val halfSteps = (sizeSp * 2f).roundToInt()
    return if (halfSteps % 2 == 0) {
        (halfSteps / 2).toString()
    } else {
        "${halfSteps / 2}.5"
    }
}

@Composable
private fun TouchAccessoryBar(
    ctrlLatched: Boolean,
    altLatched: Boolean,
    hasSelection: Boolean,
    onToggleCtrl: () -> Unit,
    onToggleAlt: () -> Unit,
    onCopyOrSelect: () -> Unit,
    onSendVt100: (String) -> Unit,
    onSendChar: (Char) -> Unit,
    onSendCtrlSignal: (Char) -> Unit,
    onPaste: () -> Unit,
    onOpenSnippets: () -> Unit = {},
    onShowKeyboard: () -> Unit = {}
) {
    val scrollState = rememberScrollState()
    val barBg = Color(0xFF161B22)
    Surface(
        color = barBg,
        tonalElevation = 4.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .drawWithContent {
                    drawContent()
                    val fadeWidth = 20.dp.toPx()
                    if (scrollState.canScrollBackward) {
                        drawRect(
                            brush = Brush.horizontalGradient(
                                colors = listOf(barBg, Color.Transparent),
                                startX = 0f,
                                endX = fadeWidth
                            ),
                            topLeft = Offset.Zero,
                            size = Size(fadeWidth, size.height)
                        )
                    }
                    if (scrollState.canScrollForward) {
                        drawRect(
                            brush = Brush.horizontalGradient(
                                colors = listOf(Color.Transparent, barBg),
                                startX = size.width - fadeWidth,
                                endX = size.width
                            ),
                            topLeft = Offset(size.width - fadeWidth, 0f),
                            size = Size(fadeWidth, size.height)
                        )
                    }
                }
                .horizontalScroll(scrollState)
                .padding(horizontal = 6.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AccessoryKeyButton(
                label = "CTRL",
                isHighlighted = ctrlLatched,
                onClick = onToggleCtrl
            )
            AccessoryKeyButton(
                label = "ALT",
                isHighlighted = altLatched,
                onClick = onToggleAlt
            )
            AccessoryKeyButton(label = "ESC", onClick = { onSendVt100("\u001B") })
            AccessoryKeyButton(label = "TAB", onClick = { onSendVt100("\t") })

            // VT100 Arrow Navigation Keys with press-and-hold auto-repeat
            RepeatingAccessoryKeyButton(label = "▲", onRepeat = { onSendVt100("\u001B[A") })
            RepeatingAccessoryKeyButton(label = "▼", onRepeat = { onSendVt100("\u001B[B") })
            RepeatingAccessoryKeyButton(label = "◄", onRepeat = { onSendVt100("\u001B[D") })
            RepeatingAccessoryKeyButton(label = "►", onRepeat = { onSendVt100("\u001B[C") })

            // Quick shell symbols
            AccessoryKeyButton(label = "|", onClick = { onSendChar('|') })
            AccessoryKeyButton(label = "/", onClick = { onSendChar('/') })
            AccessoryKeyButton(label = "-", onClick = { onSendChar('-') })
            AccessoryKeyButton(label = "~", onClick = { onSendChar('~') })

            // Common Signals
            AccessoryKeyButton(label = "Ctrl+C", onClick = { onSendCtrlSignal('C') })
            AccessoryKeyButton(label = "Ctrl+D", onClick = { onSendCtrlSignal('D') })
            AccessoryKeyButton(label = "Ctrl+Z", onClick = { onSendCtrlSignal('Z') })

            // Selection & Copy / Paste
            AccessoryKeyButton(
                label = if (hasSelection) "Copy" else "Select",
                isHighlighted = hasSelection,
                onClick = onCopyOrSelect
            )
            AccessoryKeyButton(label = "Paste", onClick = onPaste)

            // Quick access to Snippets & Soft Keyboard (useful when mouse mode captures taps)
            AccessoryKeyButton(label = "SNIP", onClick = onOpenSnippets)
            AccessoryKeyButton(label = "KB", onClick = onShowKeyboard)

            // Navigation keys
            AccessoryKeyButton(label = "HOME", onClick = { onSendVt100("\u001B[H") })
            AccessoryKeyButton(label = "END", onClick = { onSendVt100("\u001B[F") })
            AccessoryKeyButton(label = "PGUP", onClick = { onSendVt100("\u001B[5~") })
            AccessoryKeyButton(label = "PGDN", onClick = { onSendVt100("\u001B[6~") })
        }
    }
}

@Composable
private fun AccessoryKeyButton(
    label: String,
    isHighlighted: Boolean = false,
    onClick: () -> Unit
) {
    val bgColor = if (isHighlighted) Color(0xFF1F6FEB) else Color(0xFF21262D)
    val borderColor = if (isHighlighted) Color(0xFF58A6FF) else Color(0xFF30363D)
    val textColor = if (isHighlighted) Color.White else Color(0xFFC9D1D9)

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .heightIn(min = 38.dp)
            .widthIn(min = 40.dp)
            .background(bgColor, RoundedCornerShape(6.dp))
            .border(1.dp, borderColor, RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp)
    ) {
        Text(
            text = label,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = textColor
        )
    }
}

@Composable
private fun RepeatingAccessoryKeyButton(
    label: String,
    onRepeat: () -> Unit
) {
    var isPressed by remember { mutableStateOf(false) }
    val currentOnRepeat by rememberUpdatedState(onRepeat)

    val bgColor = if (isPressed) Color(0xFF1F6FEB) else Color(0xFF21262D)
    val borderColor = if (isPressed) Color(0xFF58A6FF) else Color(0xFF30363D)
    val textColor = if (isPressed) Color.White else Color(0xFFC9D1D9)

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .heightIn(min = 38.dp)
            .widthIn(min = 40.dp)
            .background(bgColor, RoundedCornerShape(6.dp))
            .border(1.dp, borderColor, RoundedCornerShape(6.dp))
            .pointerInput(Unit) {
                coroutineScope {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        isPressed = true
                        currentOnRepeat()
                        val repeatJob = launch {
                            delay(350)
                            while (true) {
                                currentOnRepeat()
                                delay(65)
                            }
                        }
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val stillPressed = event.changes.any { it.id == down.id && it.pressed }
                                if (!stillPressed) break
                                event.changes.forEach { if (it.id == down.id) it.consume() }
                            }
                        } finally {
                            repeatJob.cancel()
                            isPressed = false
                        }
                    }
                }
            }
            .padding(horizontal = 10.dp, vertical = 7.dp)
    ) {
        Text(
            text = label,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = textColor
        )
    }
}

internal sealed interface HardwareKeyAction {
    data class SendChar(val ch: Char) : HardwareKeyAction
    data class SendVt100(val seq: String) : HardwareKeyAction
    data class SendCtrl(val ch: Char) : HardwareKeyAction
    data class SendRaw(val bytes: ByteArray) : HardwareKeyAction
}

internal fun mapHardwareKeyToBytes(
    key: Key,
    unicodeChar: Int,
    unmodUnicodeChar: Int,
    isCtrl: Boolean,
    isAlt: Boolean,
    isShift: Boolean
): HardwareKeyAction? {
    // Special navigation keys
    when (key) {
        Key.DirectionUp -> {
            val seq = when {
                isCtrl && isAlt -> "\u001B[1;7A"
                isCtrl -> "\u001B[1;5A"
                isAlt -> "\u001B[1;3A"
                isShift -> "\u001B[1;2A"
                else -> "\u001B[A"
            }
            return HardwareKeyAction.SendVt100(seq)
        }
        Key.DirectionDown -> {
            val seq = when {
                isCtrl && isAlt -> "\u001B[1;7B"
                isCtrl -> "\u001B[1;5B"
                isAlt -> "\u001B[1;3B"
                isShift -> "\u001B[1;2B"
                else -> "\u001B[B"
            }
            return HardwareKeyAction.SendVt100(seq)
        }
        Key.DirectionRight -> {
            val seq = when {
                isCtrl && isAlt -> "\u001B[1;7C"
                isCtrl -> "\u001B[1;5C"
                isAlt -> "\u001B[1;3C"
                isShift -> "\u001B[1;2C"
                else -> "\u001B[C"
            }
            return HardwareKeyAction.SendVt100(seq)
        }
        Key.DirectionLeft -> {
            val seq = when {
                isCtrl && isAlt -> "\u001B[1;7D"
                isCtrl -> "\u001B[1;5D"
                isAlt -> "\u001B[1;3D"
                isShift -> "\u001B[1;2D"
                else -> "\u001B[D"
            }
            return HardwareKeyAction.SendVt100(seq)
        }
        Key.Tab -> {
            val seq = if (isShift) "\u001B[Z" else if (isAlt) "\u001B\t" else "\t"
            return HardwareKeyAction.SendVt100(seq)
        }
        Key.Escape -> return HardwareKeyAction.SendVt100("\u001B")
        Key.Enter, Key.NumPadEnter -> {
            val bytes = if (isAlt) byteArrayOf(0x1B, 0x0D) else byteArrayOf(0x0D)
            return HardwareKeyAction.SendRaw(bytes)
        }
        Key.Backspace -> {
            val bytes = if (isAlt) byteArrayOf(0x1B, 0x7F) else byteArrayOf(0x7F)
            return HardwareKeyAction.SendRaw(bytes)
        }
        Key.Delete -> return HardwareKeyAction.SendVt100("\u001B[3~")
        Key.MoveHome -> return HardwareKeyAction.SendVt100("\u001B[H")
        Key.MoveEnd -> return HardwareKeyAction.SendVt100("\u001B[F")
        Key.PageUp -> return HardwareKeyAction.SendVt100("\u001B[5~")
        Key.PageDown -> return HardwareKeyAction.SendVt100("\u001B[6~")
    }

    val effectiveModChar = if (unmodUnicodeChar != 0) unmodUnicodeChar else unicodeChar
    if (isCtrl || isAlt) {
        val ch = if (effectiveModChar != 0) {
            effectiveModChar.toChar()
        } else {
            keyToAsciiLetter(key) ?: return null
        }
        return when {
            isCtrl && isAlt -> {
                val ctrlByte = AnsiTerminalBuffer.computeCtrlByte(ch)
                HardwareKeyAction.SendRaw(byteArrayOf(0x1B, ctrlByte))
            }
            isCtrl -> HardwareKeyAction.SendCtrl(ch)
            else -> {
                val bytes = byteArrayOf(0x1B) + ch.toString().toByteArray(Charsets.UTF_8)
                HardwareKeyAction.SendRaw(bytes)
            }
        }
    }

    if (unicodeChar >= 32) {
        return HardwareKeyAction.SendChar(unicodeChar.toChar())
    }
    return null
}

private fun keyToAsciiLetter(key: Key): Char? = when (key) {
    Key.A -> 'a'
    Key.B -> 'b'
    Key.C -> 'c'
    Key.D -> 'd'
    Key.E -> 'e'
    Key.F -> 'f'
    Key.G -> 'g'
    Key.H -> 'h'
    Key.I -> 'i'
    Key.J -> 'j'
    Key.K -> 'k'
    Key.L -> 'l'
    Key.M -> 'm'
    Key.N -> 'n'
    Key.O -> 'o'
    Key.P -> 'p'
    Key.Q -> 'q'
    Key.R -> 'r'
    Key.S -> 's'
    Key.T -> 't'
    Key.U -> 'u'
    Key.V -> 'v'
    Key.W -> 'w'
    Key.X -> 'x'
    Key.Y -> 'y'
    Key.Z -> 'z'
    else -> null
}

private fun handleHardwareKeyEvent(
    event: KeyEvent,
    onCharacterTyped: (Char) -> Unit,
    onSendVt100: (String) -> Unit,
    onSendCtrlSignal: (Char) -> Unit,
    onSendRawBytes: (ByteArray) -> Unit,
    hasSelection: Boolean = false,
    onSelectAdjacentTab: ((Int) -> Unit)? = null,
    onCopySelection: (() -> Unit)? = null,
    onPaste: (() -> Unit)? = null
): Boolean {
    if (event.type != KeyEventType.KeyDown) return false

    // Hardware shortcuts for tab switching
    if (event.isCtrlPressed && event.key == Key.Tab) {
        onSelectAdjacentTab?.invoke(if (event.isShiftPressed) -1 else 1)
        return true
    }
    if (event.isCtrlPressed && event.key == Key.PageDown) {
        onSelectAdjacentTab?.invoke(1)
        return true
    }
    if (event.isCtrlPressed && event.key == Key.PageUp) {
        onSelectAdjacentTab?.invoke(-1)
        return true
    }

    // Hardware shortcuts for Copy & Paste
    if (event.isCtrlPressed && event.isShiftPressed && event.key == Key.C) {
        onCopySelection?.invoke()
        return true
    }
    if (event.isCtrlPressed && event.isShiftPressed && event.key == Key.V) {
        onPaste?.invoke()
        return true
    }
    if (hasSelection && event.isCtrlPressed && event.key == Key.C) {
        onCopySelection?.invoke()
        return true
    }

    val native = event.nativeKeyEvent
    val stripMask = (android.view.KeyEvent.META_CTRL_MASK or android.view.KeyEvent.META_ALT_MASK).inv()
    val unmodUnicode = native.getUnicodeChar(native.metaState and stripMask)
    val action = mapHardwareKeyToBytes(
        key = event.key,
        unicodeChar = event.utf16CodePoint,
        unmodUnicodeChar = unmodUnicode,
        isCtrl = event.isCtrlPressed,
        isAlt = event.isAltPressed,
        isShift = event.isShiftPressed
    ) ?: return false

    when (action) {
        is HardwareKeyAction.SendChar -> onCharacterTyped(action.ch)
        is HardwareKeyAction.SendVt100 -> onSendVt100(action.seq)
        is HardwareKeyAction.SendCtrl -> onSendCtrlSignal(action.ch)
        is HardwareKeyAction.SendRaw -> onSendRawBytes(action.bytes)
    }
    return true
}

/**
 * Renders the terminal cursor at the specified [cursorCol] on the given [line].
 * If [cursorCol] falls on an existing non-space character, that character's colors are inverted
 * with [cursorColor] background and [cursorTextColor] foreground.
 * If [cursorCol] falls on a space or at/past the end of the line, a solid block character '█'
 * styled in [cursorColor] is rendered to guarantee visibility regardless of font whitespace trimming.
 */
fun buildLineWithCursor(
    line: AnnotatedString,
    cursorCol: Int,
    cursorColor: Color = Color(0xFF58A6FF),
    cursorTextColor: Color = Color(0xFF0D1117)
): AnnotatedString {
    val text = line.text
    val safeCol = cursorCol.coerceAtLeast(0)

    if (safeCol < text.length) {
        val charAtCursor = text[safeCol]
        if (charAtCursor == ' ' || charAtCursor == WIDE_CHAR_PAD) {
            val prefix = if (safeCol > 0) line.subSequence(0, safeCol) else AnnotatedString("")
            val suffix = if (safeCol + 1 < text.length) line.subSequence(safeCol + 1, text.length) else AnnotatedString("")
            val blockBuilder = AnnotatedString.Builder()
            blockBuilder.append(prefix)
            blockBuilder.pushStyle(SpanStyle(color = cursorColor))
            blockBuilder.append('█')
            blockBuilder.pop()
            blockBuilder.append(suffix)
            return blockBuilder.toAnnotatedString()
        } else {
            val builder = AnnotatedString.Builder(line)
            builder.addStyle(
                SpanStyle(
                    background = cursorColor,
                    color = cursorTextColor,
                    fontWeight = FontWeight.Bold
                ),
                start = safeCol,
                end = safeCol + 1
            )
            return builder.toAnnotatedString()
        }
    } else {
        val builder = AnnotatedString.Builder(line)
        if (safeCol > text.length) {
            builder.append(" ".repeat(safeCol - text.length))
        }
        builder.pushStyle(SpanStyle(color = cursorColor))
        builder.append('█')
        builder.pop()
        return builder.toAnnotatedString()
    }
}

internal data class BgRectRun(val startCol: Int, val endCol: Int, val color: Color)
internal data class FgTextRun(val startCol: Int, val text: AnnotatedString)
internal data class BoxGlyphRun(val col: Int, val ch: Char, val color: Color)

internal data class PreparedTerminalLine(
    val bgRuns: List<BgRectRun>,
    val textRuns: List<FgTextRun>,
    val boxGlyphs: List<BoxGlyphRun>
)

internal fun prepareTerminalLine(line: AnnotatedString, defaultFgColor: Color): PreparedTerminalLine {
    val text = line.text
    val spans = line.spanStyles
    if (text.isEmpty() && spans.isEmpty()) {
        return PreparedTerminalLine(emptyList(), emptyList(), emptyList())
    }

    val bgRuns = if (spans.isEmpty()) {
        emptyList()
    } else {
        buildList {
            for (span in spans) {
                val bg = span.item.background
                if (bg != Color.Unspecified && bg != Color.Transparent && span.end > span.start) {
                    add(BgRectRun(span.start, span.end, bg))
                }
            }
        }
    }

    val strippedLine = if (bgRuns.isEmpty()) {
        line
    } else {
        AnnotatedString.Builder(text).apply {
            for (span in spans) {
                if (span.end > span.start && span.start < text.length) {
                    val s = span.start.coerceAtLeast(0)
                    val e = span.end.coerceAtMost(text.length)
                    if (e > s) {
                        val strippedStyle = span.item.copy(background = Color.Unspecified)
                        if (strippedStyle != SpanStyle()) {
                            addStyle(strippedStyle, s, e)
                        }
                    }
                }
            }
        }.toAnnotatedString()
    }

    if (text.isEmpty()) {
        return PreparedTerminalLine(bgRuns, emptyList(), emptyList())
    }

    var spansSortedNonOverlapping = true
    var prevEnd = -1
    for (span in spans) {
        if (span.start < prevEnd) {
            spansSortedNonOverlapping = false
            break
        }
        prevEnd = span.end
    }
    var spanSweepIdx = 0

    fun resolveFgSweep(col: Int): Color {
        if (!spansSortedNonOverlapping) {
            return resolveFgColorAt(line, col, defaultFgColor)
        }
        while (spanSweepIdx < spans.size && spans[spanSweepIdx].end <= col) {
            spanSweepIdx++
        }
        if (spanSweepIdx < spans.size) {
            val sp = spans[spanSweepIdx]
            if (col >= sp.start && col < sp.end && sp.item.color != Color.Unspecified) {
                return sp.item.color
            }
        }
        return defaultFgColor
    }

    val boxGlyphs = mutableListOf<BoxGlyphRun>()
    val textRuns = mutableListOf<FgTextRun>()
    val len = text.length
    var col = 0
    while (col < len) {
        val ch = text[col]
        if (ch == WIDE_CHAR_PAD) {
            col++
            continue
        }
        val code = ch.code
        if (code in 0x2500..0x259F) {
            boxGlyphs.add(BoxGlyphRun(col, ch, resolveFgSweep(col)))
            col++
        } else if (code in 0x20..0x7E) {
            var runEnd = col + 1
            var allSpaces = (ch == ' ')
            while (runEnd < len) {
                val c = text[runEnd]
                if (c.code !in 0x20..0x7E) break
                if (c != ' ') allSpaces = false
                runEnd++
            }
            val hasDecorations = spans.any {
                it.start < runEnd && it.end > col &&
                    it.item.textDecoration != null &&
                    it.item.textDecoration != TextDecoration.None
            }
            if (!allSpaces || hasDecorations) {
                val sub = if (col == 0 && runEnd == len) {
                    strippedLine
                } else {
                    strippedLine.subSequence(col, runEnd)
                }
                textRuns.add(FgTextRun(col, sub))
            }
            col = runEnd
        } else {
            val charCount = if (Character.isHighSurrogate(ch) && col + 1 < len && Character.isLowSurrogate(text[col + 1])) {
                2
            } else {
                1
            }
            val sub = if (col == 0 && charCount == len) {
                strippedLine
            } else {
                strippedLine.subSequence(col, col + charCount)
            }
            textRuns.add(FgTextRun(col, sub))
            col += charCount
        }
    }

    return PreparedTerminalLine(
        bgRuns = bgRuns,
        textRuns = textRuns,
        boxGlyphs = boxGlyphs
    )
}

/**
 * Renders a single terminal row locked to a strict monospace character grid ([charWidthPx] x [charHeightDp]).
 * - Line spans/runs are pre-parsed once per [AnnotatedString] (zero per-frame allocations).
 * - Cursor blink is read inside [Canvas] so blinking incurs zero recompositions.
 * - Box-drawing (U+2500..U+257F) and Block Element (U+2580..U+259F) characters are drawn geometrically
 *   inside their exact cell so fallback font widths never stretch lines or skew TUI borders/logos.
 */
@Composable
private fun TerminalLineRow(
    line: AnnotatedString,
    textMeasurer: TextMeasurer,
    textStyle: TextStyle,
    charWidthPx: Float,
    charHeightDp: Dp,
    isCursorRow: Boolean = false,
    cursorCol: Int = 0,
    isCursorBlinkVisible: () -> Boolean = { false },
    selectedColRange: IntRange? = null,
    searchHighlights: List<Pair<IntRange, Boolean>> = emptyList()
) {
    if (line.text.isEmpty() && line.spanStyles.isEmpty() && selectedColRange == null && searchHighlights.isEmpty() && !isCursorRow) {
        Spacer(
            modifier = Modifier
                .fillMaxWidth()
                .height(charHeightDp)
        )
        return
    }

    val prepared = remember(line, textStyle.color) {
        prepareTerminalLine(line, textStyle.color)
    }

    val safeCursorCol = cursorCol.coerceAtLeast(0)
    val cursorTextGlyph = remember(line, safeCursorCol, isCursorRow) {
        val text = line.text
        if (!isCursorRow || safeCursorCol >= text.length) {
            null
        } else {
            val ch = text[safeCursorCol]
            if (ch == ' ' || ch == WIDE_CHAR_PAD || ch.code in 0x2500..0x259F) {
                null
            } else {
                val count = if (Character.isHighSurrogate(ch) &&
                    safeCursorCol + 1 < text.length &&
                    Character.isLowSurrogate(text[safeCursorCol + 1])
                ) 2 else 1
                AnnotatedString(
                    text = text.substring(safeCursorCol, safeCursorCol + count),
                    spanStyles = listOf(
                        AnnotatedString.Range(
                            SpanStyle(
                                color = Color(0xFF0D1117),
                                fontWeight = FontWeight.Bold
                            ),
                            0,
                            count
                        )
                    )
                )
            }
        }
    }

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(charHeightDp)
    ) {
        val rowHeight = size.height

        // 1. Draw cell background spans edge-to-edge
        for (bg in prepared.bgRuns) {
            val left = bg.startCol * charWidthPx
            if (left < size.width) {
                val width = (bg.endCol - bg.startCol) * charWidthPx
                drawRect(
                    color = bg.color,
                    topLeft = Offset(left, 0f),
                    size = Size(width.coerceAtMost(size.width - left), rowHeight)
                )
            }
        }

        // 2. Draw geometric box-drawing / block glyphs
        for (box in prepared.boxGlyphs) {
            val x = box.col * charWidthPx
            if (x < size.width) {
                drawBoxOrBlockChar(
                    ch = box.ch,
                    left = x,
                    top = 0f,
                    width = charWidthPx,
                    height = rowHeight,
                    color = box.color
                )
            }
        }

        // 3. Draw foreground text runs
        for (run in prepared.textRuns) {
            val x = run.startCol * charWidthPx
            if (x < size.width) {
                drawText(
                    textMeasurer = textMeasurer,
                    text = run.text,
                    topLeft = Offset(x, 0f),
                    style = textStyle,
                    softWrap = false,
                    maxLines = 1
                )
            }
        }

        // 4. Draw cursor in draw phase without triggering recomposition on blink
        if (isCursorRow && isCursorBlinkVisible()) {
            val cursorLeft = safeCursorCol * charWidthPx
            if (cursorLeft < size.width) {
                val cursorColor = Color(0xFF58A6FF)
                val cursorW = charWidthPx.coerceAtMost(size.width - cursorLeft)
                drawRect(
                    color = cursorColor,
                    topLeft = Offset(cursorLeft, 0f),
                    size = Size(cursorW, rowHeight)
                )
                val text = line.text
                if (safeCursorCol < text.length) {
                    val ch = text[safeCursorCol]
                    if (ch.code in 0x2500..0x259F) {
                        drawBoxOrBlockChar(
                            ch = ch,
                            left = cursorLeft,
                            top = 0f,
                            width = charWidthPx,
                            height = rowHeight,
                            color = Color(0xFF0D1117)
                        )
                    } else if (cursorTextGlyph != null) {
                        drawText(
                            textMeasurer = textMeasurer,
                            text = cursorTextGlyph,
                            topLeft = Offset(cursorLeft, 0f),
                            style = textStyle,
                            softWrap = false,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // 4b. Draw search match highlights
        for ((range, isActive) in searchHighlights) {
            if (range.first <= range.last) {
                val mStart = range.first.coerceAtLeast(0)
                val mEnd = (range.last + 1).coerceAtLeast(mStart)
                val mLeft = mStart * charWidthPx
                val mWidth = (mEnd - mStart) * charWidthPx
                if (mWidth > 0 && mLeft < size.width) {
                    drawRect(
                        color = if (isActive) Color(0xBBF0883E) else Color(0x66D29922),
                        topLeft = Offset(mLeft, 0f),
                        size = Size(mWidth.coerceAtMost(size.width - mLeft), rowHeight)
                    )
                }
            }
        }

        // 5. Draw selection highlight over the line
        if (selectedColRange != null && selectedColRange.first <= selectedColRange.last) {
            val selStart = selectedColRange.first.coerceAtLeast(0)
            val selEnd = (selectedColRange.last + 1).coerceAtLeast(selStart)
            val selLeft = selStart * charWidthPx
            val selWidth = (selEnd - selStart) * charWidthPx
            if (selWidth > 0 && selLeft < size.width) {
                drawRect(
                    color = Color(0x66388BFD), // Translucent high-visibility selection blue
                    topLeft = Offset(selLeft, 0f),
                    size = Size(selWidth.coerceAtMost(size.width - selLeft), rowHeight)
                )
            }
        }
    }
}

private fun resolveFgColorAt(line: AnnotatedString, index: Int, defaultColor: Color): Color {
    var resolved = defaultColor
    for (span in line.spanStyles) {
        if (index in span.start until span.end && span.item.color != Color.Unspecified) {
            resolved = span.item.color
        }
    }
    return resolved
}

private fun DrawScope.drawBoxOrBlockChar(
    ch: Char,
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    color: Color
) {
    val code = ch.code
    if (code in 0x2580..0x259F) {
        val hw = width * 0.5f
        val hh = height * 0.5f
        when (code) {
            0x2580 -> drawRect(color, Offset(left, top), Size(width, hh)) // ▀ Upper half
            in 0x2581..0x2587 -> { // ▁▂▃▄▅▆▇ Lower 1/8..7/8
                val frac = (code - 0x2580) / 8f
                val h = height * frac
                drawRect(color, Offset(left, top + height - h), Size(width, h))
            }
            0x2588 -> drawRect(color, Offset(left, top), Size(width, height)) // █ Full block
            in 0x2589..0x258F -> { // ▉▊▋▌▍▎▏ Left 7/8..1/8
                val frac = (0x2590 - code) / 8f
                drawRect(color, Offset(left, top), Size(width * frac, height))
            }
            0x2590 -> drawRect(color, Offset(left + hw, top), Size(hw, height)) // ▐ Right half
            0x2591 -> drawRect(color.copy(alpha = color.alpha * 0.25f), Offset(left, top), Size(width, height)) // ░
            0x2592 -> drawRect(color.copy(alpha = color.alpha * 0.50f), Offset(left, top), Size(width, height)) // ▒
            0x2593 -> drawRect(color.copy(alpha = color.alpha * 0.75f), Offset(left, top), Size(width, height)) // ▓
            0x2594 -> drawRect(color, Offset(left, top), Size(width, height * 0.125f)) // ▔ Upper 1/8
            0x2595 -> drawRect(color, Offset(left + width * 0.875f, top), Size(width * 0.125f, height)) // ▕ Right 1/8
            in 0x2596..0x259F -> { // Quadrant blocks ▖▗▘▙▚▛▜▝▞▟ (bit 0=UL, 1=UR, 2=LL, 3=LR)
                val mask = when (code) {
                    0x2596 -> 0b0100
                    0x2597 -> 0b1000
                    0x2598 -> 0b0001
                    0x2599 -> 0b1101
                    0x259A -> 0b1001
                    0x259B -> 0b0111
                    0x259C -> 0b1011
                    0x259D -> 0b0010
                    0x259E -> 0b0110
                    0x259F -> 0b1110
                    else -> 0
                }
                if ((mask and 1) != 0) drawRect(color, Offset(left, top), Size(hw, hh))
                if ((mask and 2) != 0) drawRect(color, Offset(left + hw, top), Size(width - hw, hh))
                if ((mask and 4) != 0) drawRect(color, Offset(left, top + hh), Size(hw, height - hh))
                if ((mask and 8) != 0) drawRect(color, Offset(left + hw, top + hh), Size(width - hw, height - hh))
            }
        }
        return
    }

    // Box Drawing (U+2500..U+257F)
    val cx = left + width * 0.5f
    val cy = top + height * 0.5f
    val right = left + width
    val bottom = top + height
    val light = (width * 0.10f).coerceAtLeast(1.5f)
    val heavy = (width * 0.20f).coerceAtLeast(3.0f)

    when (code) {
        0x2571 -> { // ╱
            drawLine(color, Offset(right, top), Offset(left, bottom), strokeWidth = light)
            return
        }
        0x2572 -> { // ╲
            drawLine(color, Offset(left, top), Offset(right, bottom), strokeWidth = light)
            return
        }
        0x2573 -> { // ╳
            drawLine(color, Offset(right, top), Offset(left, bottom), strokeWidth = light)
            drawLine(color, Offset(left, top), Offset(right, bottom), strokeWidth = light)
            return
        }
    }

    // Segment weights: 0 = none, 1 = light, 2 = heavy
    var l = 0
    var r = 0
    var u = 0
    var d = 0

    when (code) {
        0x2500, 0x2504, 0x2508, 0x254C -> { l = 1; r = 1 }
        0x2501, 0x2505, 0x2509, 0x254D, 0x2550 -> { l = 2; r = 2 }
        0x2502, 0x2506, 0x250A, 0x254E -> { u = 1; d = 1 }
        0x2503, 0x2507, 0x250B, 0x254F, 0x2551 -> { u = 2; d = 2 }
        0x250C, 0x256D -> { r = 1; d = 1 } // ┌ ╭
        0x250D, 0x250E, 0x250F, 0x2552, 0x2553, 0x2554 -> { r = 2; d = 2 } // ┏ ╔
        0x2510, 0x256E -> { l = 1; d = 1 } // ┐ ╮
        0x2511, 0x2512, 0x2513, 0x2555, 0x2556, 0x2557 -> { l = 2; d = 2 } // ┓ ╗
        0x2514, 0x2570 -> { r = 1; u = 1 } // └ ╰
        0x2515, 0x2516, 0x2517, 0x2558, 0x2559, 0x255A -> { r = 2; u = 2 } // ┗ ╚
        0x2518, 0x256F -> { l = 1; u = 1 } // ┘ ╯
        0x2519, 0x251A, 0x251B, 0x255B, 0x255C, 0x255D -> { l = 2; u = 2 } // ┛ ╝
        0x251C -> { u = 1; d = 1; r = 1 } // ├
        in 0x251D..0x2523, in 0x255E..0x2560 -> { u = 2; d = 2; r = 2 } // ┣ ╠
        0x2524 -> { u = 1; d = 1; l = 1 } // ┤
        in 0x2525..0x252B, in 0x2561..0x2563 -> { u = 2; d = 2; l = 2 } // ┫ ╣
        0x252C -> { l = 1; r = 1; d = 1 } // ┬
        in 0x252D..0x2533, in 0x2564..0x2566 -> { l = 2; r = 2; d = 2 } // ┳ ╦
        0x2534 -> { l = 1; r = 1; u = 1 } // ┴
        in 0x2535..0x253B, in 0x2567..0x2569 -> { l = 2; r = 2; u = 2 } // ┻ ╩
        0x253C -> { l = 1; r = 1; u = 1; d = 1 } // ┼
        in 0x253D..0x254B, in 0x256A..0x256C -> { l = 2; r = 2; u = 2; d = 2 } // ╋ ╬
        0x2574 -> l = 1
        0x2575 -> u = 1
        0x2576 -> r = 1
        0x2577 -> d = 1
        0x2578 -> l = 2
        0x2579 -> u = 2
        0x257A -> r = 2
        0x257B -> d = 2
        0x257C -> { l = 1; r = 2 }
        0x257D -> { u = 1; d = 2 }
        0x257E -> { l = 2; r = 1 }
        0x257F -> { u = 2; d = 1 }
        else -> { l = 1; r = 1 }
    }

    if (l > 0) {
        drawLine(color, Offset(left, cy), Offset(cx, cy), strokeWidth = if (l == 2) heavy else light, cap = StrokeCap.Square)
    }
    if (r > 0) {
        drawLine(color, Offset(cx, cy), Offset(right, cy), strokeWidth = if (r == 2) heavy else light, cap = StrokeCap.Square)
    }
    if (u > 0) {
        drawLine(color, Offset(cx, top), Offset(cx, cy), strokeWidth = if (u == 2) heavy else light, cap = StrokeCap.Square)
    }
    if (d > 0) {
        drawLine(color, Offset(cx, cy), Offset(cx, bottom), strokeWidth = if (d == 2) heavy else light, cap = StrokeCap.Square)
    }
}

private fun copyToClipboard(context: Context, text: String) {
    if (text.isEmpty()) return
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    val clip = ClipData.newPlainText("PiSSH Terminal", text)
    clipboard.setPrimaryClip(clip)
}

private fun hasClipboardText(context: Context): Boolean {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
    if (!clipboard.hasPrimaryClip()) return false
    val desc = clipboard.primaryClipDescription ?: return true
    return desc.hasMimeType("text/*")
}

private fun getClipboardText(context: Context): String? {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    return clipboard?.primaryClip
        ?.takeIf { it.itemCount > 0 }
        ?.getItemAt(0)
        ?.coerceToText(context)
        ?.toString()
}

private fun findPositionFromOffset(
    offset: Offset,
    listState: LazyListState,
    charWidthPx: Float,
    lineCount: Int
): Pair<Int, Int>? {
    val visibleItems = listState.layoutInfo.visibleItemsInfo
    if (visibleItems.isEmpty() || lineCount <= 0) return null
    val y = offset.y
    val x = offset.x

    val matchedItem = visibleItems.firstOrNull { item ->
        y >= item.offset && y < (item.offset + item.size)
    } ?: run {
        if (y < visibleItems.first().offset) {
            visibleItems.first()
        } else {
            visibleItems.last()
        }
    }

    val row = matchedItem.index.coerceIn(0, (lineCount - 1).coerceAtLeast(0))
    val col = if (charWidthPx > 0f) (x / charWidthPx).toInt().coerceAtLeast(0) else 0
    return row to col
}

private suspend fun PointerInputScope.detectTerminalGestures(
    onZoomStart: () -> Unit,
    onZoom: (Float) -> Unit,
    isMouseTracking: () -> Boolean,
    isInAltScreen: () -> Boolean,
    rowHeightPx: () -> Float,
    onMouseTap: (Offset) -> Unit,
    onAltScrollSteps: (steps: Int, pos: Offset) -> Unit,
    onTap: (Offset) -> Unit,
    onLongPressStart: (Offset) -> Unit,
    onDrag: (Offset) -> Unit,
    onDragEnd: (Offset) -> Unit
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val initialId = down.id
        val initialPos = down.position
        val touchSlop = viewConfiguration.touchSlop
        val longPressTimeout = viewConfiguration.longPressTimeoutMillis

        var previousDistance = 0f
        var lastPointerPos = initialPos
        var accumScrollY = 0f
        var lastScrollY = initialPos.y

        val gestureType = withTimeoutOrNull(longPressTimeout) {
            while (true) {
                val event = awaitPointerEvent()
                if (event.changes.size >= 2) {
                    return@withTimeoutOrNull "ZOOM"
                }
                val change = event.changes.firstOrNull { it.id == initialId } ?: return@withTimeoutOrNull "CANCEL"
                if (!change.pressed) {
                    return@withTimeoutOrNull "TAP"
                }
                val dist = (change.position - initialPos).getDistance()
                if (dist > touchSlop) {
                    lastScrollY = change.position.y
                    return@withTimeoutOrNull "SCROLL"
                }
            }
        }

        when (gestureType) {
            "TAP" -> {
                if (isMouseTracking()) {
                    onMouseTap(initialPos)
                } else {
                    onTap(initialPos)
                }
            }
            "CANCEL" -> Unit
            "SCROLL", "ZOOM" -> {
                if (gestureType == "ZOOM") {
                    onZoomStart()
                }
                // Single-finger scroll passes through unconsumed to LazyColumn in normal mode;
                // when mouse tracking or alt screen is active, convert vertical drags into wheel/arrow events.
                // If a second finger touches down at any point, handle pinch-to-zoom.
                while (true) {
                    val event = awaitPointerEvent()
                    val activePointers = event.changes.filter { it.pressed }
                    if (activePointers.isEmpty()) break
                    if (activePointers.size >= 2) {
                        val p1 = activePointers[0].position
                        val p2 = activePointers[1].position
                        val currentDistance = (p1 - p2).getDistance()
                        if (previousDistance == 0f) {
                            onZoomStart()
                        } else if (currentDistance > 0f) {
                            onZoom(currentDistance / previousDistance)
                        }
                        previousDistance = currentDistance
                        activePointers.forEach { it.consume() }
                    } else {
                        previousDistance = 0f
                        if (gestureType == "SCROLL" && (isMouseTracking() || isInAltScreen())) {
                            val change = activePointers[0]
                            val dy = change.position.y - lastScrollY
                            lastScrollY = change.position.y
                            accumScrollY += dy
                            val rowH = rowHeightPx().coerceAtLeast(12f)
                            if (abs(accumScrollY) >= rowH) {
                                val steps = (accumScrollY / rowH).toInt()
                                accumScrollY -= steps * rowH
                                onAltScrollSteps(steps, change.position)
                            }
                            change.consume()
                        }
                    }
                }
            }
            null -> {
                // Long press triggered (timeout expired while stationary)
                onLongPressStart(initialPos)
                var hasStartedDragging = false

                // Drag loop: adjust selection while pointer remains down
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == initialId } ?: break
                    if (!change.pressed) {
                        lastPointerPos = change.position
                        break
                    }
                    change.consume()
                    lastPointerPos = change.position
                    if (!hasStartedDragging && (change.position - initialPos).getDistance() > touchSlop) {
                        hasStartedDragging = true
                    }
                    if (hasStartedDragging) {
                        onDrag(change.position)
                    }
                }
                onDragEnd(lastPointerPos)
            }
        }
    }
}
