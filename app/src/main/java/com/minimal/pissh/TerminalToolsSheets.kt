package com.minimal.pissh

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.UUID

private val SheetBg = Color(0xFF161B22)
private val SheetCardBg = Color(0xFF0D1117)
private val SheetCardAltBg = Color(0xFF21262D)
private val SheetDivider = Color(0xFF30363D)
private val SheetFg = Color(0xFFE6EDF3)
private val SheetMuted = Color(0xFF8B949E)
private val SheetAccent = Color(0xFF58A6FF)
private val SheetGreen = Color(0xFF3FB950)
private val SheetRed = Color(0xFFF85149)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SnippetsBottomSheet(
    snippets: List<CommandSnippet>,
    activeProfileId: Int?,
    activeProfileLabel: String,
    onDismiss: () -> Unit,
    onRunSnippet: (CommandSnippet) -> Unit,
    onSaveSnippet: (CommandSnippet) -> Unit,
    onDeleteSnippet: (String) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showAll by remember { mutableStateOf(false) }
    var editingSnippet by remember { mutableStateOf<CommandSnippet?>(null) }
    var showEditor by remember { mutableStateOf(false) }

    val filtered = remember(snippets, activeProfileId, showAll) {
        if (showAll || activeProfileId == null) {
            snippets
        } else {
            snippets.filter { it.profileId == null || it.profileId == activeProfileId }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SheetBg,
        contentColor = SheetFg
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.Code,
                        contentDescription = null,
                        tint = SheetAccent,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Command Snippets",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = SheetFg
                    )
                }
                FilledTonalButton(
                    onClick = {
                        editingSnippet = null
                        showEditor = true
                    },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.height(34.dp)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add", style = MaterialTheme.typography.labelMedium)
                }
            }

            if (activeProfileId != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !showAll,
                        onClick = { showAll = false },
                        label = { Text("This Host & Global", style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Color(0xFF1F6FEB).copy(alpha = 0.25f),
                            selectedLabelColor = SheetAccent,
                            labelColor = SheetMuted
                        )
                    )
                    FilterChip(
                        selected = showAll,
                        onClick = { showAll = true },
                        label = { Text("All (${snippets.size})", style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Color(0xFF1F6FEB).copy(alpha = 0.25f),
                            selectedLabelColor = SheetAccent,
                            labelColor = SheetMuted
                        )
                    )
                }
            }

            if (filtered.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = SheetCardBg,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No snippets yet. Tap Add to save frequently used commands.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SheetMuted,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(filtered, key = { it.id }) { snippet ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = SheetCardBg,
                            border = BorderStroke(1.dp, SheetDivider),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onRunSnippet(snippet)
                                    onDismiss()
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = snippet.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = SheetFg,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = if (snippet.autoExecute) {
                                                SheetGreen.copy(alpha = 0.16f)
                                            } else {
                                                SheetAccent.copy(alpha = 0.16f)
                                            }
                                        ) {
                                            Text(
                                                text = if (snippet.autoExecute) "Auto-run" else "Insert",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (snippet.autoExecute) SheetGreen else SheetAccent,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                            )
                                        }
                                        if (snippet.profileId != null) {
                                            Text(
                                                text = "Host",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = SheetMuted
                                            )
                                        }
                                    }
                                    Text(
                                        text = snippet.command,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = SheetMuted,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        onRunSnippet(snippet)
                                        onDismiss()
                                    },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.PlayArrow,
                                        contentDescription = "Run ${snippet.name}",
                                        tint = SheetGreen,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        editingSnippet = snippet
                                        showEditor = true
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Edit,
                                        contentDescription = "Edit ${snippet.name}",
                                        tint = SheetMuted,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { onDeleteSnippet(snippet.id) },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Delete,
                                        contentDescription = "Delete ${snippet.name}",
                                        tint = SheetRed.copy(alpha = 0.85f),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showEditor) {
        SnippetEditorDialog(
            initial = editingSnippet,
            activeProfileId = activeProfileId,
            activeProfileLabel = activeProfileLabel,
            onDismiss = { showEditor = false },
            onSave = { snippet ->
                onSaveSnippet(snippet)
                showEditor = false
            }
        )
    }
}

@Composable
private fun SnippetEditorDialog(
    initial: CommandSnippet?,
    activeProfileId: Int?,
    activeProfileLabel: String,
    onDismiss: () -> Unit,
    onSave: (CommandSnippet) -> Unit
) {
    var name by remember(initial?.id) { mutableStateOf(initial?.name.orEmpty()) }
    var command by remember(initial?.id) { mutableStateOf(initial?.command.orEmpty()) }
    var autoExecute by remember(initial?.id) { mutableStateOf(initial?.autoExecute ?: true) }
    var hostScoped by remember(initial?.id) { mutableStateOf(initial?.profileId != null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "New Snippet" else "Edit Snippet") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    placeholder = { Text("e.g. Docker Logs") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = command,
                    onValueChange = { command = it },
                    label = { Text("Command") },
                    placeholder = { Text("docker compose logs -f") },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    minLines = 2,
                    maxLines = 4,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrect = false
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Auto-execute (press Enter)", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = autoExecute, onCheckedChange = { autoExecute = it })
                }
                if (activeProfileId != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { hostScoped = !hostScoped },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = hostScoped, onCheckedChange = { hostScoped = it })
                        Text(
                            text = "Only for $activeProfileLabel",
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmedName = name.trim()
                    if (trimmedName.isNotEmpty() && command.isNotEmpty()) {
                        val scopedId = if (hostScoped && activeProfileId != null) {
                            initial?.profileId ?: activeProfileId
                        } else {
                            null
                        }
                        onSave(
                            CommandSnippet(
                                id = initial?.id ?: UUID.randomUUID().toString(),
                                name = trimmedName,
                                command = command,
                                autoExecute = autoExecute,
                                profileId = scopedId
                            )
                        )
                    }
                },
                enabled = name.trim().isNotEmpty() && command.isNotEmpty()
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SftpBrowserBottomSheet(
    sftp: SftpUiState,
    onDismiss: () -> Unit,
    onNavigateTo: (String) -> Unit,
    onNavigateUp: () -> Unit,
    onRefresh: () -> Unit,
    onToggleShowHidden: () -> Unit,
    onCreateDirectory: (String) -> Unit,
    onDeleteEntry: (SftpFileEntry) -> Unit,
    onDownloadFile: (SftpFileEntry, Uri) -> Unit,
    onUploadFile: (Uri, String, Long) -> Unit,
    onCancelTransfer: () -> Unit,
    onInsertPath: (String) -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var selectedFile by remember { mutableStateOf<SftpFileEntry?>(null) }
    var pendingDelete by remember { mutableStateOf<SftpFileEntry?>(null) }
    var pendingDownloadEntry by remember { mutableStateOf<SftpFileEntry?>(null) }

    val uploadLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val (displayName, sizeBytes) = queryDocumentMetadata(context, uri)
            onUploadFile(uri, displayName, sizeBytes)
        }
    }

    val downloadLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { destUri: Uri? ->
        val entry = pendingDownloadEntry
        pendingDownloadEntry = null
        if (destUri != null && entry != null) {
            onDownloadFile(entry, destUri)
        }
    }

    val visibleEntries = remember(sftp.entries, sftp.showHidden) {
        if (sftp.showHidden) sftp.entries else sftp.entries.filter { !it.name.startsWith(".") }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SheetBg,
        contentColor = SheetFg
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Header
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
                        imageVector = AppIcons.Folder,
                        contentDescription = null,
                        tint = SheetAccent,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "SFTP Browser",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = SheetFg
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    IconButton(
                        onClick = { showNewFolderDialog = true },
                        enabled = !sftp.isTransferring && sftp.currentPath.isNotBlank(),
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.CreateNewFolder,
                            contentDescription = "New Folder",
                            tint = SheetFg,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = { uploadLauncher.launch(arrayOf("*/*")) },
                        enabled = !sftp.isTransferring && sftp.currentPath.isNotBlank(),
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.Upload,
                            contentDescription = "Upload File",
                            tint = SheetGreen,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = onRefresh,
                        enabled = !sftp.isLoading,
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Refresh",
                            tint = SheetFg,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // Path bar + controls
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = SheetCardBg,
                border = BorderStroke(1.dp, SheetDivider),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TextButton(
                        onClick = onNavigateUp,
                        enabled = sftp.currentPath.isNotBlank() && sftp.currentPath != "/",
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                        modifier = Modifier.height(28.dp)
                    ) {
                        Text("..", fontFamily = FontFamily.Monospace, color = SheetAccent)
                    }
                    Text(
                        text = sftp.currentPath.ifBlank { "/" },
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace,
                        color = SheetFg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = onToggleShowHidden,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                        modifier = Modifier.height(28.dp)
                    ) {
                        Text(
                            text = if (sftp.showHidden) "Hide .*" else "Show .*",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (sftp.showHidden) SheetAccent else SheetMuted
                        )
                    }
                }
            }

            // Transfer progress
            if (sftp.isTransferring) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFF1C2533),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = sftp.transferLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = SheetFg,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = onCancelTransfer,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.height(28.dp)
                            ) {
                                Text("Cancel", color = SheetRed, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        if (sftp.totalBytes > 0L) {
                            LinearProgressIndicator(
                                progress = { (sftp.transferredBytes.toFloat() / sftp.totalBytes.toFloat()).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth(),
                                color = SheetAccent
                            )
                            Text(
                                text = "${formatByteSize(sftp.transferredBytes)} / ${formatByteSize(sftp.totalBytes)}",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = SheetMuted
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                                color = SheetAccent
                            )
                            Text(
                                text = "${formatByteSize(sftp.transferredBytes)} transferred",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = SheetMuted
                            )
                        }
                    }
                }
            }

            if (!sftp.errorMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFF2D1619),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = sftp.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFFFB4AB),
                        modifier = Modifier.padding(10.dp)
                    )
                }
            } else if (!sftp.statusMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFF1A3A27),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = sftp.statusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = SheetGreen,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            if (sftp.isLoading) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(160.dp)
                ) {
                    CircularProgressIndicator(color = SheetAccent, modifier = Modifier.size(28.dp))
                }
            } else if (visibleEntries.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = SheetCardBg,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Directory is empty",
                        style = MaterialTheme.typography.bodySmall,
                        color = SheetMuted,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(visibleEntries, key = { it.fullPath }) { entry ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = SheetCardBg,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (entry.isDirectory) {
                                        onNavigateTo(entry.fullPath)
                                    } else {
                                        selectedFile = entry
                                    }
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = if (entry.isDirectory) AppIcons.Folder else AppIcons.InsertDriveFile,
                                    contentDescription = null,
                                    tint = if (entry.isDirectory) Color(0xFFD29922) else SheetMuted,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (entry.isSymlink) "${entry.name} →" else entry.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = SheetFg,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = buildString {
                                            if (entry.permissions.isNotBlank()) {
                                                append(entry.permissions)
                                                append(" • ")
                                            }
                                            append(if (entry.isDirectory) "Directory" else formatByteSize(entry.sizeBytes))
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = SheetMuted,
                                        maxLines = 1
                                    )
                                }
                                IconButton(
                                    onClick = { pendingDelete = entry },
                                    enabled = !sftp.isTransferring,
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Delete,
                                        contentDescription = "Delete ${entry.name}",
                                        tint = SheetMuted,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showNewFolderDialog) {
        var folderName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            title = { Text("Create Folder") },
            text = {
                OutlinedTextField(
                    value = folderName,
                    onValueChange = { folderName = it },
                    label = { Text("Folder name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showNewFolderDialog = false
                        onCreateDirectory(folderName)
                    },
                    enabled = folderName.trim().isNotEmpty()
                ) {
                    Text("Create")
                }
            },
            dismissButton = {
                TextButton(onClick = { showNewFolderDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    val fileActionsTarget = selectedFile
    if (fileActionsTarget != null) {
        AlertDialog(
            onDismissRequest = { selectedFile = null },
            title = {
                Text(
                    text = fileActionsTarget.name,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "${fileActionsTarget.fullPath}\n${formatByteSize(fileActionsTarget.sizeBytes)} • ${fileActionsTarget.permissions}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = {
                            selectedFile = null
                            pendingDownloadEntry = fileActionsTarget
                            downloadLauncher.launch(fileActionsTarget.name)
                        },
                        enabled = !sftp.isTransferring,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(AppIcons.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Download to Device")
                    }
                    OutlinedButton(
                        onClick = {
                            val clip = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            clip?.setPrimaryClip(ClipData.newPlainText("PiSSH Path", fileActionsTarget.fullPath))
                            Toast.makeText(context, "Copied path", Toast.LENGTH_SHORT).show()
                            selectedFile = null
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(AppIcons.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Copy Path")
                    }
                    OutlinedButton(
                        onClick = {
                            onInsertPath(fileActionsTarget.fullPath)
                            selectedFile = null
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(AppIcons.Terminal, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Insert Path in Terminal")
                    }
                    TextButton(
                        onClick = {
                            selectedFile = null
                            pendingDelete = fileActionsTarget
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Delete File", color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedFile = null }) {
                    Text("Close")
                }
            }
        )
    }

    val deleteTarget = pendingDelete
    if (deleteTarget != null) {
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete ${if (deleteTarget.isDirectory) "Folder" else "File"}?") },
            text = { Text("Permanently remove \"${deleteTarget.fullPath}\"?") },
            confirmButton = {
                Button(
                    onClick = {
                        pendingDelete = null
                        onDeleteEntry(deleteTarget)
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
                TextButton(onClick = { pendingDelete = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PortForwardsBottomSheet(
    forwards: List<ActivePortForward>,
    onDismiss: () -> Unit,
    onToggleForward: (String) -> Unit,
    onAddForward: (PortForwardRule, Boolean) -> Unit,
    onRemoveForward: (String) -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showAddDialog by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SheetBg,
        contentColor = SheetFg
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.SwapHoriz,
                        contentDescription = null,
                        tint = SheetAccent,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Port Forwarding (-L)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = SheetFg
                    )
                }
                FilledTonalButton(
                    onClick = { showAddDialog = true },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.height(34.dp)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add Tunnel", style = MaterialTheme.typography.labelMedium)
                }
            }

            if (forwards.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = SheetCardBg,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No local port forwards configured for this session. Forward a remote web UI (e.g. Pi-hole, Grafana, Home Assistant) to 127.0.0.1.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SheetMuted,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(forwards, key = { it.rule.id }) { pf ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = SheetCardBg,
                            border = BorderStroke(1.dp, SheetDivider),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .background(if (pf.isActive) SheetGreen else SheetMuted, CircleShape)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = pf.rule.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = SheetFg,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "127.0.0.1:${pf.boundLocalPort} → ${pf.rule.remoteHost}:${pf.rule.remotePort}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = SheetMuted
                                        )
                                    }
                                    Switch(
                                        checked = pf.isActive,
                                        onCheckedChange = { onToggleForward(pf.rule.id) }
                                    )
                                }
                                if (!pf.errorMessage.isNullOrBlank()) {
                                    Text(
                                        text = pf.errorMessage,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = SheetRed
                                    )
                                }
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    val url = "http://127.0.0.1:${pf.boundLocalPort}"
                                    FilledTonalButton(
                                        onClick = {
                                            runCatching {
                                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                            }.onFailure {
                                                Toast.makeText(context, "No browser found", Toast.LENGTH_SHORT).show()
                                            }
                                        },
                                        enabled = pf.isActive,
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        modifier = Modifier.height(30.dp)
                                    ) {
                                        Icon(AppIcons.OpenInNew, contentDescription = null, modifier = Modifier.size(14.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Open", style = MaterialTheme.typography.labelSmall)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            val clip = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                            clip?.setPrimaryClip(ClipData.newPlainText("PiSSH Tunnel URL", url))
                                            Toast.makeText(context, "Copied $url", Toast.LENGTH_SHORT).show()
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        modifier = Modifier.height(30.dp)
                                    ) {
                                        Text("Copy URL", style = MaterialTheme.typography.labelSmall, color = SheetFg)
                                    }
                                    Spacer(Modifier.weight(1f))
                                    IconButton(
                                        onClick = { onRemoveForward(pf.rule.id) },
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Delete,
                                            contentDescription = "Remove ${pf.rule.name}",
                                            tint = SheetRed.copy(alpha = 0.85f),
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        AddPortForwardDialog(
            showSaveToProfileOption = true,
            onDismiss = { showAddDialog = false },
            onAdd = { rule, saveToProfile ->
                showAddDialog = false
                onAddForward(rule, saveToProfile)
            }
        )
    }
}

@Composable
fun AddPortForwardDialog(
    showSaveToProfileOption: Boolean,
    onDismiss: () -> Unit,
    onAdd: (PortForwardRule, Boolean) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var localPortText by remember { mutableStateOf("8080") }
    var remoteHost by remember { mutableStateOf("127.0.0.1") }
    var remotePortText by remember { mutableStateOf("80") }
    var autoStart by remember { mutableStateOf(true) }
    var saveToProfile by remember { mutableStateOf(true) }

    val localPort = localPortText.toIntOrNull() ?: -1
    val remotePort = remotePortText.toIntOrNull() ?: -1
    val validationError = validatePortForwardRule(localPort, remoteHost, remotePort)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Local Tunnel (-L)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name (Optional)") },
                    placeholder = { Text("e.g. Pi-hole Web UI") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = localPortText,
                        onValueChange = { localPortText = it.filter(Char::isDigit).take(5) },
                        label = { Text("Local Port") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = remotePortText,
                        onValueChange = { remotePortText = it.filter(Char::isDigit).take(5) },
                        label = { Text("Remote Port") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = remoteHost,
                    onValueChange = { remoteHost = it },
                    label = { Text("Remote Host") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrect = false
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                if (validationError != null) {
                    Text(
                        text = validationError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                if (showSaveToProfileOption) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { saveToProfile = !saveToProfile },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = saveToProfile, onCheckedChange = { saveToProfile = it })
                        Text("Save to connection profile", style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { autoStart = !autoStart },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = autoStart, onCheckedChange = { autoStart = it })
                        Text("Start automatically on connect", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val label = name.trim().ifBlank { ":$localPort → $remotePort" }
                    onAdd(
                        PortForwardRule(
                            id = UUID.randomUUID().toString(),
                            name = label,
                            localPort = localPort,
                            remoteHost = remoteHost.trim(),
                            remotePort = remotePort,
                            autoStart = autoStart
                        ),
                        saveToProfile
                    )
                },
                enabled = validationError == null
            ) {
                Text("Add")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

private fun queryDocumentMetadata(context: Context, uri: Uri): Pair<String, Long> {
    var name = uri.lastPathSegment?.substringAfterLast('/') ?: "upload.bin"
    var size = 0L
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                    name = cursor.getString(nameIdx)
                }
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                    size = cursor.getLong(sizeIdx)
                }
            }
        }
    }
    return name to size
}
