package com.proxmoxmobile.data.resource

import com.proxmoxmobile.data.api.ProxmoxApiService
import com.proxmoxmobile.data.error.AppError
import com.proxmoxmobile.data.error.AppErrorMapper
import com.proxmoxmobile.data.model.ApiResponse
import com.proxmoxmobile.data.model.ClusterGuestResource
import com.proxmoxmobile.data.model.ClusterResourceDto
import com.proxmoxmobile.data.model.ClusterResourceIndex
import com.proxmoxmobile.data.model.GuestIdentity
import com.proxmoxmobile.data.model.GuestType
import kotlinx.coroutines.CancellationException

class ResourceIndexRepository(
    private val api: ResourceIndexApi
) {
    suspend fun getResourceIndex(): ResourceIndexResult<ClusterResourceIndex> {
        return runResourceIndexRequest {
            val resources = api.getClusterResources().data

            ClusterResourceIndex(
                guests = resources
                    .mapNotNull { it.toGuestResourceOrNull() }
                    .distinctBy { it.identity }
                    .sortedWith(
                        compareBy<ClusterGuestResource> { it.identity.node }
                            .thenBy { it.identity.type.apiValue }
                            .thenBy { it.identity.vmid }
                    ),
                onlineNodes = resources
                    .asSequence()
                    .filter { it.type.equals("node", ignoreCase = true) }
                    .filter { it.status.equals("online", ignoreCase = true) }
                    .mapNotNull { it.node?.trim()?.takeIf(String::isNotBlank) }
                    .distinct()
                    .sorted()
                    .toList()
            )
        }
    }

    private suspend fun <T> runResourceIndexRequest(block: suspend () -> T): ResourceIndexResult<T> {
        return try {
            ResourceIndexResult.Success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ResourceIndexResult.Error(
                AppErrorMapper.from(
                    exception = e,
                    defaultMessage = "Resource index request failed",
                    notFoundMessage = "Cluster resources not found",
                    isNotAuthenticated = { it is ResourceIndexNotAuthenticatedException }
                )
            )
        }
    }

    private fun ClusterResourceDto.toGuestResourceOrNull(): ClusterGuestResource? {
        val guestType = guestTypeOrNull() ?: return null
        val guestNode = node?.trim()?.takeIf(String::isNotBlank) ?: return null
        val guestVmid = vmid?.takeIf { it > 0 } ?: return null

        return ClusterGuestResource(
            identity = GuestIdentity(
                type = guestType,
                node = guestNode,
                vmid = guestVmid
            ),
            name = name?.trim()?.takeIf(String::isNotBlank),
            status = status?.trim()?.takeIf(String::isNotBlank)
        )
    }

    private fun ClusterResourceDto.guestTypeOrNull(): GuestType? {
        return when (type?.trim()?.lowercase()) {
            GuestType.Qemu.apiValue -> GuestType.Qemu
            GuestType.Lxc.apiValue -> GuestType.Lxc
            "vm" -> when (id?.substringBefore('/')?.lowercase()) {
                GuestType.Qemu.apiValue -> GuestType.Qemu
                GuestType.Lxc.apiValue -> GuestType.Lxc
                else -> null
            }
            else -> null
        }
    }
}

interface ResourceIndexApi {
    suspend fun getClusterResources(): ApiResponse<List<ClusterResourceDto>>
}

class ProxmoxResourceIndexApi(
    private val apiServiceProvider: () -> ProxmoxApiService?
) : ResourceIndexApi {
    override suspend fun getClusterResources(): ApiResponse<List<ClusterResourceDto>> {
        return apiService().getClusterResources()
    }

    private fun apiService(): ProxmoxApiService {
        return apiServiceProvider() ?: throw ResourceIndexNotAuthenticatedException()
    }
}

sealed class ResourceIndexResult<out T> {
    data class Success<T>(val data: T) : ResourceIndexResult<T>()
    data class Error(val error: AppError) : ResourceIndexResult<Nothing>() {
        constructor(message: String) : this(AppError.Unknown(message))
        val message: String get() = error.message
    }
}

class ResourceIndexNotAuthenticatedException : IllegalStateException("Not authenticated")
