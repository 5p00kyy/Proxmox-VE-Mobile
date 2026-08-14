package com.proxmoxmobile.data.api

import javax.net.ssl.SSLHandshakeException
import com.proxmoxmobile.data.model.LoginData
import com.proxmoxmobile.data.model.LoginResponse
import com.proxmoxmobile.data.model.ServerConfig
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthenticationServiceTest {
    @Test
    fun toUserFacingException_forTlsFailureMentionsSecureSelfSignedOptions() {
        val exception = AuthenticationService()
            .toUserFacingException(SSLHandshakeException("certificate rejected"))

        val message = exception.message.orEmpty()
        assertTrue(message.contains("trusted CA store"))
        assertTrue(message.contains("SHA-256 fingerprint"))
        assertTrue(message.contains("debug builds"))
    }

    @Test
    fun authenticate_classifiesPartialTicketAsTfaRequired() = kotlinx.coroutines.runBlocking {
        val factory = FakeApiServiceFactory(
            LoginResponse(
                LoginData(
                    ticket = "partial-ticket",
                    csrfToken = "invalid",
                    username = "tester@pam",
                    tfaRequired = true
                )
            )
        )

        val outcome = AuthenticationService(factory)
            .authenticate(serverConfig(password = "secret"))
            .getOrThrow()

        assertTrue(outcome is LoginOutcome.TfaRequired)
        assertEquals("partial-ticket", (outcome as LoginOutcome.TfaRequired).challenge)
    }

    @Test
    fun renewTicket_sendsCurrentTicketAsPasswordWithoutRequiringStoredPassword() =
        kotlinx.coroutines.runBlocking {
            val factory = FakeApiServiceFactory(
                LoginResponse(
                    LoginData(
                        ticket = "renewed-ticket",
                        csrfToken = "renewed-csrf",
                        username = "tester@pam"
                    )
                )
            )

            val outcome = AuthenticationService(factory)
                .renewTicket(
                    serverConfig(password = null),
                    username = "tester@pam",
                    currentTicket = "current-ticket"
                )
                .getOrThrow()

            assertTrue(outcome is LoginOutcome.TicketIssued)
            assertEquals("current-ticket", factory.loginFields["password"])
            assertEquals("tester@pam", factory.loginFields["username"])
            assertNull(factory.loginFields["realm"])
        }

    @Test
    fun completeTfa_sendsTheOriginalPasswordWithOtpAndChallenge() = kotlinx.coroutines.runBlocking {
        val factory = FakeApiServiceFactory(
            LoginResponse(
                LoginData(
                    ticket = "ticket-after-tfa",
                    csrfToken = "csrf-after-tfa",
                    username = "tester@pam"
                )
            )
        )

        val outcome = AuthenticationService(factory)
            .completeTfa(
                serverConfig(password = "original-password"),
                challenge = "PVE:tfa!signed-challenge",
                response = "123456"
            )
            .getOrThrow()

        assertTrue(outcome is LoginOutcome.TicketIssued)
        assertEquals("original-password", factory.loginFields["password"])
        assertEquals("123456", factory.loginFields["otp"])
        assertEquals("PVE:tfa!signed-challenge", factory.loginFields["tfa-challenge"])
    }

    private class FakeApiServiceFactory(
        private val response: LoginResponse
    ) : ProxmoxApiServiceFactory {
        var loginFields: Map<String, String> = emptyMap()

        override fun createApiService(
            serverConfig: ServerConfig,
            auth: ProxmoxAuth,
            onUnauthorized: () -> Unit
        ): ProxmoxApiService {
            return Proxy.newProxyInstance(
                ProxmoxApiService::class.java.classLoader,
                arrayOf(ProxmoxApiService::class.java)
            ) { _, method, args ->
                when (method.name) {
                    "login" -> {
                        @Suppress("UNCHECKED_CAST")
                        val fields = args?.firstOrNull() as? Map<String, String>
                            ?: error("Missing login form fields")
                        loginFields = fields
                        response
                    }
                    "toString" -> "FakeProxmoxApiService"
                    "hashCode" -> System.identityHashCode(this)
                    else -> error("Unexpected API call in authentication test: ${method.name}")
                }
            } as ProxmoxApiService
        }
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
}
