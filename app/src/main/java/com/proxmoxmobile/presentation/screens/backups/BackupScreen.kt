package com.proxmoxmobile.presentation.screens.backups

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.proxmoxmobile.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel as composeViewModel
import androidx.navigation.NavController
import com.proxmoxmobile.data.backup.BackupArchiveType
import com.proxmoxmobile.data.backup.BackupArchiveValidation
import com.proxmoxmobile.data.backup.BackupEntry
import com.proxmoxmobile.data.backup.BackupRepository
import com.proxmoxmobile.data.backup.ProxmoxBackupApi
import com.proxmoxmobile.data.backup.validateBackupArchive
import com.proxmoxmobile.data.model.Backup
import com.proxmoxmobile.data.model.BackupCreateRequest
import com.proxmoxmobile.data.resource.ProxmoxResourceIndexApi
import com.proxmoxmobile.data.resource.ResourceIndexRepository
import com.proxmoxmobile.data.storage.ProxmoxStorageApi
import com.proxmoxmobile.data.storage.StorageRepository
import com.proxmoxmobile.presentation.viewmodel.MainViewModel
import com.proxmoxmobile.presentation.navigation.taskDetailRouteForNotice
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import java.text.SimpleDateFormat
import java.util.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupScreen(
    navController: NavController,
    viewModel: MainViewModel,
    nodeName: String,
    repositoryOverride: BackupRepository? = null
) {
    val noNodesMessage = stringResource(R.string.backup_error_no_nodes)
    val noneLabel = stringResource(R.string.backup_none)
    val resourceIndexUnavailableMessage = stringResource(R.string.backup_resource_index_unavailable)
    val restoreStorageUnavailableMessage = stringResource(R.string.backup_restore_storage_unavailable)
    val createVmidInvalidMessage = stringResource(R.string.backup_create_vmid_invalid)
    val createStorageRequiredMessage = stringResource(R.string.backup_create_storage_required)
    val restoreVmidInvalidMessage = stringResource(R.string.backup_restore_vmid_invalid)
    val createReviewTitle = stringResource(R.string.backup_create_review_title)
    val createReviewMessage = stringResource(R.string.backup_create_review_message)
    val restoreReviewTitle = stringResource(R.string.backup_restore_review_title)
    val restoreReviewMessage = stringResource(R.string.backup_restore_review_message)
    val deleteReviewTitle = stringResource(R.string.backup_delete_review_title)
    val deleteReviewMessage = stringResource(R.string.backup_delete_review_message)
    val viewTaskLabel = stringResource(R.string.backup_view_task)
    val backupRepository = remember(viewModel) {
        BackupRepository(ProxmoxBackupApi { viewModel.getApiService() })
    }
    val resourceIndexRepository = remember(viewModel) {
        ResourceIndexRepository(ProxmoxResourceIndexApi { viewModel.getApiService() })
    }
    val storageRepository = remember(viewModel) {
        StorageRepository(ProxmoxStorageApi { viewModel.getApiService() })
    }
    val activeBackupRepository = repositoryOverride ?: backupRepository
    val backupListViewModel: BackupListViewModel = composeViewModel(
        key = "backup-list-$nodeName",
        factory = remember(nodeName, activeBackupRepository, noNodesMessage) {
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    if (modelClass.isAssignableFrom(BackupListViewModel::class.java)) {
                        return BackupListViewModel(
                            nodeName = nodeName,
                            repository = activeBackupRepository,
                            noNodesMessage = noNodesMessage,
                            taskTracker = viewModel.taskTracker,
                            resourceIndexRepository = resourceIndexRepository,
                            storageRepository = storageRepository,
                            resourceIndexUnavailableMessage = resourceIndexUnavailableMessage,
                            restoreStorageUnavailableMessage = restoreStorageUnavailableMessage
                        ) as T
                    }
                    throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
                }
            }
        }
    )
    val uiState by backupListViewModel.uiState.collectAsState()
    var storageMenuExpanded by remember { mutableStateOf(false) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var restoreEntry by remember { mutableStateOf<BackupEntry?>(null) }
    var createVmidInput by remember { mutableStateOf("") }
    var createStorageInput by remember { mutableStateOf("") }
    var createNotesInput by remember { mutableStateOf("") }
    var createValidationError by remember { mutableStateOf<String?>(null) }
    var restoreVmidInput by remember { mutableStateOf("") }
    var restoreStorageInput by remember { mutableStateOf("") }
    var restoreNameInput by remember { mutableStateOf("") }
    var restoreStorageMenuExpanded by remember { mutableStateOf(false) }
    var restoreValidationError by remember { mutableStateOf<String?>(null) }

    fun openCreateDialog() {
        createVmidInput = ""
        createStorageInput = uiState.backupStorages.firstOrNull()?.storage.orEmpty()
        createNotesInput = ""
        createValidationError = null
        showCreateDialog = true
    }

    fun openRestoreDialog(entry: BackupEntry) {
        val archive = validateBackupArchive(
            entry.backup,
            expectedStorageName = entry.storageName
        ) as? BackupArchiveValidation.Valid ?: return
        restoreEntry = entry
        restoreVmidInput = ""
        restoreStorageInput = backupListViewModel.restoreTargetStorages(archive.archive.type)
            .firstOrNull()?.storage.orEmpty()
        restoreNameInput = ""
        restoreStorageMenuExpanded = false
        restoreValidationError = null
    }

    fun requestCreate() {
        val vmid = createVmidInput.trim().toIntOrNull()
        if (vmid == null || vmid <= 0) {
            createValidationError = createVmidInvalidMessage
            return
        }
        if (createStorageInput.isBlank()) {
            createValidationError = createStorageRequiredMessage
            return
        }
        val request = BackupCreateRequest(
            vmid = vmid.toString(),
            storage = createStorageInput,
            compress = "zstd",
            mode = "snapshot",
            notesTemplate = createNotesInput.trim().takeIf { it.isNotBlank() }
        )
        showCreateDialog = false
        viewModel.showConfirmationDialog(
            MainViewModel.ConfirmationDialog(
                title = createReviewTitle,
                message = String.format(
                    Locale.getDefault(),
                    createReviewMessage,
                    nodeName,
                    vmid,
                    createStorageInput,
                    createNotesInput.trim().ifBlank { noneLabel }
                ),
                onConfirm = {
                    viewModel.hideConfirmationDialog()
                    backupListViewModel.createBackup(request)
                },
                onDismiss = { viewModel.hideConfirmationDialog() }
            )
        )
    }

    fun requestRestore() {
        val entry = restoreEntry ?: return
        val vmid = restoreVmidInput.trim().toIntOrNull()
        if (vmid == null || vmid <= 0) {
            restoreValidationError = restoreVmidInvalidMessage
            return
        }
        val validation = backupListViewModel.validateRestore(entry, vmid, restoreStorageInput)
        if (validation !is BackupRestoreValidation.Valid) {
            restoreValidationError = (validation as BackupRestoreValidation.Invalid).message
            return
        }
        restoreEntry = null
        viewModel.showConfirmationDialog(
            MainViewModel.ConfirmationDialog(
                title = restoreReviewTitle,
                message = String.format(
                    Locale.getDefault(),
                    restoreReviewMessage,
                    nodeName,
                    "${validation.archive.identity.storage}:${validation.archive.identity.volume}",
                    vmid,
                    validation.targetStorage.storage,
                    restoreNameInput.trim().ifBlank { noneLabel }
                ),
                onConfirm = {
                    viewModel.hideConfirmationDialog()
                    when (validation.archive.type) {
                        BackupArchiveType.Qemu -> backupListViewModel.restoreQemu(
                            entry = entry,
                            vmid = vmid,
                            targetStorageName = validation.targetStorage.storage,
                            name = restoreNameInput
                        )
                        BackupArchiveType.Lxc -> backupListViewModel.restoreLxc(
                            entry = entry,
                            vmid = vmid,
                            targetStorageName = validation.targetStorage.storage,
                            hostname = restoreNameInput
                        )
                    }
                },
                onDismiss = { viewModel.hideConfirmationDialog() }
            )
        )
    }

    fun showDeleteReview(entry: BackupEntry) {
        if (entry.backup.protectedContent) return
        viewModel.showConfirmationDialog(
            MainViewModel.ConfirmationDialog(
                title = deleteReviewTitle,
                message = String.format(
                    Locale.getDefault(),
                    deleteReviewMessage,
                    nodeName,
                    entry.backup.volid
                ),
                onConfirm = {
                    viewModel.hideConfirmationDialog()
                    backupListViewModel.deleteBackup(entry)
                },
                onDismiss = { viewModel.hideConfirmationDialog() }
            )
        )
    }

    LaunchedEffect(backupListViewModel) {
        backupListViewModel.loadBackups()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(R.string.backup_management_title),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = { navController.navigateUp() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.backup_back))
                    }
                },
                actions = {
                    uiState.selectedNodeName?.let { selectedNode ->
                        Text(
                            text = stringResource(R.string.backup_node_label, selectedNode),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1
                        )
                    }
                    IconButton(
                        onClick = { backupListViewModel.loadBackups(showLoading = false) },
                        enabled = !uiState.isLoading && !uiState.isRefreshing
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.backup_retry))
                    }
                    IconButton(
                        onClick = { openCreateDialog() },
                        enabled = !uiState.isLoading && !uiState.isRefreshing && uiState.mutationInProgress == null
                    ) {
                        Icon(Icons.Default.Add, contentDescription = stringResource(R.string.backup_create_backup))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                    actionIconContentColor = MaterialTheme.colorScheme.onSurface
                )
            )
        }
    ) { paddingValues ->
        when {
            uiState.isLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = stringResource(R.string.backup_loading),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            uiState.errorMessage != null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Default.Error,
                            contentDescription = null,
                            modifier = Modifier.size(64.dp),
                            tint = MaterialTheme.colorScheme.error
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = stringResource(R.string.backup_error),
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = uiState.errorMessage ?: "",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 32.dp)
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(
                            onClick = { backupListViewModel.loadBackups() }
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.backup_retry))
                        }
                    }
                }
            }
            uiState.visibleBackupEntries.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Default.Backup,
                            contentDescription = null,
                            modifier = Modifier.size(64.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = stringResource(R.string.backup_none_found_title),
                            style = MaterialTheme.typography.headlineMedium
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.backup_none_available_message),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        BackupStorageFilter(
                            uiState = uiState,
                            expanded = storageMenuExpanded,
                            onExpandedChange = { storageMenuExpanded = it },
                            onStorageSelected = backupListViewModel::selectStorage
                        )
                        BackupStorageWarning(uiState = uiState)
                        BackupRestoreAvailabilityWarning(uiState = uiState)
                        BackupActionNoticeCard(
                            uiState = uiState,
                            onViewTask = { taskRoute -> navController.navigate(taskRoute) },
                            viewTaskLabel = viewTaskLabel
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(
                            onClick = { openCreateDialog() },
                            enabled = uiState.mutationInProgress == null
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.backup_create_first))
                        }
                    }
                }
            }
            else -> {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        BackupStorageFilter(
                            uiState = uiState,
                            expanded = storageMenuExpanded,
                            onExpandedChange = { storageMenuExpanded = it },
                            onStorageSelected = backupListViewModel::selectStorage
                        )
                        BackupStorageWarning(uiState = uiState)
                        BackupRestoreAvailabilityWarning(uiState = uiState)
                        BackupActionNoticeCard(
                            uiState = uiState,
                            onViewTask = { taskRoute -> navController.navigate(taskRoute) },
                            viewTaskLabel = viewTaskLabel
                        )
                    }

                    item {
                        Text(
                            text = stringResource(R.string.backup_list_header, uiState.visibleBackupEntries.size),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                    }

                    items(uiState.visibleBackupEntries) { entry ->
                        BackupCard(
                            backup = entry.backup,
                            enabled = uiState.mutationInProgress == null,
                            onRestore = { openRestoreDialog(entry) },
                            onDelete = { showDeleteReview(entry) }
                        )
                        }
                }
            }
        }

        if (showCreateDialog) {
            AlertDialog(
                onDismissRequest = { showCreateDialog = false },
                title = { Text(stringResource(R.string.backup_create_title)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = createVmidInput,
                            onValueChange = { createVmidInput = it },
                            label = { Text(stringResource(R.string.backup_create_vmid)) },
                            singleLine = true
                        )
                        Box {
                            OutlinedButton(
                                onClick = { storageMenuExpanded = true },
                                enabled = uiState.backupStorages.isNotEmpty()
                            ) {
                                Text(
                                    stringResource(
                                        R.string.backup_create_storage,
                                        createStorageInput.ifBlank { stringResource(R.string.backup_none) }
                                    )
                                )
                                Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                            }
                            DropdownMenu(
                                expanded = storageMenuExpanded,
                                onDismissRequest = { storageMenuExpanded = false }
                            ) {
                                uiState.backupStorages.forEach { storage ->
                                    DropdownMenuItem(
                                        text = { Text(storage.storage) },
                                        onClick = {
                                            createStorageInput = storage.storage
                                            storageMenuExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                        Text(
                            text = stringResource(R.string.backup_create_defaults),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedTextField(
                            value = createNotesInput,
                            onValueChange = { createNotesInput = it },
                            label = { Text(stringResource(R.string.backup_create_notes)) },
                            singleLine = true
                        )
                        createValidationError?.let { error ->
                            Text(error, color = MaterialTheme.colorScheme.error)
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = { requestCreate() },
                        enabled = uiState.mutationInProgress == null
                    ) {
                        Text(stringResource(R.string.backup_create_submit))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showCreateDialog = false }) {
                        Text(stringResource(R.string.dialog_cancel))
                    }
                }
            )
        }

        restoreEntry?.let { entry ->
            val archive = (validateBackupArchive(
                entry.backup,
                expectedStorageName = entry.storageName
            ) as? BackupArchiveValidation.Valid)?.archive
            if (archive != null) {
                val restoreStorages = backupListViewModel.restoreTargetStorages(archive.type)
                AlertDialog(
                    onDismissRequest = { restoreEntry = null },
                    title = {
                        Text(
                            stringResource(
                                R.string.backup_restore_title,
                                if (archive.type == BackupArchiveType.Qemu) "QEMU" else "LXC"
                            )
                        )
                    },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = entry.backup.volid,
                                style = MaterialTheme.typography.bodySmall
                            )
                            OutlinedTextField(
                                value = restoreVmidInput,
                                onValueChange = { restoreVmidInput = it },
                                label = { Text(stringResource(R.string.backup_restore_vmid)) },
                                singleLine = true
                            )
                            Box {
                                OutlinedButton(
                                    onClick = { restoreStorageMenuExpanded = true },
                                    enabled = restoreStorages.isNotEmpty()
                                ) {
                                    Text(
                                        stringResource(
                                            R.string.backup_restore_storage,
                                            restoreStorageInput.ifBlank { stringResource(R.string.backup_none) }
                                        )
                                    )
                                    Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                                }
                                DropdownMenu(
                                    expanded = restoreStorageMenuExpanded,
                                    onDismissRequest = { restoreStorageMenuExpanded = false }
                                ) {
                                    restoreStorages.forEach { storage ->
                                        DropdownMenuItem(
                                            text = { Text(storage.storage) },
                                            onClick = {
                                                restoreStorageInput = storage.storage
                                                restoreStorageMenuExpanded = false
                                            }
                                        )
                                    }
                                }
                            }
                            OutlinedTextField(
                                value = restoreNameInput,
                                onValueChange = { restoreNameInput = it },
                                label = {
                                    Text(
                                        if (archive.type == BackupArchiveType.Qemu) {
                                            stringResource(R.string.backup_restore_name)
                                        } else {
                                            stringResource(R.string.backup_restore_hostname)
                                        }
                                    )
                                },
                                singleLine = true
                            )
                            if (restoreStorages.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.backup_restore_no_storage),
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                            restoreValidationError?.let { error ->
                                Text(error, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(
                            onClick = { requestRestore() },
                            enabled = uiState.mutationInProgress == null
                        ) {
                            Text(stringResource(R.string.backup_restore_submit))
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { restoreEntry = null }) {
                            Text(stringResource(R.string.dialog_cancel))
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun BackupStorageFilter(
    uiState: BackupListUiState,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onStorageSelected: (String?) -> Unit
) {
    if (uiState.backupStorages.isEmpty()) return

    val selectedStorage = uiState.selectedStorageName
        ?: stringResource(R.string.backup_storage_all)

    Box {
        OutlinedButton(
            onClick = { onExpandedChange(true) },
            enabled = uiState.backupStorages.isNotEmpty()
        ) {
            Text(
                text = stringResource(R.string.backup_storage_label, selectedStorage),
                maxLines = 1
            )
            Icon(Icons.Default.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { onExpandedChange(false) }
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.backup_storage_all)) },
                onClick = {
                    onExpandedChange(false)
                    onStorageSelected(null)
                }
            )
            uiState.backupStorages.forEach { storage ->
                DropdownMenuItem(
                    text = { Text(storage.storage) },
                    onClick = {
                        onExpandedChange(false)
                        onStorageSelected(storage.storage)
                    }
                )
            }
        }
    }
}

@Composable
private fun BackupStorageWarning(uiState: BackupListUiState) {
    if (uiState.storageErrors.isEmpty()) return

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer
        )
    ) {
        Text(
            text = stringResource(
                R.string.backup_storage_partial_error,
                uiState.storageErrors.joinToString { it.storageName }
            ),
            modifier = Modifier.padding(12.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onErrorContainer
        )
    }
}

@Composable
private fun BackupRestoreAvailabilityWarning(uiState: BackupListUiState) {
    val warning = uiState.resourceIndexErrorMessage ?: uiState.targetStorageErrorMessage
    if (warning == null && uiState.targetStorages.isNotEmpty()) return

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer
        )
    ) {
        Text(
            text = warning ?: stringResource(R.string.backup_restore_no_storage),
            modifier = Modifier.padding(12.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onErrorContainer
        )
    }
}

@Composable
private fun BackupActionNoticeCard(
    uiState: BackupListUiState,
    onViewTask: (String) -> Unit,
    viewTaskLabel: String
) {
    val notice = uiState.pendingActionNotice
    if (notice == null && uiState.actionErrorMessage == null) return
    val actionName = notice?.let {
        when (it.action) {
            com.proxmoxmobile.data.backup.BackupMutation.Create -> stringResource(R.string.backup_create_backup)
            com.proxmoxmobile.data.backup.BackupMutation.Delete -> stringResource(R.string.backup_delete)
            com.proxmoxmobile.data.backup.BackupMutation.RestoreQemu,
            com.proxmoxmobile.data.backup.BackupMutation.RestoreLxc -> stringResource(R.string.backup_restore)
        }
    }
    val message = if (notice != null) {
        notice.errorMessage?.let {
            stringResource(R.string.backup_action_failed, it)
        } ?: stringResource(
            R.string.backup_action_submitted,
            actionName.orEmpty(),
            notice.taskId ?: stringResource(R.string.backup_task_not_returned)
        )
    } else {
        stringResource(R.string.backup_action_failed, uiState.actionErrorMessage.orEmpty())
    }
    val taskRoute = taskDetailRouteForNotice(uiState.selectedNodeName, notice?.taskId)

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (notice?.errorMessage == null && uiState.actionErrorMessage == null) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.errorContainer
            }
        )
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(text = message, style = MaterialTheme.typography.bodySmall)
            if (taskRoute != null) {
                TextButton(onClick = { onViewTask(taskRoute) }) {
                    Text(viewTaskLabel)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupCard(
    backup: Backup,
    enabled: Boolean = true,
    onRestore: () -> Unit = {},
    onDelete: () -> Unit = {}
) {
    val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
    val sizeInMB = backup.size / (1024 * 1024)

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        ),
        elevation = CardDefaults.cardElevation(
            defaultElevation = 2.dp
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp)
        ) {
            // Header row with backup name and format
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = backup.volid,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = backup.content,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Format indicator
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .background(
                                color = when (backup.format.lowercase()) {
                                    "vma" -> Color.Blue
                                    "raw" -> Color.Green
                                    "qcow2" -> Color.Yellow
                                    else -> Color.Gray
                                },
                                shape = RoundedCornerShape(4.dp)
                            )
                    )
                    Text(
                        text = backup.format.uppercase(),
                        style = MaterialTheme.typography.bodySmall,
                        color = when (backup.format.lowercase()) {
                            "vma" -> Color.Blue
                            "raw" -> Color.Green
                            "qcow2" -> Color.Yellow
                            else -> Color.Gray
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Backup details
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.backup_size_label),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = stringResource(R.string.backup_size_mb, sizeInMB),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.backup_created_label),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = dateFormat.format(Date(backup.ctime * 1000)),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium
                    )
                }

                if (!backup.notes.isNullOrBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(R.string.backup_notes_label),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = backup.notes,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onRestore,
                    enabled = enabled && !backup.protectedContent,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)
                ) {
                    Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(2.dp))
                    Text(
                        text = stringResource(R.string.backup_restore),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                OutlinedButton(
                    onClick = onDelete,
                    enabled = enabled && !backup.protectedContent,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(2.dp))
                    Text(
                        text = stringResource(R.string.backup_delete),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
