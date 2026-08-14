package com.proxmoxmobile.presentation.screens.backups

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.proxmoxmobile.data.backup.BackupArchiveType
import com.proxmoxmobile.data.backup.BackupEntry
import com.proxmoxmobile.data.backup.BackupMutation
import com.proxmoxmobile.data.backup.BackupMutationResult
import com.proxmoxmobile.data.backup.BackupRepository
import com.proxmoxmobile.data.backup.BackupResult
import com.proxmoxmobile.data.backup.BackupStorageError
import com.proxmoxmobile.data.backup.BackupArchiveValidation
import com.proxmoxmobile.data.backup.ValidBackupArchive
import com.proxmoxmobile.data.backup.validateBackupArchive
import com.proxmoxmobile.data.model.BackupCreateRequest
import com.proxmoxmobile.data.model.BackupVolumeIdentity
import com.proxmoxmobile.data.model.ClusterResourceIndex
import com.proxmoxmobile.data.model.LxcRestoreRequest
import com.proxmoxmobile.data.model.QemuRestoreRequest
import com.proxmoxmobile.data.model.Storage
import com.proxmoxmobile.data.model.TaskReference
import com.proxmoxmobile.data.resource.ResourceIndexRepository
import com.proxmoxmobile.data.resource.ResourceIndexResult
import com.proxmoxmobile.data.storage.StorageRepository
import com.proxmoxmobile.data.storage.StorageResult
import com.proxmoxmobile.data.task.TaskTracker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class BackupListViewModel(
    nodeName: String,
    private val repository: BackupRepository,
    private val noNodesMessage: String,
    private val clock: () -> Long = System::currentTimeMillis,
    private val taskTracker: TaskTracker? = null,
    private val resourceIndexRepository: ResourceIndexRepository? = null,
    private val storageRepository: StorageRepository? = null,
    private val resourceIndexUnavailableMessage: String = "Resource index unavailable; refresh before restoring",
    private val restoreStorageUnavailableMessage: String = "Restore target storage inventory unavailable"
) : ViewModel() {
    private val _uiState = MutableStateFlow(
        BackupListUiState(
            selectedNodeName = nodeName.trim().takeIf { it.isNotBlank() }
        )
    )
    val uiState: StateFlow<BackupListUiState> = _uiState.asStateFlow()

    fun selectStorage(storageName: String?) {
        if (storageName == null) {
            _uiState.update { it.copy(selectedStorageName = null) }
            return
        }

        val normalizedStorageName = storageName.trim().takeIf { it.isNotBlank() } ?: return
        if (_uiState.value.backupStorages.none { it.storage == normalizedStorageName }) return

        _uiState.update { it.copy(selectedStorageName = normalizedStorageName) }
    }

    fun loadBackups(showLoading: Boolean = true) {
        val node = _uiState.value.selectedNodeName
        if (node.isNullOrBlank()) {
            _uiState.update {
                it.copy(
                    isLoading = false,
                    isRefreshing = false,
                    errorMessage = noNodesMessage
                )
            }
            return
        }

        viewModelScope.launch {
            if (showLoading) {
                _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            } else {
                _uiState.update { it.copy(isRefreshing = true) }
            }

            when (val result = repository.getBackupInventory(node)) {
                is BackupResult.Success -> {
                    _uiState.update { previousState ->
                        val availableStorageNames = result.data.storages.map { it.storage }
                        previousState.copy(
                            backupStorages = result.data.storages,
                            backupEntries = result.data.backups,
                            storageErrors = result.data.storageErrors,
                            selectedStorageName = previousState.selectedStorageName
                                ?.takeIf { it in availableStorageNames },
                            isLoading = false,
                            isRefreshing = false,
                            errorMessage = null,
                            lastRefreshTimeMillis = clock()
                        )
                    }
                }
                is BackupResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isRefreshing = false,
                            errorMessage = result.message
                        )
                    }
                }
            }

            loadRestoreDependencies(node)
        }
    }

    fun createBackup(request: BackupCreateRequest) {
        if (!beginMutation(BackupMutation.Create)) return
        val node = _uiState.value.selectedNodeName ?: return
        viewModelScope.launch {
            when (val result = repository.createBackup(node, request)) {
                is BackupResult.Success -> completeMutation(result.data)
                is BackupResult.Error -> failMutation(BackupMutation.Create, result.message)
            }
        }
    }

    fun deleteBackup(entry: BackupEntry) {
        if (!beginMutation(BackupMutation.Delete)) return
        val node = _uiState.value.selectedNodeName ?: return
        val archive = validateBackupArchive(
            entry.backup,
            expectedStorageName = entry.storageName
        )
        val validArchive = (archive as? BackupArchiveValidation.Valid)?.archive
        if (validArchive == null) {
            failMutation(BackupMutation.Delete, archive.message())
            return
        }

        viewModelScope.launch {
            when (val result = repository.deleteBackup(node, validArchive.identity)) {
                is BackupResult.Success -> completeMutation(result.data)
                is BackupResult.Error -> failMutation(BackupMutation.Delete, result.message)
            }
        }
    }

    fun validateRestore(
        entry: BackupEntry,
        vmid: Int,
        targetStorageName: String
    ): BackupRestoreValidation {
        if (vmid <= 0) return BackupRestoreValidation.Invalid("VMID must be greater than zero")

        val archiveValidation = validateBackupArchive(
            entry.backup,
            expectedStorageName = entry.storageName
        )
        val archive = (archiveValidation as? BackupArchiveValidation.Valid)?.archive
            ?: return BackupRestoreValidation.Invalid(archiveValidation.message())

        val resourceIndex = _uiState.value.resourceIndex
            ?: return BackupRestoreValidation.Invalid(
                _uiState.value.resourceIndexErrorMessage ?: resourceIndexUnavailableMessage
            )
        if (resourceIndex.guests.any { it.identity.vmid == vmid }) {
            return BackupRestoreValidation.Invalid("VMID $vmid already exists; choose another VMID")
        }

        val normalizedStorageName = targetStorageName.trim()
        if (normalizedStorageName.isBlank()) {
            return BackupRestoreValidation.Invalid("Restore target storage is required")
        }
        val targetStorage = restoreTargetStorages(archive.type)
            .firstOrNull { it.storage == normalizedStorageName }
            ?: return BackupRestoreValidation.Invalid(
                _uiState.value.targetStorageErrorMessage ?: restoreStorageUnavailableMessage
            )

        return BackupRestoreValidation.Valid(
            archive = archive,
            targetStorage = targetStorage,
            vmid = vmid
        )
    }

    fun restoreQemu(
        entry: BackupEntry,
        vmid: Int,
        targetStorageName: String,
        name: String? = null
    ) {
        val validation = validateRestore(entry, vmid, targetStorageName)
        if (validation !is BackupRestoreValidation.Valid || validation.archive.type != BackupArchiveType.Qemu) {
            _uiState.update { it.copy(actionErrorMessage = validation.messageOr("QEMU archive is required")) }
            return
        }
        if (!beginMutation(BackupMutation.RestoreQemu)) return
        val node = _uiState.value.selectedNodeName ?: return
        viewModelScope.launch {
            when (
                val result = repository.restoreQemu(
                    node,
                    QemuRestoreRequest(
                        vmid = validation.vmid,
                        archive = validation.archive.identity.toVolid(),
                        storage = validation.targetStorage.storage,
                        force = null,
                        name = name?.trim()?.takeIf { it.isNotBlank() }
                    )
                )
            ) {
                is BackupResult.Success -> completeMutation(result.data)
                is BackupResult.Error -> failMutation(BackupMutation.RestoreQemu, result.message)
            }
        }
    }

    fun restoreLxc(
        entry: BackupEntry,
        vmid: Int,
        targetStorageName: String,
        hostname: String? = null
    ) {
        val validation = validateRestore(entry, vmid, targetStorageName)
        if (validation !is BackupRestoreValidation.Valid || validation.archive.type != BackupArchiveType.Lxc) {
            _uiState.update { it.copy(actionErrorMessage = validation.messageOr("LXC archive is required")) }
            return
        }
        if (!beginMutation(BackupMutation.RestoreLxc)) return
        val node = _uiState.value.selectedNodeName ?: return
        viewModelScope.launch {
            when (
                val result = repository.restoreLxc(
                    node,
                    LxcRestoreRequest(
                        vmid = validation.vmid,
                        ostemplate = validation.archive.identity.toVolid(),
                        storage = validation.targetStorage.storage,
                        force = null,
                        hostname = hostname?.trim()?.takeIf { it.isNotBlank() },
                        restore = true
                    )
                )
            ) {
                is BackupResult.Success -> completeMutation(result.data)
                is BackupResult.Error -> failMutation(BackupMutation.RestoreLxc, result.message)
            }
        }
    }

    fun restoreTargetStorages(type: BackupArchiveType): List<Storage> {
        val requiredContent = when (type) {
            BackupArchiveType.Qemu -> "images"
            BackupArchiveType.Lxc -> "rootdir"
        }
        return _uiState.value.targetStorages.filter { storage ->
            storage.active && storage.content.any { it.equals(requiredContent, ignoreCase = true) }
        }
    }

    fun clearActionError() {
        _uiState.update { it.copy(actionErrorMessage = null) }
    }

    fun consumeActionNotice() {
        _uiState.update { it.copy(pendingActionNotice = null) }
    }

    private suspend fun loadRestoreDependencies(node: String) {
        when (val result = storageRepository?.getStorages(node)) {
            is StorageResult.Success -> {
                _uiState.update {
                    it.copy(
                        targetStorages = result.data,
                        targetStorageErrorMessage = null
                    )
                }
            }
            is StorageResult.Error -> {
                _uiState.update {
                    it.copy(
                        targetStorages = emptyList(),
                        targetStorageErrorMessage = result.message
                    )
                }
            }
            null -> {
                _uiState.update {
                    it.copy(
                        targetStorages = emptyList(),
                        targetStorageErrorMessage = restoreStorageUnavailableMessage
                    )
                }
            }
        }

        when (val result = resourceIndexRepository?.getResourceIndex()) {
            is ResourceIndexResult.Success -> {
                _uiState.update {
                    it.copy(
                        resourceIndex = result.data,
                        resourceIndexErrorMessage = null
                    )
                }
            }
            is ResourceIndexResult.Error -> {
                _uiState.update {
                    it.copy(
                        resourceIndex = null,
                        resourceIndexErrorMessage = result.message
                    )
                }
            }
            null -> {
                _uiState.update {
                    it.copy(
                        resourceIndex = null,
                        resourceIndexErrorMessage = resourceIndexUnavailableMessage
                    )
                }
            }
        }

        _uiState.update {
            it.copy(
                isLoading = false,
                isRefreshing = false
            )
        }
    }

    private fun beginMutation(action: BackupMutation): Boolean {
        if (_uiState.value.mutationInProgress != null) return false
        if (_uiState.value.selectedNodeName.isNullOrBlank()) {
            _uiState.update { it.copy(actionErrorMessage = noNodesMessage) }
            return false
        }
        _uiState.update {
            it.copy(
                mutationInProgress = action,
                actionErrorMessage = null,
                pendingActionNotice = null
            )
        }
        return true
    }

    private fun completeMutation(result: BackupMutationResult) {
        result.taskId?.let { taskId ->
            taskTracker?.register(
                reference = TaskReference(result.nodeName, taskId),
                operation = result.action.operationName()
            )
        }
        _uiState.update {
            it.copy(
                mutationInProgress = null,
                actionErrorMessage = null,
                pendingActionNotice = BackupActionNotice(
                    action = result.action,
                    taskId = result.taskId
                )
            )
        }
        loadBackups(showLoading = false)
    }

    private fun failMutation(action: BackupMutation, message: String) {
        _uiState.update {
            it.copy(
                mutationInProgress = null,
                actionErrorMessage = message,
                pendingActionNotice = BackupActionNotice(action = action, errorMessage = message)
            )
        }
    }
}

data class BackupListUiState(
    val selectedNodeName: String? = null,
    val selectedStorageName: String? = null,
    val backupStorages: List<Storage> = emptyList(),
    val backupEntries: List<BackupEntry> = emptyList(),
    val storageErrors: List<BackupStorageError> = emptyList(),
    val targetStorages: List<Storage> = emptyList(),
    val resourceIndex: ClusterResourceIndex? = null,
    val targetStorageErrorMessage: String? = null,
    val resourceIndexErrorMessage: String? = null,
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val errorMessage: String? = null,
    val actionErrorMessage: String? = null,
    val mutationInProgress: BackupMutation? = null,
    val pendingActionNotice: BackupActionNotice? = null,
    val lastRefreshTimeMillis: Long = System.currentTimeMillis()
) {
    val visibleBackupEntries: List<BackupEntry>
        get() {
            val storageName = selectedStorageName ?: return backupEntries
            return backupEntries.filter { it.storageName == storageName }
    }
}

data class BackupActionNotice(
    val action: BackupMutation,
    val taskId: String? = null,
    val errorMessage: String? = null
)

sealed class BackupRestoreValidation {
    data class Valid(
        val archive: ValidBackupArchive,
        val targetStorage: Storage,
        val vmid: Int
    ) : BackupRestoreValidation()

    data class Invalid(val message: String) : BackupRestoreValidation()
}

private fun BackupMutation.operationName(): String {
    return when (this) {
        BackupMutation.Create -> "backup-create"
        BackupMutation.Delete -> "backup-delete"
        BackupMutation.RestoreQemu -> "backup-restore-qemu"
        BackupMutation.RestoreLxc -> "backup-restore-lxc"
    }
}

private fun BackupArchiveValidation.message(): String {
    return (this as? BackupArchiveValidation.Invalid)?.message
        ?: "Archive validation failed"
}

private fun BackupRestoreValidation.messageOr(default: String): String {
    return (this as? BackupRestoreValidation.Invalid)?.message ?: default
}

private fun BackupVolumeIdentity.toVolid(): String {
    return "$storage:$volume"
}
