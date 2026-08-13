package com.proxmoxmobile.data.session

import com.proxmoxmobile.data.api.AuthenticationService
import com.proxmoxmobile.data.api.ProxmoxApiFactory
import com.proxmoxmobile.data.api.ProxmoxApiService
import com.proxmoxmobile.data.api.ProxmoxApiServiceFactory
import com.proxmoxmobile.data.api.ProxmoxAuthenticationService
import com.proxmoxmobile.data.api.ProxmoxAuth
import com.proxmoxmobile.data.model.LoginResponse
import com.proxmoxmobile.data.model.ServerConfig
import com.proxmoxmobile.data.model.normalizedForConnection
import com.proxmoxmobile.data.security.ServerCertificateProbe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

interface AuthSessionService {
    val sessionState: StateFlow<SessionState>
    suspend fun authenticate(serverConfig: ServerConfig): Result<AuthenticatedSession>
    fun createApiService(): ProxmoxApiService?
    fun currentSession(): AuthenticatedSession?
    fun logout()
}

class SessionManager(
    private val apiFactory: ProxmoxApiServiceFactory = ProxmoxApiFactory(),
    private val authenticationService: ProxmoxAuthenticationService = AuthenticationService(apiFactory)
) : AuthSessionService {
    private val stateLock = Any()
    private var activeSession: AuthenticatedSession? = null
    private var activeApiService: ProxmoxApiService? = null
    private var sessionGeneration = 0L
    private val _sessionState = MutableStateFlow<SessionState>(SessionState.SignedOut)
    override val sessionState: StateFlow<SessionState> = _sessionState.asStateFlow()

    override suspend fun authenticate(serverConfig: ServerConfig): Result<AuthenticatedSession> {
        val authenticationGeneration = beginAuthentication()
        val normalizedServerConfig = try {
            serverConfig.normalizedForConnection()
        } catch (e: CancellationException) {
            clearActiveSession(authenticationGeneration)
            throw e
        } catch (e: Exception) {
            clearActiveSession(authenticationGeneration)
            return Result.failure(authenticationService.toUserFacingException(e))
        }
        val apiToken = normalizedServerConfig.apiToken?.takeIf { it.isNotBlank() }

        return if (apiToken != null) {
            authenticateWithApiToken(normalizedServerConfig, apiToken, authenticationGeneration)
        } else {
            val result = try {
                authenticationService.authenticate(normalizedServerConfig).map { loginResponse ->
                    loginResponse.toSession(normalizedServerConfig)
                }
            } catch (e: CancellationException) {
                clearActiveSession(authenticationGeneration)
                throw e
            } catch (e: Exception) {
                Result.failure(authenticationService.toUserFacingException(e))
            }

            activatePasswordSession(result, authenticationGeneration)
        }
    }

    override fun createApiService(): ProxmoxApiService? {
        return synchronized(stateLock) {
            val session = activeSession ?: return@synchronized null
            val clientGeneration = sessionGeneration
            activeApiService ?: apiFactory
                .createApiService(
                    serverConfig = session.serverConfig,
                    auth = session.auth,
                    onUnauthorized = { invalidateUnauthorizedSession(clientGeneration) }
                )
                .also { activeApiService = it }
        }
    }

    override fun currentSession(): AuthenticatedSession? = synchronized(stateLock) { activeSession }

    override fun logout() {
        synchronized(stateLock) {
            sessionGeneration += 1
            clearActiveSessionLocked()
            _sessionState.value = SessionState.SignedOut
        }
    }

    private suspend fun authenticateWithApiToken(
        serverConfig: ServerConfig,
        apiToken: String,
        authenticationGeneration: Long
    ): Result<AuthenticatedSession> {
        return try {
            validateApiTokenConfig(serverConfig, apiToken)
            val auth = ProxmoxAuth.ApiToken(apiToken)
            val apiService = apiFactory.createApiService(
                serverConfig = serverConfig,
                auth = auth,
                onUnauthorized = { invalidateUnauthorizedSession(authenticationGeneration) }
            )
            apiService.getVersion()

            val session = AuthenticatedSession(
                serverConfig = serverConfig.withoutSecrets(),
                auth = auth,
                authToken = null,
                csrfToken = null,
                username = serverConfig.username
            )
            if (activateSession(authenticationGeneration, session, apiService)) {
                Result.success(session)
            } else {
                supersededAuthenticationFailure()
            }
        } catch (e: CancellationException) {
            clearActiveSession(authenticationGeneration)
            throw e
        } catch (e: Exception) {
            clearActiveSession(authenticationGeneration)
            val fallback = authenticationService.toUserFacingException(e)
            Result.failure(
                ServerCertificateProbe.toTrustPromptException(
                    exception = e,
                    serverConfig = serverConfig,
                    fallback = fallback
                )
            )
        }
    }

    private fun validateApiTokenConfig(serverConfig: ServerConfig, apiToken: String) {
        require(serverConfig.host.isNotBlank()) { "Host cannot be empty" }
        require(serverConfig.username.isNotBlank()) { "Username cannot be empty" }
        require(apiToken.isNotBlank()) { "API token cannot be empty" }
    }

    private fun LoginResponse.toSession(serverConfig: ServerConfig): AuthenticatedSession {
        return AuthenticatedSession(
            serverConfig = serverConfig.withoutSecrets(),
            auth = ProxmoxAuth.Ticket(
                ticket = data.ticket,
                csrfToken = data.csrfToken
            ),
            authToken = data.ticket,
            csrfToken = data.csrfToken,
            username = data.username
        )
    }

    private fun ServerConfig.withoutSecrets(): ServerConfig {
        return copy(password = null, apiToken = null)
    }

    private fun beginAuthentication(): Long = synchronized(stateLock) {
        sessionGeneration += 1
        clearActiveSessionLocked()
        _sessionState.value = SessionState.SignedOut
        sessionGeneration
    }

    private fun activatePasswordSession(
        result: Result<AuthenticatedSession>,
        authenticationGeneration: Long
    ): Result<AuthenticatedSession> {
        return result.fold(
            onSuccess = { session ->
                if (activateSession(authenticationGeneration, session, null)) {
                    Result.success(session)
                } else {
                    supersededAuthenticationFailure()
                }
            },
            onFailure = { exception ->
                clearActiveSession(authenticationGeneration)
                Result.failure(exception)
            }
        )
    }

    private fun activateSession(
        authenticationGeneration: Long,
        session: AuthenticatedSession,
        apiService: ProxmoxApiService?
    ): Boolean = synchronized(stateLock) {
        if (sessionGeneration != authenticationGeneration) {
            false
        } else {
            activeSession = session
            activeApiService = apiService
            _sessionState.value = SessionState.Authenticated(session)
            true
        }
    }

    private fun clearActiveSession(authenticationGeneration: Long) {
        synchronized(stateLock) {
            if (sessionGeneration == authenticationGeneration) {
                clearActiveSessionLocked()
                _sessionState.value = SessionState.SignedOut
            }
        }
    }

    private fun clearActiveSessionLocked() {
        activeSession = null
        activeApiService = null
    }

    private fun invalidateUnauthorizedSession(clientGeneration: Long) {
        synchronized(stateLock) {
            if (sessionGeneration == clientGeneration && activeSession != null) {
                sessionGeneration += 1
                clearActiveSessionLocked()
                _sessionState.value = SessionState.Expired
            }
        }
    }

    private fun supersededAuthenticationFailure(): Result<AuthenticatedSession> {
        return Result.failure(IllegalStateException("Authentication was superseded by a newer session change"))
    }
}

data class AuthenticatedSession(
    val serverConfig: ServerConfig,
    val auth: ProxmoxAuth,
    val authToken: String?,
    val csrfToken: String?,
    val username: String
)

sealed interface SessionState {
    data object SignedOut : SessionState
    data class Authenticated(val session: AuthenticatedSession) : SessionState
    data object Expired : SessionState
}
