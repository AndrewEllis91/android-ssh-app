package com.minimal.pissh

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

@Composable
fun ConnectionScreen(
    uiState: TerminalUiState,
    onAddProfile: () -> Unit = {},
    onEditProfile: (Int) -> Unit = {},
    onCancelEdit: () -> Unit = {},
    onDeleteProfile: (Int) -> Unit = {},
    onMoveProfileUp: (Int) -> Unit = {},
    onMoveProfileDown: (Int) -> Unit = {},
    onUpdateProfile: ((HostProfile) -> HostProfile) -> Unit,
    onSaveProfile: () -> Unit,
    onConnect: () -> Unit,
    onConnectProfile: (Int) -> Unit = {},
    onCancelConnect: () -> Unit = {},
    onShowError: (String) -> Unit = {},
    onToggleKeepScreenOn: () -> Unit = {},
    onDismissSaveSuccess: () -> Unit = {},
    onReturnToTerminal: (Int?) -> Unit = {},
    onSetSkipDisconnectConfirm: (Boolean) -> Unit = {},
    onOpenUpdateDialog: () -> Unit = {},
    onDismissUpdateDialog: () -> Unit = {},
    onSaveGithubUpdateConfig: (String, String?, Boolean) -> Unit = { _, _, _ -> },
    onClearGithubUpdateToken: () -> Unit = {},
    onSetAutoCheckUpdates: (Boolean) -> Unit = {},
    onCheckForUpdate: () -> Unit = {},
    onDownloadUpdate: () -> Unit = {},
    onCancelUpdateDownload: () -> Unit = {},
    onSetUpdateError: (String) -> Unit = {},
    onSetOsc52ClipboardEnabled: (Boolean) -> Unit = {},
    onGenerateEd25519Key: (String, String, String, (Result<StoredSshKey>) -> Unit) -> Unit = { _, _, _, _ -> },
    onImportKey: (String, String, String, (Result<StoredSshKey>) -> Unit) -> Unit = { _, _, _, _ -> },
    onSaveInlineKeyToVault: (String, String, String) -> Unit = { _, _, _ -> },
    onDeleteStoredKey: (String) -> Unit = {},
    onRefreshKnownHosts: () -> Unit = {},
    onRemoveKnownHost: (KnownHostEntry) -> Unit = {},
    onClearAllKnownHosts: () -> Unit = {}
) {
    var showKeyVaultDialog by remember { mutableStateOf(false) }
    var showKnownHostsDialog by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxSize()) {
        if (uiState.isEditorOpen) {
            ConnectionEditorScreen(
                uiState = uiState,
                onCancelEdit = onCancelEdit,
                onDeleteProfile = onDeleteProfile,
                onUpdateProfile = onUpdateProfile,
                onSaveProfile = onSaveProfile,
                onConnect = onConnect,
                onCancelConnect = onCancelConnect,
                onShowError = onShowError,
                onToggleKeepScreenOn = onToggleKeepScreenOn,
                onSetSkipDisconnectConfirm = onSetSkipDisconnectConfirm,
                onOpenKeyVault = { showKeyVaultDialog = true },
                onSaveInlineKeyToVault = onSaveInlineKeyToVault
            )
        } else {
            ConnectionListScreen(
                uiState = uiState,
                onAddProfile = onAddProfile,
                onEditProfile = onEditProfile,
                onConnectProfile = onConnectProfile,
                onCancelConnect = onCancelConnect,
                onDeleteProfile = onDeleteProfile,
                onMoveProfileUp = onMoveProfileUp,
                onMoveProfileDown = onMoveProfileDown,
                onReturnToTerminal = onReturnToTerminal,
                onSetSkipDisconnectConfirm = onSetSkipDisconnectConfirm,
                onOpenUpdateDialog = onOpenUpdateDialog,
                onOpenKeyVault = { showKeyVaultDialog = true },
                onOpenKnownHosts = {
                    onRefreshKnownHosts()
                    showKnownHostsDialog = true
                },
                onSetOsc52ClipboardEnabled = onSetOsc52ClipboardEnabled
            )
        }

        if (showKeyVaultDialog) {
            KeyVaultDialog(
                storedKeys = uiState.storedKeys,
                onDismiss = { showKeyVaultDialog = false },
                onGenerateEd25519Key = onGenerateEd25519Key,
                onImportKey = onImportKey,
                onDeleteKey = onDeleteStoredKey
            )
        }

        if (showKnownHostsDialog) {
            KnownHostsDialog(
                entries = uiState.knownHosts,
                onDismiss = { showKnownHostsDialog = false },
                onRemoveEntry = onRemoveKnownHost,
                onClearAll = onClearAllKnownHosts
            )
        }

        if (uiState.appUpdate.isDialogOpen) {
            AppUpdateDialog(
                appUpdate = uiState.appUpdate,
                connectedTabCount = uiState.connectedTabCount,
                onDismiss = onDismissUpdateDialog,
                onSaveConfig = onSaveGithubUpdateConfig,
                onClearToken = onClearGithubUpdateToken,
                onSetAutoCheck = onSetAutoCheckUpdates,
                onCheckForUpdate = onCheckForUpdate,
                onDownloadUpdate = onDownloadUpdate,
                onCancelDownload = onCancelUpdateDownload,
                onSetError = onSetUpdateError
            )
        }

        // Green Pop-up Dialogue / Floating Confirmation Pill
        AnimatedVisibility(
            visible = !uiState.saveSuccessMessage.isNullOrBlank(),
            enter = fadeIn(animationSpec = tween(220)) + slideInVertically(
                animationSpec = tween(250),
                initialOffsetY = { fullHeight -> fullHeight / 2 }
            ),
            exit = fadeOut(animationSpec = tween(220)) + slideOutVertically(
                animationSpec = tween(250),
                targetOffsetY = { fullHeight -> fullHeight / 2 }
            ),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .imePadding()
                .padding(bottom = 16.dp, start = 16.dp, end = 16.dp)
        ) {
            SaveSuccessPopUp(
                message = uiState.saveSuccessMessage.orEmpty(),
                onDismiss = onDismissSaveSuccess
            )
        }
    }
}

/**
 * Default State: Vertical list of saved SSH host connections with per-item Edit and Connect buttons,
 * reorder controls, delete confirmation dialogs, and a bottom-right Floating Action Button (+) to add new connections.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConnectionListScreen(
    uiState: TerminalUiState,
    onAddProfile: () -> Unit,
    onEditProfile: (Int) -> Unit,
    onConnectProfile: (Int) -> Unit,
    onCancelConnect: () -> Unit,
    onDeleteProfile: (Int) -> Unit,
    onMoveProfileUp: (Int) -> Unit,
    onMoveProfileDown: (Int) -> Unit,
    onReturnToTerminal: (Int?) -> Unit,
    onSetSkipDisconnectConfirm: (Boolean) -> Unit,
    onOpenUpdateDialog: () -> Unit = {},
    onOpenKeyVault: () -> Unit = {},
    onOpenKnownHosts: () -> Unit = {},
    onSetOsc52ClipboardEnabled: (Boolean) -> Unit = {}
) {
    val haptics = LocalHapticFeedback.current
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    var isReorderMode by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var profilePendingDelete by remember { mutableStateOf<HostProfile?>(null) }

    val openCountsByProfileId = remember(uiState.tabs) {
        uiState.tabs.groupingBy { it.profile.id }.eachCount()
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            LargeTopAppBar(
                title = {
                    Text(
                        text = if (isReorderMode) "Reorder Connections" else "Connections",
                        fontWeight = FontWeight.SemiBold
                    )
                },
                actions = {
                    if (uiState.tabs.isNotEmpty()) {
                        FilledTonalButton(
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onReturnToTerminal(null)
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.height(36.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.Terminal,
                                contentDescription = "Return to terminal",
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "${uiState.tabs.size}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    if (uiState.profiles.size > 1) {
                        IconButton(onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            isReorderMode = !isReorderMode
                        }) {
                            Icon(
                                imageVector = AppIcons.SwapVert,
                                contentDescription = if (isReorderMode) "Exit Reorder Mode" else "Reorder Connections",
                                tint = if (isReorderMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Box {
                        IconButton(onClick = { showOverflowMenu = !showOverflowMenu }) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = "More options",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        DropdownMenu(
                            expanded = showOverflowMenu,
                            onDismissRequest = { showOverflowMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = {
                                    Text("Confirm before disconnecting")
                                },
                                trailingIcon = {
                                    Checkbox(
                                        checked = !uiState.skipDisconnectConfirm,
                                        onCheckedChange = null
                                    )
                                },
                                onClick = {
                                    onSetSkipDisconnectConfirm(!uiState.skipDisconnectConfirm)
                                    showOverflowMenu = false
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("OSC 52 clipboard sync") },
                                trailingIcon = {
                                    Checkbox(
                                        checked = uiState.osc52ClipboardEnabled,
                                        onCheckedChange = null
                                    )
                                },
                                onClick = {
                                    onSetOsc52ClipboardEnabled(!uiState.osc52ClipboardEnabled)
                                    showOverflowMenu = false
                                }
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("SSH Key Vault") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = AppIcons.Key,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                trailingIcon = {
                                    if (uiState.storedKeys.isNotEmpty()) {
                                        Text(
                                            text = "${uiState.storedKeys.size}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                },
                                onClick = {
                                    showOverflowMenu = false
                                    onOpenKeyVault()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Known Hosts") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = AppIcons.Shield,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                trailingIcon = {
                                    if (uiState.knownHosts.isNotEmpty()) {
                                        Text(
                                            text = "${uiState.knownHosts.size}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                },
                                onClick = {
                                    showOverflowMenu = false
                                    onOpenKnownHosts()
                                }
                            )
                            HorizontalDivider()
                            val updateReady = uiState.appUpdate.phase == UpdatePhase.UPDATE_AVAILABLE ||
                                uiState.appUpdate.phase == UpdatePhase.READY_TO_INSTALL
                            DropdownMenuItem(
                                text = { Text("App Updates") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = AppIcons.Download,
                                        contentDescription = null,
                                        tint = if (updateReady) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                trailingIcon = {
                                    if (updateReady) {
                                        Text(
                                            text = "Update",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    } else if (uiState.appUpdate.currentVersion.isNotBlank()) {
                                        Text(
                                            text = "v${uiState.appUpdate.currentVersion}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                },
                                onClick = {
                                    showOverflowMenu = false
                                    onOpenUpdateDialog()
                                }
                            )
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
                colors = TopAppBarDefaults.largeTopAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer
                )
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onAddProfile()
                },
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                shape = RoundedCornerShape(18.dp)
            ) {
                Icon(Icons.Default.Add, contentDescription = "Add Connection")
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Active Terminal Tabs Banner (when sessions are open in the background)
            if (uiState.tabs.isNotEmpty()) {
                item(key = "active_tabs_banner") {
                    ActiveSessionsCard(
                        tabs = uiState.tabs,
                        onOpenTab = { tabId ->
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onReturnToTerminal(tabId)
                        },
                        onResume = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onReturnToTerminal(null)
                        }
                    )
                }
            }

            // App Update Available Banner
            val availableRelease = uiState.appUpdate.availableRelease
            if (availableRelease != null && (
                    uiState.appUpdate.phase == UpdatePhase.UPDATE_AVAILABLE ||
                        uiState.appUpdate.phase == UpdatePhase.READY_TO_INSTALL
                    )
            ) {
                item(key = "app_update_banner") {
                    val isReady = uiState.appUpdate.phase == UpdatePhase.READY_TO_INSTALL
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenUpdateDialog() }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.Download,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (isReady) {
                                        "Update ready: ${availableRelease.tagName}"
                                    } else {
                                        "Update available: ${availableRelease.tagName}"
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (isReady) {
                                        "Downloaded and ready to install"
                                    } else {
                                        "Tap to view release notes and update"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            FilledTonalButton(
                                onClick = onOpenUpdateDialog,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.height(34.dp)
                            ) {
                                Text(
                                    text = if (isReady) "Install" else "Update",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }

            // Status / Error Banners
            if (!uiState.errorMessage.isNullOrBlank()) {
                item(key = "error_banner") {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = uiState.errorMessage,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            } else if (!uiState.statusMessage.isNullOrBlank()) {
                item(key = "status_banner") {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = uiState.statusMessage,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            if (uiState.profiles.isEmpty() && !uiState.isLoadingProfiles) {
                item(key = "empty_state") {
                    ElevatedCard(
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                        colors = CardDefaults.elevatedCardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainer
                        )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                modifier = Modifier.size(56.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = AppIcons.Dns,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(28.dp)
                                    )
                                }
                            }
                            Text(
                                text = "No Saved Connections",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Tap the + button below to add your first SSH connection.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else if (uiState.profiles.isNotEmpty()) {
                itemsIndexed(
                    items = uiState.profiles,
                    key = { _, profile -> profile.id }
                ) { index, profile ->
                    val isThisConnecting = uiState.connectingProfileId == profile.id
                    val isAnyConnecting = uiState.connectingProfileId != null
                    val openTabCount = openCountsByProfileId[profile.id] ?: 0

                    ConnectionListItemCard(
                        profile = profile,
                        canMoveUp = index > 0,
                        canMoveDown = index < uiState.profiles.lastIndex,
                        isReorderMode = isReorderMode,
                        isConnecting = isThisConnecting,
                        isAnyConnecting = isAnyConnecting,
                        openTabCount = openTabCount,
                        onEdit = { onEditProfile(profile.id) },
                        onConnect = { onConnectProfile(profile.id) },
                        onCancelConnect = onCancelConnect,
                        onMoveUp = { onMoveProfileUp(profile.id) },
                        onMoveDown = { onMoveProfileDown(profile.id) },
                        onDelete = { profilePendingDelete = profile }
                    )
                }
            }
        }
    }

    // Delete Confirmation Dialog
    if (profilePendingDelete != null) {
        val target = profilePendingDelete!!
        AlertDialog(
            onDismissRequest = { profilePendingDelete = null },
            icon = {
                Icon(
                    imageVector = Icons.Outlined.Delete,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(28.dp)
                )
            },
            title = {
                Text(text = "Delete Connection?")
            },
            text = {
                Text(
                    text = "Are you sure you want to delete \"${target.label.ifBlank { "Host ${target.id + 1}" }}\"? This cannot be undone."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val id = target.id
                        profilePendingDelete = null
                        onDeleteProfile(id)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { profilePendingDelete = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

/**
 * Vertical list item card showing connection title, monospace user@host:port, auth badge,
 * overflow menu (Move Up, Move Down, Delete), reorder buttons, and "Edit" / "Connect" buttons.
 */
@Composable
private fun ActiveSessionsCard(
    tabs: List<TerminalTabUi>,
    onOpenTab: (Int) -> Unit,
    onResume: () -> Unit
) {
    ElevatedCard(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = AppIcons.Terminal,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Active Terminal Tabs (${tabs.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TextButton(onClick = onResume) {
                    Text(
                        text = "Resume",
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                items(tabs, key = { it.id }) { tab ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.clickable { onOpenTab(tab.id) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            when (tab.connectionStatus) {
                                ConnectionStatus.CONNECTED -> {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .background(Color(0xFF3FB950), CircleShape)
                                    )
                                }
                                ConnectionStatus.CONNECTING -> {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(10.dp),
                                        strokeWidth = 1.5.dp,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                ConnectionStatus.DISCONNECTED -> {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .background(MaterialTheme.colorScheme.error, CircleShape)
                                    )
                                }
                            }
                            Text(
                                text = tab.title,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectionListItemCard(
    profile: HostProfile,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    isReorderMode: Boolean,
    isConnecting: Boolean,
    isAnyConnecting: Boolean,
    openTabCount: Int = 0,
    onEdit: () -> Unit,
    onConnect: () -> Unit,
    onCancelConnect: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalHapticFeedback.current
    var showMenu by remember { mutableStateOf(false) }

    ElevatedCard(
        shape = RoundedCornerShape(24.dp),
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Profile Header Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = AppIcons.Dns,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = profile.label.ifBlank { "Host ${profile.id + 1}" },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${profile.username}@${if (profile.host.isNotBlank()) profile.host else "no host"}:${profile.port}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // Open tab count badge
                if (openTabCount > 0) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Text(
                            text = "$openTabCount open",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                // Auth Pill Badge
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = if (profile.authType == AuthType.KEY) AppIcons.Key else Icons.Default.Lock,
                            contentDescription = null,
                            modifier = Modifier.size(12.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = if (profile.authType == AuthType.KEY) "Key" else "Password",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Three-dot Options Menu for Move Up, Move Down, Delete
                Box {
                    IconButton(
                        onClick = { showMenu = !showMenu },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "Connection Options",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    DropdownMenu(
                        expanded = showMenu,
                        onDismissRequest = { showMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Move Up") },
                            leadingIcon = {
                                Icon(
                                    AppIcons.ArrowUpward,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            enabled = canMoveUp,
                            onClick = {
                                showMenu = false
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onMoveUp()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Move Down") },
                            leadingIcon = {
                                Icon(
                                    AppIcons.ArrowDownward,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            enabled = canMoveDown,
                            onClick = {
                                showMenu = false
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onMoveDown()
                            }
                        )
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "Delete",
                                    color = MaterialTheme.colorScheme.error
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Outlined.Delete,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = {
                                showMenu = false
                                onDelete()
                            }
                        )
                    }
                }
            }

            // Quick Reorder Toolbar Row (visible when Reorder Mode is toggled on)
            if (isReorderMode) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Position Order",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onMoveUp()
                                },
                                enabled = canMoveUp,
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                modifier = Modifier.height(34.dp)
                            ) {
                                Icon(
                                    imageVector = AppIcons.ArrowUpward,
                                    contentDescription = "Move Up",
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("Up", style = MaterialTheme.typography.labelSmall)
                            }

                            FilledTonalButton(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onMoveDown()
                                },
                                enabled = canMoveDown,
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                modifier = Modifier.height(34.dp)
                            ) {
                                Icon(
                                    imageVector = AppIcons.ArrowDownward,
                                    contentDescription = "Move Down",
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("Down", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }

            // Action Buttons: Edit and Connect / Cancel
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onEdit()
                    },
                    enabled = !isAnyConnecting,
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .weight(0.40f)
                        .height(44.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Edit,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Edit",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Button(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        if (isConnecting) onCancelConnect() else onConnect()
                    },
                    enabled = isConnecting || (!isAnyConnecting && profile.host.isNotBlank() && profile.username.isNotBlank()),
                    shape = RoundedCornerShape(20.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isConnecting) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
                        contentColor = if (isConnecting) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                        disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    ),
                    modifier = Modifier
                        .weight(0.60f)
                        .height(44.dp)
                ) {
                    if (isConnecting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Cancel",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = "Connect",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.width(6.dp))
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.18f),
                                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.35f))
                            ) {
                                Text(
                                    text = ">_",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Add / Edit Connection View: Opens when the floating + button or an Edit button is pressed.
 * Provides complete form inputs for General, Authentication, and Behavior/Terminal settings.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConnectionEditorScreen(
    uiState: TerminalUiState,
    onCancelEdit: () -> Unit,
    onDeleteProfile: (Int) -> Unit,
    onUpdateProfile: ((HostProfile) -> HostProfile) -> Unit,
    onSaveProfile: () -> Unit,
    onConnect: () -> Unit,
    onCancelConnect: () -> Unit,
    onShowError: (String) -> Unit,
    onToggleKeepScreenOn: () -> Unit,
    onSetSkipDisconnectConfirm: (Boolean) -> Unit,
    onOpenKeyVault: () -> Unit = {},
    onSaveInlineKeyToVault: (String, String, String) -> Unit = { _, _, _ -> }
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val coroutineScope = rememberCoroutineScope()
    val profile = uiState.activeProfile
    val isConnecting = uiState.connectionStatus == ConnectionStatus.CONNECTING

    BackHandler(enabled = true) {
        if (isConnecting) {
            onCancelConnect()
        } else {
            onCancelEdit()
        }
    }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    var showPassword by remember(profile.id) { mutableStateOf(false) }
    var showPassphrase by remember(profile.id) { mutableStateOf(false) }
    var portText by remember(profile.id) { mutableStateOf(profile.port.toString()) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showEmulationMenu by remember { mutableStateOf(false) }
    var showVaultPickerMenu by remember { mutableStateOf(false) }
    var showAddTunnelDialog by remember { mutableStateOf(false) }
    var showSaveKeyToVaultDialog by remember { mutableStateOf(false) }
    var showDeleteConfirmDialog by remember { mutableStateOf(false) }
    val portError = portText.isNotEmpty() && (portText.toIntOrNull() !in 1..65535)

    val keyFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            coroutineScope.launch {
                val readResult = withContext(Dispatchers.IO) {
                    runCatching {
                        val maxBytes = 65_536
                        context.contentResolver.openInputStream(uri)?.use { stream ->
                            val buf = ByteArray(4096)
                            val out = ByteArrayOutputStream()
                            var total = 0
                            while (true) {
                                val read = stream.read(buf)
                                if (read <= 0) break
                                total += read
                                if (total > maxBytes) {
                                    error("Key file is too large (max 64 KB).")
                                }
                                out.write(buf, 0, read)
                            }
                            out.toString(Charsets.UTF_8.name())
                        } ?: error("Unable to open selected key file.")
                    }
                }
                readResult.onSuccess { content ->
                    if (content.isBlank()) {
                        onShowError("Selected key file is empty.")
                    } else {
                        onUpdateProfile { it.copy(privateKey = content) }
                    }
                }.onFailure { err ->
                    onShowError("Failed to import key: ${err.localizedMessage ?: err.javaClass.simpleName}")
                }
            }
        }
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            LargeTopAppBar(
                title = {
                    Text(
                        text = if (uiState.isCreatingNewProfile) {
                            "New Connection"
                        } else {
                            profile.label.ifBlank { "Edit Connection" }
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (isConnecting) onCancelConnect() else onCancelEdit()
                        }
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    Box {
                        IconButton(onClick = { showOverflowMenu = !showOverflowMenu }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "Options")
                        }
                        DropdownMenu(
                            expanded = showOverflowMenu,
                            onDismissRequest = { showOverflowMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Clear Host & Port") },
                                enabled = !isConnecting,
                                onClick = {
                                    showOverflowMenu = false
                                    portText = "22"
                                    onUpdateProfile { it.copy(host = "", port = 22) }
                                }
                            )
                            if (!uiState.isCreatingNewProfile) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = "Delete Connection",
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    },
                                    enabled = !isConnecting,
                                    leadingIcon = {
                                        Icon(
                                            Icons.Outlined.Delete,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    },
                                    onClick = {
                                        showOverflowMenu = false
                                        showDeleteConfirmDialog = true
                                    }
                                )
                            }
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
                colors = TopAppBarDefaults.largeTopAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer
                )
            )
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 3.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val isSaved = !uiState.saveSuccessMessage.isNullOrBlank()
                    OutlinedButton(
                        onClick = {
                            if (isConnecting) {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onCancelConnect()
                            } else {
                                keyboardController?.hide()
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onSaveProfile()
                            }
                        },
                        enabled = isConnecting || !portError,
                        shape = RoundedCornerShape(28.dp),
                        border = BorderStroke(
                            1.dp,
                            when {
                                isConnecting -> MaterialTheme.colorScheme.error
                                isSaved -> Color(0xFF4CAF50)
                                else -> MaterialTheme.colorScheme.outline
                            }
                        ),
                        modifier = Modifier
                            .weight(0.40f)
                            .height(56.dp)
                    ) {
                        if (isConnecting) {
                            Text(
                                text = "Cancel",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.error
                            )
                        } else if (isSaved) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = null,
                                tint = Color(0xFF4CAF50),
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Saved!",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF4CAF50)
                            )
                        } else {
                            Text(
                                text = "Save",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    Button(
                        onClick = {
                            keyboardController?.hide()
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onConnect()
                        },
                        enabled = !isConnecting && !portError && profile.host.isNotBlank() && profile.username.isNotBlank(),
                        shape = RoundedCornerShape(28.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        ),
                        modifier = Modifier
                            .weight(0.60f)
                            .height(56.dp)
                    ) {
                        if (isConnecting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.5.dp,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Connecting...",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        } else {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    text = "Connect",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(Modifier.width(8.dp))
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.18f),
                                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.35f))
                                ) {
                                    Text(
                                        text = ">_",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. General Card (Target Host & Port)
            ElevatedCard(
                shape = RoundedCornerShape(28.dp),
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer
                )
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text(
                        text = "General",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    MaterialYouPillTextField(
                        value = profile.label,
                        onValueChange = { value -> onUpdateProfile { it.copy(label = value) } },
                        label = "Connection Name",
                        placeholder = "e.g. Home Raspberry Pi",
                        enabled = !isConnecting,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        keyboardActions = KeyboardActions(
                            onNext = { focusManager.moveFocus(FocusDirection.Down) }
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        MaterialYouPillTextField(
                            value = profile.host,
                            onValueChange = { value -> onUpdateProfile { it.copy(host = value) } },
                            label = "Host",
                            placeholder = "192.168.1.100",
                            isMonospace = true,
                            enabled = !isConnecting,
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.None,
                                autoCorrect = false,
                                keyboardType = KeyboardType.Uri,
                                imeAction = ImeAction.Next
                            ),
                            keyboardActions = KeyboardActions(
                                onNext = { focusManager.moveFocus(FocusDirection.Next) }
                            ),
                            modifier = Modifier.weight(0.72f)
                        )

                        MaterialYouPillTextField(
                            value = portText,
                            onValueChange = { value ->
                                val digitsOnly = value.filter { it.isDigit() }.take(5)
                                portText = digitsOnly
                                if (digitsOnly.isEmpty()) {
                                    onUpdateProfile { it.copy(port = 22) }
                                } else {
                                    val parsed = digitsOnly.toIntOrNull()
                                    if (parsed != null && parsed in 1..65535) {
                                        onUpdateProfile { it.copy(port = parsed) }
                                    }
                                }
                            },
                            label = "Port",
                            placeholder = "22",
                            isMonospace = true,
                            isError = portError,
                            supportingText = if (portError) "1–65535" else null,
                            enabled = !isConnecting,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                                imeAction = ImeAction.Next
                            ),
                            keyboardActions = KeyboardActions(
                                onNext = { focusManager.moveFocus(FocusDirection.Down) }
                            ),
                            modifier = Modifier.weight(0.28f)
                        )
                    }
                }
            }

            // 2. Authentication Card
            ElevatedCard(
                shape = RoundedCornerShape(28.dp),
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer
                )
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text(
                        text = "Authentication",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    // Material You Choice Pills: Password vs Private Key
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        val isPassword = profile.authType == AuthType.PASSWORD
                        FilterChip(
                            selected = isPassword,
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onUpdateProfile { it.copy(authType = AuthType.PASSWORD) }
                            },
                            enabled = !isConnecting,
                            shape = RoundedCornerShape(20.dp),
                            label = { Text("Password", style = MaterialTheme.typography.labelLarge) },
                            leadingIcon = if (isPassword) {
                                { Icon(Icons.Default.Check, contentDescription = null, Modifier.size(16.dp)) }
                            } else null,
                            border = if (!isPassword) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        )

                        val isKey = profile.authType == AuthType.KEY
                        FilterChip(
                            selected = isKey,
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onUpdateProfile { it.copy(authType = AuthType.KEY) }
                            },
                            enabled = !isConnecting,
                            shape = RoundedCornerShape(20.dp),
                            label = { Text("Private Key", style = MaterialTheme.typography.labelLarge) },
                            leadingIcon = if (isKey) {
                                { Icon(Icons.Default.Check, contentDescription = null, Modifier.size(16.dp)) }
                            } else null,
                            border = if (!isKey) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        )
                    }

                    MaterialYouPillTextField(
                        value = profile.username,
                        onValueChange = { value -> onUpdateProfile { it.copy(username = value) } },
                        label = "Username",
                        placeholder = "pi",
                        isMonospace = true,
                        enabled = !isConnecting,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            autoCorrect = false,
                            keyboardType = KeyboardType.Ascii,
                            imeAction = ImeAction.Next
                        ),
                        keyboardActions = KeyboardActions(
                            onNext = { focusManager.moveFocus(FocusDirection.Down) }
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (profile.authType == AuthType.PASSWORD) {
                        MaterialYouPillTextField(
                            value = profile.password,
                            onValueChange = { value -> onUpdateProfile { it.copy(password = value) } },
                            label = "Password",
                            placeholder = "••••••••••••",
                            isPassword = true,
                            passwordVisible = showPassword,
                            onTogglePasswordVisibility = { showPassword = !showPassword },
                            enabled = !isConnecting,
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.None,
                                autoCorrect = false,
                                keyboardType = KeyboardType.Password,
                                imeAction = ImeAction.Done
                            ),
                            keyboardActions = KeyboardActions(
                                onDone = { keyboardController?.hide() }
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        val selectedVaultKey = profile.keyId?.let { id ->
                            uiState.storedKeys.firstOrNull { it.id == id }
                        }

                        // Vault Key Picker + Manage Vault button
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
                                Surface(
                                    shape = RoundedCornerShape(20.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = !isConnecting) { showVaultPickerMenu = true }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(
                                                imageVector = AppIcons.Key,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Text(
                                                text = selectedVaultKey?.name ?: "Custom Inline Key",
                                                style = MaterialTheme.typography.bodyMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Icon(
                                            imageVector = Icons.Default.ArrowDropDown,
                                            contentDescription = "Choose SSH key"
                                        )
                                    }
                                }
                                DropdownMenu(
                                    expanded = showVaultPickerMenu,
                                    onDismissRequest = { showVaultPickerMenu = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("Custom Inline Key") },
                                        onClick = {
                                            showVaultPickerMenu = false
                                            onUpdateProfile { it.copy(keyId = null) }
                                        }
                                    )
                                    if (uiState.storedKeys.isNotEmpty()) {
                                        HorizontalDivider()
                                        uiState.storedKeys.forEach { vaultKey ->
                                            DropdownMenuItem(
                                                text = {
                                                    Column {
                                                        Text(vaultKey.name)
                                                        if (vaultKey.keyType.isNotBlank()) {
                                                            Text(
                                                                text = vaultKey.keyType,
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                                            )
                                                        }
                                                    }
                                                },
                                                onClick = {
                                                    showVaultPickerMenu = false
                                                    onUpdateProfile { it.copy(keyId = vaultKey.id) }
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                            OutlinedButton(
                                onClick = onOpenKeyVault,
                                enabled = !isConnecting,
                                shape = RoundedCornerShape(20.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                modifier = Modifier.height(46.dp)
                            ) {
                                Text("Vault", style = MaterialTheme.typography.labelMedium)
                            }
                        }

                        if (selectedVaultKey != null) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = "Using vault key: ${selectedVaultKey.name}",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    if (selectedVaultKey.fingerprintSha256.isNotBlank()) {
                                        Text(
                                            text = selectedVaultKey.fingerprintSha256,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    TextButton(
                                        onClick = { onUpdateProfile { it.copy(keyId = null) } },
                                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                                        modifier = Modifier.height(28.dp)
                                    ) {
                                        Text("Switch to inline key", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        } else {
                            FilledTonalButton(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    keyFilePicker.launch(arrayOf("*/*"))
                                },
                                enabled = !isConnecting,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp),
                                shape = RoundedCornerShape(20.dp)
                            ) {
                                Icon(AppIcons.Key, contentDescription = null, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = if (profile.privateKey.isNotBlank()) {
                                        "Change OpenSSH Key (${profile.privateKey.trim().lines().size} lines)"
                                    } else {
                                        "Import OpenSSH Key (.pem / .id_rsa)"
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            if (profile.privateKey.isNotBlank()) {
                                TextField(
                                    value = profile.privateKey,
                                    onValueChange = { value -> onUpdateProfile { it.copy(privateKey = value) } },
                                    label = { Text("OpenSSH Private Key") },
                                    enabled = !isConnecting,
                                    minLines = 3,
                                    maxLines = 5,
                                    shape = RoundedCornerShape(20.dp),
                                    textStyle = LocalTextStyle.current.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp
                                    ),
                                    colors = TextFieldDefaults.colors(
                                        focusedIndicatorColor = Color.Transparent,
                                        unfocusedIndicatorColor = Color.Transparent,
                                        disabledIndicatorColor = Color.Transparent,
                                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest
                                    ),
                                    trailingIcon = {
                                        IconButton(onClick = { onUpdateProfile { it.copy(privateKey = "") } }) {
                                            Icon(Icons.Outlined.Clear, contentDescription = "Clear Key")
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )

                                OutlinedButton(
                                    onClick = { showSaveKeyToVaultDialog = true },
                                    enabled = !isConnecting,
                                    shape = RoundedCornerShape(20.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(AppIcons.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Save Key to Vault")
                                }
                            }

                            MaterialYouPillTextField(
                                value = profile.passphrase,
                                onValueChange = { value -> onUpdateProfile { it.copy(passphrase = value) } },
                                label = "Key Passphrase (Optional)",
                                placeholder = "••••••••",
                                isPassword = true,
                                passwordVisible = showPassphrase,
                                onTogglePasswordVisibility = { showPassphrase = !showPassphrase },
                                enabled = !isConnecting,
                                keyboardOptions = KeyboardOptions(
                                    capitalization = KeyboardCapitalization.None,
                                    autoCorrect = false,
                                    keyboardType = KeyboardType.Password,
                                    imeAction = ImeAction.Done
                                ),
                                keyboardActions = KeyboardActions(
                                    onDone = { keyboardController?.hide() }
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }

            // 3. Behavior & Terminal Card
            ElevatedCard(
                shape = RoundedCornerShape(28.dp),
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer
                )
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text(
                        text = "Behavior & Terminal",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Keep Screen On",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "Prevents the screen from turning off during an active terminal session",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = uiState.keepScreenOn,
                            onCheckedChange = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onToggleKeepScreenOn()
                            },
                            thumbContent = if (uiState.keepScreenOn) {
                                { Icon(Icons.Default.Check, contentDescription = null, Modifier.size(12.dp)) }
                            } else null
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Confirm Before Disconnecting",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "Show a confirmation dialog when disconnecting an active tab",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = !uiState.skipDisconnectConfirm,
                            onCheckedChange = { shouldConfirm ->
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSetSkipDisconnectConfirm(!shouldConfirm)
                            },
                            thumbContent = if (!uiState.skipDisconnectConfirm) {
                                { Icon(Icons.Default.Check, contentDescription = null, Modifier.size(12.dp)) }
                            } else null
                        )
                    }

                    // Terminal Emulation Dropdown Pill
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !isConnecting) { showEmulationMenu = true }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = AppIcons.Terminal,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = "Terminal emulation (${profile.terminalType})",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Default.ArrowDropDown,
                                    contentDescription = "Select terminal emulation",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        DropdownMenu(
                            expanded = showEmulationMenu,
                            onDismissRequest = { showEmulationMenu = false }
                        ) {
                            listOf("xterm-256color", "xterm", "vt100", "ansi", "linux").forEach { emu ->
                                DropdownMenuItem(
                                    text = { Text(emu) },
                                    onClick = {
                                        onUpdateProfile { it.copy(terminalType = emu) }
                                        showEmulationMenu = false
                                    }
                                )
                            }
                        }
                    }

                    // Startup Command (Optional)
                    MaterialYouPillTextField(
                        value = profile.startupCommand,
                        onValueChange = { value -> onUpdateProfile { it.copy(startupCommand = value) } },
                        label = "Startup Command (Optional)",
                        placeholder = "e.g. tmux new -A -s main",
                        isMonospace = true,
                        enabled = !isConnecting,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            autoCorrect = false,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = { keyboardController?.hide() }
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    // Local Port Forwarding (-L) rules
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.SwapHoriz,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Port Forwarding (-L)",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        FilledTonalButton(
                            onClick = { showAddTunnelDialog = true },
                            enabled = !isConnecting,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Add", style = MaterialTheme.typography.labelSmall)
                        }
                    }

                    if (profile.portForwards.isEmpty()) {
                        Text(
                            text = "No saved local tunnels. Add one to reach remote web dashboards via 127.0.0.1.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        profile.portForwards.forEach { rule ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = rule.name,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "127.0.0.1:${rule.localPort} → ${rule.remoteHost}:${rule.remotePort}${if (rule.autoStart) " • auto" else ""}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            onUpdateProfile { p ->
                                                p.copy(portForwards = p.portForwards.filter { it.id != rule.id })
                                            }
                                        },
                                        enabled = !isConnecting,
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Delete,
                                            contentDescription = "Remove tunnel",
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Status / Error Banners
            if (!uiState.errorMessage.isNullOrBlank()) {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Warning,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = uiState.errorMessage,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            } else if (!uiState.statusMessage.isNullOrBlank()) {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = uiState.statusMessage,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    // Delete Confirmation Dialog for Editor Screen
    if (showDeleteConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirmDialog = false },
            icon = {
                Icon(
                    imageVector = Icons.Outlined.Delete,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(28.dp)
                )
            },
            title = {
                Text(text = "Delete Connection?")
            },
            text = {
                Text(
                    text = "Are you sure you want to delete \"${profile.label.ifBlank { "Host ${profile.id + 1}" }}\"? This cannot be undone."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirmDialog = false
                        onDeleteProfile(profile.id)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirmDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showAddTunnelDialog) {
        AddPortForwardDialog(
            showSaveToProfileOption = false,
            onDismiss = { showAddTunnelDialog = false },
            onAdd = { rule, _ ->
                showAddTunnelDialog = false
                onUpdateProfile { it.copy(portForwards = it.portForwards + rule) }
            }
        )
    }

    if (showSaveKeyToVaultDialog) {
        var keyName by remember { mutableStateOf(profile.label.ifBlank { "My SSH Key" }) }
        AlertDialog(
            onDismissRequest = { showSaveKeyToVaultDialog = false },
            title = { Text("Save Key to Vault") },
            text = {
                MaterialYouPillTextField(
                    value = keyName,
                    onValueChange = { keyName = it },
                    label = "Key Name",
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showSaveKeyToVaultDialog = false
                        onSaveInlineKeyToVault(keyName, profile.privateKey, profile.passphrase)
                    },
                    enabled = keyName.trim().isNotEmpty()
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSaveKeyToVaultDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

/**
 * Green pop-up dialogue / floating confirmation pill shown when a profile is saved.
 * Features a high-contrast Material green container, subtle border, drop shadow,
 * check icon, bold title, message, and tap-to-dismiss support.
 */
@Composable
private fun SaveSuccessPopUp(
    message: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = Color(0xFF1E4620), // Rich forest emerald green
        contentColor = Color.White,
        tonalElevation = 6.dp,
        shadowElevation = 10.dp,
        border = BorderStroke(1.5.dp, Color(0xFF4CAF50)),
        modifier = modifier
            .fillMaxWidth()
            .clickable { onDismiss() }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color(0xFF2E7D32),
                modifier = Modifier.size(36.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = "Success",
                        tint = Color(0xFF81C784),
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Saved Successfully",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFA5D6A7),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(28.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Clear,
                    contentDescription = "Dismiss",
                    tint = Color(0xFFA5D6A7),
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

/**
 * Reusable Material You Pill-styled TextField matching Android 14/15 system settings inputs.
 * Uses continuous 20dp rounding with a soft tonal surfaceContainerHighest fill and transparent indicator lines.
 */
@Composable
private fun MaterialYouPillTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String? = null,
    isMonospace: Boolean = false,
    isPassword: Boolean = false,
    passwordVisible: Boolean = false,
    onTogglePasswordVisibility: (() -> Unit)? = null,
    isError: Boolean = false,
    supportingText: String? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    enabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    TextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        placeholder = placeholder?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        supportingText = supportingText?.let { { Text(it) } },
        isError = isError,
        singleLine = true,
        enabled = enabled,
        shape = RoundedCornerShape(20.dp),
        textStyle = if (isMonospace) {
            LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace)
        } else {
            LocalTextStyle.current
        },
        visualTransformation = if (isPassword && !passwordVisible) {
            PasswordVisualTransformation()
        } else {
            VisualTransformation.None
        },
        trailingIcon = if (isPassword && onTogglePasswordVisibility != null) {
            {
                IconButton(onClick = onTogglePasswordVisibility, enabled = enabled) {
                    Icon(
                        imageVector = if (passwordVisible) AppIcons.VisibilityOff else AppIcons.Visibility,
                        contentDescription = if (passwordVisible) "Hide password" else "Show password"
                    )
                }
            }
        } else null,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        colors = TextFieldDefaults.colors(
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
            errorIndicatorColor = Color.Transparent,
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f),
            errorContainerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
            focusedTextColor = MaterialTheme.colorScheme.onSurface,
            unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
            focusedLabelColor = MaterialTheme.colorScheme.primary,
            unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant
        ),
        modifier = modifier
    )
}

@Composable
private fun AppUpdateDialog(
    appUpdate: AppUpdateUiState,
    connectedTabCount: Int,
    onDismiss: () -> Unit,
    onSaveConfig: (repo: String, newToken: String?, autoCheck: Boolean) -> Unit,
    onClearToken: () -> Unit,
    onSetAutoCheck: (Boolean) -> Unit,
    onCheckForUpdate: () -> Unit,
    onDownloadUpdate: () -> Unit,
    onCancelDownload: () -> Unit,
    onSetError: (String) -> Unit
) {
    val context = LocalContext.current
    var repoInput by remember(appUpdate.githubRepo) { mutableStateOf(appUpdate.githubRepo) }
    var tokenInput by remember { mutableStateOf("") }
    var tokenVisible by remember { mutableStateOf(false) }
    var showConfig by remember(appUpdate.hasToken) { mutableStateOf(!appUpdate.hasToken) }

    LaunchedEffect(appUpdate.hasToken) {
        if (!appUpdate.hasToken) {
            showConfig = true
        }
    }

    val launchInstaller: (File) -> Unit = { apkFile ->
        runCatching {
            val intent = AppUpdater.createInstallApkIntent(context, apkFile)
            context.startActivity(intent)
        }.onFailure { error ->
            onSetError("Unable to launch installer: ${error.message}")
        }
    }

    val unknownSourcesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        val apkFile = appUpdate.downloadedApkPath?.let { File(it) }
        if (context.packageManager.canRequestPackageInstalls() && apkFile != null && apkFile.isFile) {
            launchInstaller(apkFile)
        } else if (!context.packageManager.canRequestPackageInstalls()) {
            onSetError("Allow \"Install unknown apps\" for PiSSH to install updates.")
        }
    }

    val triggerInstall = {
        val apkFile = appUpdate.downloadedApkPath?.let { File(it) }
        if (apkFile == null || !apkFile.isFile) {
            onSetError("Downloaded APK file is missing. Please download the update again.")
        } else if (!context.packageManager.canRequestPackageInstalls()) {
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            )
            unknownSourcesLauncher.launch(settingsIntent)
        } else {
            launchInstaller(apkFile)
        }
    }

    val isDownloading = appUpdate.phase == UpdatePhase.DOWNLOADING
    val isChecking = appUpdate.phase == UpdatePhase.CHECKING
    val release = appUpdate.availableRelease

    AlertDialog(
        onDismissRequest = {
            if (!isDownloading) onDismiss()
        },
        icon = {
            Icon(
                imageVector = AppIcons.Download,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp)
            )
        },
        title = {
            Text(text = "App Updates")
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Installed: v${appUpdate.currentVersion.ifBlank { "unknown" }}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (appUpdate.hasToken) {
                        TextButton(
                            onClick = { showConfig = !showConfig },
                            enabled = !isDownloading,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = if (showConfig) "Hide Config" else "Configure",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }

                // Release / progress status section
                when (appUpdate.phase) {
                    UpdatePhase.CHECKING -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(vertical = 4.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp
                            )
                            Text(
                                text = "Checking GitHub Releases...",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                    UpdatePhase.UP_TO_DATE -> {
                        Card(
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.secondaryContainer
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "You're up to date (v${appUpdate.currentVersion})",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            }
                        }
                    }
                    UpdatePhase.UPDATE_AVAILABLE -> {
                        if (release != null) {
                            Card(
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "${release.releaseName} (${release.tagName})",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = buildString {
                                            append(release.assetName)
                                            if (release.assetSizeBytes > 0L) {
                                                append(" • ")
                                                append(formatByteSize(release.assetSizeBytes))
                                            }
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (release.releaseNotes.isNotBlank()) {
                                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(120.dp)
                                                .verticalScroll(rememberScrollState())
                                        ) {
                                            Text(
                                                text = release.releaseNotes,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                    }
                                }
                            }
                            if (connectedTabCount > 0) {
                                ActiveSessionsInstallWarning()
                            }
                        }
                    }
                    UpdatePhase.DOWNLOADING -> {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Downloading ${release?.tagName ?: "update"}...",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            val total = appUpdate.totalBytes
                            val downloaded = appUpdate.downloadedBytes
                            if (total > 0L) {
                                LinearProgressIndicator(
                                    progress = { (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Text(
                                    text = "${formatByteSize(downloaded)} / ${formatByteSize(total)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                Text(
                                    text = "${formatByteSize(downloaded)} downloaded",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    UpdatePhase.READY_TO_INSTALL -> {
                        Card(
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "${release?.tagName ?: "Update"} downloaded and ready to install.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                        if (connectedTabCount > 0) {
                            ActiveSessionsInstallWarning()
                        }
                    }
                    UpdatePhase.ERROR, UpdatePhase.IDLE -> Unit
                }

                // Error / Status Banner inside dialog
                if (!appUpdate.errorMessage.isNullOrBlank()) {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = appUpdate.errorMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                } else if (
                    !appUpdate.statusMessage.isNullOrBlank() &&
                    appUpdate.phase != UpdatePhase.UP_TO_DATE &&
                    appUpdate.phase != UpdatePhase.READY_TO_INSTALL
                ) {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = appUpdate.statusMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                // GitHub private repo configuration
                if (showConfig) {
                    HorizontalDivider()
                    Text(
                        text = "GitHub Repository",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Use a fine-grained GitHub Personal Access Token with read-only Contents access for your private repo. It is encrypted with Android Keystore.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    MaterialYouPillTextField(
                        value = repoInput,
                        onValueChange = { repoInput = it },
                        label = "Repository (owner/repo)",
                        placeholder = DEFAULT_GITHUB_REPO,
                        isMonospace = true,
                        enabled = !isDownloading,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            autoCorrect = false,
                            imeAction = ImeAction.Next
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    MaterialYouPillTextField(
                        value = tokenInput,
                        onValueChange = { tokenInput = it },
                        label = "GitHub Token (PAT)",
                        placeholder = if (appUpdate.hasToken) "Enter new token to replace" else "github_pat_...",
                        isMonospace = true,
                        isPassword = true,
                        passwordVisible = tokenVisible,
                        onTogglePasswordVisibility = { tokenVisible = !tokenVisible },
                        enabled = !isDownloading,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            autoCorrect = false,
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Check on launch",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Switch(
                            checked = appUpdate.autoCheckEnabled,
                            onCheckedChange = onSetAutoCheck,
                            enabled = !isDownloading
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = {
                                val candidateRepo = repoInput.trim().ifBlank { DEFAULT_GITHUB_REPO }
                                onSaveConfig(candidateRepo, tokenInput.ifBlank { null }, appUpdate.autoCheckEnabled)
                                if (isValidGithubRepo(candidateRepo)) {
                                    tokenInput = ""
                                    tokenVisible = false
                                    showConfig = false
                                }
                            },
                            enabled = !isDownloading,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Save")
                        }
                        if (appUpdate.hasToken) {
                            OutlinedButton(
                                onClick = {
                                    tokenInput = ""
                                    tokenVisible = false
                                    onClearToken()
                                },
                                enabled = !isDownloading
                            ) {
                                Text(
                                    text = "Remove Token",
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            when (appUpdate.phase) {
                UpdatePhase.DOWNLOADING -> {
                    Button(
                        onClick = onCancelDownload,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        )
                    ) {
                        Text("Cancel Download")
                    }
                }
                UpdatePhase.READY_TO_INSTALL -> {
                    Button(onClick = triggerInstall) {
                        Text("Install")
                    }
                }
                UpdatePhase.UPDATE_AVAILABLE -> {
                    Button(onClick = onDownloadUpdate) {
                        Text("Download")
                    }
                }
                UpdatePhase.CHECKING -> {
                    Button(onClick = {}, enabled = false) {
                        Text("Checking...")
                    }
                }
                UpdatePhase.IDLE, UpdatePhase.UP_TO_DATE, UpdatePhase.ERROR -> {
                    Button(
                        onClick = onCheckForUpdate,
                        enabled = appUpdate.hasToken && !isChecking
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Check for Updates")
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        }
    )
}

@Composable
private fun ActiveSessionsInstallWarning() {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = "Installing will restart PiSSH and close active SSH sessions.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
        }
    }
}
