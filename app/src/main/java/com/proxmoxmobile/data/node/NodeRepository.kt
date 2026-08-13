package com.proxmoxmobile.data.node

import com.proxmoxmobile.data.api.ProxmoxApiService
import com.proxmoxmobile.data.error.AppError
import com.proxmoxmobile.data.error.AppErrorMapper
import com.proxmoxmobile.data.model.ApiResponse
import com.proxmoxmobile.data.model.NodeStatus
import kotlinx.coroutines.CancellationException

class NodeRepository(
    private val api: NodeApi
) {
    suspend fun getNodeDetail(nodeName: String): NodeResult<NodeDetail> {
        return runNodeRequest {
            val normalizedNodeName = nodeName.trim()
            require(normalizedNodeName.isNotBlank()) { "Node name is required" }

            val status = api.getNodeStatus(normalizedNodeName).data.normalizedForDetail(normalizedNodeName)
            require(status.isValid()) { "Node status payload is invalid" }

            NodeDetail(
                nodeName = normalizedNodeName,
                status = status
            )
        }
    }

    private suspend fun <T> runNodeRequest(block: suspend () -> T): NodeResult<T> {
        return try {
            NodeResult.Success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            NodeResult.Error(
                AppErrorMapper.from(
                    exception = e,
                    defaultMessage = "Node request failed",
                    notFoundMessage = "Node not found",
                    isNotAuthenticated = { it is NodeNotAuthenticatedException }
                )
            )
        }
    }

    private fun NodeStatus.isValid(): Boolean {
        return runCatching {
            node.isNotBlank() &&
                status.isNotBlank() &&
                cpu >= 0 &&
                maxcpu >= 0 &&
                mem >= 0 &&
                maxmem >= 0 &&
                uptime >= 0 &&
                loadavg.all { it >= 0 } &&
                rootfs.total >= 0 &&
                rootfs.used >= 0 &&
                swap.total >= 0 &&
                swap.used >= 0
        }.getOrDefault(false)
    }

    private fun NodeStatus.normalizedForDetail(nodeName: String): NodeStatus {
        val statusCpuInfo = runCatching { cpuinfo }.getOrNull()
        val statusMemory = runCatching { memory }.getOrNull()

        return copy(
            node = nullableString { node }.takeUnless { it.isBlank() } ?: nodeName,
            status = nullableString { status }.takeUnless { it.isBlank() } ?: "online",
            maxcpu = if (maxcpu == 0 && statusCpuInfo != null) statusCpuInfo.cpus else maxcpu,
            mem = if (mem == 0L && statusMemory != null) statusMemory.used else mem,
            maxmem = if (maxmem == 0L && statusMemory != null) statusMemory.total else maxmem
        )
    }

    private fun nullableString(value: () -> String): String {
        return runCatching { value() }.getOrNull().orEmpty()
    }

}

interface NodeApi {
    suspend fun getNodeStatus(nodeName: String): ApiResponse<NodeStatus>
}

class ProxmoxNodeApi(
    private val apiServiceProvider: () -> ProxmoxApiService?
) : NodeApi {
    override suspend fun getNodeStatus(nodeName: String): ApiResponse<NodeStatus> {
        return apiService().getNodeStatus(nodeName)
    }

    private fun apiService(): ProxmoxApiService {
        return apiServiceProvider() ?: throw NodeNotAuthenticatedException()
    }
}

sealed class NodeResult<out T> {
    data class Success<T>(val data: T) : NodeResult<T>()
    data class Error(val error: AppError) : NodeResult<Nothing>() {
        constructor(message: String) : this(AppError.Unknown(message))
        val message: String get() = error.message
    }
}

data class NodeDetail(
    val nodeName: String,
    val status: NodeStatus
)

class NodeNotAuthenticatedException : IllegalStateException("Not authenticated")
