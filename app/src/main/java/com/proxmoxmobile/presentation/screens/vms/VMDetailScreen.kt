package com.proxmoxmobile.presentation.screens.vms

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel as composeViewModel
import androidx.navigation.NavController
import com.proxmoxmobile.R
import com.proxmoxmobile.data.model.VmSnapshot
import com.proxmoxmobile.data.resource.ProxmoxResourceIndexApi
import com.proxmoxmobile.data.resource.ResourceIndexRepository
import com.proxmoxmobile.data.vm.VmConfigEntry
import com.proxmoxmobile.data.vm.VmRepository
import com.proxmoxmobile.data.vm.ProxmoxVmApi
import com.proxmoxmobile.data.vm.VmSnapshotAction
import com.proxmoxmobile.presentation.navigation.taskDetailRouteForNotice
import com.proxmoxmobile.presentation.navigation.Screen
import com.proxmoxmobile.presentation.viewmodel.MainViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VMDetailScreen(
    vmid: Int,
    nodeName: String,
    viewModel: MainViewModel,
    navController: NavController,
    repositoryOverride: VmRepository? = null,
    resourceIndexRepositoryOverride: ResourceIndexRepository? = null
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val snapshotCreateTitle = stringResource(R.string.vm_snapshot_create_title)
    val snapshotCreateNameLabel = stringResource(R.string.vm_snapshot_create_name)
    val snapshotCreateDescriptionLabel = stringResource(R.string.vm_snapshot_create_description)
    val snapshotCreateNameHint = stringResource(R.string.vm_snapshot_create_name_hint)
    val snapshotCreateButton = stringResource(R.string.vm_snapshot_create)
    val snapshotCreateReviewTemplate = stringResource(R.string.vm_snapshot_create_review_message)
    val snapshotDeleteTitle = stringResource(R.string.vm_snapshot_delete_title)
    val snapshotDeleteMessageTemplate = stringResource(R.string.vm_snapshot_delete_message)
    val snapshotRollbackTitle = stringResource(R.string.vm_snapshot_rollback_title)
    val snapshotRollbackMessageTemplate = stringResource(R.string.vm_snapshot_rollback_message)
    val snapshotNameRequiredMessage = stringResource(R.string.vm_snapshot_name_required)
    val snapshotCurrentMessage = stringResource(R.string.vm_snapshot_current_unavailable)
    val snapshotActionInProgressMessage = stringResource(R.string.vm_snapshot_action_in_progress)
    val snapshotDuplicateMessage = stringResource(R.string.vm_snapshot_duplicate)
    val snapshotCreateSuccessTemplate = stringResource(R.string.vm_snapshot_create_success)
    val snapshotDeleteSuccessTemplate = stringResource(R.string.vm_snapshot_delete_success)
    val snapshotRollbackSuccessTemplate = stringResource(R.string.vm_snapshot_rollback_success)
    val snapshotActionErrorTemplate = stringResource(R.string.vm_snapshot_action_error)
    val snapshotTaskIdTemplate = stringResource(R.string.vm_snapshot_task_id)
    val snapshotViewTaskLabel = stringResource(R.string.vm_view_task)
    val editTitle = stringResource(R.string.vm_edit_title)
    val editConfirmTitle = stringResource(R.string.vm_edit_confirm_title)
    val editConfirmTemplate = stringResource(R.string.vm_edit_confirm_message)
    val editSuccessMessage = stringResource(R.string.vm_edit_success)
    val editErrorTemplate = stringResource(R.string.vm_edit_error)
    val editFieldName = stringResource(R.string.vm_edit_field_name)
    val editFieldCores = stringResource(R.string.vm_edit_field_cores)
    val editFieldMemory = stringResource(R.string.vm_edit_field_memory)
    val editFieldTags = stringResource(R.string.vm_edit_field_tags)
    val migrateTitle = stringResource(R.string.vm_migrate_title)
    val migrateConfirmTitle = stringResource(R.string.vm_migrate_confirm_title)
    val migrateConfirmTemplate = stringResource(R.string.vm_migrate_confirm_message)
    val migrateSuccessTemplate = stringResource(R.string.vm_migrate_success)
    val migrateErrorTemplate = stringResource(R.string.vm_migrate_error)
    val migrateTaskTemplate = stringResource(R.string.vm_migrate_task_id)
    val onlineLabel = stringResource(R.string.vm_migrate_online)
    val migrateViewTaskLabel = stringResource(R.string.vm_view_task)
    val mutationTargetTemplate = stringResource(R.string.mutation_target_vm)
    val commonYes = stringResource(R.string.common_yes)
    val commonNo = stringResource(R.string.common_no)
    var showCreateSnapshotDialog by remember { mutableStateOf(false) }
    var snapshotNameInput by remember { mutableStateOf("") }
    var snapshotDescriptionInput by remember { mutableStateOf("") }
    val defaultVmRepository = remember(viewModel) {
        VmRepository(ProxmoxVmApi { viewModel.getApiService() })
    }
    val vmRepository = repositoryOverride ?: defaultVmRepository
    val defaultResourceIndexRepository = remember(viewModel) {
        ResourceIndexRepository(ProxmoxResourceIndexApi { viewModel.getApiService() })
    }
    val resourceIndexRepository = resourceIndexRepositoryOverride ?: defaultResourceIndexRepository
    val vmDetailViewModel: VmDetailViewModel = composeViewModel(
        key = "vm-detail-$nodeName-$vmid",
        factory = remember(vmid, nodeName, vmRepository, resourceIndexRepository) {
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    if (modelClass.isAssignableFrom(VmDetailViewModel::class.java)) {
                        return VmDetailViewModel(
                            vmid = vmid,
                            nodeName = nodeName,
                            repository = vmRepository,
                            taskTracker = viewModel.taskTracker,
                            snapshotNameRequiredMessage = snapshotNameRequiredMessage,
                            currentSnapshotUnavailableMessage = snapshotCurrentMessage,
                            duplicateSnapshotMessage = snapshotDuplicateMessage,
                            snapshotActionInProgressMessage = snapshotActionInProgressMessage,
                            resourceIndexRepository = resourceIndexRepository
                        ) as T
                    }
                    throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
                }
            }
        }
    )
    val uiState by vmDetailViewModel.uiState.collectAsState()
    val vm = uiState.virtualMachine
    val resolvedNodeName = uiState.nodeName?.takeIf { it.isNotBlank() }
    fun mutationTargetSummary(): String = String.format(
        mutationTargetTemplate,
        vm?.name.orEmpty(),
        vmid,
        resolvedNodeName ?: nodeName
    )
    val errorMessage = uiState.errorMessage
    var showEditDialog by remember { mutableStateOf(false) }
    var editNameInput by remember { mutableStateOf("") }
    var editCoresInput by remember { mutableStateOf("") }
    var editMemoryInput by remember { mutableStateOf("") }
    var editTagsInput by remember { mutableStateOf("") }
    var editValidationError by remember { mutableStateOf<String?>(null) }
    var showMigrationDialog by remember { mutableStateOf(false) }
    var migrationTargetInput by remember { mutableStateOf("") }
    var migrationOnlineInput by remember { mutableStateOf(false) }
    var migrationValidationError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(uiState.pendingSnapshotActionNotice) {
        val notice = uiState.pendingSnapshotActionNotice ?: return@LaunchedEffect
        val message = if (notice.errorMessage != null) {
            String.format(snapshotActionErrorTemplate, notice.errorMessage)
        } else {
            val template = when (notice.action) {
                VmSnapshotAction.Create -> snapshotCreateSuccessTemplate
                VmSnapshotAction.Delete -> snapshotDeleteSuccessTemplate
                VmSnapshotAction.Rollback -> snapshotRollbackSuccessTemplate
                VmSnapshotAction.UpdateDescription -> snapshotCreateSuccessTemplate
            }
            String.format(template, notice.snapshotName)
        }
        val taskRoute = taskDetailRouteForNotice(uiState.nodeName, notice.taskId)
        val result = snackbarHostState.showSnackbar(
            message = notice.taskId?.let { "$message\n${String.format(snapshotTaskIdTemplate, it)}" } ?: message,
            actionLabel = snapshotViewTaskLabel.takeIf { taskRoute != null }
        )
        if (result == SnackbarResult.ActionPerformed && taskRoute != null) {
            navController.navigate(taskRoute)
        }
        vmDetailViewModel.consumeSnapshotActionNotice()
    }

    LaunchedEffect(uiState.pendingConfigUpdateNotice) {
        val notice = uiState.pendingConfigUpdateNotice ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(
            if (notice.errorMessage == null) {
                editSuccessMessage
            } else {
                String.format(editErrorTemplate, notice.errorMessage)
            }
        )
        vmDetailViewModel.consumeConfigUpdateNotice()
    }

    LaunchedEffect(uiState.pendingMigrationNotice) {
        val notice = uiState.pendingMigrationNotice ?: return@LaunchedEffect
        val taskRoute = taskDetailRouteForNotice(uiState.nodeName, notice.taskId)
        val message = if (notice.errorMessage == null) {
            String.format(migrateSuccessTemplate, notice.target)
        } else {
            String.format(migrateErrorTemplate, notice.errorMessage)
        }
        val result = snackbarHostState.showSnackbar(
            message = notice.taskId?.let { "$message\n${String.format(migrateTaskTemplate, it)}" } ?: message,
            actionLabel = migrateViewTaskLabel.takeIf { taskRoute != null }
        )
        if (result == SnackbarResult.ActionPerformed && taskRoute != null) {
            navController.navigate(taskRoute)
        }
        vmDetailViewModel.consumeMigrationNotice()
    }

    fun openEditDialog() {
        val current = uiState.virtualMachine ?: return
        editNameInput = current.name
        editCoresInput = current.cpus.toString()
        editMemoryInput = (current.maxmem / BYTES_PER_MEGABYTE).toString()
        editTagsInput = current.tags.orEmpty()
        editValidationError = null
        showEditDialog = true
    }

    fun openMigrationDialog() {
        migrationTargetInput = uiState.migrationTargets.firstOrNull().orEmpty()
        migrationOnlineInput = uiState.virtualMachine?.status.equals("running", ignoreCase = true)
        migrationValidationError = null
        showMigrationDialog = true
    }

    fun changedFieldLabels(fields: List<VmConfigField>): String {
        return fields.joinToString(", ") { field ->
            when (field) {
                VmConfigField.Name -> editFieldName
                VmConfigField.Cores -> editFieldCores
                VmConfigField.Memory -> editFieldMemory
                VmConfigField.Tags -> editFieldTags
            }
        }
    }

    fun showDeleteSnapshotConfirmation(snapshot: VmSnapshot) {
        if (snapshot.name.equals(CURRENT_SNAPSHOT_NAME, ignoreCase = true)) return
        viewModel.showConfirmationDialog(
            MainViewModel.ConfirmationDialog(
                title = snapshotDeleteTitle,
                message = String.format(snapshotDeleteMessageTemplate, snapshot.name) +
                    "\n\n" + mutationTargetSummary(),
                onConfirm = {
                    viewModel.hideConfirmationDialog()
                    vmDetailViewModel.deleteSnapshot(snapshot)
                },
                onDismiss = { viewModel.hideConfirmationDialog() }
            )
        )
    }

    fun showRollbackSnapshotConfirmation(snapshot: VmSnapshot) {
        if (snapshot.name.equals(CURRENT_SNAPSHOT_NAME, ignoreCase = true)) return
        viewModel.showConfirmationDialog(
            MainViewModel.ConfirmationDialog(
                title = snapshotRollbackTitle,
                message = String.format(snapshotRollbackMessageTemplate, snapshot.name) +
                    "\n\n" + mutationTargetSummary(),
                onConfirm = {
                    viewModel.hideConfirmationDialog()
                    vmDetailViewModel.rollbackSnapshot(snapshot)
                },
                onDismiss = { viewModel.hideConfirmationDialog() }
            )
        )
    }

    LaunchedEffect(vmDetailViewModel) {
        vmDetailViewModel.loadVirtualMachine()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.vm_details_title, vmid)) },
                navigationIcon = {
                    IconButton(onClick = { navController.navigateUp() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.vm_back))
                    }
                },
                actions = {
                    IconButton(
                        onClick = { vmDetailViewModel.loadVirtualMachine(showLoading = false) },
                        enabled = !uiState.isLoading && !uiState.isRefreshing
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.vm_refresh))
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { paddingValues ->
        if (uiState.isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
        } else if (vm != null) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Filled.Computer,
                                    contentDescription = null,
                                    tint = vm.status.toStatusColor()
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(R.string.vm_information),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Text(stringResource(R.string.vm_name_label, vm.name))
                            Text(stringResource(R.string.vm_id_label, vm.vmid))
                            resolvedNodeName?.let {
                                Text(stringResource(R.string.vm_node_label, it))
                            }
                            Text(
                                text = stringResource(R.string.vm_status_label, vm.status),
                                color = vm.status.toStatusColor()
                            )
                            Text(stringResource(R.string.vm_uptime_hours, (vm.uptime / 3600).toInt()))
                            Text(stringResource(R.string.vm_template_label, vm.template.toYesNoString()))
                             vm.tags?.takeIf { it.isNotBlank() }?.let {
                                 Text(stringResource(R.string.vm_tags_label, it))
                             }
                             TextButton(
                                 onClick = ::openEditDialog,
                                 enabled = !uiState.configUpdateInProgress
                             ) {
                                 Icon(Icons.Filled.Edit, contentDescription = editTitle)
                                 Spacer(modifier = Modifier.width(4.dp))
                                 Text(editTitle)
                             }
                         }
                     }
                 }

                item {
                    uiState.lastSnapshotTaskNotice?.let { taskNotice ->
                        val taskId = taskNotice.taskId ?: return@let
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.secondaryContainer
                            )
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text(
                                    text = stringResource(
                                        R.string.vm_snapshot_last_task_action,
                                        taskNotice.action.toDisplayLabel(),
                                        taskNotice.snapshotName
                                    ),
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                                Text(
                                    text = String.format(snapshotTaskIdTemplate, taskId),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                                taskDetailRouteForNotice(uiState.nodeName, taskId)?.let { taskRoute ->
                                    TextButton(
                                        modifier = Modifier.testTag(VM_DETAIL_SNAPSHOT_VIEW_TASK_TAG),
                                        onClick = { navController.navigate(taskRoute) }
                                    ) {
                                        Icon(Icons.Filled.Info, contentDescription = snapshotViewTaskLabel)
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(snapshotViewTaskLabel)
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    VmSnapshotsCard(
                        snapshots = uiState.snapshots,
                        isLoading = uiState.isSnapshotsLoading,
                        isRefreshing = uiState.isSnapshotsRefreshing,
                        errorMessage = uiState.snapshotErrorMessage,
                        actionInProgress = uiState.snapshotActionInProgress,
                        onCreate = {
                            snapshotNameInput = ""
                            snapshotDescriptionInput = ""
                            showCreateSnapshotDialog = true
                        },
                        onRefresh = {
                            vmDetailViewModel.loadSnapshots(showLoading = false)
                        },
                        onDelete = ::showDeleteSnapshotConfirmation,
                        onRollback = ::showRollbackSnapshotConfirmation,
                        createEnabled = uiState.snapshotActionInProgress == null
                    )
                }

                item {
                    uiState.lastMigrationTaskNotice?.let { taskNotice ->
                        val taskId = taskNotice.taskId ?: return@let
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.secondaryContainer
                            )
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text(
                                    text = String.format(migrateSuccessTemplate, taskNotice.target),
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                                Text(
                                    text = String.format(migrateTaskTemplate, taskId),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                                taskDetailRouteForNotice(uiState.nodeName, taskId)?.let { taskRoute ->
                                    TextButton(onClick = { navController.navigate(taskRoute) }) {
                                        Text(migrateViewTaskLabel)
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    VmConfigCard(
                        entries = uiState.configEntries,
                        isLoading = uiState.isConfigLoading,
                        isRefreshing = uiState.isConfigRefreshing,
                        errorMessage = uiState.configErrorMessage,
                        onRefresh = {
                            vmDetailViewModel.loadConfig(showLoading = false)
                        }
                    )
                }

                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.vm_current_resource_usage),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(stringResource(R.string.vm_cpu_usage, vm.cpu * 100))
                            Text(stringResource(R.string.vm_cpu_cores_count, vm.cpus))
                            Text(stringResource(R.string.vm_ram_usage, formatVmBytes(vm.mem)))
                            Text(stringResource(R.string.vm_ram_allocated, formatVmBytes(vm.maxmem)))
                            Text(stringResource(R.string.vm_disk_allocated, formatVmBytes(vm.disk)))
                            Text(stringResource(R.string.vm_disk_io, formatVmBytes(vm.diskread), formatVmBytes(vm.diskwrite)))
                            Text(stringResource(R.string.vm_network_io, formatVmBytes(vm.netin), formatVmBytes(vm.netout)))
                        }
                    }
                }

                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.vm_runtime_state),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(stringResource(R.string.vm_qmp_status_label, vm.qmpstatus.ifBlank { "-" }))
                            Text(stringResource(R.string.vm_machine_label, vm.running_machine ?: "-"))
                            Text(stringResource(R.string.vm_qemu_label, vm.running_qemu ?: "-"))
                        }
                    }
                }

                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.vm_actions),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            OutlinedButton(
                                onClick = {
                                    resolvedNodeName?.let {
                                        navController.navigate(Screen.ResourceTasks.createRoute(it, vm.vmid))
                                    }
                                },
                                enabled = resolvedNodeName != null,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.AutoMirrored.Filled.List, contentDescription = stringResource(R.string.vm_view_tasks))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(stringResource(R.string.vm_view_tasks))
                            }
                            OutlinedButton(
                                onClick = ::openMigrationDialog,
                                enabled = uiState.migrationTargets.isNotEmpty() &&
                                    !uiState.isMigrationTargetsLoading &&
                                    uiState.migrationInProgress == null,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(migrateTitle)
                            }
                            if (uiState.isMigrationTargetsLoading) {
                                Text(
                                    text = stringResource(R.string.vm_migrate_targets_loading),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            uiState.migrationTargetsErrorMessage?.let {
                                Text(
                                    text = stringResource(R.string.vm_migrate_targets_error, it),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                            uiState.migrationErrorMessage?.let {
                                Text(
                                    text = String.format(migrateErrorTemplate, it),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                            OutlinedButton(
                                onClick = {},
                                enabled = false,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Filled.Terminal, contentDescription = null)
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(stringResource(R.string.vm_open_console))
                            }
                            Text(
                                text = stringResource(R.string.vm_console_not_implemented),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                if (errorMessage != null) {
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer
                            )
                        ) {
                            Row(
                                modifier = Modifier.padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Filled.Error,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = errorMessage,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                    }
                }
            }
        } else if (errorMessage != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Icon(
                        Icons.Filled.Info,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        tint = MaterialTheme.colorScheme.error
                    )
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center
                    )
                    Button(onClick = { navController.navigateUp() }) {
                        Text(stringResource(R.string.vm_go_back))
                    }
                }
            }
        }
    }

    if (showCreateSnapshotDialog) {
        AlertDialog(
            onDismissRequest = { showCreateSnapshotDialog = false },
            title = { Text(snapshotCreateTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = snapshotNameInput,
                        onValueChange = { snapshotNameInput = it },
                        label = { Text(snapshotCreateNameLabel) },
                        placeholder = { Text(snapshotCreateNameHint) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = snapshotDescriptionInput,
                        onValueChange = { snapshotDescriptionInput = it },
                        label = { Text(snapshotCreateDescriptionLabel) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showCreateSnapshotDialog = false
                        viewModel.showConfirmationDialog(
                            MainViewModel.ConfirmationDialog(
                                title = snapshotCreateTitle,
                                message = String.format(
                                    snapshotCreateReviewTemplate,
                                    snapshotNameInput.trim(),
                                    mutationTargetSummary()
                                ),
                                onConfirm = {
                                    viewModel.hideConfirmationDialog()
                                    vmDetailViewModel.createSnapshot(snapshotNameInput, snapshotDescriptionInput)
                                },
                                onDismiss = { viewModel.hideConfirmationDialog() }
                            )
                        )
                    },
                    enabled = snapshotNameInput.trim().isNotBlank() && uiState.snapshotActionInProgress == null
                ) {
                    Text(snapshotCreateButton)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateSnapshotDialog = false }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            }
        )
    }

    if (showEditDialog) {
        AlertDialog(
            onDismissRequest = { showEditDialog = false },
            title = { Text(editTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = editNameInput,
                        onValueChange = { editNameInput = it },
                        label = { Text(editFieldName) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editCoresInput,
                        onValueChange = { editCoresInput = it },
                        label = { Text(editFieldCores) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editMemoryInput,
                        onValueChange = { editMemoryInput = it },
                        label = { Text(editFieldMemory) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editTagsInput,
                        onValueChange = { editTagsInput = it },
                        label = { Text(editFieldTags) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    editValidationError?.let {
                        Text(it, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        when (
                            val validation = vmDetailViewModel.validateConfigEdit(
                                editNameInput,
                                editCoresInput,
                                editMemoryInput,
                                editTagsInput
                            )
                        ) {
                            is VmConfigEditValidation.Invalid -> {
                                editValidationError = validation.message
                            }
                            is VmConfigEditValidation.Valid -> {
                                showEditDialog = false
                                editValidationError = null
                                viewModel.showConfirmationDialog(
                                    MainViewModel.ConfirmationDialog(
                                        title = editConfirmTitle,
                                        message = String.format(
                                            editConfirmTemplate,
                                            changedFieldLabels(validation.edit.changedFields)
                                        ) + "\n\n" + mutationTargetSummary(),
                                        onConfirm = {
                                            viewModel.hideConfirmationDialog()
                                            vmDetailViewModel.applyConfigEdit(validation.edit)
                                        },
                                        onDismiss = { viewModel.hideConfirmationDialog() }
                                    )
                                )
                            }
                        }
                    },
                    enabled = !uiState.configUpdateInProgress
                ) {
                    Text(stringResource(R.string.dialog_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showEditDialog = false }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            }
        )
    }

    if (showMigrationDialog) {
        var targetMenuExpanded by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showMigrationDialog = false },
            title = { Text(migrateTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.vm_migrate_target))
                    Box {
                        TextButton(
                            onClick = { targetMenuExpanded = true },
                            enabled = uiState.migrationTargets.isNotEmpty()
                        ) {
                            Text(migrationTargetInput.ifBlank {
                                stringResource(R.string.vm_migrate_target_empty)
                            })
                        }
                        DropdownMenu(
                            expanded = targetMenuExpanded,
                            onDismissRequest = { targetMenuExpanded = false }
                        ) {
                            uiState.migrationTargets.forEach { target ->
                                DropdownMenuItem(
                                    text = { Text(target) },
                                    onClick = {
                                        migrationTargetInput = target
                                        targetMenuExpanded = false
                                    }
                                )
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = migrationOnlineInput,
                            onCheckedChange = { migrationOnlineInput = it }
                        )
                        Text(onlineLabel)
                    }
                    migrationValidationError?.let {
                        Text(it, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        when (val validation = vmDetailViewModel.validateMigrationTarget(migrationTargetInput)) {
                            is MigrationTargetValidation.Invalid -> {
                                migrationValidationError = validation.message
                            }
                            is MigrationTargetValidation.Valid -> {
                                showMigrationDialog = false
                                migrationValidationError = null
                                viewModel.showConfirmationDialog(
                                    MainViewModel.ConfirmationDialog(
                                        title = migrateConfirmTitle,
                                        message = String.format(
                                            migrateConfirmTemplate,
                                            validation.target,
                                            onlineLabel,
                                            if (migrationOnlineInput) commonYes else commonNo
                                        ) + "\n\n" + mutationTargetSummary(),
                                        onConfirm = {
                                            viewModel.hideConfirmationDialog()
                                            vmDetailViewModel.migrate(validation.target, migrationOnlineInput)
                                        },
                                        onDismiss = { viewModel.hideConfirmationDialog() }
                                    )
                                )
                            }
                        }
                    },
                    enabled = !uiState.isMigrationTargetsLoading && uiState.migrationInProgress == null
                ) {
                    Text(stringResource(R.string.dialog_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showMigrationDialog = false }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            }
        )
    }
}

@Composable
private fun VmConfigCard(
    entries: List<VmConfigEntry>,
    isLoading: Boolean,
    isRefreshing: Boolean,
    errorMessage: String?,
    onRefresh: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Filled.Settings,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.vm_config_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = onRefresh,
                    enabled = !isLoading && !isRefreshing
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.vm_config_refresh))
                }
            }

            when {
                isLoading -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.vm_config_loading))
                    }
                }
                errorMessage != null -> {
                    Text(
                        text = stringResource(R.string.vm_config_error, errorMessage),
                        color = MaterialTheme.colorScheme.error
                    )
                }
                entries.isEmpty() -> {
                    Text(
                        text = stringResource(R.string.vm_config_empty),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                else -> {
                    entries.take(MAX_CONFIG_ROWS).forEach { entry ->
                        VmConfigRow(entry)
                    }
                    if (entries.size > MAX_CONFIG_ROWS) {
                        Text(
                            text = stringResource(R.string.vm_config_more, entries.size - MAX_CONFIG_ROWS),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = stringResource(R.string.vm_config_actions_planned),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun VmConfigRow(entry: VmConfigEntry) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = entry.key,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(0.38f),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = entry.value,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(0.62f)
        )
    }
}

private const val MAX_CONFIG_ROWS = 12
private const val BYTES_PER_MEGABYTE = 1024L * 1024L

@Composable
private fun VmSnapshotsCard(
    snapshots: List<VmSnapshot>,
    isLoading: Boolean,
    isRefreshing: Boolean,
    errorMessage: String?,
    actionInProgress: VmSnapshotActionInProgress?,
    onCreate: () -> Unit,
    onRefresh: () -> Unit,
    onDelete: (VmSnapshot) -> Unit,
    onRollback: (VmSnapshot) -> Unit,
    createEnabled: Boolean
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Filled.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.vm_snapshots_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onCreate, enabled = createEnabled && !isLoading && !isRefreshing) {
                    Text(stringResource(R.string.vm_snapshot_create))
                }
                IconButton(
                    onClick = onRefresh,
                    enabled = !isLoading && !isRefreshing
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.vm_snapshots_refresh))
                }
            }

            when {
                isLoading && snapshots.isEmpty() -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.vm_snapshots_loading))
                    }
                }
                else -> {
                    errorMessage?.let {
                        Text(
                            text = stringResource(R.string.vm_snapshots_error, it),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    if (snapshots.isEmpty()) {
                        Text(
                            text = stringResource(R.string.vm_snapshots_empty),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    snapshots.forEach { snapshot ->
                        VmSnapshotRow(
                            snapshot = snapshot,
                            actionInProgress = actionInProgress,
                            onDelete = onDelete,
                            onRollback = onRollback
                        )
                    }
                    if (isRefreshing) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun VmSnapshotRow(
    snapshot: VmSnapshot,
    actionInProgress: VmSnapshotActionInProgress?,
    onDelete: (VmSnapshot) -> Unit,
    onRollback: (VmSnapshot) -> Unit
) {
    val isCurrent = snapshot.name.equals(CURRENT_SNAPSHOT_NAME, ignoreCase = true)
    val actionBusy = actionInProgress != null
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Filled.History,
            contentDescription = null,
            tint = if (isCurrent) {
                MaterialTheme.colorScheme.tertiary
            } else {
                MaterialTheme.colorScheme.primary
            }
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = snapshot.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = stringResource(
                    R.string.vm_snapshot_detail,
                    formatVmSnapshotTime(snapshot.snaptime),
                    if (snapshot.vmstate == 1) {
                        stringResource(R.string.common_yes)
                    } else {
                        stringResource(R.string.common_no)
                    }
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            snapshot.description?.takeIf { it.isNotBlank() }?.let { description ->
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (isCurrent) {
            Text(
                text = stringResource(R.string.vm_snapshot_current),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary
            )
        }
        IconButton(
            onClick = { onRollback(snapshot) },
            enabled = !isCurrent && !actionBusy,
            modifier = Modifier.testTag(VM_DETAIL_SNAPSHOT_ROLLBACK_TAG)
        ) {
            Icon(
                imageVector = Icons.Filled.Restore,
                contentDescription = stringResource(R.string.vm_snapshot_rollback)
            )
        }
        IconButton(
            onClick = { onDelete(snapshot) },
            enabled = !isCurrent && !actionBusy,
            modifier = Modifier.testTag(VM_DETAIL_SNAPSHOT_DELETE_TAG)
        ) {
            Icon(
                imageVector = Icons.Filled.Delete,
                contentDescription = stringResource(R.string.vm_snapshot_delete)
            )
        }
    }
}

@Composable
private fun VmSnapshotAction.toDisplayLabel(): String {
    return when (this) {
        VmSnapshotAction.Create -> stringResource(R.string.vm_snapshot_create)
        VmSnapshotAction.Delete -> stringResource(R.string.vm_snapshot_delete)
        VmSnapshotAction.Rollback -> stringResource(R.string.vm_snapshot_rollback)
        VmSnapshotAction.UpdateDescription -> stringResource(R.string.vm_snapshot_create)
    }
}

const val VM_DETAIL_SNAPSHOT_VIEW_TASK_TAG = "vm_detail_snapshot_view_task"
const val VM_DETAIL_SNAPSHOT_DELETE_TAG = "vm_detail_snapshot_delete"
const val VM_DETAIL_SNAPSHOT_ROLLBACK_TAG = "vm_detail_snapshot_rollback"
private const val CURRENT_SNAPSHOT_NAME = "current"

private fun String.toStatusColor(): Color {
    return when (this) {
        "running" -> Color.Green
        "stopped" -> Color.Red
        "paused" -> Color.Yellow
        else -> Color.Gray
    }
}

@Composable
private fun Boolean.toYesNoString(): String {
    return if (this) stringResource(R.string.common_yes) else stringResource(R.string.common_no)
}

private fun formatVmBytes(bytes: Long): String {
    return when {
        bytes >= 1024 * 1024 * 1024 -> "${(bytes.toDouble() / 1024 / 1024 / 1024).format(1)}GB"
        bytes >= 1024 * 1024 -> "${(bytes.toDouble() / 1024 / 1024).format(1)}MB"
        bytes >= 1024 -> "${(bytes.toDouble() / 1024).format(1)}KB"
        else -> "${bytes}B"
    }
}

private fun formatVmSnapshotTime(snaptime: Long?): String {
    val seconds = snaptime?.takeIf { it > 0 } ?: return "-"
    return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(seconds * 1000L))
}

private fun Double.format(digits: Int): String {
    return String.format(Locale.US, "%.${digits}f", this)
}
