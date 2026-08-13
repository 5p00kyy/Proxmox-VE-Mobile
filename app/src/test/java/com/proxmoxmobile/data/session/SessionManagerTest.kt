package com.proxmoxmobile.data.session

import com.proxmoxmobile.data.api.ProxmoxApiService
import com.proxmoxmobile.data.api.ProxmoxApiServiceFactory
import com.proxmoxmobile.data.api.ProxmoxAuthenticationService
import com.proxmoxmobile.data.api.ProxmoxAuth
import com.proxmoxmobile.data.model.ApiResponse
import com.proxmoxmobile.data.model.LoginData
import com.proxmoxmobile.data.model.LoginResponse
import com.proxmoxmobile.data.model.ServerConfig
import com.proxmoxmobile.data.security.TlsPolicy
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionManagerTest {
    @Test
    fun authenticate_withPasswordStoresTicketSessionAndStripsSecrets() = runBlocking {
        val factory = FakeApiServiceFactory()
        val manager = SessionManager(
            apiFactory = factory,
            authenticationService = FakeAuthenticationService()
        )

        val result = manager.authenticate(
            serverConfig(
                password = "secret"
            )
        )

        assertTrue(result.isSuccess)
        val session = result.getOrThrow()
        assertEquals("tester@pam", session.username)
        assertEquals("ticket-value", session.authToken)
        assertEquals("csrf-value", session.csrfToken)
        assertNull(session.serverConfig.password)
        assertNull(session.serverConfig.apiToken)
        assertTrue(session.auth is ProxmoxAuth.Ticket)
        assertSame(session, manager.currentSession())

        val firstService = manager.createApiService()
        val secondService = manager.createApiService()
        assertEquals(1, factory.authRequests.size)
        assertTrue(factory.authRequests.single() is ProxmoxAuth.Ticket)
        assertSame(firstService, secondService)
    }

    @Test
    fun authenticate_withApiTokenPingsVersionStoresTokenSessionAndStripsSecrets() = runBlocking {
        val factory = FakeApiServiceFactory()
        val manager = SessionManager(
            apiFactory = factory,
            authenticationService = FakeAuthenticationService()
        )

        val result = manager.authenticate(
            serverConfig(
                password = null,
                apiToken = "tester@pam!mobile=token-secret"
            )
        )

        assertTrue(result.isSuccess)
        val session = result.getOrThrow()
        assertEquals("tester", session.username)
        assertNull(session.authToken)
        assertNull(session.csrfToken)
        assertNull(session.serverConfig.password)
        assertNull(session.serverConfig.apiToken)
        assertTrue(session.auth is ProxmoxAuth.ApiToken)
        assertEquals("tester@pam!mobile=token-secret", (session.auth as ProxmoxAuth.ApiToken).value)
        assertEquals(1, factory.versionChecks)

        val firstService = manager.createApiService()
        val secondService = manager.createApiService()
        assertEquals(1, factory.authRequests.size)
        assertTrue(factory.authRequests.single() is ProxmoxAuth.ApiToken)
        assertSame(firstService, secondService)
    }

    @Test
    fun authenticate_withInvalidApiTokenConfigFailsWithoutActiveSession() = runBlocking {
        val manager = SessionManager(
            apiFactory = FakeApiServiceFactory(),
            authenticationService = FakeAuthenticationService()
        )

        val result = manager.authenticate(
            serverConfig(host = "", password = null, apiToken = "tester@pam!mobile=token-secret")
        )

        assertTrue(result.isFailure)
        assertEquals("Host cannot be empty", result.exceptionOrNull()?.message)
        assertNull(manager.currentSession())
        assertNull(manager.createApiService())
    }

    @Test
    fun authenticate_withFailedPasswordLoginClearsPreviousSession() = runBlocking {
        val manager = SessionManager(
            apiFactory = FakeApiServiceFactory(),
            authenticationService = FakeAuthenticationService()
        )

        manager.authenticate(serverConfig(password = "secret")).getOrThrow()

        val result = manager.authenticate(serverConfig(host = "", password = "secret"))

        assertTrue(result.isFailure)
        assertEquals("Host cannot be empty", result.exceptionOrNull()?.message)
        assertNull(manager.currentSession())
        assertNull(manager.createApiService())
    }

    @Test
    fun authenticate_withFailedApiTokenPingClearsPreviousSessionAndMapsMessage() = runBlocking {
        val factory = FakeApiServiceFactory(
            versionException = RuntimeException("Invalid username, password, API token, or TFA challenge")
        )
        val manager = SessionManager(
            apiFactory = factory,
            authenticationService = FakeAuthenticationService()
        )

        manager.authenticate(serverConfig(password = "secret")).getOrThrow()

        val result = manager.authenticate(
            serverConfig(
                password = null,
                apiToken = "tester@pam!mobile=bad-token-secret"
            )
        )

        assertTrue(result.isFailure)
        assertEquals("Invalid username, password, API token, or TFA challenge", result.exceptionOrNull()?.message)
        assertNull(manager.currentSession())
        assertNull(manager.createApiService())
    }

    @Test
    fun authenticate_withApiTokenRejectsReleaseInsecureTlsPolicyFailure() = runBlocking {
        val factory = FakeApiServiceFactory(
            createException = IllegalArgumentException(TlsPolicy.RELEASE_INSECURE_TLS_MESSAGE)
        )
        val manager = SessionManager(
            apiFactory = factory,
            authenticationService = FakeAuthenticationService()
        )

        val result = manager.authenticate(
            serverConfig(
                password = null,
                apiToken = "tester@pam!mobile=token-secret"
            ).copy(verifySsl = false)
        )

        assertTrue(result.isFailure)
        assertEquals(TlsPolicy.RELEASE_INSECURE_TLS_MESSAGE, result.exceptionOrNull()?.message)
        assertNull(manager.currentSession())
    }

    @Test
    fun authenticate_withApiTokenRejectsCleartextLanBeforeNetworkRequest() = runBlocking {
        val factory = FakeApiServiceFactory()
        val manager = SessionManager(
            apiFactory = factory,
            authenticationService = FakeAuthenticationService()
        )

        val result = manager.authenticate(
            serverConfig(
                host = "http://192.0.2.10:8006",
                password = null,
                apiToken = "tester@pam!mobile=token-secret"
            ).copy(useHttps = false)
        )

        assertTrue(result.isFailure)
        assertEquals(
            "HTTP is only supported for localhost or Android emulator test endpoints. Use HTTPS with port 8006 for Proxmox hosts.",
            result.exceptionOrNull()?.message
        )
        assertEquals(0, factory.authRequests.size)
        assertNull(manager.currentSession())
    }

    @Test
    fun authenticate_withPasswordNormalizesPastedHttpsUrl() = runBlocking {
        val manager = SessionManager(
            apiFactory = FakeApiServiceFactory(),
            authenticationService = FakeAuthenticationService()
        )

        val result = manager.authenticate(
            serverConfig(
                host = "https://192.0.2.10:8006/api2/json",
                password = "secret"
            ).copy(useHttps = false)
        )

        assertTrue(result.isSuccess)
        val session = result.getOrThrow()
        assertEquals("192.0.2.10", session.serverConfig.host)
        assertEquals(8006, session.serverConfig.port)
        assertTrue(session.serverConfig.useHttps)
    }

    @Test
    fun logoutClearsActiveSession() = runBlocking {
        val manager = SessionManager(
            apiFactory = FakeApiServiceFactory(),
            authenticationService = FakeAuthenticationService()
        )

        manager.authenticate(serverConfig(password = "secret")).getOrThrow()
        manager.logout()

        assertNull(manager.currentSession())
        assertNull(manager.createApiService())
    }

    @Test
    fun authenticate_againReplacesTheSessionScopedApiService() = runBlocking {
        val factory = FakeApiServiceFactory()
        val manager = SessionManager(
            apiFactory = factory,
            authenticationService = FakeAuthenticationService()
        )

        manager.authenticate(serverConfig(password = "first-secret")).getOrThrow()
        val firstService = manager.createApiService()

        manager.authenticate(serverConfig(password = "second-secret")).getOrThrow()
        val secondService = manager.createApiService()

        assertEquals(2, factory.authRequests.size)
        assertTrue(firstService !== secondService)
    }

    @Test
    fun createApiService_concurrentCallersShareOneSessionService() = runBlocking {
        val factory = FakeApiServiceFactory()
        val manager = SessionManager(
            apiFactory = factory,
            authenticationService = FakeAuthenticationService()
        )
        manager.authenticate(serverConfig(password = "secret")).getOrThrow()

        val services = List(20) {
            async(Dispatchers.Default) { manager.createApiService() }
        }.awaitAll()

        assertEquals(1, factory.authRequests.size)
        assertTrue(services.all { it === services.first() })
    }

    @Test
    fun unauthorizedResponseInvalidatesOnlyTheMatchingSessionGeneration() = runBlocking {
        val factory = FakeApiServiceFactory()
        val manager = SessionManager(factory, FakeAuthenticationService())
        manager.authenticate(serverConfig(password = "first-secret")).getOrThrow()
        manager.createApiService()
        val firstUnauthorized = factory.unauthorizedCallbacks.single()

        manager.authenticate(serverConfig(password = "second-secret")).getOrThrow()
        manager.createApiService()
        firstUnauthorized()

        assertEquals("tester@pam", manager.currentSession()?.username)
        assertTrue(manager.sessionState.value is SessionState.Authenticated)

        factory.unauthorizedCallbacks.last()()

        assertNull(manager.currentSession())
        assertTrue(manager.sessionState.value is SessionState.Expired)
    }

    @Test
    fun authenticate_olderCompletionCannotReplaceNewerSession() = runBlocking {
        val firstAuthenticationStarted = CompletableDeferred<Unit>()
        val releaseFirstAuthentication = CompletableDeferred<Unit>()
        val authenticationCalls = AtomicInteger(0)
        val authenticationService = object : ProxmoxAuthenticationService {
            override suspend fun authenticate(serverConfig: ServerConfig): Result<LoginResponse> {
                if (authenticationCalls.incrementAndGet() == 1) {
                    firstAuthenticationStarted.complete(Unit)
                    releaseFirstAuthentication.await()
                }
                return Result.success(loginResponse(serverConfig.username))
            }

            override fun toUserFacingException(e: Exception): Exception = e
        }
        val manager = SessionManager(
            apiFactory = FakeApiServiceFactory(),
            authenticationService = authenticationService
        )

        val olderAuthentication = async {
            manager.authenticate(serverConfig(password = "first-secret").copy(username = "first"))
        }
        firstAuthenticationStarted.await()
        val newerSession = manager.authenticate(
            serverConfig(password = "second-secret").copy(username = "second")
        ).getOrThrow()
        releaseFirstAuthentication.complete(Unit)

        val olderResult = olderAuthentication.await()

        assertTrue(olderResult.isFailure)
        assertSame(newerSession, manager.currentSession())
        assertEquals("second@pam", manager.currentSession()?.username)
    }

    @Test
    fun authenticate_withPasswordPreservesCancellationAndClearsSession() {
        assertThrows(CancellationException::class.java) {
            runBlocking {
                val manager = SessionManager(
                    apiFactory = FakeApiServiceFactory(),
                    authenticationService = object : ProxmoxAuthenticationService {
                        override suspend fun authenticate(serverConfig: ServerConfig): Result<LoginResponse> {
                            throw CancellationException("cancelled")
                        }

                        override fun toUserFacingException(e: Exception): Exception = e
                    }
                )

                manager.authenticate(serverConfig(password = "secret"))
            }
        }
    }

    private class FakeApiServiceFactory(
        private val createException: RuntimeException? = null,
        private val versionException: RuntimeException? = null
    ) : ProxmoxApiServiceFactory {
        val authRequests = mutableListOf<ProxmoxAuth>()
        val unauthorizedCallbacks = mutableListOf<() -> Unit>()
        var versionChecks = 0
            private set

        override fun createApiService(
            serverConfig: ServerConfig,
            auth: ProxmoxAuth,
            onUnauthorized: () -> Unit
        ): ProxmoxApiService {
            createException?.let { throw it }
            authRequests += auth
            unauthorizedCallbacks += onUnauthorized
            return Proxy.newProxyInstance(
                ProxmoxApiService::class.java.classLoader,
                arrayOf(ProxmoxApiService::class.java)
            ) { _, method, _ ->
                when (method.name) {
                    "login" -> LoginResponse(
                        LoginData(
                            ticket = "ticket-value",
                            csrfToken = "csrf-value",
                            username = "${serverConfig.username}@${serverConfig.realm}"
                        )
                    )
                    "getVersion" -> {
                        versionChecks += 1
                        versionException?.let { throw it }
                        ApiResponse(mapOf("version" to "8.2.0"))
                    }
                    "toString" -> "FakeProxmoxApiService"
                    "hashCode" -> System.identityHashCode(this)
                    else -> error("Unexpected API call in session test: ${method.name}")
                }
            } as ProxmoxApiService
        }
    }

    private class FakeAuthenticationService : ProxmoxAuthenticationService {
        override suspend fun authenticate(serverConfig: ServerConfig): Result<LoginResponse> {
            require(serverConfig.host.isNotBlank()) { "Host cannot be empty" }
            require(serverConfig.username.isNotBlank()) { "Username cannot be empty" }
            require(!serverConfig.password.isNullOrBlank()) { "Password cannot be empty" }

            return Result.success(
                LoginResponse(
                    LoginData(
                        ticket = "ticket-value",
                        csrfToken = "csrf-value",
                        username = "${serverConfig.username}@${serverConfig.realm}"
                    )
                )
            )
        }

        override fun toUserFacingException(e: Exception): Exception {
            return e
        }
    }

    private fun serverConfig(
        host: String = "example.test",
        password: String? = "secret",
        apiToken: String? = null
    ): ServerConfig {
        return ServerConfig(
            host = host,
            username = "tester",
            password = password,
            apiToken = apiToken,
            realm = "pam",
            useHttps = true,
            verifySsl = true
        )
    }

    private fun loginResponse(username: String): LoginResponse {
        return LoginResponse(
            LoginData(
                ticket = "ticket-$username",
                csrfToken = "csrf-$username",
                username = "$username@pam"
            )
        )
    }
}
