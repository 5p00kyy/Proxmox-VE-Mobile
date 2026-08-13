package com.proxmoxmobile.data.cluster

import com.proxmoxmobile.data.api.ProxmoxApiService
import com.proxmoxmobile.data.error.AppError
import com.proxmoxmobile.data.error.AppErrorMapper
import com.proxmoxmobile.data.model.ApiResponse
import com.proxmoxmobile.data.model.ClusterStatusEntry
import kotlinx.coroutines.CancellationException

class ClusterRepository(
    private val api: ClusterApi
) {
    suspend fun getClusterOverview(): ClusterResult<ClusterOverview> {
        return runClusterRequest {
            val entries = api.getClusterStatus().data
            val clusterEntry = entries.firstOrNull { it.type == "cluster" }
            val nodeEntries = entries
                .filter { it.type == "node" && !it.name.isNullOrBlank() }
                .map {
                    ClusterNodeSummary(
                        name = it.name.orEmpty(),
                        nodeId = it.nodeid,
                        ip = it.ip.orEmpty(),
                        online = it.online == 1,
                        local = it.local == 1,
                        level = it.level.orEmpty()
                    )
                }
                .sortedWith(compareByDescending<ClusterNodeSummary> { it.online }.thenBy { it.name })

            ClusterOverview(
                clusterName = clusterEntry?.name.orEmpty(),
                quorate = clusterEntry?.quorate == 1,
                nodeCount = clusterEntry?.nodes ?: nodeEntries.size,
                expectedVotes = clusterEntry?.expected_votes ?: 0,
                votes = clusterEntry?.votes ?: 0,
                nodes = nodeEntries
            )
        }
    }

    private suspend fun <T> runClusterRequest(block: suspend () -> T): ClusterResult<T> {
        return try {
            ClusterResult.Success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ClusterResult.Error(
                AppErrorMapper.from(
                    exception = e,
                    defaultMessage = "Cluster request failed",
                    isNotAuthenticated = { it is ClusterNotAuthenticatedException }
                )
            )
        }
    }

}

interface ClusterApi {
    suspend fun getClusterStatus(): ApiResponse<List<ClusterStatusEntry>>
}

class ProxmoxClusterApi(
    private val apiServiceProvider: () -> ProxmoxApiService?
) : ClusterApi {
    override suspend fun getClusterStatus(): ApiResponse<List<ClusterStatusEntry>> {
        return apiService().getClusterStatus()
    }

    private fun apiService(): ProxmoxApiService {
        return apiServiceProvider() ?: throw ClusterNotAuthenticatedException()
    }
}

data class ClusterOverview(
    val clusterName: String,
    val quorate: Boolean,
    val nodeCount: Int,
    val expectedVotes: Int,
    val votes: Int,
    val nodes: List<ClusterNodeSummary>
)

data class ClusterNodeSummary(
    val name: String,
    val nodeId: Int?,
    val ip: String,
    val online: Boolean,
    val local: Boolean,
    val level: String
)

sealed class ClusterResult<out T> {
    data class Success<T>(val data: T) : ClusterResult<T>()
    data class Error(val error: AppError) : ClusterResult<Nothing>() {
        constructor(message: String) : this(AppError.Unknown(message))
        val message: String get() = error.message
    }
}

class ClusterNotAuthenticatedException : IllegalStateException("Not authenticated")
