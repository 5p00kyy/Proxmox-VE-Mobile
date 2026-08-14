package com.proxmoxmobile.data.session

import com.proxmoxmobile.data.api.AuthenticationService
import com.proxmoxmobile.data.api.LoginOutcome
import com.proxmoxmobile.data.api.ProxmoxApiFactory
import com.proxmoxmobile.data.api.ProxmoxApiService
import com.proxmoxmobile.data.api.ProxmoxApiServiceFactory
import com.proxmoxmobile.data.api.ProxmoxAuthenticationService
import com.proxmoxmobile.data.api.ProxmoxAuth
import com.proxmoxmobile.data.model.ServerConfig
import com.proxmoxmobile.data.model.normalizedForConnection
import com.proxmoxmobile.data.security.ServerCertificateProbe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface SessionAuthenticationOutcome {
    data class Authenticated(val session: AuthenticatedSession) : SessionAuthenticationOutcome

    data class TfaRequired(val username: String) : SessionAuthenticationOutcome
}

class TfaRequiredException(
    val username: String
) : Exception("Two-factor authentication is required")

class SessionSupersededException :
    IllegalStateException("Authentication was superseded by a newer session change")

interface AuthSessionService {
    val sessionState: StateFlow<SessionState>
    suspend fun authenticate(serverConfig: ServerConfig): Result<AuthenticatedSession>

    suspend fun authenticateOutcome(
        serverConfig: ServerConfig
    ): Result<SessionAuthenticationOutcome> {
        return authenticate(serverConfig).map { SessionAuthenticationOutcome.Authenticated(it) }
    }

    suspend fun completeTfa(response: String): Result<SessionAuthenticationOutcome> =
        Result.failure(IllegalStateException("No pending TFA challenge"))

    suspend fun renewTicket(): Result<AuthenticatedSession> =
        Result.failure(IllegalStateException("No active ticket session"))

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
    private var pendingTfa: PendingTfa? = null
    private var tfaCompletionInFlight = false
    private var renewalInFlight: RenewalFlight? = null
    private var sessionGeneration = 0L
    private val _sessionState = MutableStateFlow<SessionState>(SessionState.SignedOut)
    override val sessionState: StateFlow<SessionState> = _sessionState.asStateFlow()

    override suspend fun authenticate(serverConfig: ServerConfig): Result<AuthenticatedSession> {
        return authenticateOutcome(serverConfig).fold(
            onSuccess = { outcome ->
                when (outcome) {
                    is SessionAuthenticationOutcome.Authenticated -> Result.success(outcome.session)
                    is SessionAuthenticationOutcome.TfaRequired -> Result.failure(
                        TfaRequiredException(outcome.username)
                    )
                }
            },
            onFailure = { Result.failure(it) }
        )
    }

    override suspend fun authenticateOutcome(
        serverConfig: ServerConfig
    ): Result<SessionAuthenticationOutcome> {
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
            try {
                authenticationService.authenticate(normalizedServerConfig).fold(
                    onSuccess = { outcome ->
                        activateLoginOutcome(
                            outcome = outcome,
                            serverConfig = normalizedServerConfig,
                            authenticationGeneration = authenticationGeneration
                        )
                    },
                    onFailure = { exception ->
                        clearActiveSession(authenticationGeneration)
                        Result.failure(exception)
                    }
                )
            } catch (e: CancellationException) {
                clearActiveSession(authenticationGeneration)
                throw e
            } catch (e: Exception) {
                clearActiveSession(authenticationGeneration)
                Result.failure(authenticationService.toUserFacingException(e))
            }
        }
    }

    override suspend fun completeTfa(response: String): Result<SessionAuthenticationOutcome> {
        val request = synchronized(stateLock) {
            val pending = pendingTfa
                ?: return@synchronized null
            if (tfaCompletionInFlight) {
                return@synchronized null
            }
            tfaCompletionInFlight = true
            TfaRequest(
                generation = pending.generation,
                serverConfig = pending.serverConfig,
                challenge = pending.challenge
            )
        } ?: return Result.failure(IllegalStateException("No pending TFA challenge or TFA completion is already in progress"))

        return try {
            authenticationService.completeTfa(
                serverConfig = request.serverConfig,
                challenge = request.challenge,
                response = response
            ).fold(
                onSuccess = { outcome ->
                    activateLoginOutcome(
                        outcome = outcome,
                        serverConfig = request.serverConfig,
                        authenticationGeneration = request.generation
                    )
                },
                onFailure = { exception ->
                    Result.failure(exception)
                }
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(authenticationService.toUserFacingException(e))
        } finally {
            synchronized(stateLock) {
                if (pendingTfa?.generation == request.generation) {
                    tfaCompletionInFlight = false
                }
            }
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

    override suspend fun renewTicket(): Result<AuthenticatedSession> {
        return when (val decision = beginRenewal()) {
            is RenewalDecision.Immediate -> decision.result
            is RenewalDecision.Join -> decision.flight.result.await()
            is RenewalDecision.Lead -> runRenewal(decision.flight)
        }
    }

    override fun logout() {
        synchronized(stateLock) {
            sessionGeneration += 1
            invalidateRenewalLocked()
            clearActiveSessionLocked()
            pendingTfa = null
            _sessionState.value = SessionState.SignedOut
        }
    }

    private suspend fun authenticateWithApiToken(
        serverConfig: ServerConfig,
        apiToken: String,
        authenticationGeneration: Long
    ): Result<SessionAuthenticationOutcome> {
        return try {
            validateApiTokenConfig(serverConfig, apiToken)
            val auth = ProxmoxAuth.ApiToken(apiToken)
            val apiService = apiFactory.createApiService(
                serverConfig = serverConfig,
                auth = auth,
                onUnauthorized = { invalidateUnauthorizedSession(authenticationGeneration) }
            )
            val capabilities = apiService.getAccessPermissions().data

            val session = AuthenticatedSession(
                serverConfig = serverConfig.withoutSecrets(),
                auth = auth,
                authToken = null,
                csrfToken = null,
                username = serverConfig.username,
                capabilities = capabilities
            )
            if (activateSession(authenticationGeneration, session, apiService)) {
                Result.success(SessionAuthenticationOutcome.Authenticated(session))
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

    private fun activateLoginOutcome(
        outcome: LoginOutcome,
        serverConfig: ServerConfig,
        authenticationGeneration: Long
    ): Result<SessionAuthenticationOutcome> {
        return when (outcome) {
            is LoginOutcome.TicketIssued -> {
                val session = outcome.toSession(serverConfig)
                if (activateSession(authenticationGeneration, session, null)) {
                    Result.success(SessionAuthenticationOutcome.Authenticated(session))
                } else {
                    supersededAuthenticationFailure()
                }
            }
            is LoginOutcome.TfaRequired -> {
                synchronized(stateLock) {
                    if (sessionGeneration != authenticationGeneration) {
                        return supersededAuthenticationFailure()
                    }
                    pendingTfa = PendingTfa(
                        generation = authenticationGeneration,
                        serverConfig = serverConfig,
                        challenge = outcome.challenge
                    )
                    _sessionState.value = SessionState.SignedOut
                }
                Result.success(SessionAuthenticationOutcome.TfaRequired(outcome.username))
            }
        }
    }

    private fun LoginOutcome.TicketIssued.toSession(serverConfig: ServerConfig): AuthenticatedSession {
        return AuthenticatedSession(
            serverConfig = serverConfig.withoutSecrets(),
            auth = ProxmoxAuth.Ticket(
                ticket = ticket,
                csrfToken = csrfToken
            ),
            authToken = ticket,
            csrfToken = csrfToken,
            username = username
        )
    }

    private fun ServerConfig.withoutSecrets(): ServerConfig {
        return copy(password = null, apiToken = null)
    }

    private fun beginAuthentication(): Long = synchronized(stateLock) {
        sessionGeneration += 1
        invalidateRenewalLocked()
        clearActiveSessionLocked()
        pendingTfa = null
        tfaCompletionInFlight = false
        _sessionState.value = SessionState.SignedOut
        sessionGeneration
    }

    private fun activateSession(
        authenticationGeneration: Long,
        session: AuthenticatedSession,
        apiService: ProxmoxApiService?
    ): Boolean = synchronized(stateLock) {
        if (sessionGeneration != authenticationGeneration) {
            false
        } else {
            pendingTfa = null
            tfaCompletionInFlight = false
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
                pendingTfa = null
                tfaCompletionInFlight = false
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
                invalidateRenewalLocked()
                clearActiveSessionLocked()
                pendingTfa = null
                tfaCompletionInFlight = false
                _sessionState.value = SessionState.Expired
            }
        }
    }

    private fun beginRenewal(): RenewalDecision {
        return synchronized(stateLock) {
            val session = activeSession
            val ticketAuth = session?.auth as? ProxmoxAuth.Ticket
            if (session == null || ticketAuth == null) {
                return@synchronized RenewalDecision.Immediate(
                    Result.failure(IllegalStateException("Only an active ticket session can be renewed"))
                )
            }

            val existing = renewalInFlight?.takeIf {
                it.generation == sessionGeneration &&
                    it.session === session &&
                    it.ticket == ticketAuth.ticket
            }
            if (existing != null) {
                RenewalDecision.Join(existing)
            } else {
                val flight = RenewalFlight(
                    generation = sessionGeneration,
                    session = session,
                    ticket = ticketAuth.ticket,
                    result = CompletableDeferred()
                )
                renewalInFlight = flight
                RenewalDecision.Lead(flight)
            }
        }
    }

    private suspend fun runRenewal(flight: RenewalFlight): Result<AuthenticatedSession> {
        return try {
            val result = authenticationService.renewTicket(
                serverConfig = flight.session.serverConfig,
                username = flight.session.username,
                currentTicket = flight.ticket
            ).fold(
                onSuccess = { outcome ->
                    when (outcome) {
                        is LoginOutcome.TicketIssued -> activateRenewedSession(flight, outcome)
                        is LoginOutcome.TfaRequired -> Result.failure(
                            TfaRequiredException(outcome.username)
                        )
                    }
                },
                onFailure = { Result.failure(it) }
            )
            flight.result.complete(result)
            if (result.isFailure) {
                expireFailedRenewal(flight)
            }
            result
        } catch (e: CancellationException) {
            flight.result.completeExceptionally(e)
            throw e
        } catch (e: Exception) {
            val result = Result.failure<AuthenticatedSession>(
                authenticationService.toUserFacingException(e)
            )
            flight.result.complete(result)
            expireFailedRenewal(flight)
            result
        } finally {
            synchronized(stateLock) {
                if (renewalInFlight === flight) {
                    renewalInFlight = null
                }
            }
        }
    }

    private fun activateRenewedSession(
        flight: RenewalFlight,
        outcome: LoginOutcome.TicketIssued
    ): Result<AuthenticatedSession> {
        val renewedSession = outcome.toSession(flight.session.serverConfig)
        return synchronized(stateLock) {
            if (
                sessionGeneration != flight.generation ||
                activeSession !== flight.session
            ) {
                Result.failure(SessionSupersededException())
            } else {
                activeSession = renewedSession
                activeApiService = null
                _sessionState.value = SessionState.Authenticated(renewedSession)
                Result.success(renewedSession)
            }
        }
    }

    private fun expireFailedRenewal(flight: RenewalFlight) {
        synchronized(stateLock) {
            if (sessionGeneration == flight.generation && activeSession === flight.session) {
                sessionGeneration += 1
                clearActiveSessionLocked()
                pendingTfa = null
                tfaCompletionInFlight = false
                _sessionState.value = SessionState.Expired
            }
        }
    }

    private fun invalidateRenewalLocked() {
        renewalInFlight?.result?.complete(Result.failure(SessionSupersededException()))
        renewalInFlight = null
    }

    private fun supersededAuthenticationFailure(): Result<SessionAuthenticationOutcome> {
        return Result.failure(SessionSupersededException())
    }
}

data class AuthenticatedSession(
    val serverConfig: ServerConfig,
    val auth: ProxmoxAuth,
    val authToken: String?,
    val csrfToken: String?,
    val username: String,
    val capabilities: Map<String, Any?>? = null
)

sealed interface SessionState {
    data object SignedOut : SessionState
    data class Authenticated(val session: AuthenticatedSession) : SessionState
    data object Expired : SessionState
}

private data class PendingTfa(
    val generation: Long,
    val serverConfig: ServerConfig,
    val challenge: String
)

private data class TfaRequest(
    val generation: Long,
    val serverConfig: ServerConfig,
    val challenge: String
)

private data class RenewalFlight(
    val generation: Long,
    val session: AuthenticatedSession,
    val ticket: String,
    val result: CompletableDeferred<Result<AuthenticatedSession>>
)

private sealed interface RenewalDecision {
    data class Immediate(val result: Result<AuthenticatedSession>) : RenewalDecision
    data class Join(val flight: RenewalFlight) : RenewalDecision
    data class Lead(val flight: RenewalFlight) : RenewalDecision
}
