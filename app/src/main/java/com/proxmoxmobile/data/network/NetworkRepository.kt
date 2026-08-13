package com.proxmoxmobile.data.network

import com.proxmoxmobile.data.api.ProxmoxApiService
import com.proxmoxmobile.data.error.AppError
import com.proxmoxmobile.data.error.AppErrorMapper
import com.proxmoxmobile.data.model.ApiResponse
import com.proxmoxmobile.data.model.NetworkInterface
import kotlinx.coroutines.CancellationException

class NetworkRepository(
    private val api: NetworkApi
) {
    suspend fun getNetworkInterfaces(nodeName: String): NetworkResult<List<NetworkInterface>> {
        return runNetworkRequest {
            require(nodeName.isNotBlank()) { "Node name is required" }
            api.getNetworkInterfaces(nodeName)
                .data
                .filter { it.isValid() }
                .sortedBy { it.iface }
        }
    }

    private suspend fun <T> runNetworkRequest(block: suspend () -> T): NetworkResult<T> {
        return try {
            NetworkResult.Success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            NetworkResult.Error(
                AppErrorMapper.from(
                    exception = e,
                    defaultMessage = "Network request failed",
                    notFoundMessage = "Node or network interface not found",
                    isNotAuthenticated = { it is NetworkNotAuthenticatedException }
                )
            )
        }
    }

    private fun NetworkInterface.isValid(): Boolean {
        return iface.isNotBlank() && type.isNotBlank()
    }

}

interface NetworkApi {
    suspend fun getNetworkInterfaces(nodeName: String): ApiResponse<List<NetworkInterface>>
}

class ProxmoxNetworkApi(
    private val apiServiceProvider: () -> ProxmoxApiService?
) : NetworkApi {
    override suspend fun getNetworkInterfaces(nodeName: String): ApiResponse<List<NetworkInterface>> {
        return apiService().getNetworkInterfaces(nodeName)
    }

    private fun apiService(): ProxmoxApiService {
        return apiServiceProvider() ?: throw NetworkNotAuthenticatedException()
    }
}

sealed class NetworkResult<out T> {
    data class Success<T>(val data: T) : NetworkResult<T>()
    data class Error(val error: AppError) : NetworkResult<Nothing>() {
        constructor(message: String) : this(AppError.Unknown(message))
        val message: String get() = error.message
    }
}

class NetworkNotAuthenticatedException : IllegalStateException("Not authenticated")
