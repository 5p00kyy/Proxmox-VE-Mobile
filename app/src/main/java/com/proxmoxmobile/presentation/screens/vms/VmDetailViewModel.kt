package com.proxmoxmobile.presentation.screens.vms

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.proxmoxmobile.data.model.QemuMigrationRequest
import com.proxmoxmobile.data.model.TaskReference
import com.proxmoxmobile.data.model.VirtualMachine
import com.proxmoxmobile.data.model.VmSnapshot
import com.proxmoxmobile.data.model.VMSnapshotCreateRequest
import com.proxmoxmobile.data.model.VMConfigUpdateRequest
import com.proxmoxmobile.data.resource.ResourceIndexRepository
import com.proxmoxmobile.data.resource.ResourceIndexResult
import com.proxmoxmobile.data.task.TaskTracker
import com.proxmoxmobile.data.vm.VmConfigEntry
import com.proxmoxmobile.data.vm.VmSnapshotAction
import com.proxmoxmobile.data.vm.VmRepository
import com.proxmoxmobile.data.vm.VmResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class VmDetailViewModel(
    private val vmid: Int,
    private val nodeName: String,
    private val repository: VmRepository,
    private val clock: () -> Long = System::currentTimeMillis,
    private val taskTracker: TaskTracker? = null,
    private val snapshotNameRequiredMessage: String = "Snapshot name is required",
    private val currentSnapshotUnavailableMessage: String = "The current snapshot cannot be changed",
    private val duplicateSnapshotMessage: String = "A snapshot with this name already exists",
    private val snapshotActionInProgressMessage: String = "A snapshot action is already in progress",
    private val resourceIndexRepository: ResourceIndexRepository? = null
) : ViewModel() {
    private val _uiState = MutableStateFlow(
        VmDetailUiState(
            vmid = vmid,
            nodeName = nodeName.trim().takeIf { it.isNotBlank() }
        )
    )
    val uiState: StateFlow<VmDetailUiState> = _uiState.asStateFlow()

    fun loadVirtualMachine(showLoading: Boolean = true) {
        viewModelScope.launch {
            if (showLoading) {
                _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            } else {
                _uiState.update { it.copy(isRefreshing = true, errorMessage = null) }
            }

            when (
                val result = repository.getVirtualMachineDetail(
                    nodeName = nodeName,
                    vmid = vmid
                )
            ) {
                is VmResult.Success -> {
                    val resolvedNodeName = result.data.nodeName
                    _uiState.update {
                        it.copy(
                            nodeName = resolvedNodeName,
                            virtualMachine = result.data.virtualMachine,
                            isLoading = false,
                            isRefreshing = false,
                            errorMessage = null,
                            lastRefreshTimeMillis = clock()
                        )
                    }
                    loadSnapshotsForNode(
                        nodeName = resolvedNodeName,
                        showLoading = showLoading
                    )
                    loadConfigForNode(
                        nodeName = resolvedNodeName,
                        showLoading = showLoading
                    )
                    loadMigrationTargetsForNode(resolvedNodeName)
                }
                is VmResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isRefreshing = false,
                            errorMessage = result.message
                        )
                    }
                }
            }
        }
    }

    fun loadSnapshots(showLoading: Boolean = true) {
        val node = _uiState.value.nodeName?.takeIf { it.isNotBlank() } ?: return
        viewModelScope.launch {
            loadSnapshotsForNode(
                nodeName = node,
                showLoading = showLoading
            )
        }
    }

    fun loadConfig(showLoading: Boolean = true) {
        val node = _uiState.value.nodeName?.takeIf { it.isNotBlank() } ?: return
        viewModelScope.launch {
            loadConfigForNode(
                nodeName = node,
                showLoading = showLoading
            )
        }
    }

    fun validateConfigEdit(
        nameInput: String,
        coresInput: String,
        memoryMbInput: String,
        tagsInput: String
    ): VmConfigEditValidation {
        val current = _uiState.value.virtualMachine
            ?: return VmConfigEditValidation.Invalid("VM values are not loaded")
        val name = nameInput.trim()
        val cores = coresInput.trim().toIntOrNull()
        val memoryMb = memoryMbInput.trim().toIntOrNull()
        val tags = tagsInput.trim()

        if (name.isBlank()) return VmConfigEditValidation.Invalid("Name must not be blank")
        if (cores == null || cores <= 0) {
            return VmConfigEditValidation.Invalid("Cores must be greater than zero")
        }
        if (memoryMb == null || memoryMb <= 0) {
            return VmConfigEditValidation.Invalid("Memory must be greater than zero")
        }

        val currentTags = current.tags?.trim().orEmpty()
        val changedFields = buildList {
            if (name != current.name) add(VmConfigField.Name)
            if (cores != current.cpus) add(VmConfigField.Cores)
            if (memoryMb.toLong() * BYTES_PER_MEGABYTE != current.maxmem) add(VmConfigField.Memory)
            if (tags != currentTags) add(VmConfigField.Tags)
        }
        if (changedFields.isEmpty()) {
            return VmConfigEditValidation.Invalid("No configuration changes were made")
        }

        return VmConfigEditValidation.Valid(
            VmConfigEdit(
                name = name,
                cores = cores,
                memoryMb = memoryMb,
                tags = tags,
                changedFields = changedFields,
                request = VMConfigUpdateRequest(
                    name = name.takeIf { it != current.name },
                    cores = cores.takeIf { it != current.cpus },
                    memory = memoryMb.takeIf {
                        it.toLong() * BYTES_PER_MEGABYTE != current.maxmem
                    },
                    tags = tags.takeIf { it != currentTags }
                )
            )
        )
    }

    fun applyConfigEdit(edit: VmConfigEdit) {
        if (_uiState.value.configUpdateInProgress) return
        _uiState.update {
            it.copy(
                configUpdateInProgress = true,
                configErrorMessage = null,
                pendingConfigUpdateNotice = null
            )
        }
        viewModelScope.launch {
            val node = _uiState.value.nodeName?.takeIf { it.isNotBlank() } ?: nodeName.trim()
            when (val result = repository.updateVMConfig(node, vmid, edit.request)) {
                is VmResult.Success -> {
                    _uiState.update { state ->
                        state.copy(
                            virtualMachine = state.virtualMachine?.copy(
                                name = edit.name,
                                cpus = edit.cores,
                                maxmem = edit.memoryMb.toLong() * BYTES_PER_MEGABYTE,
                                tags = edit.tags.takeIf { it.isNotBlank() }
                            ),
                            configUpdateInProgress = false,
                            configErrorMessage = null,
                            pendingConfigUpdateNotice = VmConfigUpdateNotice()
                        )
                    }
                    loadConfig(showLoading = false)
                }
                is VmResult.Error -> {
                    _uiState.update {
                        it.copy(
                            configUpdateInProgress = false,
                            configErrorMessage = result.message,
                            pendingConfigUpdateNotice = VmConfigUpdateNotice(errorMessage = result.message)
                        )
                    }
                }
            }
        }
    }

    fun consumeConfigUpdateNotice() {
        _uiState.update { it.copy(pendingConfigUpdateNotice = null) }
    }

    fun loadMigrationTargets() {
        val source = _uiState.value.nodeName?.takeIf { it.isNotBlank() } ?: return
        viewModelScope.launch {
            loadMigrationTargetsForNode(source)
        }
    }

    fun validateMigrationTarget(target: String): MigrationTargetValidation {
        val normalizedTarget = target.trim()
        val source = _uiState.value.nodeName?.trim().orEmpty()
        if (normalizedTarget.isBlank()) {
            return MigrationTargetValidation.Invalid("Migration target is required")
        }
        if (normalizedTarget.equals(source, ignoreCase = true)) {
            return MigrationTargetValidation.Invalid("Migration target must differ from source node")
        }
        if (normalizedTarget !in _uiState.value.migrationTargets) {
            return MigrationTargetValidation.Invalid("Select an online migration target")
        }
        return MigrationTargetValidation.Valid(normalizedTarget)
    }

    fun migrate(target: String, online: Boolean) {
        val validation = validateMigrationTarget(target)
        if (validation is MigrationTargetValidation.Invalid) {
            _uiState.update { it.copy(migrationErrorMessage = validation.message) }
            return
        }
        if (_uiState.value.migrationInProgress != null) return

        val normalizedTarget = (validation as MigrationTargetValidation.Valid).target
        _uiState.update {
            it.copy(
                migrationInProgress = VmMigrationInProgress(normalizedTarget, online),
                migrationErrorMessage = null,
                pendingMigrationNotice = null
            )
        }
        viewModelScope.launch {
            val source = _uiState.value.nodeName?.takeIf { it.isNotBlank() } ?: nodeName.trim()
            when (
                val result = repository.migrateVM(
                    source,
                    vmid,
                    QemuMigrationRequest(target = normalizedTarget, online = online)
                )
            ) {
                is VmResult.Success -> {
                    val taskId = result.data.taskId.validTaskIdOrNull()
                    taskId?.let { upid ->
                        taskTracker?.register(
                            reference = TaskReference(source, upid),
                            operation = "vm-migrate"
                        )
                    }
                    _uiState.update {
                        it.copy(
                            migrationInProgress = null,
                            migrationErrorMessage = null,
                            pendingMigrationNotice = VmMigrationNotice(
                                target = normalizedTarget,
                                online = online,
                                taskId = taskId
                            ),
                            lastMigrationTaskNotice = taskId?.let {
                                VmMigrationNotice(normalizedTarget, online, it)
                            }
                        )
                    }
                }
                is VmResult.Error -> {
                    _uiState.update {
                        it.copy(
                            migrationInProgress = null,
                            migrationErrorMessage = result.message,
                            pendingMigrationNotice = VmMigrationNotice(
                                target = normalizedTarget,
                                online = online,
                                taskId = null,
                                errorMessage = result.message
                            ),
                            lastMigrationTaskNotice = null
                        )
                    }
                }
            }
        }
    }

    fun consumeMigrationNotice() {
        _uiState.update { it.copy(pendingMigrationNotice = null) }
    }

    private suspend fun loadMigrationTargetsForNode(sourceNodeName: String) {
        val indexRepository = resourceIndexRepository ?: return
        _uiState.update {
            it.copy(
                isMigrationTargetsLoading = true,
                migrationTargetsErrorMessage = null
            )
        }
        when (val result = indexRepository.getResourceIndex()) {
            is ResourceIndexResult.Success -> {
                val normalizedSource = sourceNodeName.trim()
                _uiState.update {
                    it.copy(
                        migrationTargets = result.data.onlineNodes
                            .map(String::trim)
                            .filter(String::isNotBlank)
                            .filterNot { it.equals(normalizedSource, ignoreCase = true) }
                            .distinct()
                            .sorted(),
                        isMigrationTargetsLoading = false,
                        migrationTargetsErrorMessage = null
                    )
                }
            }
            is ResourceIndexResult.Error -> {
                _uiState.update {
                    it.copy(
                        isMigrationTargetsLoading = false,
                        migrationTargetsErrorMessage = result.message
                    )
                }
            }
        }
    }

    private suspend fun loadSnapshotsForNode(
        nodeName: String,
        showLoading: Boolean
    ) {
        if (showLoading) {
            _uiState.update {
                it.copy(
                    isSnapshotsLoading = true,
                    snapshotErrorMessage = null
                )
            }
        } else {
            _uiState.update {
                it.copy(
                    isSnapshotsRefreshing = true,
                    snapshotErrorMessage = null
                )
            }
        }

        when (val result = repository.getSnapshots(nodeName, vmid)) {
            is VmResult.Success -> {
                _uiState.update {
                    it.copy(
                        snapshots = result.data,
                        isSnapshotsLoading = false,
                        isSnapshotsRefreshing = false,
                        snapshotErrorMessage = null
                    )
                }
            }
                is VmResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isSnapshotsLoading = false,
                        isSnapshotsRefreshing = false,
                        snapshotErrorMessage = result.message
                    )
                }
            }
        }
    }

    private suspend fun loadConfigForNode(
        nodeName: String,
        showLoading: Boolean
    ) {
        if (showLoading) {
            _uiState.update {
                it.copy(
                    isConfigLoading = true,
                    configErrorMessage = null
                )
            }
        } else {
            _uiState.update {
                it.copy(
                    isConfigRefreshing = true,
                    configErrorMessage = null
                )
            }
        }

        when (val result = repository.getConfig(nodeName, vmid)) {
            is VmResult.Success -> {
                _uiState.update {
                    it.copy(
                        configEntries = result.data,
                        isConfigLoading = false,
                        isConfigRefreshing = false,
                        configErrorMessage = null
                    )
                }
            }
            is VmResult.Error -> {
                _uiState.update {
                    it.copy(
                        configEntries = emptyList(),
                        isConfigLoading = false,
                        isConfigRefreshing = false,
                        configErrorMessage = result.message
                    )
                }
            }
        }
    }

    fun createSnapshot(snapshotName: String, description: String? = null) {
        performSnapshotAction(
            action = VmSnapshotAction.Create,
            snapshotName = snapshotName,
            createRequest = VMSnapshotCreateRequest(
                snapname = snapshotName,
                description = description?.trim()?.takeIf { it.isNotBlank() }
            )
        )
    }

    fun deleteSnapshot(snapshot: VmSnapshot) {
        performSnapshotAction(VmSnapshotAction.Delete, snapshot.name)
    }

    fun rollbackSnapshot(snapshot: VmSnapshot) {
        performSnapshotAction(VmSnapshotAction.Rollback, snapshot.name)
    }

    fun consumeSnapshotActionNotice() {
        _uiState.update { it.copy(pendingSnapshotActionNotice = null) }
    }

    private fun performSnapshotAction(
        action: VmSnapshotAction,
        snapshotName: String,
        createRequest: VMSnapshotCreateRequest? = null
    ) {
        val normalizedName = snapshotName.trim()
        if (normalizedName.isBlank()) {
            _uiState.update { it.copy(snapshotErrorMessage = snapshotNameRequiredMessage) }
            return
        }
        if (normalizedName.equals(CURRENT_SNAPSHOT_NAME, ignoreCase = true)) {
            _uiState.update { it.copy(snapshotErrorMessage = currentSnapshotUnavailableMessage) }
            return
        }
        if (action == VmSnapshotAction.Create && _uiState.value.snapshots.any {
                it.name.equals(normalizedName, ignoreCase = true)
            }) {
            _uiState.update { it.copy(snapshotErrorMessage = duplicateSnapshotMessage) }
            return
        }

        var shouldStartAction = false
        _uiState.update { state ->
            if (state.snapshotActionInProgress != null) {
                state.copy(snapshotErrorMessage = snapshotActionInProgressMessage)
            } else {
                shouldStartAction = true
                state.copy(
                    snapshotActionInProgress = VmSnapshotActionInProgress(action, normalizedName),
                    snapshotErrorMessage = null
                )
            }
        }
        if (!shouldStartAction) return

        viewModelScope.launch {
            val node = _uiState.value.nodeName?.takeIf { it.isNotBlank() } ?: nodeName.trim()
            val result = when (action) {
                VmSnapshotAction.Create -> repository.createSnapshot(
                    nodeName = node,
                    vmid = vmid,
                    request = createRequest ?: VMSnapshotCreateRequest(normalizedName)
                )
                VmSnapshotAction.Delete -> repository.deleteSnapshot(node, vmid, normalizedName)
                VmSnapshotAction.Rollback -> repository.rollbackSnapshot(node, vmid, normalizedName)
                VmSnapshotAction.UpdateDescription -> error("Unsupported snapshot action")
            }

            when (result) {
                is VmResult.Success -> {
                    val taskId = result.data.taskId.validTaskIdOrNull()
                    taskId?.let { upid ->
                        taskTracker?.register(
                            reference = TaskReference(node, upid),
                            operation = "vm-snapshot-${action.name.lowercase()}"
                        )
                    }
                    val notice = VmSnapshotActionNotice(
                        snapshotName = normalizedName,
                        action = action,
                        taskId = taskId
                    )
                    _uiState.update {
                        it.copy(
                            snapshotActionInProgress = null,
                            snapshotErrorMessage = null,
                            pendingSnapshotActionNotice = notice,
                            lastSnapshotTaskNotice = notice.takeIf { it.taskId != null }
                        )
                    }
                    loadSnapshots(showLoading = false)
                }
                is VmResult.Error -> {
                    _uiState.update {
                        it.copy(
                            snapshotActionInProgress = null,
                            snapshotErrorMessage = result.message,
                            lastSnapshotTaskNotice = null,
                            pendingSnapshotActionNotice = VmSnapshotActionNotice(
                                snapshotName = normalizedName,
                                action = action,
                                taskId = null,
                                errorMessage = result.message
                            )
                        )
                    }
                }
            }
        }
    }
}

data class VmDetailUiState(
    val vmid: Int,
    val nodeName: String? = null,
    val virtualMachine: VirtualMachine? = null,
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val errorMessage: String? = null,
    val lastRefreshTimeMillis: Long = System.currentTimeMillis(),
    val snapshots: List<VmSnapshot> = emptyList(),
    val isSnapshotsLoading: Boolean = false,
    val isSnapshotsRefreshing: Boolean = false,
    val snapshotErrorMessage: String? = null,
    val snapshotActionInProgress: VmSnapshotActionInProgress? = null,
    val pendingSnapshotActionNotice: VmSnapshotActionNotice? = null,
    val lastSnapshotTaskNotice: VmSnapshotActionNotice? = null,
    val configEntries: List<VmConfigEntry> = emptyList(),
    val isConfigLoading: Boolean = false,
    val isConfigRefreshing: Boolean = false,
    val configErrorMessage: String? = null,
    val configUpdateInProgress: Boolean = false,
    val pendingConfigUpdateNotice: VmConfigUpdateNotice? = null,
    val migrationTargets: List<String> = emptyList(),
    val isMigrationTargetsLoading: Boolean = false,
    val migrationTargetsErrorMessage: String? = null,
    val migrationErrorMessage: String? = null,
    val migrationInProgress: VmMigrationInProgress? = null,
    val pendingMigrationNotice: VmMigrationNotice? = null,
    val lastMigrationTaskNotice: VmMigrationNotice? = null
)

enum class VmConfigField {
    Name,
    Cores,
    Memory,
    Tags
}

data class VmConfigEdit(
    val name: String,
    val cores: Int,
    val memoryMb: Int,
    val tags: String,
    val changedFields: List<VmConfigField>,
    val request: VMConfigUpdateRequest
)

sealed class VmConfigEditValidation {
    data class Valid(val edit: VmConfigEdit) : VmConfigEditValidation()
    data class Invalid(val message: String) : VmConfigEditValidation()
}

sealed class MigrationTargetValidation {
    data class Valid(val target: String) : MigrationTargetValidation()
    data class Invalid(val message: String) : MigrationTargetValidation()
}

data class VmConfigUpdateNotice(
    val errorMessage: String? = null
)

data class VmMigrationInProgress(
    val target: String,
    val online: Boolean
)

data class VmMigrationNotice(
    val target: String,
    val online: Boolean,
    val taskId: String?,
    val errorMessage: String? = null
)

data class VmSnapshotActionInProgress(
    val action: VmSnapshotAction,
    val snapshotName: String
)

data class VmSnapshotActionNotice(
    val snapshotName: String,
    val action: VmSnapshotAction,
    val taskId: String?,
    val errorMessage: String? = null
)

private const val CURRENT_SNAPSHOT_NAME = "current"
private const val BYTES_PER_MEGABYTE = 1024L * 1024L

private fun String?.validTaskIdOrNull(): String? {
    return this?.trim()?.takeIf { it.startsWith("UPID:") }
}
