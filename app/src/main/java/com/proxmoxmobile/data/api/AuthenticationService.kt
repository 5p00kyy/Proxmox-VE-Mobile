package com.proxmoxmobile.data.api

import android.util.Log
import com.proxmoxmobile.BuildConfig
import com.proxmoxmobile.data.model.LoginRequest
import com.proxmoxmobile.data.model.LoginResponse
import com.proxmoxmobile.data.model.ServerConfig
import com.proxmoxmobile.data.model.normalizedForConnection
import com.proxmoxmobile.data.model.toFormFields
import com.proxmoxmobile.data.security.ServerCertificateProbe
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.net.UnknownServiceException
import javax.net.ssl.SSLHandshakeException
import kotlinx.coroutines.CancellationException

sealed interface LoginOutcome {
    data class TicketIssued(
        val ticket: String,
        val csrfToken: String?,
        val username: String
    ) : LoginOutcome

    data class TfaRequired(
        val challenge: String,
        val username: String
    ) : LoginOutcome
}

interface ProxmoxAuthenticationService {
    suspend fun authenticate(serverConfig: ServerConfig): Result<LoginOutcome>

    suspend fun completeTfa(
        serverConfig: ServerConfig,
        challenge: String,
        response: String
    ): Result<LoginOutcome> = Result.failure(
        UnsupportedOperationException("TFA completion is not supported by this authentication service")
    )

    suspend fun renewTicket(
        serverConfig: ServerConfig,
        username: String,
        currentTicket: String
    ): Result<LoginOutcome> = Result.failure(
        UnsupportedOperationException("Ticket renewal is not supported by this authentication service")
    )

    fun toUserFacingException(e: Exception): Exception
}

class AuthenticationService(
    private val apiFactory: ProxmoxApiServiceFactory = ProxmoxApiFactory()
) : ProxmoxAuthenticationService {
    
    companion object {
        private const val TAG = "AuthenticationService"
        private const val TLS_CERTIFICATE_FAILURE_MESSAGE =
            "TLS certificate validation failed. Use Android's trusted CA store, set the server certificate SHA-256 fingerprint, or disable SSL verification only in debug builds for a trusted lab server."
    }

    fun createApiService(serverConfig: ServerConfig): ProxmoxApiService {
        return apiFactory.createApiService(serverConfig, ProxmoxAuth.None)
    }
    
    override suspend fun authenticate(serverConfig: ServerConfig): Result<LoginOutcome> {
        return executeLogin(serverConfig) { normalizedServerConfig ->
            validatePasswordConfig(normalizedServerConfig)
            LoginRequest(
                username = normalizedServerConfig.username,
                password = normalizedServerConfig.password.orEmpty(),
                realm = normalizedServerConfig.realm
            )
        }
    }

    override suspend fun completeTfa(
        serverConfig: ServerConfig,
        challenge: String,
        response: String
    ): Result<LoginOutcome> {
        return executeLogin(serverConfig) { normalizedServerConfig ->
            validatePasswordConfig(normalizedServerConfig)
            require(challenge.isNotBlank()) { "TFA challenge cannot be empty" }
            require(response.isNotBlank()) { "TFA response cannot be empty" }
            LoginRequest(
                username = normalizedServerConfig.username,
                password = normalizedServerConfig.password.orEmpty(),
                realm = normalizedServerConfig.realm,
                otp = response,
                tfaChallenge = challenge
            )
        }
    }

    override suspend fun renewTicket(
        serverConfig: ServerConfig,
        username: String,
        currentTicket: String
    ): Result<LoginOutcome> {
        return executeLogin(serverConfig) { normalizedServerConfig ->
            validateConnectionConfig(normalizedServerConfig)
            require(username.isNotBlank()) { "Username cannot be empty" }
            require(currentTicket.isNotBlank()) { "Current authentication ticket cannot be empty" }
            LoginRequest(
                username = username,
                password = currentTicket,
                realm = if (username.contains('@')) null else normalizedServerConfig.realm
            )
        }
    }

    private suspend fun executeLogin(
        serverConfig: ServerConfig,
        requestFactory: (ServerConfig) -> LoginRequest
    ): Result<LoginOutcome> {
        val normalizedServerConfig = try {
            serverConfig.normalizedForConnection()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Result.failure(toUserFacingException(e))
        }

        return try {
            debugLog("Starting authentication request")
            val apiService = createApiService(normalizedServerConfig)
            val loginRequest = requestFactory(normalizedServerConfig)

            debugLog("Sending authentication request")
            val outcome = apiService.login(loginRequest.toFormFields()).toLoginOutcome()

            debugLog("Authentication request completed")
            Result.success(outcome)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) {
                runCatching { Log.e(TAG, "Authentication failed with exception", e) }
            }
            val fallback = toUserFacingException(e)
            Result.failure(
                ServerCertificateProbe.toTrustPromptException(
                    exception = e,
                    serverConfig = normalizedServerConfig,
                    fallback = fallback
                )
            )
        }
    }

    override fun toUserFacingException(e: Exception): Exception {
        return when (e) {
            is retrofit2.HttpException -> when (e.code()) {
                401 -> Exception("Invalid username, password, API token, or TFA challenge")
                403 -> Exception("Access forbidden - check user permissions")
                500 -> Exception("Server error - please try again")
                else -> Exception("Authentication failed: HTTP ${e.code()}")
            }
            is IllegalArgumentException -> e
            is IllegalStateException -> e
            is SSLHandshakeException -> Exception(TLS_CERTIFICATE_FAILURE_MESSAGE)
            is UnknownServiceException -> {
                if (e.message?.contains("CLEARTEXT", ignoreCase = true) == true) {
                    Exception("HTTP is only supported for localhost or Android emulator test endpoints. Use HTTPS with port 8006 for Proxmox hosts.")
                } else {
                    Exception(e.message ?: "Connection failed")
                }
            }
            is UnknownHostException -> Exception("Host not found")
            is SocketTimeoutException -> Exception("Connection timed out")
            else -> Exception(e.message ?: "Authentication failed")
        }
    }

    private fun validatePasswordConfig(serverConfig: ServerConfig) {
        validateConnectionConfig(serverConfig)
        require(!serverConfig.password.isNullOrBlank()) { "Password cannot be empty" }
    }

    private fun validateConnectionConfig(serverConfig: ServerConfig) {
        require(serverConfig.host.isNotBlank()) { "Host cannot be empty" }
        require(serverConfig.username.isNotBlank()) { "Username cannot be empty" }
    }

    private fun LoginResponse.toLoginOutcome(): LoginOutcome {
        val data = data
        val ticket = data.ticket?.takeIf { it.isNotBlank() }
        val challenge = data.tfaChallenge?.takeIf { it.isNotBlank() } ?: ticket
        val hasTfaMarker = data.tfaRequired ||
            !data.tfaChallenge.isNullOrBlank() ||
            ticket?.startsWith("PVE:tfa!") == true

        if (hasTfaMarker) {
            return LoginOutcome.TfaRequired(
                challenge = requireNotNull(challenge) {
                    "TFA response did not contain a challenge"
                },
                username = data.username
            )
        }

        return LoginOutcome.TicketIssued(
            ticket = requireNotNull(ticket) {
                "Authentication response did not contain a ticket"
            },
            csrfToken = data.csrfToken,
            username = data.username
        )
    }

    private fun debugLog(message: String) {
        if (BuildConfig.DEBUG) {
            runCatching { Log.d(TAG, message) }
        }
    }
}
