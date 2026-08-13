package com.proxmoxmobile.data.error

import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

class AppErrorMapperTest {
    @Test
    fun mapsHttpFailuresToActionableCategories() {
        assertTrue(map(httpException(401)) is AppError.AuthenticationRequired)
        assertTrue(map(httpException(403)) is AppError.PermissionDenied)
        assertTrue(map(httpException(404)) is AppError.NotFound)
        assertTrue(map(httpException(500)) is AppError.Server)
    }

    @Test
    fun mapsConnectionAndValidationFailures() {
        assertTrue(map(SSLHandshakeException("certificate rejected")) is AppError.Tls)
        assertTrue(map(UnknownHostException()) is AppError.HostUnreachable)
        assertTrue(map(SocketTimeoutException()) is AppError.Timeout)
        assertTrue(map(IllegalArgumentException("Invalid node")) is AppError.Validation)
    }

    @Test
    fun mapsFeatureAuthenticationSentinel() {
        val error = AppErrorMapper.from(
            exception = IllegalStateException("missing client"),
            defaultMessage = "Request failed",
            isNotAuthenticated = { true }
        )

        assertTrue(error is AppError.AuthenticationRequired)
        assertEquals("Not authenticated", error.message)
    }

    private fun map(exception: Exception): AppError {
        return AppErrorMapper.from(
            exception = exception,
            defaultMessage = "Request failed",
            notFoundMessage = "Node not found"
        )
    }

    private fun httpException(statusCode: Int): HttpException {
        return HttpException(
            Response.error<Any>(
                statusCode,
                "{}".toResponseBody("application/json".toMediaType())
            )
        )
    }
}
