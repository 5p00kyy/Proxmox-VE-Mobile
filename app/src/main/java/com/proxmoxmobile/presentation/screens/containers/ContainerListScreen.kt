@file:OptIn(ExperimentalMaterial3Api::class)
package com.proxmoxmobile.presentation.screens.containers

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel as composeViewModel
import androidx.navigation.NavController
import androidx.navigation.compose.currentBackStackEntryAsState
import com.proxmoxmobile.data.lxc.LxcPowerAction
import com.proxmoxmobile.data.lxc.LxcRepository
import com.proxmoxmobile.data.lxc.LxcSnapshotAction
import com.proxmoxmobile.data.lxc.ProxmoxLxcApi
import com.proxmoxmobile.data.model.Container
import com.proxmoxmobile.data.model.GuestType
import com.proxmoxmobile.data.model.LxcSnapshot
import com.proxmoxmobile.data.resource.ProxmoxResourceIndexApi
import com.proxmoxmobile.data.resource.ResourceIndexRepository
import com.proxmoxmobile.presentation.viewmodel.MainViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.foundation.clickable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.proxmoxmobile.presentation.navigation.Screen
import com.proxmoxmobile.presentation.navigation.taskDetailRouteForNotice
import com.proxmoxmobile.presentation.screens.guestcreation.GUEST_CREATION_COMPLETED_KEY
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.delay
import androidx.compose.ui.res.stringResource
import com.proxmoxmobile.R


fun Double.format(digits: Int) = String.format(Locale.US, "%.${digits}f", this)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContainerListScreen(
    navController: NavController,
    viewModel: MainViewModel,
    nodeName: String? = null,
    repositoryOverride: LxcRepository? = null
) {
    val invalidNodeMsg = stringResource(R.string.container_invalid_node)
    val startSuccessTemplate = stringResource(R.string.container_start_success)
    val startErrorTemplate = stringResource(R.string.container_start_error)
    val startTitle = stringResource(R.string.container_start_title)
    val startMessageTemplate = stringResource(R.string.container_start_message)
    val mutationTargetTemplate = stringResource(R.string.mutation_target_lxc)
    val shutdownSuccessTemplate = stringResource(R.string.container_shutdown_success)
    val shutdownErrorTemplate = stringResource(R.string.container_shutdown_error)
    val stopSuccessTemplate = stringResource(R.string.container_stop_success)
    val stopErrorTemplate = stringResource(R.string.container_stop_error)
    val rebootSuccessTemplate = stringResource(R.string.container_reboot_success)
    val rebootErrorTemplate = stringResource(R.string.container_reboot_error)
    val deleteSuccessTemplate = stringResource(R.string.container_delete_success)
    val deleteErrorTemplate = stringResource(R.string.container_delete_error)
    val shutdownTitle = stringResource(R.string.container_shutdown_title)
    val shutdownMessageTemplate = stringResource(R.string.container_shutdown_message)
    val stopTitle = stringResource(R.string.container_stop_title)
    val stopMessageTemplate = stringResource(R.string.container_stop_message)
    val rebootTitle = stringResource(R.string.container_reboot_title)
    val rebootMessageTemplate = stringResource(R.string.container_reboot_message)
    val deleteTitle = stringResource(R.string.container_delete_title)
    val deleteMessageTemplate = stringResource(R.string.container_delete_message)
    val deleteRequiresStoppedMessage = stringResource(R.string.container_delete_requires_stopped)
    val taskIdLabel = stringResource(R.string.container_task_id_label)
    val viewTaskLabel = stringResource(R.string.container_view_task)
    val snackbarHostState = remember { SnackbarHostState() }
    val defaultLxcRepository = remember(viewModel) {
        LxcRepository(ProxmoxLxcApi { viewModel.getApiService() })
    }
    val lxcRepository = repositoryOverride ?: defaultLxcRepository
    val lxcListViewModel: LxcListViewModel = composeViewModel(
        key = "lxc-list-${nodeName.orEmpty()}",
        factory = remember(nodeName, lxcRepository, invalidNodeMsg, deleteRequiresStoppedMessage, viewModel.taskTracker) {
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    if (modelClass.isAssignableFrom(LxcListViewModel::class.java)) {
                        return LxcListViewModel(
                            nodeName = nodeName,
                            repository = lxcRepository,
                            invalidNodeMessage = invalidNodeMsg,
                            deleteRequiresStoppedMessage = deleteRequiresStoppedMessage,
                            taskTracker = viewModel.taskTracker
                        ) as T
                    }
                    throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
                }
            }
        }
    )
    val uiState by lxcListViewModel.uiState.collectAsState()
    val currentBackStackEntry by navController.currentBackStackEntryAsState()

    LaunchedEffect(nodeName, lxcListViewModel) {
        lxcListViewModel.loadContainers()
        while (!nodeName.isNullOrBlank()) {
            delay(15000) // Refresh every 15 seconds for containers
            lxcListViewModel.loadContainers(showLoading = false)
        }
    }

    LaunchedEffect(currentBackStackEntry, lxcListViewModel) {
        val entry = currentBackStackEntry ?: return@LaunchedEffect
        if (entry.destination.route == Screen.ContainerList.pattern &&
            entry.savedStateHandle.get<Boolean>(GUEST_CREATION_COMPLETED_KEY) == true
        ) {
            entry.savedStateHandle[GUEST_CREATION_COMPLETED_KEY] = false
            lxcListViewModel.loadContainers(showLoading = false)
        }
    }

    LaunchedEffect(uiState.pendingActionNotice) {
        val notice = uiState.pendingActionNotice ?: return@LaunchedEffect
        val message = buildLxcActionMessage(
            notice = notice,
            startSuccessTemplate = startSuccessTemplate,
            startErrorTemplate = startErrorTemplate,
            shutdownSuccessTemplate = shutdownSuccessTemplate,
            shutdownErrorTemplate = shutdownErrorTemplate,
            stopSuccessTemplate = stopSuccessTemplate,
            stopErrorTemplate = stopErrorTemplate,
            rebootSuccessTemplate = rebootSuccessTemplate,
            rebootErrorTemplate = rebootErrorTemplate,
            deleteSuccessTemplate = deleteSuccessTemplate,
            deleteErrorTemplate = deleteErrorTemplate,
            taskIdLabel = taskIdLabel
        )
        val taskRoute = taskDetailRouteForNotice(nodeName, notice.taskId)
        val result = snackbarHostState.showSnackbar(
            message = message,
            actionLabel = viewTaskLabel.takeIf { taskRoute != null }
        )
        if (result == SnackbarResult.ActionPerformed && taskRoute != null) {
            navController.navigate(taskRoute)
        }
        lxcListViewModel.consumeActionNotice()
    }

    fun actionInProgressFor(vmid: Int): LxcPowerAction? {
        return uiState.actionInProgress?.takeIf { it.vmid == vmid }?.action
    }

    fun showShutdownConfirmation(container: Container) {
        viewModel.showConfirmationDialog(
            MainViewModel.ConfirmationDialog(
                title = shutdownTitle,
                message = String.format(shutdownMessageTemplate, container.name, container.vmid) +
                    "\n\n" + String.format(mutationTargetTemplate, container.name, container.vmid, nodeName.orEmpty()),
                onConfirm = {
                    viewModel.hideConfirmationDialog()
                    lxcListViewModel.shutdownContainer(container)
                },
                onDismiss = {
                    viewModel.hideConfirmationDialog()
                }
            )
        )
    }

    fun showStartConfirmation(container: Container) {
        viewModel.showConfirmationDialog(
            MainViewModel.ConfirmationDialog(
                title = startTitle,
                message = String.format(startMessageTemplate) +
                    "\n\n" + String.format(mutationTargetTemplate, container.name, container.vmid, nodeName.orEmpty()),
                onConfirm = {
                    viewModel.hideConfirmationDialog()
                    lxcListViewModel.startContainer(container)
                },
                onDismiss = { viewModel.hideConfirmationDialog() }
            )
        )
    }

    fun showStopConfirmation(container: Container) {
        viewModel.showConfirmationDialog(
            MainViewModel.ConfirmationDialog(
                title = stopTitle,
                message = String.format(stopMessageTemplate, container.name, container.vmid) +
                    "\n\n" + String.format(mutationTargetTemplate, container.name, container.vmid, nodeName.orEmpty()),
                onConfirm = {
                    viewModel.hideConfirmationDialog()
                    lxcListViewModel.stopContainer(container)
                },
                onDismiss = {
                    viewModel.hideConfirmationDialog()
                }
            )
        )
    }

    fun showRebootConfirmation(container: Container) {
        viewModel.showConfirmationDialog(
            MainViewModel.ConfirmationDialog(
                title = rebootTitle,
                message = String.format(rebootMessageTemplate, container.name, container.vmid) +
                    "\n\n" + String.format(mutationTargetTemplate, container.name, container.vmid, nodeName.orEmpty()),
                onConfirm = {
                    viewModel.hideConfirmationDialog()
                    lxcListViewModel.rebootContainer(container)
                },
                onDismiss = {
                    viewModel.hideConfirmationDialog()
                }
            )
        )
    }

    fun showDeleteConfirmation(container: Container) {
        viewModel.showConfirmationDialog(
            MainViewModel.ConfirmationDialog(
                title = deleteTitle,
                message = String.format(deleteMessageTemplate, container.name, container.vmid) +
                    "\n\n" + String.format(mutationTargetTemplate, container.name, container.vmid, nodeName.orEmpty()),
                onConfirm = {
                    viewModel.hideConfirmationDialog()
                    lxcListViewModel.deleteContainer(container)
                },
                onDismiss = {
                    viewModel.hideConfirmationDialog()
                }
            )
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(R.string.container_title_lxc),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = { navController.navigateUp() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.container_back))
                    }
                },
                actions = {
                    IconButton(
                        modifier = Modifier.testTag(LXC_CREATE_BUTTON_TAG),
                        onClick = {
                            nodeName?.takeIf { it.isNotBlank() }?.let { node ->
                                navController.navigate(
                                    Screen.GuestCreate.createRoute(
                                        node,
                                        GuestType.Lxc
                                    )
                                )
                            }
                        },
                        enabled = !nodeName.isNullOrBlank()
                    ) {
                        Icon(
                            Icons.Default.Add,
                            contentDescription = stringResource(R.string.container_create)
                        )
                    }
                    IconButton(onClick = { navController.navigate(Screen.Settings.route) }) {
                        Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.container_settings))
                    }
                    IconButton(onClick = {
                        viewModel.logout()
                        navController.navigate("login") {
                            popUpTo(0) { inclusive = true }
                        }
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = stringResource(R.string.container_logout))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                    actionIconContentColor = MaterialTheme.colorScheme.onSurface
                )
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Last refresh indicator
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.container_last_updated, formatTimeAgo(uiState.lastRefreshTimeMillis)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    IconButton(onClick = { lxcListViewModel.loadContainers(showLoading = false) }) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = stringResource(R.string.container_refresh)
                        )
                    }
                }
            }

            uiState.lastTaskNotice?.let { taskNotice ->
                val taskId = taskNotice.taskId ?: return@let
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer
                        )
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = stringResource(
                                    R.string.container_last_task_action,
                                    taskNotice.action.toDisplayLabel(),
                                    taskNotice.containerName,
                                    taskNotice.vmid
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Text(
                                text = stringResource(R.string.container_last_task_id, taskId),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            taskDetailRouteForNotice(nodeName, taskId)?.let { taskRoute ->
                                Spacer(modifier = Modifier.height(8.dp))
                                TextButton(
                                    modifier = Modifier.testTag(LXC_LAST_TASK_VIEW_TASK_TAG),
                                    onClick = {
                                        navController.navigate(taskRoute)
                                    }
                                ) {
                                    Icon(Icons.Default.Info, contentDescription = stringResource(R.string.container_view_task))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(stringResource(R.string.container_view_task))
                                }
                            }
                        }
                    }
                }
            }

            // Error message
            if (!uiState.errorMessage.isNullOrBlank()) {
                val listErrorMessage = uiState.errorMessage.orEmpty()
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
                                imageVector = Icons.Default.Error,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = listErrorMessage,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
            }

            // Loading indicator
            if (uiState.isLoading) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = stringResource(R.string.container_loading),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Container list
            items(uiState.containers) { container ->
                ContainerCard(
                    container = container,
                    actionInProgress = actionInProgressFor(container.vmid),
                    onStart = { showStartConfirmation(container) },
                    onShutdown = { showShutdownConfirmation(container) },
                    onStop = { showStopConfirmation(container) },
                    onReboot = { showRebootConfirmation(container) },
                    onDelete = { showDeleteConfirmation(container) },
                    detailEnabled = !nodeName.isNullOrBlank(),
                    onDetails = {
                        nodeName?.takeIf { it.isNotBlank() }?.let { node ->
                            navController.navigate(Screen.ContainerDetail.createRoute(node, container.vmid))
                        }
                    },
                    taskHistoryEnabled = !nodeName.isNullOrBlank(),
                    onTasks = {
                        nodeName?.takeIf { it.isNotBlank() }?.let { node ->
                            navController.navigate(Screen.ResourceTasks.createRoute(node, container.vmid))
                        }
                    }
                )
            }
        }
    }
}

const val LXC_LAST_TASK_VIEW_TASK_TAG = "lxc_last_task_view_task"
const val LXC_CREATE_BUTTON_TAG = "lxc_create_button"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContainerCard(
    container: Container,
    actionInProgress: LxcPowerAction? = null,
    onStart: () -> Unit = {},
    onShutdown: () -> Unit = {},
    onStop: () -> Unit = {},
    onReboot: () -> Unit = {},
    onDelete: () -> Unit = {},
    detailEnabled: Boolean = true,
    onDetails: () -> Unit = {},
    taskHistoryEnabled: Boolean = true,
    onTasks: () -> Unit = {}
) {
    val hasActionInProgress = actionInProgress != null

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column(
            modifier = Modifier.padding(12.dp)
        ) {
            // Header with container info
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Storage,
                    contentDescription = null,
                    tint = when (container.status) {
                        "running" -> Color.Green
                        "stopped" -> Color.Red
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = container.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.container_id_status, container.vmid, container.status.uppercase()),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                // Status indicator
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .background(
                            color = when (container.status) {
                                "running" -> Color.Green
                                "stopped" -> Color.Red
                                else -> Color.Gray
                            },
                            shape = CircleShape
                        )
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Resource usage
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                ContainerDetailItem(
                    label = stringResource(R.string.container_cpu),
                    value = stringResource(R.string.container_cpu_value, container.cpu),
                    color = MaterialTheme.colorScheme.primary
                )
                ContainerDetailItem(
                    label = stringResource(R.string.container_memory),
                    value = stringResource(R.string.container_memory_value, container.mem / 1024.0 / 1024.0 / 1024.0),
                    color = MaterialTheme.colorScheme.secondary
                )
                ContainerDetailItem(
                    label = stringResource(R.string.container_uptime),
                    value = formatUptime(container.uptime),
                    color = MaterialTheme.colorScheme.tertiary
                )
            }

            // Action buttons
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onStart,
                    enabled = container.status != "running" && !hasActionInProgress,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
                ) {
                    if (actionInProgress == LxcPowerAction.Start) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            Icons.Filled.PlayArrow,
                            contentDescription = stringResource(R.string.container_start),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(2.dp))
                    Text(
                        text = stringResource(R.string.container_start),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Button(
                    onClick = onShutdown,
                    enabled = container.status == "running" && !hasActionInProgress,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
                ) {
                    if (actionInProgress == LxcPowerAction.Shutdown) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            Icons.Filled.PowerSettingsNew,
                            contentDescription = stringResource(R.string.container_shutdown),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(2.dp))
                    Text(
                        text = stringResource(R.string.container_shutdown),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                OutlinedButton(
                    onClick = onReboot,
                    enabled = container.status == "running" && !hasActionInProgress,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
                ) {
                    if (actionInProgress == LxcPowerAction.Reboot) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            Icons.Filled.Refresh,
                            contentDescription = stringResource(R.string.container_reboot),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(2.dp))
                    Text(
                        text = stringResource(R.string.container_reboot),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                onClick = onStop,
                enabled = container.status == "running" && !hasActionInProgress,
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
            ) {
                if (actionInProgress == LxcPowerAction.Stop) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp
                    )
                } else {
                    Icon(Icons.Filled.Stop, contentDescription = stringResource(R.string.container_stop))
                }
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.container_stop),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            val deleteEnabled = container.status.equals("stopped", ignoreCase = true) && !hasActionInProgress
            val deleteLabel = if (container.status.equals("stopped", ignoreCase = true)) {
                stringResource(R.string.container_delete)
            } else {
                stringResource(R.string.container_delete_requires_stopped)
            }
            OutlinedButton(
                onClick = onDelete,
                enabled = deleteEnabled,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.error
                ),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
            ) {
                if (actionInProgress == LxcPowerAction.Delete) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp
                    )
                } else {
                    Icon(Icons.Filled.Delete, contentDescription = deleteLabel)
                }
                Spacer(modifier = Modifier.width(4.dp))
                Text(deleteLabel)
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onDetails,
                    enabled = !hasActionInProgress && detailEnabled,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.Info, contentDescription = stringResource(R.string.container_view_details))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.container_view_details),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                OutlinedButton(
                    onClick = onTasks,
                    enabled = !hasActionInProgress && taskHistoryEnabled,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.List, contentDescription = stringResource(R.string.container_view_tasks))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.container_view_tasks),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
fun ContainerDetailItem(
    label: String,
    value: String,
    color: Color
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = color
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = color.copy(alpha = 0.7f)
        )
    }
}

// Add ContainerDetailScreen
@Composable
fun ContainerDetailScreen(
    vmid: Int,
    nodeName: String,
    viewModel: MainViewModel,
    navController: NavController,
    repositoryOverride: LxcRepository? = null,
    resourceIndexRepositoryOverride: ResourceIndexRepository? = null
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val snapshotCreateTitle = stringResource(R.string.container_snapshot_create_title)
    val snapshotCreateNameLabel = stringResource(R.string.container_snapshot_create_name)
    val snapshotCreateDescriptionLabel = stringResource(R.string.container_snapshot_create_description)
    val snapshotCreateNameHint = stringResource(R.string.container_snapshot_create_name_hint)
    val snapshotCreateButton = stringResource(R.string.container_snapshot_create)
    val snapshotCreateReviewTemplate = stringResource(R.string.container_snapshot_create_review_message)
    val snapshotDeleteTitle = stringResource(R.string.container_snapshot_delete_title)
    val snapshotDeleteMessageTemplate = stringResource(R.string.container_snapshot_delete_message)
    val snapshotRollbackTitle = stringResource(R.string.container_snapshot_rollback_title)
    val snapshotRollbackMessageTemplate = stringResource(R.string.container_snapshot_rollback_message)
    val snapshotNameRequiredMessage = stringResource(R.string.container_snapshot_name_required)
    val snapshotCurrentMessage = stringResource(R.string.container_snapshot_current_unavailable)
    val snapshotActionInProgressMessage = stringResource(R.string.container_snapshot_action_in_progress)
    val snapshotDuplicateMessage = stringResource(R.string.container_snapshot_duplicate)
    val snapshotCreateSuccessTemplate = stringResource(R.string.container_snapshot_create_success)
    val snapshotDeleteSuccessTemplate = stringResource(R.string.container_snapshot_delete_success)
    val snapshotRollbackSuccessTemplate = stringResource(R.string.container_snapshot_rollback_success)
    val snapshotActionErrorTemplate = stringResource(R.string.container_snapshot_action_error)
    val snapshotTaskIdTemplate = stringResource(R.string.container_snapshot_task_id)
    val snapshotViewTaskLabel = stringResource(R.string.container_view_task)
    val editTitle = stringResource(R.string.container_edit_title)
    val editConfirmTitle = stringResource(R.string.container_edit_confirm_title)
    val editConfirmTemplate = stringResource(R.string.container_edit_confirm_message)
    val editSuccessMessage = stringResource(R.string.container_edit_success)
    val editErrorTemplate = stringResource(R.string.container_edit_error)
    val editFieldHostname = stringResource(R.string.container_edit_field_hostname)
    val editFieldCores = stringResource(R.string.container_edit_field_cores)
    val editFieldMemory = stringResource(R.string.container_edit_field_memory)
    val editFieldTags = stringResource(R.string.container_edit_field_tags)
    val migrateTitle = stringResource(R.string.container_migrate_title)
    val migrateConfirmTitle = stringResource(R.string.container_migrate_confirm_title)
    val migrateConfirmTemplate = stringResource(R.string.container_migrate_confirm_message)
    val migrateSuccessTemplate = stringResource(R.string.container_migrate_success)
    val migrateErrorTemplate = stringResource(R.string.container_migrate_error)
    val migrateTaskTemplate = stringResource(R.string.container_migrate_task_id)
    val onlineLabel = stringResource(R.string.container_migrate_online)
    val mutationTargetTemplate = stringResource(R.string.mutation_target_lxc)
    val commonYes = stringResource(R.string.common_yes)
    val commonNo = stringResource(R.string.common_no)
    var showCreateSnapshotDialog by remember { mutableStateOf(false) }
    var snapshotNameInput by remember { mutableStateOf("") }
    var snapshotDescriptionInput by remember { mutableStateOf("") }
    val defaultLxcRepository = remember(viewModel) {
        LxcRepository(ProxmoxLxcApi { viewModel.getApiService() })
    }
    val lxcRepository = repositoryOverride ?: defaultLxcRepository
    val defaultResourceIndexRepository = remember(viewModel) {
        ResourceIndexRepository(ProxmoxResourceIndexApi { viewModel.getApiService() })
    }
    val resourceIndexRepository = resourceIndexRepositoryOverride ?: defaultResourceIndexRepository
    val lxcDetailViewModel: LxcDetailViewModel = composeViewModel(
        key = "lxc-detail-$nodeName-$vmid",
        factory = remember(vmid, nodeName, lxcRepository, resourceIndexRepository) {
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    if (modelClass.isAssignableFrom(LxcDetailViewModel::class.java)) {
                        return LxcDetailViewModel(
                            vmid = vmid,
                            nodeName = nodeName,
                            repository = lxcRepository,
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
    val uiState by lxcDetailViewModel.uiState.collectAsState()
    val container = uiState.container
    fun mutationTargetSummary(): String = String.format(
        mutationTargetTemplate,
        container?.name.orEmpty(),
        vmid,
        uiState.nodeName?.takeIf { it.isNotBlank() } ?: nodeName
    )
    val errorMessage = uiState.errorMessage
    val cpu = container?.cpu ?: 0.0
    val ram = container?.mem ?: 0L
    val maxRam = container?.maxmem ?: 0L
    val isUpdatingResources = false
    var showCpuConfigDialog by remember { mutableStateOf(false) }
    var showRamConfigDialog by remember { mutableStateOf(false) }
    var tempCpuCores by remember(container?.vmid, container?.cpus) {
        mutableStateOf(container?.cpus ?: 1)
    }
    var tempRamAllocation by remember(container?.vmid, container?.maxmem) {
        mutableStateOf(container?.maxmem ?: 512L * 1024L * 1024L)
    }
    var showEditDialog by remember { mutableStateOf(false) }
    var editHostnameInput by remember { mutableStateOf("") }
    var editCoresInput by remember { mutableStateOf("") }
    var editMemoryInput by remember { mutableStateOf("") }
    var editTagsInput by remember { mutableStateOf("") }
    var editValidationError by remember { mutableStateOf<String?>(null) }
    var showMigrationDialog by remember { mutableStateOf(false) }
    var migrationTargetInput by remember { mutableStateOf("") }
    var migrationOnlineInput by remember { mutableStateOf(false) }
    var migrationValidationError by remember { mutableStateOf<String?>(null) }
    val resourceApiNotImplMsg = stringResource(R.string.container_resource_api_not_implemented)

    LaunchedEffect(uiState.pendingSnapshotActionNotice) {
        val notice = uiState.pendingSnapshotActionNotice ?: return@LaunchedEffect
        val message = if (notice.errorMessage != null) {
            String.format(snapshotActionErrorTemplate, notice.errorMessage)
        } else {
            val template = when (notice.action) {
                LxcSnapshotAction.Create -> snapshotCreateSuccessTemplate
                LxcSnapshotAction.Delete -> snapshotDeleteSuccessTemplate
                LxcSnapshotAction.Rollback -> snapshotRollbackSuccessTemplate
                LxcSnapshotAction.UpdateDescription -> snapshotCreateSuccessTemplate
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
        lxcDetailViewModel.consumeSnapshotActionNotice()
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
        lxcDetailViewModel.consumeConfigUpdateNotice()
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
            actionLabel = snapshotViewTaskLabel.takeIf { taskRoute != null }
        )
        if (result == SnackbarResult.ActionPerformed && taskRoute != null) {
            navController.navigate(taskRoute)
        }
        lxcDetailViewModel.consumeMigrationNotice()
    }

    fun openEditDialog() {
        val current = uiState.container ?: return
        editHostnameInput = current.name
        editCoresInput = current.cpus.toString()
        editMemoryInput = (current.maxmem / BYTES_PER_MEGABYTE).toString()
        editTagsInput = current.tags.orEmpty()
        editValidationError = null
        showEditDialog = true
    }

    fun openMigrationDialog() {
        migrationTargetInput = uiState.migrationTargets.firstOrNull().orEmpty()
        migrationOnlineInput = uiState.container?.status.equals("running", ignoreCase = true)
        migrationValidationError = null
        showMigrationDialog = true
    }

    fun changedFieldLabels(fields: List<LxcConfigField>): String {
        return fields.joinToString(", ") { field ->
            when (field) {
                LxcConfigField.Hostname -> editFieldHostname
                LxcConfigField.Cores -> editFieldCores
                LxcConfigField.Memory -> editFieldMemory
                LxcConfigField.Tags -> editFieldTags
            }
        }
    }

    fun showDeleteSnapshotConfirmation(snapshot: LxcSnapshot) {
        if (snapshot.name.equals(CURRENT_SNAPSHOT_NAME, ignoreCase = true)) return
        viewModel.showConfirmationDialog(
            MainViewModel.ConfirmationDialog(
                title = snapshotDeleteTitle,
                message = String.format(snapshotDeleteMessageTemplate, snapshot.name) +
                    "\n\n" + mutationTargetSummary(),
                onConfirm = {
                    viewModel.hideConfirmationDialog()
                    lxcDetailViewModel.deleteSnapshot(snapshot)
                },
                onDismiss = { viewModel.hideConfirmationDialog() }
            )
        )
    }

    fun showRollbackSnapshotConfirmation(snapshot: LxcSnapshot) {
        if (snapshot.name.equals(CURRENT_SNAPSHOT_NAME, ignoreCase = true)) return
        viewModel.showConfirmationDialog(
            MainViewModel.ConfirmationDialog(
                title = snapshotRollbackTitle,
                message = String.format(snapshotRollbackMessageTemplate, snapshot.name) +
                    "\n\n" + mutationTargetSummary(),
                onConfirm = {
                    viewModel.hideConfirmationDialog()
                    lxcDetailViewModel.rollbackSnapshot(snapshot)
                },
                onDismiss = { viewModel.hideConfirmationDialog() }
            )
        )
    }

    LaunchedEffect(lxcDetailViewModel) {
        lxcDetailViewModel.loadContainer()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.container_details_title, vmid)) },
                navigationIcon = {
                    IconButton(onClick = { navController.navigateUp() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.container_back))
                    }
                },
                actions = {
                    IconButton(
                        onClick = { lxcDetailViewModel.loadContainer(showLoading = false) },
                        enabled = !uiState.isLoading && !uiState.isRefreshing
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.container_refresh))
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
        } else if (container != null) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Container Info Section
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
                                text = stringResource(R.string.container_information),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(stringResource(R.string.container_name_label, container.name))
                            Text(stringResource(R.string.container_id_label, container.vmid))
                            Text(
                                text = stringResource(R.string.container_status_label, container.status),
                                color = when (container.status) {
                                    "running" -> Color.Green
                                    "stopped" -> Color.Red
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                            Text(stringResource(R.string.container_uptime_hours, (container.uptime / 3600).toInt()))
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

                // Current Resource Usage Section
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
                                text = stringResource(R.string.container_current_resource_usage),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(stringResource(R.string.container_cpu_usage, (cpu * 100).format(1)))
                            Text(stringResource(R.string.container_cpu_cores_count, container.cpus))
                            Text(stringResource(R.string.container_ram_usage, formatBytes(ram)))
                            Text(stringResource(R.string.container_ram_allocated, formatBytes(maxRam)))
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
                                        R.string.container_snapshot_last_task_action,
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
                                        modifier = Modifier.testTag(LXC_DETAIL_SNAPSHOT_VIEW_TASK_TAG),
                                        onClick = { navController.navigate(taskRoute) }
                                    ) {
                                        Icon(Icons.Default.Info, contentDescription = snapshotViewTaskLabel)
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(snapshotViewTaskLabel)
                                    }
                                }
                            }
                        }
                    }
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
                                        Text(snapshotViewTaskLabel)
                                    }
                                }
                            }
                        }
                    }
                }

                // Resource Management Section
                item {
                    LxcSnapshotsCard(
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
                            lxcDetailViewModel.loadSnapshots(showLoading = false)
                        },
                        onDelete = ::showDeleteSnapshotConfirmation,
                        onRollback = ::showRollbackSnapshotConfirmation,
                        createEnabled = uiState.snapshotActionInProgress == null
                    )
                }

                // Resource Management Section
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.container_resource_management),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )

                            // CPU Configuration Card
                            ResourceCard(
                                title = stringResource(R.string.container_cpu_cores),
                                currentValue = stringResource(R.string.container_cores_allocated, container.cpus),
                                icon = Icons.Filled.Memory,
                                onClick = { showCpuConfigDialog = true },
                                enabled = false
                            )

                            // RAM Configuration Card
                            ResourceCard(
                                title = stringResource(R.string.container_ram_allocation),
                                currentValue = stringResource(R.string.container_bytes_allocated, formatBytes(maxRam)),
                                icon = Icons.Filled.Storage,
                                onClick = { showRamConfigDialog = true },
                                enabled = false
                            )

                            Text(
                                text = resourceApiNotImplMsg,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            // Apply Changes Button
                            Button(
                                onClick = {},
                                enabled = false,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (isUpdatingResources) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Icon(Icons.Filled.Save, contentDescription = null)
                                }
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.container_apply_resource_changes))
                            }
                        }
                    }
                }

                // Action Buttons Section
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
                                text = stringResource(R.string.container_actions),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )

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
                                    text = stringResource(R.string.container_migrate_targets_loading),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            uiState.migrationTargetsErrorMessage?.let {
                                Text(
                                    text = stringResource(R.string.container_migrate_targets_error, it),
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

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = {},
                                    enabled = false,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Filled.PlayArrow, contentDescription = null)
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(R.string.container_start))
                                }

                                Button(
                                    onClick = {},
                                    enabled = false,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Filled.Stop, contentDescription = null)
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(R.string.container_stop))
                                }
                            }

                            OutlinedButton(
                                onClick = {},
                                enabled = false,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Filled.Terminal, contentDescription = null)
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.container_open_console))
                            }
                        }
                    }
                }

                // Error Message
                if (errorMessage != null) {
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer
                            )
                        ) {
                            Text(
                                text = errorMessage,
                                modifier = Modifier.padding(16.dp),
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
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
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Icon(
                        Icons.Filled.Error,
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
                        Text(stringResource(R.string.container_go_back))
                    }
                }
            }
        }
    }

    // CPU Configuration Dialog
    if (showCpuConfigDialog) {
        AlertDialog(
            onDismissRequest = { showCpuConfigDialog = false },
            title = { Text(stringResource(R.string.container_configure_cpu_cores)) },
            text = {
                Column {
                    Text(stringResource(R.string.container_current_allocation_cores, container?.cpus ?: 0))
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(stringResource(R.string.container_enter_cpu_cores))
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = tempCpuCores.toString(),
                        onValueChange = {
                            val value = it.toIntOrNull() ?: 1
                            tempCpuCores = value.coerceIn(1, 32)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        placeholder = { Text(stringResource(R.string.container_cpu_cores_placeholder)) }
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showCpuConfigDialog = false
                    }
                ) {
                    Text(stringResource(R.string.container_apply))
                }
            },
            dismissButton = {
                TextButton(onClick = { showCpuConfigDialog = false }) {
                    Text(stringResource(R.string.container_cancel))
                }
            }
        )
    }

    // RAM Configuration Dialog
    if (showRamConfigDialog) {
        AlertDialog(
            onDismissRequest = { showRamConfigDialog = false },
            title = { Text(stringResource(R.string.container_configure_ram_allocation)) },
            text = {
                Column {
                    Text(stringResource(R.string.container_current_allocation_bytes, formatBytes(container?.maxmem ?: 0)))
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(stringResource(R.string.container_enter_ram_mb))
                    Spacer(modifier = Modifier.height(8.dp))
                    var ramInputText by remember { mutableStateOf((tempRamAllocation / 1024 / 1024).toString()) }

                    OutlinedTextField(
                        value = ramInputText,
                        onValueChange = { input ->
                            // Only allow digits
                            val cleanInput = input.filter { it.isDigit() }
                            ramInputText = cleanInput

                            // Update the actual value only if input is valid
                            if (cleanInput.isNotEmpty()) {
                                val value = cleanInput.toIntOrNull() ?: 512
                                val mbValue = value.coerceIn(128, 65536)
                                tempRamAllocation = (mbValue * 1024 * 1024).toLong()
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        placeholder = { Text(stringResource(R.string.container_ram_placeholder)) }
                    )
                    Text("${formatBytes(tempRamAllocation)}", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRamConfigDialog = false
                    }
                ) {
                    Text(stringResource(R.string.container_apply))
                }
            },
            dismissButton = {
                TextButton(onClick = { showRamConfigDialog = false }) {
                    Text(stringResource(R.string.container_cancel))
                }
            }
        )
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
                                    lxcDetailViewModel.createSnapshot(snapshotNameInput, snapshotDescriptionInput)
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
                        value = editHostnameInput,
                        onValueChange = { editHostnameInput = it },
                        label = { Text(editFieldHostname) },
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
                            val validation = lxcDetailViewModel.validateConfigEdit(
                                editHostnameInput,
                                editCoresInput,
                                editMemoryInput,
                                editTagsInput
                            )
                        ) {
                            is LxcConfigEditValidation.Invalid -> {
                                editValidationError = validation.message
                            }
                            is LxcConfigEditValidation.Valid -> {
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
                                            lxcDetailViewModel.applyConfigEdit(validation.edit)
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
                    Text(stringResource(R.string.container_migrate_target))
                    Box {
                        TextButton(
                            onClick = { targetMenuExpanded = true },
                            enabled = uiState.migrationTargets.isNotEmpty()
                        ) {
                            Text(migrationTargetInput.ifBlank {
                                stringResource(R.string.container_migrate_target_empty)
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
                        when (val validation = lxcDetailViewModel.validateMigrationTarget(migrationTargetInput)) {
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
                                            lxcDetailViewModel.migrate(validation.target, migrationOnlineInput)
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
private fun LxcSnapshotsCard(
    snapshots: List<LxcSnapshot>,
    isLoading: Boolean,
    isRefreshing: Boolean,
    errorMessage: String?,
    actionInProgress: LxcSnapshotActionInProgress?,
    onCreate: () -> Unit,
    onRefresh: () -> Unit,
    onDelete: (LxcSnapshot) -> Unit,
    onRollback: (LxcSnapshot) -> Unit,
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
                    text = stringResource(R.string.container_snapshots_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onCreate, enabled = createEnabled && !isLoading && !isRefreshing) {
                    Text(stringResource(R.string.container_snapshot_create))
                }
                IconButton(
                    onClick = onRefresh,
                    enabled = !isLoading && !isRefreshing
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.container_snapshots_refresh))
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
                        Text(stringResource(R.string.container_snapshots_loading))
                    }
                }
                else -> {
                    errorMessage?.let {
                        Text(
                            text = stringResource(R.string.container_snapshots_error, it),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    if (snapshots.isEmpty()) {
                        Text(
                            text = stringResource(R.string.container_snapshots_empty),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    snapshots.forEach { snapshot ->
                        LxcSnapshotRow(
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
private fun LxcSnapshotRow(
    snapshot: LxcSnapshot,
    actionInProgress: LxcSnapshotActionInProgress?,
    onDelete: (LxcSnapshot) -> Unit,
    onRollback: (LxcSnapshot) -> Unit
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
                    R.string.container_snapshot_detail,
                    formatSnapshotTime(snapshot.snaptime),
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
                text = stringResource(R.string.container_snapshot_current),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary
            )
        }
        IconButton(
            onClick = { onRollback(snapshot) },
            enabled = !isCurrent && !actionBusy,
            modifier = Modifier.testTag(LXC_DETAIL_SNAPSHOT_ROLLBACK_TAG)
        ) {
            Icon(Icons.Filled.Restore, contentDescription = stringResource(R.string.container_snapshot_rollback))
        }
        IconButton(
            onClick = { onDelete(snapshot) },
            enabled = !isCurrent && !actionBusy,
            modifier = Modifier.testTag(LXC_DETAIL_SNAPSHOT_DELETE_TAG)
        ) {
            Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.container_snapshot_delete))
        }
    }
}

@Composable
private fun LxcSnapshotAction.toDisplayLabel(): String {
    return when (this) {
        LxcSnapshotAction.Create -> stringResource(R.string.container_snapshot_create)
        LxcSnapshotAction.Delete -> stringResource(R.string.container_snapshot_delete)
        LxcSnapshotAction.Rollback -> stringResource(R.string.container_snapshot_rollback)
        LxcSnapshotAction.UpdateDescription -> stringResource(R.string.container_snapshot_create)
    }
}

const val LXC_DETAIL_SNAPSHOT_VIEW_TASK_TAG = "lxc_detail_snapshot_view_task"
const val LXC_DETAIL_SNAPSHOT_DELETE_TAG = "lxc_detail_snapshot_delete"
const val LXC_DETAIL_SNAPSHOT_ROLLBACK_TAG = "lxc_detail_snapshot_rollback"
private const val CURRENT_SNAPSHOT_NAME = "current"
private const val BYTES_PER_MEGABYTE = 1024L * 1024L

// Helper function to format bytes
fun formatBytes(bytes: Long): String {
    return when {
        bytes >= 1024 * 1024 * 1024 -> "${(bytes.toDouble() / 1024 / 1024 / 1024).format(1)}GB"
        bytes >= 1024 * 1024 -> "${(bytes.toDouble() / 1024 / 1024).format(1)}MB"
        bytes >= 1024 -> "${(bytes.toDouble() / 1024).format(1)}KB"
        else -> "${bytes}B"
    }
}

private fun formatSnapshotTime(snaptime: Long?): String {
    val seconds = snaptime?.takeIf { it > 0 } ?: return "-"
    return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(seconds * 1000L))
}

private fun buildLxcActionMessage(
    notice: LxcActionNotice,
    startSuccessTemplate: String,
    startErrorTemplate: String,
    shutdownSuccessTemplate: String,
    shutdownErrorTemplate: String,
    stopSuccessTemplate: String,
    stopErrorTemplate: String,
    rebootSuccessTemplate: String,
    rebootErrorTemplate: String,
    deleteSuccessTemplate: String,
    deleteErrorTemplate: String,
    taskIdLabel: String
): String {
    val baseMessage = if (notice.errorMessage == null) {
        when (notice.action) {
            LxcPowerAction.Start -> String.format(startSuccessTemplate, notice.containerName)
            LxcPowerAction.Shutdown -> String.format(shutdownSuccessTemplate, notice.containerName)
            LxcPowerAction.Stop -> String.format(stopSuccessTemplate, notice.containerName)
            LxcPowerAction.Reboot -> String.format(rebootSuccessTemplate, notice.containerName)
            LxcPowerAction.Delete -> String.format(deleteSuccessTemplate, notice.containerName)
        }
    } else {
        when (notice.action) {
            LxcPowerAction.Start -> String.format(startErrorTemplate, notice.errorMessage)
            LxcPowerAction.Shutdown -> String.format(shutdownErrorTemplate, notice.errorMessage)
            LxcPowerAction.Stop -> String.format(stopErrorTemplate, notice.errorMessage)
            LxcPowerAction.Reboot -> String.format(rebootErrorTemplate, notice.errorMessage)
            LxcPowerAction.Delete -> String.format(deleteErrorTemplate, notice.errorMessage)
        }
    }

    return notice.taskId?.let { "$baseMessage\n$taskIdLabel: $it" } ?: baseMessage
}

@Composable
private fun LxcPowerAction.toDisplayLabel(): String {
    return when (this) {
        LxcPowerAction.Start -> stringResource(R.string.container_start)
        LxcPowerAction.Shutdown -> stringResource(R.string.container_shutdown)
        LxcPowerAction.Stop -> stringResource(R.string.container_stop)
        LxcPowerAction.Reboot -> stringResource(R.string.container_reboot)
        LxcPowerAction.Delete -> stringResource(R.string.container_delete)
    }
}

// Helper function to format time ago
fun formatTimeAgo(timestamp: Long): String {
    val now = System.currentTimeMillis()
    val diff = now - timestamp

    return when {
        diff < 60000 -> "Just now"
        diff < 3600000 -> "${diff / 60000}m ago"
        diff < 86400000 -> "${diff / 3600000}h ago"
        else -> "${diff / 86400000}d ago"
    }
}

// Helper function to format uptime
fun formatUptime(uptime: Long): String {
    return when {
        uptime < 60 -> "${uptime}s"
        uptime < 3600 -> "${uptime / 60}m"
        uptime < 86400 -> "${uptime / 3600}h"
        else -> "${uptime / 86400}d"
    }
}

@Composable
fun ResourceCard(
    title: String,
    currentValue: String,
    icon: ImageVector,
    onClick: () -> Unit,
    enabled: Boolean = true
) {
    val contentColor = if (enabled) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onClick() },
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Icon
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .background(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(20.dp)
                )
            }

            // Content
            Column(
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = currentValue,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = contentColor
                )
            }

            // Edit indicator
            Icon(
                imageVector = Icons.Filled.Edit,
                contentDescription = stringResource(R.string.container_edit),
                tint = contentColor,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
