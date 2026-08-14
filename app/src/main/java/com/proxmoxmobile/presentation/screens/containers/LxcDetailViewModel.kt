package com.proxmoxmobile.presentation.screens.containers

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.proxmoxmobile.data.model.ContainerConfigUpdateRequest
import com.proxmoxmobile.data.model.LxcMigrationRequest
import com.proxmoxmobile.data.model.LxcSnapshotCreateRequest
import com.proxmoxmobile.data.model.TaskReference
import com.proxmoxmobile.data.lxc.LxcRepository
import com.proxmoxmobile.data.lxc.LxcResult
import com.proxmoxmobile.data.lxc.LxcSnapshotAction
import com.proxmoxmobile.data.model.Container
import com.proxmoxmobile.data.model.LxcSnapshot
import com.proxmoxmobile.data.resource.ResourceIndexRepository
import com.proxmoxmobile.data.resource.ResourceIndexResult
import com.proxmoxmobile.data.task.TaskTracker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class LxcDetailViewModel(
    private val vmid: Int,
    private val nodeName: String,
    private val repository: LxcRepository,
    private val clock: () -> Long = System::currentTimeMillis,
    private val taskTracker: TaskTracker? = null,
    private val snapshotNameRequiredMessage: String = "Snapshot name is required",
    private val currentSnapshotUnavailableMessage: String = "The current snapshot cannot be changed",
    private val duplicateSnapshotMessage: String = "A snapshot with this name already exists",
    private val snapshotActionInProgressMessage: String = "A snapshot action is already in progress",
    private val resourceIndexRepository: ResourceIndexRepository? = null
) : ViewModel() {
    private val _uiState = MutableStateFlow(
        LxcDetailUiState(
            vmid = vmid,
            nodeName = nodeName.trim().takeIf { it.isNotBlank() }
        )
    )
    val uiState: StateFlow<LxcDetailUiState> = _uiState.asStateFlow()

    fun loadContainer(showLoading: Boolean = true) {
        viewModelScope.launch {
            if (showLoading) {
                _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            } else {
                _uiState.update { it.copy(isRefreshing = true, errorMessage = null) }
            }

            when (
                val result = repository.getContainerDetail(
                    nodeName = nodeName,
                    vmid = vmid
                )
            ) {
                is LxcResult.Success -> {
                    val resolvedNodeName = result.data.nodeName
                    _uiState.update {
                        it.copy(
                            nodeName = resolvedNodeName,
                            container = result.data.container,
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
                    loadMigrationTargetsForNode(resolvedNodeName)
                }
                is LxcResult.Error -> {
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

    fun validateConfigEdit(
        hostnameInput: String,
        coresInput: String,
        memoryMbInput: String,
        tagsInput: String
    ): LxcConfigEditValidation {
        val current = _uiState.value.container
            ?: return LxcConfigEditValidation.Invalid("Container values are not loaded")
        val hostname = hostnameInput.trim()
        val cores = coresInput.trim().toIntOrNull()
        val memoryMb = memoryMbInput.trim().toIntOrNull()
        val tags = tagsInput.trim()

        if (hostname.isBlank()) return LxcConfigEditValidation.Invalid("Hostname must not be blank")
        if (cores == null || cores <= 0) {
            return LxcConfigEditValidation.Invalid("Cores must be greater than zero")
        }
        if (memoryMb == null || memoryMb <= 0) {
            return LxcConfigEditValidation.Invalid("Memory must be greater than zero")
        }

        val currentTags = current.tags?.trim().orEmpty()
        val changedFields = buildList {
            if (hostname != current.name) add(LxcConfigField.Hostname)
            if (cores != current.cpus) add(LxcConfigField.Cores)
            if (memoryMb.toLong() * BYTES_PER_MEGABYTE != current.maxmem) add(LxcConfigField.Memory)
            if (tags != currentTags) add(LxcConfigField.Tags)
        }
        if (changedFields.isEmpty()) {
            return LxcConfigEditValidation.Invalid("No configuration changes were made")
        }

        return LxcConfigEditValidation.Valid(
            LxcConfigEdit(
                hostname = hostname,
                cores = cores,
                memoryMb = memoryMb,
                tags = tags,
                changedFields = changedFields,
                request = ContainerConfigUpdateRequest(
                    hostname = hostname.takeIf { it != current.name },
                    cores = cores.takeIf { it != current.cpus },
                    memory = memoryMb.takeIf {
                        it.toLong() * BYTES_PER_MEGABYTE != current.maxmem
                    },
                    tags = tags.takeIf { it != currentTags }
                )
            )
        )
    }

    fun applyConfigEdit(edit: LxcConfigEdit) {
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
            when (val result = repository.updateContainerConfig(node, vmid, edit.request)) {
                is LxcResult.Success -> {
                    _uiState.update { state ->
                        state.copy(
                            container = state.container?.copy(
                                name = edit.hostname,
                                cpus = edit.cores,
                                maxmem = edit.memoryMb.toLong() * BYTES_PER_MEGABYTE,
                                tags = edit.tags.takeIf { it.isNotBlank() }
                            ),
                            configUpdateInProgress = false,
                            configErrorMessage = null,
                            pendingConfigUpdateNotice = LxcConfigUpdateNotice()
                        )
                    }
                }
                is LxcResult.Error -> {
                    _uiState.update {
                        it.copy(
                            configUpdateInProgress = false,
                            configErrorMessage = result.message,
                            pendingConfigUpdateNotice = LxcConfigUpdateNotice(errorMessage = result.message)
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
                migrationInProgress = LxcMigrationInProgress(normalizedTarget, online),
                migrationErrorMessage = null,
                pendingMigrationNotice = null
            )
        }
        viewModelScope.launch {
            val source = _uiState.value.nodeName?.takeIf { it.isNotBlank() } ?: nodeName.trim()
            when (
                val result = repository.migrateContainer(
                    source,
                    vmid,
                    LxcMigrationRequest(target = normalizedTarget, online = online)
                )
            ) {
                is LxcResult.Success -> {
                    val taskId = result.data.taskId.validTaskIdOrNull()
                    taskId?.let { upid ->
                        taskTracker?.register(
                            reference = TaskReference(source, upid),
                            operation = "lxc-migrate"
                        )
                    }
                    _uiState.update {
                        it.copy(
                            migrationInProgress = null,
                            migrationErrorMessage = null,
                            pendingMigrationNotice = LxcMigrationNotice(
                                target = normalizedTarget,
                                online = online,
                                taskId = taskId
                            ),
                            lastMigrationTaskNotice = taskId?.let {
                                LxcMigrationNotice(normalizedTarget, online, it)
                            }
                        )
                    }
                }
                is LxcResult.Error -> {
                    _uiState.update {
                        it.copy(
                            migrationInProgress = null,
                            migrationErrorMessage = result.message,
                            pendingMigrationNotice = LxcMigrationNotice(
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
            is LxcResult.Success -> {
                _uiState.update {
                    it.copy(
                        snapshots = result.data,
                        isSnapshotsLoading = false,
                        isSnapshotsRefreshing = false,
                        snapshotErrorMessage = null
                    )
                }
            }
                is LxcResult.Error -> {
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

    fun createSnapshot(snapshotName: String, description: String? = null) {
        performSnapshotAction(
            action = LxcSnapshotAction.Create,
            snapshotName = snapshotName,
            createRequest = LxcSnapshotCreateRequest(
                snapname = snapshotName,
                description = description?.trim()?.takeIf { it.isNotBlank() }
            )
        )
    }

    fun deleteSnapshot(snapshot: LxcSnapshot) {
        performSnapshotAction(LxcSnapshotAction.Delete, snapshot.name)
    }

    fun rollbackSnapshot(snapshot: LxcSnapshot) {
        performSnapshotAction(LxcSnapshotAction.Rollback, snapshot.name)
    }

    fun consumeSnapshotActionNotice() {
        _uiState.update { it.copy(pendingSnapshotActionNotice = null) }
    }

    private fun performSnapshotAction(
        action: LxcSnapshotAction,
        snapshotName: String,
        createRequest: LxcSnapshotCreateRequest? = null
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
        if (action == LxcSnapshotAction.Create && _uiState.value.snapshots.any {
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
                    snapshotActionInProgress = LxcSnapshotActionInProgress(action, normalizedName),
                    snapshotErrorMessage = null
                )
            }
        }
        if (!shouldStartAction) return

        viewModelScope.launch {
            val node = _uiState.value.nodeName?.takeIf { it.isNotBlank() } ?: nodeName.trim()
            val result = when (action) {
                LxcSnapshotAction.Create -> repository.createSnapshot(
                    nodeName = node,
                    vmid = vmid,
                    request = createRequest ?: LxcSnapshotCreateRequest(normalizedName)
                )
                LxcSnapshotAction.Delete -> repository.deleteSnapshot(node, vmid, normalizedName)
                LxcSnapshotAction.Rollback -> repository.rollbackSnapshot(node, vmid, normalizedName)
                LxcSnapshotAction.UpdateDescription -> error("Unsupported snapshot action")
            }

            when (result) {
                is LxcResult.Success -> {
                    val taskId = result.data.taskId.validTaskIdOrNull()
                    taskId?.let { upid ->
                        taskTracker?.register(
                            reference = TaskReference(node, upid),
                            operation = "lxc-snapshot-${action.name.lowercase()}"
                        )
                    }
                    val notice = LxcSnapshotActionNotice(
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
                is LxcResult.Error -> {
                    _uiState.update {
                        it.copy(
                            snapshotActionInProgress = null,
                            snapshotErrorMessage = result.message,
                            lastSnapshotTaskNotice = null,
                            pendingSnapshotActionNotice = LxcSnapshotActionNotice(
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

data class LxcDetailUiState(
    val vmid: Int,
    val nodeName: String? = null,
    val container: Container? = null,
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val errorMessage: String? = null,
    val lastRefreshTimeMillis: Long = System.currentTimeMillis(),
    val snapshots: List<LxcSnapshot> = emptyList(),
    val isSnapshotsLoading: Boolean = false,
    val isSnapshotsRefreshing: Boolean = false,
    val snapshotErrorMessage: String? = null,
    val snapshotActionInProgress: LxcSnapshotActionInProgress? = null,
    val pendingSnapshotActionNotice: LxcSnapshotActionNotice? = null,
    val lastSnapshotTaskNotice: LxcSnapshotActionNotice? = null,
    val configUpdateInProgress: Boolean = false,
    val configErrorMessage: String? = null,
    val pendingConfigUpdateNotice: LxcConfigUpdateNotice? = null,
    val migrationTargets: List<String> = emptyList(),
    val isMigrationTargetsLoading: Boolean = false,
    val migrationTargetsErrorMessage: String? = null,
    val migrationErrorMessage: String? = null,
    val migrationInProgress: LxcMigrationInProgress? = null,
    val pendingMigrationNotice: LxcMigrationNotice? = null,
    val lastMigrationTaskNotice: LxcMigrationNotice? = null
)

data class LxcSnapshotActionInProgress(
    val action: LxcSnapshotAction,
    val snapshotName: String
)

data class LxcSnapshotActionNotice(
    val snapshotName: String,
    val action: LxcSnapshotAction,
    val taskId: String?,
    val errorMessage: String? = null
)

enum class LxcConfigField {
    Hostname,
    Cores,
    Memory,
    Tags
}

data class LxcConfigEdit(
    val hostname: String,
    val cores: Int,
    val memoryMb: Int,
    val tags: String,
    val changedFields: List<LxcConfigField>,
    val request: ContainerConfigUpdateRequest
)

sealed class LxcConfigEditValidation {
    data class Valid(val edit: LxcConfigEdit) : LxcConfigEditValidation()
    data class Invalid(val message: String) : LxcConfigEditValidation()
}

sealed class MigrationTargetValidation {
    data class Valid(val target: String) : MigrationTargetValidation()
    data class Invalid(val message: String) : MigrationTargetValidation()
}

data class LxcConfigUpdateNotice(
    val errorMessage: String? = null
)

data class LxcMigrationInProgress(
    val target: String,
    val online: Boolean
)

data class LxcMigrationNotice(
    val target: String,
    val online: Boolean,
    val taskId: String?,
    val errorMessage: String? = null
)

private const val CURRENT_SNAPSHOT_NAME = "current"
private const val BYTES_PER_MEGABYTE = 1024L * 1024L

private fun String?.validTaskIdOrNull(): String? {
    return this?.trim()?.takeIf { it.startsWith("UPID:") }
}
