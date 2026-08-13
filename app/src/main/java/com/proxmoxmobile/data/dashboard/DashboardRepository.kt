package com.proxmoxmobile.data.dashboard

import com.proxmoxmobile.data.api.ProxmoxApiService
import com.proxmoxmobile.data.error.AppError
import com.proxmoxmobile.data.error.AppErrorMapper
import com.proxmoxmobile.data.model.ApiResponse
import com.proxmoxmobile.data.model.Node
import com.proxmoxmobile.data.task.TaskRepository
import com.proxmoxmobile.data.task.TaskResult
import com.proxmoxmobile.data.task.TaskSummary
import kotlinx.coroutines.CancellationException

class DashboardRepository(
    private val api: DashboardApi,
    private val taskSummarySource: DashboardTaskSummarySource
) {
    suspend fun getDashboardSnapshot(): DashboardResult<DashboardSnapshot> {
        return runDashboardRequest {
            val nodes = api.getNodes()
                .data
                .filter { it.isValid() }
                .sortedBy { it.node }

            val taskSummary = if (nodes.isEmpty()) {
                DashboardTaskSummaryState()
            } else {
                when (val result = taskSummarySource.getTaskSummary(nodes.map { it.node })) {
                    is TaskResult.Success -> DashboardTaskSummaryState(summary = result.data)
                    is TaskResult.Error -> DashboardTaskSummaryState(errorMessage = result.message)
                }
            }

            DashboardSnapshot(
                nodes = nodes,
                taskSummary = taskSummary
            )
        }
    }

    private suspend fun <T> runDashboardRequest(block: suspend () -> T): DashboardResult<T> {
        return try {
            DashboardResult.Success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DashboardResult.Error(
                AppErrorMapper.from(
                    exception = e,
                    defaultMessage = "Dashboard request failed",
                    notFoundMessage = "Node endpoint not found",
                    isNotAuthenticated = { it is DashboardNotAuthenticatedException }
                )
            )
        }
    }

    private fun Node.isValid(): Boolean {
        return runCatching {
            node.isNotBlank() &&
                status.isNotBlank() &&
                cpu >= 0 &&
                mem >= 0 &&
                maxmem >= 0 &&
                uptime >= 0
        }.getOrDefault(false)
    }

}

interface DashboardApi {
    suspend fun getNodes(): ApiResponse<List<Node>>
}

class ProxmoxDashboardApi(
    private val apiServiceProvider: () -> ProxmoxApiService?
) : DashboardApi {
    override suspend fun getNodes(): ApiResponse<List<Node>> {
        return apiService().getNodes()
    }

    private fun apiService(): ProxmoxApiService {
        return apiServiceProvider() ?: throw DashboardNotAuthenticatedException()
    }
}

interface DashboardTaskSummarySource {
    suspend fun getTaskSummary(nodeNames: List<String>): TaskResult<TaskSummary>
}

class ProxmoxDashboardTaskSummarySource(
    private val taskRepository: TaskRepository
) : DashboardTaskSummarySource {
    override suspend fun getTaskSummary(nodeNames: List<String>): TaskResult<TaskSummary> {
        return taskRepository.getTaskSummary(nodeNames)
    }
}

sealed class DashboardResult<out T> {
    data class Success<T>(val data: T) : DashboardResult<T>()
    data class Error(val error: AppError) : DashboardResult<Nothing>() {
        constructor(message: String) : this(AppError.Unknown(message))
        val message: String get() = error.message
    }
}

data class DashboardSnapshot(
    val nodes: List<Node>,
    val taskSummary: DashboardTaskSummaryState
)

data class DashboardTaskSummaryState(
    val summary: TaskSummary? = null,
    val errorMessage: String? = null
)

class DashboardNotAuthenticatedException : IllegalStateException("Not authenticated")
