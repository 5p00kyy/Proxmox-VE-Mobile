package com.proxmoxmobile.presentation.screens.guestcreation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Error
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel as composeViewModel
import androidx.navigation.NavController
import com.proxmoxmobile.R
import com.proxmoxmobile.data.lxc.LxcRepository
import com.proxmoxmobile.data.lxc.ProxmoxLxcApi
import com.proxmoxmobile.data.model.GuestType
import com.proxmoxmobile.data.network.NetworkRepository
import com.proxmoxmobile.data.network.ProxmoxNetworkApi
import com.proxmoxmobile.data.resource.ProxmoxResourceIndexApi
import com.proxmoxmobile.data.resource.ResourceIndexRepository
import com.proxmoxmobile.data.storage.ProxmoxStorageApi
import com.proxmoxmobile.data.storage.StorageRepository
import com.proxmoxmobile.data.vm.ProxmoxVmApi
import com.proxmoxmobile.data.vm.VmRepository
import com.proxmoxmobile.presentation.navigation.Screen
import com.proxmoxmobile.presentation.viewmodel.MainViewModel

const val GUEST_CREATION_COMPLETED_KEY = "guest_creation_completed"
const val GUEST_CREATE_VMID_TAG = "guest_create_vmid"
const val GUEST_CREATE_CONTINUE_TAG = "guest_create_continue"
const val GUEST_CREATE_CONFIRM_TAG = "guest_create_confirm"

data class GuestCreationRepositories(
    val vmRepository: VmRepository,
    val lxcRepository: LxcRepository,
    val resourceIndexRepository: ResourceIndexRepository,
    val storageRepository: StorageRepository,
    val networkRepository: NetworkRepository
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GuestCreationScreen(
    navController: NavController,
    viewModel: MainViewModel,
    nodeName: String,
    guestType: GuestType,
    repositoriesOverride: GuestCreationRepositories? = null
) {
    val defaultRepositories = remember(viewModel) {
        GuestCreationRepositories(
            vmRepository = VmRepository(ProxmoxVmApi { viewModel.getApiService() }),
            lxcRepository = LxcRepository(ProxmoxLxcApi { viewModel.getApiService() }),
            resourceIndexRepository = ResourceIndexRepository(
                ProxmoxResourceIndexApi { viewModel.getApiService() }
            ),
            storageRepository = StorageRepository(ProxmoxStorageApi { viewModel.getApiService() }),
            networkRepository = NetworkRepository(ProxmoxNetworkApi { viewModel.getApiService() })
        )
    }
    val repositories = repositoriesOverride ?: defaultRepositories
    val messages = GuestCreationMessages(
        invalidNode = stringResource(R.string.guest_create_invalid_node),
        vmidInvalid = stringResource(R.string.guest_create_vmid_invalid),
        nameRequired = stringResource(R.string.guest_create_name_required),
        coresInvalid = stringResource(R.string.guest_create_cores_invalid),
        memoryInvalid = stringResource(R.string.guest_create_memory_invalid),
        diskSizeInvalid = stringResource(R.string.guest_create_disk_size_invalid),
        storageRequired = stringResource(R.string.guest_create_storage_required),
        storageUnavailable = stringResource(R.string.guest_create_storage_unavailable),
        bridgeRequired = stringResource(R.string.guest_create_bridge_required),
        bridgeUnavailable = stringResource(R.string.guest_create_bridge_unavailable),
        templateRequired = stringResource(R.string.guest_create_template_required),
        templateUnavailable = stringResource(R.string.guest_create_template_unavailable),
        indexUnavailable = stringResource(R.string.guest_create_index_unavailable),
        nodeOffline = stringResource(R.string.guest_create_node_offline),
        vmidExists = stringResource(R.string.guest_create_vmid_exists),
        taskMissing = stringResource(R.string.guest_create_task_missing)
    )
    val guestCreationViewModel: GuestCreationViewModel = composeViewModel(
        key = "guest-create-$nodeName-${guestType.apiValue}",
        factory = remember(nodeName, guestType, repositories, messages) {
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    if (modelClass.isAssignableFrom(GuestCreationViewModel::class.java)) {
                        return GuestCreationViewModel(
                            nodeName = nodeName,
                            guestType = guestType,
                            vmRepository = repositories.vmRepository,
                            lxcRepository = repositories.lxcRepository,
                            resourceIndexRepository = repositories.resourceIndexRepository,
                            storageRepository = repositories.storageRepository,
                            networkRepository = repositories.networkRepository,
                            messages = messages,
                            taskTracker = viewModel.taskTracker
                        ) as T
                    }
                    throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
                }
            }
        }
    )
    val uiState by guestCreationViewModel.uiState.collectAsState()
    val guestLabel = if (guestType == GuestType.Qemu) {
        stringResource(R.string.guest_create_vm)
    } else {
        stringResource(R.string.guest_create_lxc)
    }
    val nameLabel = if (guestType == GuestType.Qemu) {
        stringResource(R.string.guest_create_name)
    } else {
        stringResource(R.string.guest_create_hostname)
    }
    val title = if (guestType == GuestType.Qemu) {
        stringResource(R.string.guest_create_title_vm, nodeName)
    } else {
        stringResource(R.string.guest_create_title_lxc, nodeName)
    }
    val submission = uiState.submission
    val choicesError = uiState.choicesError

    LaunchedEffect(guestCreationViewModel) {
        guestCreationViewModel.loadChoices()
    }

    LaunchedEffect(submission) {
        val taskReference = submission?.taskReference ?: return@LaunchedEffect
        navController.previousBackStackEntry?.savedStateHandle?.set(
            GUEST_CREATION_COMPLETED_KEY,
            true
        )
        guestCreationViewModel.consumeSubmission()
        navController.navigate(
            Screen.TaskDetail.createRoute(taskReference.node, taskReference.upid)
        ) {
            popUpTo(Screen.GuestCreate.route) { inclusive = true }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = { navController.navigateUp() }) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.guest_create_back)
                        )
                    }
                }
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = if (uiState.step == GuestCreationStep.Form) {
                    stringResource(R.string.guest_create_step_details)
                } else {
                    stringResource(R.string.guest_create_step_review)
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            if (!choicesError.isNullOrBlank()) {
                ErrorCard(stringResource(R.string.guest_create_choices_error, choicesError))
            }
            if (!uiState.errorMessage.isNullOrBlank()) {
                ErrorCard(uiState.errorMessage)
            }

            if (uiState.step == GuestCreationStep.Form) {
                GuestCreationFormContent(
                    state = uiState,
                    guestType = guestType,
                    nameLabel = nameLabel,
                    onFormChanged = guestCreationViewModel::updateForm
                )
                if (uiState.isLoadingChoices) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.padding(end = 8.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.guest_create_loading_choices))
                    }
                }
                Button(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(GUEST_CREATE_CONTINUE_TAG),
                    onClick = guestCreationViewModel::continueToReview,
                    enabled = !uiState.isLoadingChoices && !uiState.isValidating && !uiState.isSubmitting
                ) {
                    if (uiState.isValidating) {
                        CircularProgressIndicator(modifier = Modifier.padding(end = 8.dp), strokeWidth = 2.dp)
                    }
                    Text(stringResource(R.string.guest_create_continue))
                }
            } else {
                GuestCreationReviewContent(
                    state = uiState,
                    guestLabel = guestLabel,
                    nameLabel = nameLabel,
                    onBack = guestCreationViewModel::backToForm,
                    onConfirm = guestCreationViewModel::submit
                )
            }
        }
    }
}

@Composable
private fun GuestCreationFormContent(
    state: GuestCreationUiState,
    guestType: GuestType,
    nameLabel: String,
    onFormChanged: (GuestCreationForm) -> Unit
) {
    val form = state.form
    OutlinedTextField(
        value = form.vmid,
        onValueChange = { onFormChanged(form.copy(vmid = it)) },
        label = { Text(stringResource(R.string.guest_create_vmid)) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(GUEST_CREATE_VMID_TAG)
    )
    OutlinedTextField(
        value = form.name,
        onValueChange = { onFormChanged(form.copy(name = it)) },
        label = { Text(nameLabel) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
            value = form.cores,
            onValueChange = { onFormChanged(form.copy(cores = it)) },
            label = { Text(stringResource(R.string.guest_create_cores)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            modifier = Modifier.weight(1f)
        )
        OutlinedTextField(
            value = form.memoryMb,
            onValueChange = { onFormChanged(form.copy(memoryMb = it)) },
            label = { Text(stringResource(R.string.guest_create_memory_mb)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            modifier = Modifier.weight(1f)
        )
    }
    OutlinedTextField(
        value = form.diskSizeGb,
        onValueChange = { onFormChanged(form.copy(diskSizeGb = it)) },
        label = { Text(stringResource(R.string.guest_create_disk_size_gb)) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    ChoiceField(
        label = stringResource(R.string.guest_create_storage),
        selected = form.storage,
        options = state.storageChoices.map { it.storage },
        onSelected = { onFormChanged(form.copy(storage = it)) }
    )
    ChoiceField(
        label = stringResource(R.string.guest_create_bridge),
        selected = form.bridge,
        options = state.bridgeChoices.map { it.iface },
        onSelected = { onFormChanged(form.copy(bridge = it)) }
    )
    if (guestType == GuestType.Lxc) {
        ChoiceField(
            label = stringResource(R.string.guest_create_template),
            selected = form.template,
            options = state.templateChoices.map { it.volid },
            onSelected = { onFormChanged(form.copy(template = it)) }
        )
    }
}

@Composable
private fun GuestCreationReviewContent(
    state: GuestCreationUiState,
    guestLabel: String,
    nameLabel: String,
    onBack: () -> Unit,
    onConfirm: () -> Unit
) {
    val review = state.review ?: return
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = stringResource(
                    R.string.guest_create_review_summary,
                    guestLabel,
                    review.vmid,
                    state.nodeName
                ),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            ReviewRow(nameLabel, review.name)
            ReviewRow(stringResource(R.string.guest_create_cores), review.cores.toString())
            ReviewRow(
                stringResource(R.string.guest_create_memory_mb),
                review.memoryMb.toString()
            )
            ReviewRow(
                stringResource(R.string.guest_create_disk_size_gb),
                review.diskSizeGb.toString()
            )
            ReviewRow(stringResource(R.string.guest_create_storage), review.storageName)
            ReviewRow(stringResource(R.string.guest_create_bridge), review.bridgeName)
            review.template?.let {
                ReviewRow(stringResource(R.string.guest_create_template), it)
            }
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        OutlinedButton(
            onClick = onBack,
            enabled = !state.isSubmitting,
            modifier = Modifier.weight(1f)
        ) {
            Text(stringResource(R.string.guest_create_edit))
        }
        Button(
            onClick = onConfirm,
            enabled = !state.isSubmitting,
            modifier = Modifier
                .weight(1f)
                .testTag(GUEST_CREATE_CONFIRM_TAG)
        ) {
            if (state.isSubmitting) {
                CircularProgressIndicator(modifier = Modifier.padding(end = 8.dp), strokeWidth = 2.dp)
            }
            Text(stringResource(R.string.guest_create_confirm))
        }
    }
}

@Composable
private fun ReviewRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "$label:",
            modifier = Modifier.weight(1f),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(text = value, modifier = Modifier.weight(1f))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChoiceField(
    label: String,
    selected: String,
    options: List<String>,
    onSelected: (String) -> Unit
) {
    var expanded by remember(label) { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { if (options.isNotEmpty()) expanded = !expanded }
    ) {
        OutlinedTextField(
            value = selected.ifBlank { stringResource(R.string.guest_create_select_choice) },
            onValueChange = {},
            readOnly = true,
            enabled = options.isNotEmpty(),
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .menuAnchor()
                .fillMaxWidth()
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option) },
                    onClick = {
                        expanded = false
                        onSelected(option)
                    }
                )
            }
        }
    }
}

@Composable
private fun ErrorCard(message: String?) {
    if (message.isNullOrBlank()) return
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.Error, contentDescription = null)
            Text(
                text = message,
                modifier = Modifier.padding(start = 8.dp),
                color = MaterialTheme.colorScheme.onErrorContainer
            )
        }
    }
}
