package com.proxmoxmobile.data.vm

import com.proxmoxmobile.data.api.ProxmoxApiService
import com.proxmoxmobile.data.api.createVM
import com.proxmoxmobile.data.api.createVMSnapshot
import com.proxmoxmobile.data.api.deleteVMSnapshot
import com.proxmoxmobile.data.api.migrateVM
import com.proxmoxmobile.data.api.rollbackVMSnapshot
import com.proxmoxmobile.data.api.updateVMConfig
import com.proxmoxmobile.data.api.updateVMSnapshotConfig
import com.proxmoxmobile.data.error.AppError
import com.proxmoxmobile.data.error.AppErrorMapper
import com.proxmoxmobile.data.error.MutationTaskMissingException
import com.proxmoxmobile.data.model.ApiResponse
import com.proxmoxmobile.data.model.QemuMigrationRequest
import com.proxmoxmobile.data.model.PveNullResponse
import com.proxmoxmobile.data.model.SnapshotConfigUpdateRequest
import com.proxmoxmobile.data.model.SnapshotDeleteRequest
import com.proxmoxmobile.data.model.VMConfigUpdateRequest
import com.proxmoxmobile.data.model.VMCreateRequest
import com.proxmoxmobile.data.model.VirtualMachine
import com.proxmoxmobile.data.model.VMSnapshotCreateRequest
import com.proxmoxmobile.data.model.VmSnapshot
import kotlinx.coroutines.CancellationException

class VmRepository(
    private val api: VmApi
) {
    suspend fun getVirtualMachines(nodeName: String): VmResult<List<VirtualMachine>> {
        return runVmRequest {
            require(nodeName.isNotBlank()) { "Node name is required" }
            api.getVirtualMachines(nodeName).data.filter { it.isValid() }
        }
    }

    suspend fun createVirtualMachine(
        nodeName: String,
        request: VMCreateRequest
    ): VmResult<VmCreateResult> {
        return runVmRequest {
            val normalizedNodeName = nodeName.trim()
            require(normalizedNodeName.isNotBlank()) { "Node name is required" }
            val normalizedRequest = validateCreateRequest(request)
            val response = api.createVM(normalizedNodeName, normalizedRequest)

            VmCreateResult(
                nodeName = normalizedNodeName,
                vmid = normalizedRequest.vmid,
                taskId = response.data.requireProxmoxTaskId()
            )
        }
    }

    suspend fun getVirtualMachineDetail(
        nodeName: String,
        vmid: Int
    ): VmResult<VmDetail> {
        return runVmRequest {
            val normalizedNodeName = nodeName.trim()
            require(normalizedNodeName.isNotBlank()) { "Node name is required" }
            require(vmid > 0) { "VMID is required" }

            val vm = try {
                api.getVMStatus(normalizedNodeName, vmid).data
            } catch (e: NotAuthenticatedException) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                throw IllegalArgumentException("VM not found")
            }
            require(vm.isValid()) { "VM not found" }
            VmDetail(
                nodeName = normalizedNodeName,
                virtualMachine = vm
            )
        }
    }

    suspend fun performAction(
        nodeName: String,
        vmid: Int,
        action: VmPowerAction
    ): VmResult<VmActionResult> {
        return runVmRequest {
            require(nodeName.isNotBlank()) { "Node name is required" }
            require(vmid > 0) { "VMID is required" }

            val response = api.performVMAction(nodeName, vmid, action.apiValue)
            VmActionResult(
                vmid = vmid,
                action = action,
                taskId = response.data.requireProxmoxTaskId()
            )
        }
    }

    suspend fun deleteVirtualMachine(
        nodeName: String,
        vmid: Int
    ): VmResult<VmActionResult> {
        return runVmRequest {
            val sourceNodeName = validateSourceIdentity(nodeName, vmid)
            val currentVm = api.getVMStatus(sourceNodeName, vmid).data
            require(currentVm.isValid()) { "VM not found" }
            require(currentVm.status.equals("stopped", ignoreCase = true)) {
                "VM must be stopped before deletion"
            }

            val response = api.deleteVM(sourceNodeName, vmid)
            VmActionResult(
                vmid = vmid,
                action = VmPowerAction.Delete,
                taskId = response.data.requireProxmoxTaskId()
            )
        }
    }

    suspend fun getSnapshots(
        nodeName: String,
        vmid: Int
    ): VmResult<List<VmSnapshot>> {
        return runVmRequest {
            require(nodeName.isNotBlank()) { "Node name is required" }
            require(vmid > 0) { "VMID is required" }

            api.getVMSnapshots(nodeName, vmid)
                .data
                .filter { it.isValid() }
                .sortedWith(
                    compareByDescending<VmSnapshot> { it.name == CURRENT_SNAPSHOT_NAME }
                        .thenByDescending { it.snaptime ?: 0L }
                        .thenBy { it.name }
                )
        }
    }

    suspend fun createSnapshot(
        nodeName: String,
        vmid: Int,
        request: VMSnapshotCreateRequest
    ): VmResult<VmSnapshotActionResult> {
        return runVmRequest {
            val target = validateSnapshotTarget(nodeName, vmid, request.snapname)
            val response = api.createVMSnapshot(
                target.nodeName,
                target.vmid,
                request.copy(snapname = target.snapshotName)
            )
            VmSnapshotActionResult(
                vmid = target.vmid,
                snapshotName = target.snapshotName,
                action = VmSnapshotAction.Create,
                taskId = response.data.requireProxmoxTaskId()
            )
        }
    }

    suspend fun deleteSnapshot(
        nodeName: String,
        vmid: Int,
        snapshotName: String,
        force: Boolean? = null
    ): VmResult<VmSnapshotActionResult> {
        return runVmRequest {
            val target = validateSnapshotTarget(nodeName, vmid, snapshotName)
            val response = api.deleteVMSnapshot(
                target.nodeName,
                target.vmid,
                target.snapshotName,
                SnapshotDeleteRequest(force = force)
            )
            VmSnapshotActionResult(
                vmid = target.vmid,
                snapshotName = target.snapshotName,
                action = VmSnapshotAction.Delete,
                taskId = response.data.requireProxmoxTaskId()
            )
        }
    }

    suspend fun rollbackSnapshot(
        nodeName: String,
        vmid: Int,
        snapshotName: String,
        start: Boolean? = null
    ): VmResult<VmSnapshotActionResult> {
        return runVmRequest {
            val target = validateSnapshotTarget(nodeName, vmid, snapshotName)
            val response = api.rollbackVMSnapshot(
                target.nodeName,
                target.vmid,
                target.snapshotName,
                start
            )
            VmSnapshotActionResult(
                vmid = target.vmid,
                snapshotName = target.snapshotName,
                action = VmSnapshotAction.Rollback,
                taskId = response.data.requireProxmoxTaskId()
            )
        }
    }

    suspend fun updateSnapshotDescription(
        nodeName: String,
        vmid: Int,
        snapshotName: String,
        description: String?
    ): VmResult<VmSnapshotActionResult> {
        return runVmRequest {
            val target = validateSnapshotTarget(nodeName, vmid, snapshotName)
            api.updateVMSnapshotConfig(
                target.nodeName,
                target.vmid,
                target.snapshotName,
                SnapshotConfigUpdateRequest(description = description)
            )
            VmSnapshotActionResult(
                vmid = target.vmid,
                snapshotName = target.snapshotName,
                action = VmSnapshotAction.UpdateDescription,
                taskId = null
            )
        }
    }

    suspend fun getConfig(
        nodeName: String,
        vmid: Int
    ): VmResult<List<VmConfigEntry>> {
        return runVmRequest {
            require(nodeName.isNotBlank()) { "Node name is required" }
            require(vmid > 0) { "VMID is required" }

            api.getVMConfig(nodeName, vmid)
                .data
                .mapNotNull { (key, value) ->
                    key.trim().takeIf { it.isNotBlank() }?.let { normalizedKey ->
                        value.toConfigValue()?.let { normalizedValue ->
                            VmConfigEntry(
                                key = normalizedKey,
                                value = normalizedKey.redactIfSensitive(normalizedValue)
                            )
                        }
                    }
                }
                .sortedWith(compareBy<VmConfigEntry> { it.key.configSortWeight() }.thenBy { it.key })
        }
    }

    suspend fun updateVMConfig(
        nodeName: String,
        vmid: Int,
        request: VMConfigUpdateRequest
    ): VmResult<Unit> {
        return runVmRequest {
            val sourceNodeName = validateSourceIdentity(nodeName, vmid)
            validateConfigChanges(request)
            api.updateVMConfig(sourceNodeName, vmid, request)
            Unit
        }
    }

    suspend fun migrateVM(
        nodeName: String,
        vmid: Int,
        request: QemuMigrationRequest
    ): VmResult<VmMigrationResult> {
        return runVmRequest {
            val sourceNodeName = validateSourceIdentity(nodeName, vmid)
            val targetNodeName = request.target.trim()
            require(targetNodeName.isNotBlank()) { "Migration target is required" }
            require(!targetNodeName.equals(sourceNodeName, ignoreCase = true)) {
                "Migration target must differ from source node"
            }

            val response = api.migrateVM(
                sourceNodeName,
                vmid,
                request.copy(target = targetNodeName)
            )
            VmMigrationResult(
                vmid = vmid,
                sourceNodeName = sourceNodeName,
                targetNodeName = targetNodeName,
                taskId = response.data.requireProxmoxTaskId()
            )
        }
    }

    private suspend fun <T> runVmRequest(block: suspend () -> T): VmResult<T> {
        return try {
            VmResult.Success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            VmResult.Error(
                AppErrorMapper.from(
                    exception = e,
                    defaultMessage = "VM request failed",
                    notFoundMessage = "Node or VM not found",
                    isNotAuthenticated = { it is NotAuthenticatedException }
                )
            )
        }
    }

    private fun VirtualMachine.isValid(): Boolean {
        return runCatching {
            vmid > 0 &&
                name.isNotBlank() &&
                status.isNotBlank() &&
                cpu >= 0 &&
                mem >= 0 &&
                maxmem >= 0 &&
                uptime >= 0
        }.getOrDefault(false)
    }

    private fun validateSourceIdentity(nodeName: String, vmid: Int): String {
        val normalizedNodeName = nodeName.trim()
        require(normalizedNodeName.isNotBlank()) { "Node name is required" }
        require(vmid > 0) { "VMID is required" }
        return normalizedNodeName
    }

    private fun validateCreateRequest(request: VMCreateRequest): VMCreateRequest {
        require(request.vmid > 0) { "VMID is required" }
        val normalizedName = request.name?.trim()
        require(!normalizedName.isNullOrBlank()) { "VM name is required" }
        return request.copy(name = normalizedName)
    }

    private fun validateConfigChanges(request: VMConfigUpdateRequest) {
        require(
            request.name != null ||
                request.description != null ||
                request.tags != null ||
                request.cores != null ||
                request.memory != null ||
                request.onboot != null
        ) { "At least one VM configuration change is required" }
        require(request.name?.isNotBlank() != false) { "Name must not be blank" }
        request.cores?.let { require(it > 0) { "Cores must be greater than zero" } }
        request.memory?.let { require(it > 0) { "Memory must be greater than zero" } }
    }

    private fun VmSnapshot.isValid(): Boolean {
        return runCatching {
            name.isNotBlank() &&
                (snaptime == null || snaptime >= 0)
        }.getOrDefault(false)
    }

    private fun validateSnapshotTarget(
        nodeName: String,
        vmid: Int,
        snapshotName: String
    ): SnapshotTarget {
        val normalizedNodeName = nodeName.trim()
        require(normalizedNodeName.isNotBlank()) { "Node name is required" }
        require(vmid > 0) { "VMID is required" }

        val normalizedSnapshotName = snapshotName.trim()
        require(normalizedSnapshotName.isNotBlank()) { "Snapshot name is required" }
        require(!normalizedSnapshotName.equals(CURRENT_SNAPSHOT_NAME, ignoreCase = true)) {
            "Snapshot 'current' is reserved"
        }

        return SnapshotTarget(
            nodeName = normalizedNodeName,
            vmid = vmid,
            snapshotName = normalizedSnapshotName
        )
    }

    private fun Any?.toConfigValue(): String? {
        val rawValue = when (this) {
            null -> null
            is Number -> {
                val doubleValue = toDouble()
                if (doubleValue % 1.0 == 0.0) toLong().toString() else toString()
            }
            is Boolean -> toString()
            else -> toString()
        }
        return rawValue?.trim()?.takeIf { it.isNotBlank() }
    }

    private fun String.redactIfSensitive(value: String): String {
        val normalized = lowercase()
        val sensitive = listOf("password", "secret", "token", "key").any { normalized.contains(it) }
        return if (sensitive) "[redacted]" else value
    }

    private fun String.configSortWeight(): Int {
        return when (this) {
            "name" -> 0
            "ostype" -> 1
            "memory" -> 2
            "cores" -> 3
            "sockets" -> 4
            "cpu" -> 5
            "bios" -> 6
            "boot" -> 7
            else -> 100
        }
    }

}

private fun String.requireProxmoxTaskId(): String {
    return trim().takeIf { it.startsWith("UPID:") }
        ?: throw MutationTaskMissingException()
}

private const val CURRENT_SNAPSHOT_NAME = "current"

interface VmApi {
    suspend fun getVirtualMachines(nodeName: String): ApiResponse<List<VirtualMachine>>

    suspend fun createVM(
        nodeName: String,
        request: VMCreateRequest
    ): ApiResponse<String> {
        throw UnsupportedOperationException("VM creation is not implemented")
    }

    suspend fun getVMStatus(
        nodeName: String,
        vmid: Int
    ): ApiResponse<VirtualMachine>

    suspend fun getVMConfig(
        nodeName: String,
        vmid: Int
    ): ApiResponse<Map<String, Any?>>

    suspend fun updateVMConfig(
        nodeName: String,
        vmid: Int,
        request: VMConfigUpdateRequest
    ): PveNullResponse {
        throw UnsupportedOperationException("VM configuration updates are not implemented")
    }

    suspend fun migrateVM(
        nodeName: String,
        vmid: Int,
        request: QemuMigrationRequest
    ): ApiResponse<String> {
        throw UnsupportedOperationException("VM migration is not implemented")
    }

    suspend fun performVMAction(
        nodeName: String,
        vmid: Int,
        action: String
    ): ApiResponse<String>

    suspend fun deleteVM(
        nodeName: String,
        vmid: Int
    ): ApiResponse<String>

    suspend fun getVMSnapshots(
        nodeName: String,
        vmid: Int
    ): ApiResponse<List<VmSnapshot>>

    suspend fun createVMSnapshot(
        nodeName: String,
        vmid: Int,
        request: VMSnapshotCreateRequest
    ): ApiResponse<String> {
        throw UnsupportedOperationException("VM snapshot creation is not implemented")
    }

    suspend fun deleteVMSnapshot(
        nodeName: String,
        vmid: Int,
        snapshotName: String,
        request: SnapshotDeleteRequest = SnapshotDeleteRequest()
    ): ApiResponse<String> {
        throw UnsupportedOperationException("VM snapshot deletion is not implemented")
    }

    suspend fun rollbackVMSnapshot(
        nodeName: String,
        vmid: Int,
        snapshotName: String,
        start: Boolean? = null
    ): ApiResponse<String> {
        throw UnsupportedOperationException("VM snapshot rollback is not implemented")
    }

    suspend fun updateVMSnapshotConfig(
        nodeName: String,
        vmid: Int,
        snapshotName: String,
        request: SnapshotConfigUpdateRequest
    ): PveNullResponse {
        throw UnsupportedOperationException("VM snapshot description update is not implemented")
    }
}

class ProxmoxVmApi(
    private val apiServiceProvider: () -> ProxmoxApiService?
) : VmApi {
    override suspend fun getVirtualMachines(nodeName: String): ApiResponse<List<VirtualMachine>> {
        return apiService().getVirtualMachines(nodeName)
    }

    override suspend fun createVM(
        nodeName: String,
        request: VMCreateRequest
    ): ApiResponse<String> {
        return apiService().createVM(nodeName, request)
    }

    override suspend fun getVMStatus(
        nodeName: String,
        vmid: Int
    ): ApiResponse<VirtualMachine> {
        return apiService().getVMStatus(nodeName, vmid)
    }

    override suspend fun getVMConfig(
        nodeName: String,
        vmid: Int
    ): ApiResponse<Map<String, Any?>> {
        return apiService().getVMConfig(nodeName, vmid)
    }

    override suspend fun updateVMConfig(
        nodeName: String,
        vmid: Int,
        request: VMConfigUpdateRequest
    ): PveNullResponse {
        return apiService().updateVMConfig(nodeName, vmid, request)
    }

    override suspend fun migrateVM(
        nodeName: String,
        vmid: Int,
        request: QemuMigrationRequest
    ): ApiResponse<String> {
        return apiService().migrateVM(nodeName, vmid, request)
    }

    override suspend fun performVMAction(
        nodeName: String,
        vmid: Int,
        action: String
    ): ApiResponse<String> {
        return apiService().performVMAction(nodeName, vmid, action)
    }

    override suspend fun deleteVM(
        nodeName: String,
        vmid: Int
    ): ApiResponse<String> {
        return apiService().deleteVM(nodeName, vmid)
    }

    override suspend fun getVMSnapshots(
        nodeName: String,
        vmid: Int
    ): ApiResponse<List<VmSnapshot>> {
        return apiService().getVMSnapshots(nodeName, vmid)
    }

    override suspend fun createVMSnapshot(
        nodeName: String,
        vmid: Int,
        request: VMSnapshotCreateRequest
    ): ApiResponse<String> {
        return apiService().createVMSnapshot(nodeName, vmid, request)
    }

    override suspend fun deleteVMSnapshot(
        nodeName: String,
        vmid: Int,
        snapshotName: String,
        request: SnapshotDeleteRequest
    ): ApiResponse<String> {
        return apiService().deleteVMSnapshot(nodeName, vmid, snapshotName, request)
    }

    override suspend fun rollbackVMSnapshot(
        nodeName: String,
        vmid: Int,
        snapshotName: String,
        start: Boolean?
    ): ApiResponse<String> {
        return apiService().rollbackVMSnapshot(nodeName, vmid, snapshotName, start)
    }

    override suspend fun updateVMSnapshotConfig(
        nodeName: String,
        vmid: Int,
        snapshotName: String,
        request: SnapshotConfigUpdateRequest
    ): PveNullResponse {
        return apiService().updateVMSnapshotConfig(nodeName, vmid, snapshotName, request)
    }

    private fun apiService(): ProxmoxApiService {
        return apiServiceProvider() ?: throw NotAuthenticatedException()
    }
}

sealed class VmResult<out T> {
    data class Success<T>(val data: T) : VmResult<T>()
    data class Error(val error: AppError) : VmResult<Nothing>() {
        constructor(message: String) : this(AppError.Unknown(message))
        val message: String get() = error.message
    }
}

data class VmActionResult(
    val vmid: Int,
    val action: VmPowerAction,
    val taskId: String?
)

data class VmCreateResult(
    val nodeName: String,
    val vmid: Int,
    val taskId: String?
)

data class VmMigrationResult(
    val vmid: Int,
    val sourceNodeName: String,
    val targetNodeName: String,
    val taskId: String?
)

data class VmSnapshotActionResult(
    val vmid: Int,
    val snapshotName: String,
    val action: VmSnapshotAction,
    val taskId: String?
)

enum class VmSnapshotAction {
    Create,
    Delete,
    Rollback,
    UpdateDescription
}

data class VmDetail(
    val nodeName: String,
    val virtualMachine: VirtualMachine
)

data class VmConfigEntry(
    val key: String,
    val value: String
)

enum class VmPowerAction(val apiValue: String) {
    Start("start"),
    Shutdown("shutdown"),
    Stop("stop"),
    Reboot("reboot"),
    Delete("delete")
}

class NotAuthenticatedException : IllegalStateException("Not authenticated")

private data class SnapshotTarget(
    val nodeName: String,
    val vmid: Int,
    val snapshotName: String
)
