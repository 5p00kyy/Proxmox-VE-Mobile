package com.proxmoxmobile.data.lxc

import com.proxmoxmobile.data.api.ProxmoxApiService
import com.proxmoxmobile.data.api.createContainer
import com.proxmoxmobile.data.api.createLXCSnapshot
import com.proxmoxmobile.data.api.deleteLXCSnapshot
import com.proxmoxmobile.data.api.migrateContainer
import com.proxmoxmobile.data.api.rollbackLXCSnapshot
import com.proxmoxmobile.data.api.updateContainerConfig
import com.proxmoxmobile.data.api.updateLXCSnapshotConfig
import com.proxmoxmobile.data.error.AppError
import com.proxmoxmobile.data.error.AppErrorMapper
import com.proxmoxmobile.data.error.MutationTaskMissingException
import com.proxmoxmobile.data.model.ApiResponse
import com.proxmoxmobile.data.model.Container
import com.proxmoxmobile.data.model.ContainerConfigUpdateRequest
import com.proxmoxmobile.data.model.ContainerCreateRequest
import com.proxmoxmobile.data.model.LxcMigrationRequest
import com.proxmoxmobile.data.model.LxcSnapshot
import com.proxmoxmobile.data.model.LxcSnapshotCreateRequest
import com.proxmoxmobile.data.model.PveNullResponse
import com.proxmoxmobile.data.model.SnapshotConfigUpdateRequest
import com.proxmoxmobile.data.model.SnapshotDeleteRequest
import kotlinx.coroutines.CancellationException

class LxcRepository(
    private val api: LxcApi
) {
    suspend fun getContainers(nodeName: String): LxcResult<List<Container>> {
        return runLxcRequest {
            require(nodeName.isNotBlank()) { "Node name is required" }
            api.getContainers(nodeName)
                .data
                .filter { it.isValid() }
                .sortedBy { it.vmid }
        }
    }

    suspend fun createContainer(
        nodeName: String,
        request: ContainerCreateRequest
    ): LxcResult<LxcCreateResult> {
        return runLxcRequest {
            val normalizedNodeName = nodeName.trim()
            require(normalizedNodeName.isNotBlank()) { "Node name is required" }
            val normalizedRequest = validateCreateRequest(request)
            val response = api.createContainer(normalizedNodeName, normalizedRequest)

            LxcCreateResult(
                nodeName = normalizedNodeName,
                vmid = normalizedRequest.vmid,
                taskId = response.data.requireProxmoxTaskId()
            )
        }
    }

    suspend fun getContainerDetail(
        nodeName: String,
        vmid: Int
    ): LxcResult<LxcDetail> {
        return runLxcRequest {
            val normalizedNodeName = nodeName.trim()
            require(normalizedNodeName.isNotBlank()) { "Node name is required" }
            require(vmid > 0) { "Container ID is required" }

            val container = try {
                api.getContainerStatus(normalizedNodeName, vmid).data
            } catch (e: LxcNotAuthenticatedException) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                throw IllegalArgumentException("Container not found")
            }
            require(container.isValid()) { "Container not found" }
            LxcDetail(
                nodeName = normalizedNodeName,
                container = container
            )
        }
    }

    suspend fun performAction(
        nodeName: String,
        vmid: Int,
        action: LxcPowerAction
    ): LxcResult<LxcActionResult> {
        return runLxcRequest {
            require(nodeName.isNotBlank()) { "Node name is required" }
            require(vmid > 0) { "Container ID is required" }

            val response = api.performContainerAction(nodeName, vmid, action.apiValue)
            LxcActionResult(
                vmid = vmid,
                action = action,
                taskId = response.data.requireProxmoxTaskId()
            )
        }
    }

    suspend fun deleteContainer(
        nodeName: String,
        vmid: Int
    ): LxcResult<LxcActionResult> {
        return runLxcRequest {
            val sourceNodeName = validateSourceIdentity(nodeName, vmid)
            val currentContainer = api.getContainerStatus(sourceNodeName, vmid).data
            require(currentContainer.isValid()) { "Container not found" }
            require(currentContainer.status.equals("stopped", ignoreCase = true)) {
                "Container must be stopped before deletion"
            }

            val response = api.deleteContainer(sourceNodeName, vmid)
            LxcActionResult(
                vmid = vmid,
                action = LxcPowerAction.Delete,
                taskId = response.data.requireProxmoxTaskId()
            )
        }
    }

    suspend fun updateContainerConfig(
        nodeName: String,
        vmid: Int,
        request: ContainerConfigUpdateRequest
    ): LxcResult<Unit> {
        return runLxcRequest {
            val sourceNodeName = validateSourceIdentity(nodeName, vmid)
            validateConfigChanges(request)
            api.updateContainerConfig(sourceNodeName, vmid, request)
            Unit
        }
    }

    suspend fun migrateContainer(
        nodeName: String,
        vmid: Int,
        request: LxcMigrationRequest
    ): LxcResult<LxcMigrationResult> {
        return runLxcRequest {
            val sourceNodeName = validateSourceIdentity(nodeName, vmid)
            val targetNodeName = request.target.trim()
            require(targetNodeName.isNotBlank()) { "Migration target is required" }
            require(!targetNodeName.equals(sourceNodeName, ignoreCase = true)) {
                "Migration target must differ from source node"
            }

            val response = api.migrateContainer(
                sourceNodeName,
                vmid,
                request.copy(target = targetNodeName)
            )
            LxcMigrationResult(
                vmid = vmid,
                sourceNodeName = sourceNodeName,
                targetNodeName = targetNodeName,
                taskId = response.data.requireProxmoxTaskId()
            )
        }
    }

    suspend fun getSnapshots(
        nodeName: String,
        vmid: Int
    ): LxcResult<List<LxcSnapshot>> {
        return runLxcRequest {
            require(nodeName.isNotBlank()) { "Node name is required" }
            require(vmid > 0) { "Container ID is required" }

            api.getLXCSnapshots(nodeName, vmid)
                .data
                .filter { it.isValid() }
                .sortedWith(
                    compareByDescending<LxcSnapshot> { it.name == CURRENT_SNAPSHOT_NAME }
                        .thenByDescending { it.snaptime ?: 0L }
                        .thenBy { it.name }
                )
        }
    }

    suspend fun createSnapshot(
        nodeName: String,
        vmid: Int,
        request: LxcSnapshotCreateRequest
    ): LxcResult<LxcSnapshotActionResult> {
        return runLxcRequest {
            val target = validateSnapshotTarget(nodeName, vmid, request.snapname)
            val response = api.createLXCSnapshot(
                target.nodeName,
                target.vmid,
                request.copy(snapname = target.snapshotName)
            )
            LxcSnapshotActionResult(
                vmid = target.vmid,
                snapshotName = target.snapshotName,
                action = LxcSnapshotAction.Create,
                taskId = response.data.requireProxmoxTaskId()
            )
        }
    }

    suspend fun deleteSnapshot(
        nodeName: String,
        vmid: Int,
        snapshotName: String,
        force: Boolean? = null
    ): LxcResult<LxcSnapshotActionResult> {
        return runLxcRequest {
            val target = validateSnapshotTarget(nodeName, vmid, snapshotName)
            val response = api.deleteLXCSnapshot(
                target.nodeName,
                target.vmid,
                target.snapshotName,
                SnapshotDeleteRequest(force = force)
            )
            LxcSnapshotActionResult(
                vmid = target.vmid,
                snapshotName = target.snapshotName,
                action = LxcSnapshotAction.Delete,
                taskId = response.data.requireProxmoxTaskId()
            )
        }
    }

    suspend fun rollbackSnapshot(
        nodeName: String,
        vmid: Int,
        snapshotName: String,
        start: Boolean? = null
    ): LxcResult<LxcSnapshotActionResult> {
        return runLxcRequest {
            val target = validateSnapshotTarget(nodeName, vmid, snapshotName)
            val response = api.rollbackLXCSnapshot(
                target.nodeName,
                target.vmid,
                target.snapshotName,
                start
            )
            LxcSnapshotActionResult(
                vmid = target.vmid,
                snapshotName = target.snapshotName,
                action = LxcSnapshotAction.Rollback,
                taskId = response.data.requireProxmoxTaskId()
            )
        }
    }

    suspend fun updateSnapshotDescription(
        nodeName: String,
        vmid: Int,
        snapshotName: String,
        description: String?
    ): LxcResult<LxcSnapshotActionResult> {
        return runLxcRequest {
            val target = validateSnapshotTarget(nodeName, vmid, snapshotName)
            api.updateLXCSnapshotConfig(
                target.nodeName,
                target.vmid,
                target.snapshotName,
                SnapshotConfigUpdateRequest(description = description)
            )
            LxcSnapshotActionResult(
                vmid = target.vmid,
                snapshotName = target.snapshotName,
                action = LxcSnapshotAction.UpdateDescription,
                taskId = null
            )
        }
    }

    private fun validateSnapshotTarget(
        nodeName: String,
        vmid: Int,
        snapshotName: String
    ): SnapshotTarget {
        val normalizedNodeName = nodeName.trim()
        require(normalizedNodeName.isNotBlank()) { "Node name is required" }
        require(vmid > 0) { "Container ID is required" }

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

    private fun validateSourceIdentity(nodeName: String, vmid: Int): String {
        val normalizedNodeName = nodeName.trim()
        require(normalizedNodeName.isNotBlank()) { "Node name is required" }
        require(vmid > 0) { "Container ID is required" }
        return normalizedNodeName
    }

    private fun validateCreateRequest(request: ContainerCreateRequest): ContainerCreateRequest {
        require(request.vmid > 0) { "Container ID is required" }
        val normalizedHostname = request.hostname?.trim()
        require(!normalizedHostname.isNullOrBlank()) { "Hostname is required" }
        val normalizedTemplate = request.ostemplate.trim()
        require(normalizedTemplate.isNotBlank()) { "LXC template is required" }
        return request.copy(
            ostemplate = normalizedTemplate,
            hostname = normalizedHostname
        )
    }

    private fun validateConfigChanges(request: ContainerConfigUpdateRequest) {
        require(
            request.hostname != null ||
                request.description != null ||
                request.tags != null ||
                request.cores != null ||
                request.memory != null ||
                request.onboot != null
        ) { "At least one LXC configuration change is required" }
        require(request.hostname?.isNotBlank() != false) { "Hostname must not be blank" }
        request.cores?.let { require(it > 0) { "Cores must be greater than zero" } }
        request.memory?.let { require(it > 0) { "Memory must be greater than zero" } }
    }

    private suspend fun <T> runLxcRequest(block: suspend () -> T): LxcResult<T> {
        return try {
            LxcResult.Success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LxcResult.Error(
                AppErrorMapper.from(
                    exception = e,
                    defaultMessage = "Container request failed",
                    notFoundMessage = "Node or container not found",
                    isNotAuthenticated = { it is LxcNotAuthenticatedException }
                )
            )
        }
    }

    private fun Container.isValid(): Boolean {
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

    private fun LxcSnapshot.isValid(): Boolean {
        return runCatching {
            name.isNotBlank() &&
                (snaptime == null || snaptime >= 0)
        }.getOrDefault(false)
    }

}

private fun String.requireProxmoxTaskId(): String {
    return trim().takeIf { it.startsWith("UPID:") }
        ?: throw MutationTaskMissingException()
}

private const val CURRENT_SNAPSHOT_NAME = "current"

interface LxcApi {
    suspend fun getContainers(nodeName: String): ApiResponse<List<Container>>

    suspend fun createContainer(
        nodeName: String,
        request: ContainerCreateRequest
    ): ApiResponse<String> {
        throw UnsupportedOperationException("LXC container creation is not implemented")
    }

    suspend fun getContainerStatus(
        nodeName: String,
        vmid: Int
    ): ApiResponse<Container>

    suspend fun performContainerAction(
        nodeName: String,
        vmid: Int,
        action: String
    ): ApiResponse<String>

    suspend fun deleteContainer(
        nodeName: String,
        vmid: Int
    ): ApiResponse<String>

    suspend fun updateContainerConfig(
        nodeName: String,
        vmid: Int,
        request: ContainerConfigUpdateRequest
    ): PveNullResponse {
        throw UnsupportedOperationException("LXC container configuration updates are not supported")
    }

    suspend fun migrateContainer(
        nodeName: String,
        vmid: Int,
        request: LxcMigrationRequest
    ): ApiResponse<String> {
        throw UnsupportedOperationException("LXC migration is not supported")
    }

    suspend fun getLXCSnapshots(
        nodeName: String,
        vmid: Int
    ): ApiResponse<List<LxcSnapshot>>

    suspend fun createLXCSnapshot(
        nodeName: String,
        vmid: Int,
        request: LxcSnapshotCreateRequest
    ): ApiResponse<String> {
        throw UnsupportedOperationException("LXC snapshot creation is not supported")
    }

    suspend fun deleteLXCSnapshot(
        nodeName: String,
        vmid: Int,
        snapshotName: String,
        request: SnapshotDeleteRequest = SnapshotDeleteRequest()
    ): ApiResponse<String> {
        throw UnsupportedOperationException("LXC snapshot deletion is not supported")
    }

    suspend fun rollbackLXCSnapshot(
        nodeName: String,
        vmid: Int,
        snapshotName: String,
        start: Boolean? = null
    ): ApiResponse<String> {
        throw UnsupportedOperationException("LXC snapshot rollback is not supported")
    }

    suspend fun updateLXCSnapshotConfig(
        nodeName: String,
        vmid: Int,
        snapshotName: String,
        request: SnapshotConfigUpdateRequest
    ): PveNullResponse {
        throw UnsupportedOperationException("LXC snapshot description updates are not supported")
    }
}

class ProxmoxLxcApi(
    private val apiServiceProvider: () -> ProxmoxApiService?
) : LxcApi {
    override suspend fun getContainers(nodeName: String): ApiResponse<List<Container>> {
        return apiService().getContainers(nodeName)
    }

    override suspend fun createContainer(
        nodeName: String,
        request: ContainerCreateRequest
    ): ApiResponse<String> {
        return apiService().createContainer(nodeName, request)
    }

    override suspend fun getContainerStatus(
        nodeName: String,
        vmid: Int
    ): ApiResponse<Container> {
        return apiService().getContainerStatus(nodeName, vmid)
    }

    override suspend fun performContainerAction(
        nodeName: String,
        vmid: Int,
        action: String
    ): ApiResponse<String> {
        return apiService().performContainerAction(nodeName, vmid, action)
    }

    override suspend fun deleteContainer(
        nodeName: String,
        vmid: Int
    ): ApiResponse<String> {
        return apiService().deleteContainer(nodeName, vmid)
    }

    override suspend fun updateContainerConfig(
        nodeName: String,
        vmid: Int,
        request: ContainerConfigUpdateRequest
    ): PveNullResponse {
        return apiService().updateContainerConfig(nodeName, vmid, request)
    }

    override suspend fun migrateContainer(
        nodeName: String,
        vmid: Int,
        request: LxcMigrationRequest
    ): ApiResponse<String> {
        return apiService().migrateContainer(nodeName, vmid, request)
    }

    override suspend fun getLXCSnapshots(
        nodeName: String,
        vmid: Int
    ): ApiResponse<List<LxcSnapshot>> {
        return apiService().getLXCSnapshots(nodeName, vmid)
    }

    override suspend fun createLXCSnapshot(
        nodeName: String,
        vmid: Int,
        request: LxcSnapshotCreateRequest
    ): ApiResponse<String> {
        return apiService().createLXCSnapshot(nodeName, vmid, request)
    }

    override suspend fun deleteLXCSnapshot(
        nodeName: String,
        vmid: Int,
        snapshotName: String,
        request: SnapshotDeleteRequest
    ): ApiResponse<String> {
        return apiService().deleteLXCSnapshot(nodeName, vmid, snapshotName, request)
    }

    override suspend fun rollbackLXCSnapshot(
        nodeName: String,
        vmid: Int,
        snapshotName: String,
        start: Boolean?
    ): ApiResponse<String> {
        return apiService().rollbackLXCSnapshot(nodeName, vmid, snapshotName, start)
    }

    override suspend fun updateLXCSnapshotConfig(
        nodeName: String,
        vmid: Int,
        snapshotName: String,
        request: SnapshotConfigUpdateRequest
    ): PveNullResponse {
        return apiService().updateLXCSnapshotConfig(nodeName, vmid, snapshotName, request)
    }

    private fun apiService(): ProxmoxApiService {
        return apiServiceProvider() ?: throw LxcNotAuthenticatedException()
    }
}

sealed class LxcResult<out T> {
    data class Success<T>(val data: T) : LxcResult<T>()
    data class Error(val error: AppError) : LxcResult<Nothing>() {
        constructor(message: String) : this(AppError.Unknown(message))
        val message: String get() = error.message
    }
}

data class LxcActionResult(
    val vmid: Int,
    val action: LxcPowerAction,
    val taskId: String?
)

data class LxcCreateResult(
    val nodeName: String,
    val vmid: Int,
    val taskId: String?
)

data class LxcMigrationResult(
    val vmid: Int,
    val sourceNodeName: String,
    val targetNodeName: String,
    val taskId: String?
)

data class LxcSnapshotActionResult(
    val vmid: Int,
    val snapshotName: String,
    val action: LxcSnapshotAction,
    val taskId: String?
)

enum class LxcSnapshotAction {
    Create,
    Delete,
    Rollback,
    UpdateDescription
}

data class LxcDetail(
    val nodeName: String,
    val container: Container
)

enum class LxcPowerAction(val apiValue: String) {
    Start("start"),
    Shutdown("shutdown"),
    Stop("stop"),
    Reboot("reboot"),
    Delete("delete")
}

class LxcNotAuthenticatedException : IllegalStateException("Not authenticated")

private data class SnapshotTarget(
    val nodeName: String,
    val vmid: Int,
    val snapshotName: String
)
