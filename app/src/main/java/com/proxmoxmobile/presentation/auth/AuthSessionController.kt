package com.proxmoxmobile.presentation.auth

import com.proxmoxmobile.data.api.ProxmoxApiService
import com.proxmoxmobile.data.model.ServerConfig
import com.proxmoxmobile.data.security.ServerCertificateInfo
import com.proxmoxmobile.data.security.UntrustedServerCertificateException
import com.proxmoxmobile.data.session.AuthSessionService
import com.proxmoxmobile.data.session.SessionAuthenticationOutcome
import com.proxmoxmobile.data.session.SessionManager
import com.proxmoxmobile.data.session.SessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

sealed interface AuthPresentationState {
    data object Login : AuthPresentationState

    data class TfaChallenge(
        val username: String
    ) : AuthPresentationState

    data object SessionExpired : AuthPresentationState
}

class AuthSessionController(
    private val sessionManager: AuthSessionService = SessionManager()
) {
    private val sessionJob = SupervisorJob()
    private val sessionScope = CoroutineScope(sessionJob + Dispatchers.Default)
    private val _isAuthenticated = MutableStateFlow(false)
    val isAuthenticated: StateFlow<Boolean> = _isAuthenticated.asStateFlow()

    private val _currentServer = MutableStateFlow<ServerConfig?>(null)
    val currentServer: StateFlow<ServerConfig?> = _currentServer.asStateFlow()

    private val _authToken = MutableStateFlow<String?>(null)
    val authToken: StateFlow<String?> = _authToken.asStateFlow()

    private val _csrfToken = MutableStateFlow<String?>(null)
    val csrfToken: StateFlow<String?> = _csrfToken.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _untrustedServerCertificate = MutableStateFlow<ServerCertificateInfo?>(null)
    val untrustedServerCertificate: StateFlow<ServerCertificateInfo?> = _untrustedServerCertificate.asStateFlow()

    private val _sessionExpired = MutableStateFlow(false)
    val sessionExpired: StateFlow<Boolean> = _sessionExpired.asStateFlow()

    private val _presentationState = MutableStateFlow<AuthPresentationState>(AuthPresentationState.Login)
    val presentationState: StateFlow<AuthPresentationState> = _presentationState.asStateFlow()

    init {
        sessionScope.launch {
            sessionManager.sessionState.collectLatest { state ->
                when (state) {
                    SessionState.Expired -> {
                        clearSessionState()
                        _currentServer.value = null
                        _sessionExpired.value = true
                        _presentationState.value = AuthPresentationState.SessionExpired
                        _errorMessage.value = "Session expired - please login again"
                    }
                    SessionState.SignedOut -> clearSessionState()
                    is SessionState.Authenticated -> Unit
                }
            }
        }
    }

    suspend fun authenticate(serverConfig: ServerConfig): Boolean {
        _isLoading.value = true
        _errorMessage.value = null
        _untrustedServerCertificate.value = null
        _sessionExpired.value = false
        _presentationState.value = AuthPresentationState.Login

        try {
            val result = sessionManager.authenticateOutcome(serverConfig)
            return result.fold(
                onSuccess = { outcome ->
                    when (outcome) {
                        is SessionAuthenticationOutcome.Authenticated -> {
                            publishAuthenticatedSession(outcome.session)
                            true
                        }
                        is SessionAuthenticationOutcome.TfaRequired -> {
                            _presentationState.value = AuthPresentationState.TfaChallenge(outcome.username)
                            false
                        }
                    }
                },
                onFailure = { exception ->
                    clearSessionState()
                    if (exception is UntrustedServerCertificateException) {
                        _untrustedServerCertificate.value = exception.certificateInfo
                    }
                    _errorMessage.value = "❌ ${exception.message}"
                    sessionManager.logout()
                    false
                }
            )
        } catch (e: CancellationException) {
            clearSessionState()
            sessionManager.logout()
            throw e
        } catch (e: Exception) {
            clearSessionState()
            _errorMessage.value = "❌ Network error: ${e.message}"
            _untrustedServerCertificate.value = null
            sessionManager.logout()
            return false
        } finally {
            _isLoading.value = false
        }
    }

    fun createApiService(): ProxmoxApiService? {
        val session = sessionManager.currentSession() ?: return null
        if (session.serverConfig.host.isBlank()) return null

        return try {
            sessionManager.createApiService()
        } catch (_: Exception) {
            null
        }
    }

    fun setAuthenticated(authenticated: Boolean) {
        _isAuthenticated.value = authenticated
    }

    fun setCurrentServer(server: ServerConfig?) {
        _currentServer.value = server
    }

    fun setLoading(loading: Boolean) {
        _isLoading.value = loading
    }

    fun setErrorMessage(message: String?) {
        _errorMessage.value = message
    }

    fun clearError() {
        _errorMessage.value = null
    }

    fun clearUntrustedServerCertificate() {
        _untrustedServerCertificate.value = null
    }

    fun cancelTfaChallenge() {
        sessionManager.logout()
        _presentationState.value = AuthPresentationState.Login
        _errorMessage.value = null
    }

    suspend fun completeTfa(otp: String): Boolean {
        if (_presentationState.value !is AuthPresentationState.TfaChallenge) return false
        val normalizedOtp = otp.trim()
        if (normalizedOtp.isBlank()) return false

        _isLoading.value = true
        _errorMessage.value = null
        return try {
            sessionManager.completeTfa(normalizedOtp).fold(
                onSuccess = { outcome ->
                    when (outcome) {
                        is SessionAuthenticationOutcome.Authenticated -> {
                            publishAuthenticatedSession(outcome.session)
                            true
                        }
                        is SessionAuthenticationOutcome.TfaRequired -> {
                            _presentationState.value = AuthPresentationState.TfaChallenge(outcome.username)
                            false
                        }
                    }
                },
                onFailure = { exception ->
                    _errorMessage.value = "❌ ${exception.message}"
                    false
                }
            )
        } finally {
            _isLoading.value = false
        }
    }

    fun logout() {
        clearSessionState()
        _currentServer.value = null
        _sessionExpired.value = false
        _presentationState.value = AuthPresentationState.Login
        _errorMessage.value = null
        _untrustedServerCertificate.value = null
        sessionManager.logout()
    }

    fun close() {
        sessionJob.cancel()
    }

    private fun clearSessionState() {
        _isAuthenticated.value = false
        _authToken.value = null
        _csrfToken.value = null
    }

    private fun publishAuthenticatedSession(session: com.proxmoxmobile.data.session.AuthenticatedSession) {
        _authToken.value = session.authToken
        _csrfToken.value = session.csrfToken
        _currentServer.value = session.serverConfig
        _isAuthenticated.value = true
        _presentationState.value = AuthPresentationState.Login
        _errorMessage.value = "✅ Authentication successful!"
    }
}
