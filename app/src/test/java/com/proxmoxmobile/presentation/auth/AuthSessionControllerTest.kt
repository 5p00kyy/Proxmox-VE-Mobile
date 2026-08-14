package com.proxmoxmobile.presentation.auth

import com.proxmoxmobile.data.api.ProxmoxApiService
import com.proxmoxmobile.data.api.ProxmoxAuth
import com.proxmoxmobile.data.model.ServerConfig
import com.proxmoxmobile.data.security.ServerCertificateInfo
import com.proxmoxmobile.data.security.UntrustedServerCertificateException
import com.proxmoxmobile.data.session.AuthSessionService
import com.proxmoxmobile.data.session.AuthenticatedSession
import com.proxmoxmobile.data.session.SessionAuthenticationOutcome
import com.proxmoxmobile.data.session.SessionState
import java.lang.reflect.Proxy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.delay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthSessionControllerTest {
    @Test
    fun authenticate_successStoresSessionState() = runBlocking {
        val serverConfig = serverConfig(password = "secret")
        val service = FakeAuthSessionService(
            result = Result.success(ticketSession(serverConfig))
        )
        val controller = AuthSessionController(service)

        controller.authenticate(serverConfig)

        assertTrue(controller.isAuthenticated.value)
        assertEquals(serverConfig.copy(password = null), controller.currentServer.value)
        assertEquals("ticket-value", controller.authToken.value)
        assertEquals("csrf-value", controller.csrfToken.value)
        assertEquals("\u2705 Authentication successful!", controller.errorMessage.value)
        assertFalse(controller.isLoading.value)
        assertEquals(0, service.logoutCalls)
    }

    @Test
    fun authenticate_failureClearsSessionStateAndLogsOut() = runBlocking {
        val service = FakeAuthSessionService(
            result = Result.failure(Exception("Invalid credentials"))
        )
        val controller = AuthSessionController(service)
        controller.setAuthenticated(true)

        controller.authenticate(serverConfig(password = "bad-secret"))

        assertFalse(controller.isAuthenticated.value)
        assertNull(controller.authToken.value)
        assertNull(controller.csrfToken.value)
        assertEquals("\u274c Invalid credentials", controller.errorMessage.value)
        assertFalse(controller.isLoading.value)
        assertEquals(1, service.logoutCalls)
    }

    @Test
    fun authenticate_untrustedCertificateExposesTrustDecisionAndLogsOut() = runBlocking {
        val certificateInfo = certificateInfo()
        val service = FakeAuthSessionService(
            result = Result.failure(UntrustedServerCertificateException(certificateInfo))
        )
        val controller = AuthSessionController(service)
        controller.setAuthenticated(true)

        controller.authenticate(serverConfig(password = "secret"))

        assertFalse(controller.isAuthenticated.value)
        assertEquals(certificateInfo, controller.untrustedServerCertificate.value)
        assertEquals(
            "\u274c TLS certificate is not trusted. Review and trust this certificate fingerprint to continue.",
            controller.errorMessage.value
        )
        assertEquals(1, service.logoutCalls)

        controller.clearUntrustedServerCertificate()

        assertNull(controller.untrustedServerCertificate.value)
    }

    @Test
    fun createApiService_returnsServiceOnlyWhenActiveSessionExists() {
        val serverConfig = serverConfig(password = "secret").copy(password = null)
        val service = FakeAuthSessionService(
            result = Result.success(ticketSession(serverConfig)),
            activeSession = ticketSession(serverConfig)
        )
        val controller = AuthSessionController(service)

        assertNotNull(controller.createApiService())
        assertEquals(1, service.apiServiceCalls)

        service.activeSession = null

        assertNull(controller.createApiService())
        assertEquals(1, service.apiServiceCalls)
    }

    @Test
    fun logoutClearsAuthStateAndDelegatesToSessionService() {
        val controller = AuthSessionController(FakeAuthSessionService())
        controller.setAuthenticated(true)
        controller.setCurrentServer(serverConfig(password = null))
        controller.setErrorMessage("Some error")

        controller.logout()

        assertFalse(controller.isAuthenticated.value)
        assertNull(controller.currentServer.value)
        assertNull(controller.authToken.value)
        assertNull(controller.csrfToken.value)
        assertNull(controller.errorMessage.value)
        assertEquals(AuthPresentationState.Login, controller.presentationState.value)
    }

    @Test
    fun authenticate_tfaChallengeKeepsSecretsInTheSessionLayerAndCompletes() = runBlocking {
        val session = ticketSession(serverConfig(password = "secret"))
        val service = FakeAuthSessionService(
            authOutcome = Result.success(SessionAuthenticationOutcome.TfaRequired("tester@pam")),
            completeTfaOutcome = Result.success(SessionAuthenticationOutcome.Authenticated(session))
        )
        val controller = AuthSessionController(service)

        assertFalse(controller.authenticate(serverConfig(password = "secret")))
        assertEquals(
            AuthPresentationState.TfaChallenge(username = "tester@pam"),
            controller.presentationState.value
        )
        assertTrue(controller.completeTfa(" 123456 "))
        assertEquals("123456", service.tfaResponse)
        assertTrue(controller.isAuthenticated.value)
        controller.close()
    }

    @Test
    fun tfaChallenge_rejectsBlankOtpAndCanBeCancelled() = runBlocking {
        val service = FakeAuthSessionService(
            authOutcome = Result.success(SessionAuthenticationOutcome.TfaRequired("tester@pam"))
        )
        val controller = AuthSessionController(service)
        controller.authenticate(serverConfig(password = "secret"))

        assertFalse(controller.completeTfa("  "))
        assertTrue(controller.presentationState.value is AuthPresentationState.TfaChallenge)

        controller.cancelTfaChallenge()

        assertEquals(AuthPresentationState.Login, controller.presentationState.value)
        assertEquals(1, service.logoutCalls)
        controller.close()
    }

    @Test
    fun expiredSessionClearsAuthenticationAndPublishesNavigationSignal() = runBlocking {
        val serverConfig = serverConfig(password = null)
        val session = ticketSession(serverConfig)
        val service = FakeAuthSessionService(activeSession = session)
        val controller = AuthSessionController(service)
        controller.setAuthenticated(true)
        controller.setCurrentServer(serverConfig)

        service.expireSession()
        repeat(20) {
            if (controller.sessionExpired.value) return@repeat
            delay(10)
        }

        assertTrue(controller.sessionExpired.value)
        assertFalse(controller.isAuthenticated.value)
        assertNull(controller.currentServer.value)
        assertEquals("Session expired - please login again", controller.errorMessage.value)
        assertEquals(AuthPresentationState.SessionExpired, controller.presentationState.value)
        controller.close()
    }

    @Test
    fun authenticate_preservesCancellationAndResetsLoadingState() {
        val service = FakeAuthSessionService(authenticateException = CancellationException("cancelled"))
        val controller = AuthSessionController(service)

        assertThrows(CancellationException::class.java) {
            runBlocking {
                controller.authenticate(serverConfig(password = "secret"))
            }
        }

        assertFalse(controller.isLoading.value)
        assertNull(controller.errorMessage.value)
        assertEquals(1, service.logoutCalls)
    }

    private class FakeAuthSessionService(
        private val result: Result<AuthenticatedSession> = Result.failure(Exception("Not configured")),
        private val authOutcome: Result<SessionAuthenticationOutcome>? = null,
        private val completeTfaOutcome: Result<SessionAuthenticationOutcome> =
            Result.failure(Exception("No TFA completion configured")),
        var activeSession: AuthenticatedSession? = null,
        private val authenticateException: Exception? = null
    ) : AuthSessionService {
        private val mutableSessionState = MutableStateFlow<SessionState>(SessionState.SignedOut)
        override val sessionState: StateFlow<SessionState> = mutableSessionState
        var logoutCalls = 0
            private set
        var apiServiceCalls = 0
            private set
        var tfaResponse: String? = null
            private set

        override suspend fun authenticate(serverConfig: ServerConfig): Result<AuthenticatedSession> {
            authenticateException?.let { throw it }
            result.onSuccess {
                activeSession = it
                mutableSessionState.value = SessionState.Authenticated(it)
            }
            return result
        }

        override suspend fun authenticateOutcome(
            serverConfig: ServerConfig
        ): Result<SessionAuthenticationOutcome> {
            authenticateException?.let { throw it }
            return authOutcome ?: authenticate(serverConfig)
                .map { SessionAuthenticationOutcome.Authenticated(it) }
        }

        override suspend fun completeTfa(response: String): Result<SessionAuthenticationOutcome> {
            tfaResponse = response
            completeTfaOutcome.onSuccess { outcome ->
                if (outcome is SessionAuthenticationOutcome.Authenticated) {
                    activeSession = outcome.session
                    mutableSessionState.value = SessionState.Authenticated(outcome.session)
                }
            }
            return completeTfaOutcome
        }

        override fun createApiService(): ProxmoxApiService? {
            apiServiceCalls += 1
            return fakeApiService()
        }

        override fun currentSession(): AuthenticatedSession? {
            return activeSession
        }

        override fun logout() {
            logoutCalls += 1
            activeSession = null
            mutableSessionState.value = SessionState.SignedOut
        }

        fun expireSession() {
            activeSession = null
            mutableSessionState.value = SessionState.Expired
        }
    }

    companion object {
        private fun ticketSession(serverConfig: ServerConfig): AuthenticatedSession {
            return AuthenticatedSession(
                serverConfig = serverConfig.copy(password = null, apiToken = null),
                auth = ProxmoxAuth.Ticket(
                    ticket = "ticket-value",
                    csrfToken = "csrf-value"
                ),
                authToken = "ticket-value",
                csrfToken = "csrf-value",
                username = "${serverConfig.username}@${serverConfig.realm}"
            )
        }

        private fun serverConfig(password: String?): ServerConfig {
            return ServerConfig(
                host = "example.test",
                username = "tester",
                password = password,
                realm = "pam",
                useHttps = true,
                verifySsl = true
            )
        }

        private fun certificateInfo(): ServerCertificateInfo {
            return ServerCertificateInfo(
                host = "example.test",
                port = 8006,
                sha256Fingerprint = "00112233445566778899AABBCCDDEEFF00112233445566778899AABBCCDDEEFF",
                subject = "CN=example.test",
                issuer = "CN=example.test",
                notBefore = "Sun Jun 07 00:00:00 UTC 2026",
                notAfter = "Mon Jun 07 00:00:00 UTC 2027"
            )
        }

        private fun fakeApiService(): ProxmoxApiService {
            return Proxy.newProxyInstance(
                ProxmoxApiService::class.java.classLoader,
                arrayOf(ProxmoxApiService::class.java)
            ) { _, method, _ ->
                when (method.name) {
                    "toString" -> "FakeProxmoxApiService"
                    "hashCode" -> 1
                    else -> error("Unexpected API call in auth controller test: ${method.name}")
                }
            } as ProxmoxApiService
        }
    }
}
