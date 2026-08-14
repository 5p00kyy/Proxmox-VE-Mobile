package com.proxmoxmobile.data.error

import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.net.UnknownServiceException
import javax.net.ssl.SSLHandshakeException
import retrofit2.HttpException

sealed interface AppError {
    val message: String

    data class AuthenticationRequired(
        override val message: String = "Authentication required - please login again"
    ) : AppError

    data class PermissionDenied(
        override val message: String = "Access forbidden - check permissions"
    ) : AppError

    data class Validation(override val message: String) : AppError
    data class Tls(override val message: String = "TLS certificate validation failed") : AppError
    data class HostUnreachable(override val message: String = "Host not found") : AppError
    data class Timeout(override val message: String = "Connection timed out") : AppError
    data class NotFound(override val message: String) : AppError
    data class Server(override val message: String, val statusCode: Int? = null) : AppError
    data class UnknownOutcome(
        override val message: String = "The operation may have been submitted, but no task ID was returned. Check the resource state before retrying."
    ) : AppError
    data class Unknown(override val message: String) : AppError
}

object AppErrorMapper {
    fun from(
        exception: Exception,
        defaultMessage: String,
        notFoundMessage: String = "Resource not found",
        isNotAuthenticated: (Exception) -> Boolean = { false }
    ): AppError {
        return when {
            isNotAuthenticated(exception) -> AppError.AuthenticationRequired("Not authenticated")
            exception is HttpException -> fromHttp(exception, notFoundMessage)
            exception is SSLHandshakeException -> AppError.Tls()
            exception is UnknownHostException -> AppError.HostUnreachable()
            exception is SocketTimeoutException -> AppError.Timeout()
            exception is UnknownServiceException -> AppError.HostUnreachable(
                exception.message ?: "Connection is not supported"
            )
            exception is MutationTaskMissingException -> AppError.UnknownOutcome()
            exception is IllegalArgumentException -> AppError.Validation(
                exception.message ?: "Invalid request"
            )
            else -> AppError.Unknown(exception.message ?: defaultMessage)
        }
    }

    private fun fromHttp(exception: HttpException, notFoundMessage: String): AppError {
        return when (val statusCode = exception.code()) {
            401 -> AppError.AuthenticationRequired()
            403 -> AppError.PermissionDenied()
            404 -> AppError.NotFound(notFoundMessage)
            in 500..599 -> AppError.Server("Server error - please try again", statusCode)
            else -> AppError.Server("Proxmox API error: HTTP $statusCode", statusCode)
        }
    }
}

class MutationTaskMissingException : IllegalStateException()
