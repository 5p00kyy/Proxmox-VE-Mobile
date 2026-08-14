package com.proxmoxmobile.presentation.screens.guestcreation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.proxmoxmobile.data.lxc.LxcRepository
import com.proxmoxmobile.data.lxc.LxcResult
import com.proxmoxmobile.data.model.ClusterResourceIndex
import com.proxmoxmobile.data.model.ContainerCreateRequest
import com.proxmoxmobile.data.model.GuestType
import com.proxmoxmobile.data.model.NetworkInterface
import com.proxmoxmobile.data.model.Storage
import com.proxmoxmobile.data.model.StorageContent
import com.proxmoxmobile.data.model.TaskReference
import com.proxmoxmobile.data.model.VMCreateRequest
import com.proxmoxmobile.data.network.NetworkRepository
import com.proxmoxmobile.data.network.NetworkResult
import com.proxmoxmobile.data.resource.ResourceIndexRepository
import com.proxmoxmobile.data.resource.ResourceIndexResult
import com.proxmoxmobile.data.storage.StorageRepository
import com.proxmoxmobile.data.storage.StorageResult
import com.proxmoxmobile.data.task.TaskTracker
import com.proxmoxmobile.data.vm.VmRepository
import com.proxmoxmobile.data.vm.VmResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class GuestCreationViewModel(
    private val nodeName: String,
    val guestType: GuestType,
    private val vmRepository: VmRepository,
    private val lxcRepository: LxcRepository,
    private val resourceIndexRepository: ResourceIndexRepository,
    private val storageRepository: StorageRepository,
    private val networkRepository: NetworkRepository,
    private val messages: GuestCreationMessages,
    private val taskTracker: TaskTracker? = null
) : ViewModel() {
    private val normalizedNodeName = nodeName.trim()
    private val _uiState = MutableStateFlow(
        GuestCreationUiState(
            nodeName = normalizedNodeName,
            guestType = guestType
        )
    )
    val uiState: StateFlow<GuestCreationUiState> = _uiState.asStateFlow()

    fun loadChoices() {
        var shouldLoad = false
        _uiState.update { state ->
            if (state.isLoadingChoices) {
                state
            } else {
                shouldLoad = true
                state.copy(
                    isLoadingChoices = true,
                    choicesError = null,
                    errorMessage = null
                )
            }
        }
        if (!shouldLoad) return

        if (normalizedNodeName.isBlank()) {
            _uiState.update {
                it.copy(
                    isLoadingChoices = false,
                    choicesError = messages.invalidNode
                )
            }
            return
        }

        viewModelScope.launch {
            val errors = mutableListOf<String>()
            var storageChoices = emptyList<Storage>()
            var templateChoices = emptyList<StorageContent>()

            when (val result = storageRepository.getStorages(normalizedNodeName)) {
                is StorageResult.Success -> {
                    storageChoices = result.data.filter { it.supportsStorage(guestType) }
                    if (guestType == GuestType.Lxc) {
                        val templateStorages = result.data.filter { storage ->
                            storage.active && storage.content.any { it.equals("vztmpl", ignoreCase = true) }
                        }
                        val templates = mutableListOf<StorageContent>()
                        templateStorages.forEach { storage ->
                            when (val contentResult = storageRepository.getStorageContent(
                                normalizedNodeName,
                                storage.storage
                            )) {
                                is StorageResult.Success -> templates += contentResult.data.filter {
                                    it.content.equals("vztmpl", ignoreCase = true) && it.volid.isNotBlank()
                                }
                                is StorageResult.Error -> errors += contentResult.message
                            }
                        }
                        templateChoices = templates.distinctBy { it.volid }.sortedBy { it.volid }
                    }
                }
                is StorageResult.Error -> errors += result.message
            }

            var bridgeChoices = emptyList<NetworkInterface>()
            when (val result = networkRepository.getNetworkInterfaces(normalizedNodeName)) {
                is NetworkResult.Success -> {
                    bridgeChoices = result.data.filter { it.active && it.exists && it.type.equals("bridge", ignoreCase = true) }
                }
                is NetworkResult.Error -> errors += result.message
            }

            _uiState.update { state ->
                state.copy(
                    storageChoices = storageChoices,
                    bridgeChoices = bridgeChoices,
                    templateChoices = templateChoices,
                    isLoadingChoices = false,
                    choicesError = errors.takeIf { it.isNotEmpty() }?.distinct()?.joinToString("; ")
                )
            }
        }
    }

    fun updateForm(form: GuestCreationForm) {
        _uiState.update {
            it.copy(
                form = form,
                errorMessage = null
            )
        }
    }

    fun continueToReview() {
        var shouldValidate = false
        _uiState.update { state ->
            if (state.isValidating || state.isSubmitting) {
                state
            } else {
                shouldValidate = true
                state.copy(isValidating = true, errorMessage = null)
            }
        }
        if (!shouldValidate) return

        viewModelScope.launch {
            when (val validation = validate(_uiState.value.form)) {
                is GuestCreationValidation.Valid -> {
                    _uiState.update {
                        it.copy(
                            step = GuestCreationStep.Review,
                            review = validation.values,
                            isValidating = false,
                            errorMessage = null
                        )
                    }
                }
                is GuestCreationValidation.Invalid -> {
                    _uiState.update {
                        it.copy(
                            isValidating = false,
                            errorMessage = validation.message
                        )
                    }
                }
            }
        }
    }

    fun backToForm() {
        _uiState.update {
            it.copy(
                step = GuestCreationStep.Form,
                errorMessage = null
            )
        }
    }

    fun submit() {
        var shouldSubmit = false
        _uiState.update { state ->
            if (state.isSubmitting) {
                state
            } else {
                shouldSubmit = true
                state.copy(isSubmitting = true, errorMessage = null)
            }
        }
        if (!shouldSubmit) return

        viewModelScope.launch {
            when (val validation = validate(_uiState.value.form)) {
                is GuestCreationValidation.Invalid -> {
                    _uiState.update {
                        it.copy(
                            isSubmitting = false,
                            errorMessage = validation.message
                        )
                    }
                }
                is GuestCreationValidation.Valid -> {
                    submitValidated(validation.values)
                }
            }
        }
    }

    fun consumeSubmission() {
        _uiState.update { it.copy(submission = null) }
    }

    private suspend fun validate(form: GuestCreationForm): GuestCreationValidation {
        val vmid = form.vmid.trim().toIntOrNull()
        if (vmid == null || vmid <= 0) {
            return GuestCreationValidation.Invalid(messages.vmidInvalid)
        }

        val name = form.name.trim()
        if (name.isBlank()) {
            return GuestCreationValidation.Invalid(messages.nameRequired)
        }

        val cores = form.cores.trim().toIntOrNull()
        if (cores == null || cores <= 0) {
            return GuestCreationValidation.Invalid(messages.coresInvalid)
        }

        val memoryMb = form.memoryMb.trim().toIntOrNull()
        if (memoryMb == null || memoryMb <= 0) {
            return GuestCreationValidation.Invalid(messages.memoryInvalid)
        }

        val diskSizeGb = form.diskSizeGb.trim().toIntOrNull()
        if (diskSizeGb == null || diskSizeGb <= 0) {
            return GuestCreationValidation.Invalid(messages.diskSizeInvalid)
        }

        val storageName = form.storage.trim()
        if (storageChoices().none { it.storage == storageName }) {
            return GuestCreationValidation.Invalid(
                if (storageName.isBlank()) messages.storageRequired else messages.storageUnavailable
            )
        }

        val bridgeName = form.bridge.trim()
        if (bridgeChoices().none { it.iface == bridgeName }) {
            return GuestCreationValidation.Invalid(
                if (bridgeName.isBlank()) messages.bridgeRequired else messages.bridgeUnavailable
            )
        }

        val template = if (guestType == GuestType.Lxc) {
            val selectedTemplate = form.template.trim()
            if (templateChoices().none { it.volid == selectedTemplate }) {
                return GuestCreationValidation.Invalid(
                    if (selectedTemplate.isBlank()) messages.templateRequired else messages.templateUnavailable
                )
            }
            selectedTemplate
        } else {
            null
        }

        return when (val result = resourceIndexRepository.getResourceIndex()) {
            is ResourceIndexResult.Error -> GuestCreationValidation.Invalid(
                "${messages.indexUnavailable}: ${result.message}"
            )
            is ResourceIndexResult.Success -> validateResourceIndex(
                index = result.data,
                vmid = vmid,
                name = name,
                cores = cores,
                memoryMb = memoryMb,
                diskSizeGb = diskSizeGb,
                storageName = storageName,
                bridgeName = bridgeName,
                template = template
            )
        }
    }

    private fun validateResourceIndex(
        index: ClusterResourceIndex,
        vmid: Int,
        name: String,
        cores: Int,
        memoryMb: Int,
        diskSizeGb: Int,
        storageName: String,
        bridgeName: String,
        template: String?
    ): GuestCreationValidation {
        if (index.onlineNodes.none { it.equals(normalizedNodeName, ignoreCase = true) }) {
            return GuestCreationValidation.Invalid(messages.nodeOffline)
        }
        if (index.guests.any { it.identity.vmid == vmid }) {
            return GuestCreationValidation.Invalid(messages.vmidExists)
        }
        return GuestCreationValidation.Valid(
            GuestCreationValues(
                vmid = vmid,
                name = name,
                cores = cores,
                memoryMb = memoryMb,
                diskSizeGb = diskSizeGb,
                storageName = storageName,
                bridgeName = bridgeName,
                template = template
            )
        )
    }

    private suspend fun submitValidated(values: GuestCreationValues) {
        when (guestType) {
            GuestType.Qemu -> when (val result = vmRepository.createVirtualMachine(
                normalizedNodeName,
                VMCreateRequest(
                    vmid = values.vmid,
                    name = values.name,
                    cores = values.cores,
                    memory = values.memoryMb,
                    scsi0 = "${values.storageName}:${values.diskSizeGb}G",
                    net0 = "virtio,bridge=${values.bridgeName}"
                )
            )) {
                is VmResult.Success -> completeSubmission(result.data.nodeName, result.data.taskId)
                is VmResult.Error -> failSubmission(result.message)
            }
            GuestType.Lxc -> when (val result = lxcRepository.createContainer(
                normalizedNodeName,
                ContainerCreateRequest(
                    vmid = values.vmid,
                    ostemplate = values.template.orEmpty(),
                    hostname = values.name,
                    cores = values.cores,
                    memory = values.memoryMb,
                    rootfs = "${values.storageName}:${values.diskSizeGb}G",
                    net0 = "name=eth0,bridge=${values.bridgeName}"
                )
            )) {
                is LxcResult.Success -> completeSubmission(result.data.nodeName, result.data.taskId)
                is LxcResult.Error -> failSubmission(result.message)
            }
        }
    }

    private fun completeSubmission(resultNodeName: String, taskId: String?) {
        val normalizedTaskId = taskId?.trim()
        if (normalizedTaskId.isNullOrBlank() || !normalizedTaskId.startsWith("UPID:")) {
            failSubmission(messages.taskMissing)
            return
        }

        val reference = TaskReference(resultNodeName.trim(), normalizedTaskId)
        taskTracker?.register(
            reference = reference,
            operation = if (guestType == GuestType.Qemu) "vm-create" else "lxc-create"
        )
        _uiState.update {
            it.copy(
                isSubmitting = false,
                errorMessage = null,
                submission = GuestCreationSubmission(reference)
            )
        }
    }

    private fun failSubmission(message: String) {
        _uiState.update {
            it.copy(
                isSubmitting = false,
                errorMessage = message
            )
        }
    }

    private fun storageChoices(): List<Storage> = _uiState.value.storageChoices

    private fun bridgeChoices(): List<NetworkInterface> = _uiState.value.bridgeChoices

    private fun templateChoices(): List<StorageContent> = _uiState.value.templateChoices
}

data class GuestCreationMessages(
    val invalidNode: String,
    val vmidInvalid: String,
    val nameRequired: String,
    val coresInvalid: String,
    val memoryInvalid: String,
    val diskSizeInvalid: String,
    val storageRequired: String,
    val storageUnavailable: String,
    val bridgeRequired: String,
    val bridgeUnavailable: String,
    val templateRequired: String,
    val templateUnavailable: String,
    val indexUnavailable: String,
    val nodeOffline: String,
    val vmidExists: String,
    val taskMissing: String
)

data class GuestCreationForm(
    val vmid: String = "",
    val name: String = "",
    val cores: String = "",
    val memoryMb: String = "",
    val diskSizeGb: String = "",
    val storage: String = "",
    val bridge: String = "",
    val template: String = ""
)

data class GuestCreationValues(
    val vmid: Int,
    val name: String,
    val cores: Int,
    val memoryMb: Int,
    val diskSizeGb: Int,
    val storageName: String,
    val bridgeName: String,
    val template: String?
)

data class GuestCreationSubmission(
    val taskReference: TaskReference
)

data class GuestCreationUiState(
    val nodeName: String,
    val guestType: GuestType,
    val step: GuestCreationStep = GuestCreationStep.Form,
    val form: GuestCreationForm = GuestCreationForm(),
    val review: GuestCreationValues? = null,
    val storageChoices: List<Storage> = emptyList(),
    val bridgeChoices: List<NetworkInterface> = emptyList(),
    val templateChoices: List<StorageContent> = emptyList(),
    val isLoadingChoices: Boolean = false,
    val isValidating: Boolean = false,
    val isSubmitting: Boolean = false,
    val choicesError: String? = null,
    val errorMessage: String? = null,
    val submission: GuestCreationSubmission? = null
)

enum class GuestCreationStep {
    Form,
    Review
}

private sealed class GuestCreationValidation {
    data class Valid(val values: GuestCreationValues) : GuestCreationValidation()
    data class Invalid(val message: String) : GuestCreationValidation()
}

private fun Storage.supportsStorage(guestType: GuestType): Boolean {
    val requiredContent = when (guestType) {
        GuestType.Qemu -> "images"
        GuestType.Lxc -> "rootdir"
    }
    return active && content.any { it.equals(requiredContent, ignoreCase = true) }
}
