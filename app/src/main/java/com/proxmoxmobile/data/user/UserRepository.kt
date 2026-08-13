package com.proxmoxmobile.data.user

import com.proxmoxmobile.data.api.ProxmoxApiService
import com.proxmoxmobile.data.error.AppError
import com.proxmoxmobile.data.error.AppErrorMapper
import com.proxmoxmobile.data.model.ApiResponse
import com.proxmoxmobile.data.model.User
import kotlinx.coroutines.CancellationException

class UserRepository(
    private val api: UserApi
) {
    suspend fun getUsers(): UserResult<List<User>> {
        return runUserRequest {
            api.getUsers()
                .data
                .filter { it.userid.isNotBlank() }
                .sortedBy { it.userid.lowercase() }
        }
    }

    private suspend fun <T> runUserRequest(block: suspend () -> T): UserResult<T> {
        return try {
            UserResult.Success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            UserResult.Error(
                AppErrorMapper.from(
                    exception = e,
                    defaultMessage = "User request failed",
                    notFoundMessage = "User endpoint not found",
                    isNotAuthenticated = { it is UserNotAuthenticatedException }
                )
            )
        }
    }

}

interface UserApi {
    suspend fun getUsers(): ApiResponse<List<User>>
}

class ProxmoxUserApi(
    private val apiServiceProvider: () -> ProxmoxApiService?
) : UserApi {
    override suspend fun getUsers(): ApiResponse<List<User>> {
        return apiService().getUsers()
    }

    private fun apiService(): ProxmoxApiService {
        return apiServiceProvider() ?: throw UserNotAuthenticatedException()
    }
}

sealed class UserResult<out T> {
    data class Success<T>(val data: T) : UserResult<T>()
    data class Error(val error: AppError) : UserResult<Nothing>() {
        constructor(message: String) : this(AppError.Unknown(message))
        val message: String get() = error.message
    }
}

class UserNotAuthenticatedException : IllegalStateException("Not authenticated")
