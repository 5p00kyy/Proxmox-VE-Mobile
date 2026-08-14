package com.proxmoxmobile

import com.proxmoxmobile.data.api.ProxmoxApiService
import com.proxmoxmobile.data.model.ApiResponse
import com.proxmoxmobile.data.model.PveNullResponse
import com.proxmoxmobile.data.model.ServerConfig
import com.proxmoxmobile.data.model.Task
import com.proxmoxmobile.data.model.TaskLogEntry
import com.proxmoxmobile.data.model.TaskReference
import com.proxmoxmobile.data.session.AuthSessionService
import com.proxmoxmobile.data.session.AuthenticatedSession
import com.proxmoxmobile.data.session.SessionState
import com.proxmoxmobile.data.task.TaskApi
import com.proxmoxmobile.data.task.TaskNotAuthenticatedException
import com.proxmoxmobile.data.task.TaskRepository
import com.proxmoxmobile.data.task.TaskStatusProvider
import com.proxmoxmobile.data.task.TaskTrackingStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ProxmoxApplicationCompositionTest {
    @Test
    fun sessionTaskStatusProvider_mapsCurrentTaskState() = runBlocking {
        val provider = providerFor(
            task(
                status = "stopped",
                exitstatus = "ERROR: command failed"
            )
        )

        val update = provider.getTaskStatus(TaskReference("pve", "UPID:fixture:task"))

        assertEquals(TaskTrackingStatus.Failed, update.status)
        assertEquals("ERROR: command failed", update.error)
    }

    @Test
    fun sessionTaskStatusProvider_doesNotPollWithoutAnActiveSession() {
        val service = FakeSessionService(activeSession = null)
        val provider = SessionTaskStatusProvider(
            sessionManager = service,
            taskRepository = TaskRepository(FakeTaskApi(task()))
        )

        assertThrows(TaskNotAuthenticatedException::class.java) {
            runBlocking {
                provider.getTaskStatus(TaskReference("pve", "UPID:fixture:task"))
            }
        }
    }

    private fun providerFor(task: Task): TaskStatusProvider {
        return SessionTaskStatusProvider(
            sessionManager = FakeSessionService(activeSession = authenticatedSession()),
            taskRepository = TaskRepository(FakeTaskApi(task))
        )
    }

    private class FakeSessionService(
        var activeSession: AuthenticatedSession?
    ) : AuthSessionService {
        override val sessionState: StateFlow<SessionState> =
            MutableStateFlow(SessionState.SignedOut)

        override suspend fun authenticate(serverConfig: ServerConfig): Result<AuthenticatedSession> {
            return Result.failure(UnsupportedOperationException())
        }

        override fun createApiService(): ProxmoxApiService? = null

        override fun currentSession(): AuthenticatedSession? = activeSession

        override fun logout() {
            activeSession = null
        }
    }

    private class FakeTaskApi(
        private val task: Task
    ) : TaskApi {
        override suspend fun getTasks(
            nodeName: String,
            limit: Int,
            start: Int,
            statusFilter: String?,
            typeFilter: String?,
            vmid: Int?
        ): ApiResponse<List<Task>> = ApiResponse(listOf(task))

        override suspend fun getTaskStatus(nodeName: String, upid: String): ApiResponse<Task> {
            return ApiResponse(task)
        }

        override suspend fun getTaskLog(
            nodeName: String,
            upid: String,
            start: Int,
            limit: Int
        ): ApiResponse<List<TaskLogEntry>> = ApiResponse(emptyList())

        override suspend fun abortTask(nodeName: String, upid: String): PveNullResponse {
            return ApiResponse(null)
        }
    }

    companion object {
        private fun task(
            status: String = "running",
            exitstatus: String? = null
        ): Task {
            return Task(
                upid = "UPID:fixture:task",
                id = "UPID:fixture:task",
                node = "pve",
                pid = 1,
                pstart = 1L,
                type = "qmstart",
                status = status,
                exitstatus = exitstatus,
                starttime = 1L,
                endtime = null,
                user = "fixture@pam",
                saved = false
            )
        }

        private fun authenticatedSession(): AuthenticatedSession {
            return AuthenticatedSession(
                serverConfig = ServerConfig(host = "example.test", username = "tester"),
                auth = com.proxmoxmobile.data.api.ProxmoxAuth.ApiToken("token"),
                authToken = null,
                csrfToken = null,
                username = "tester@pam"
            )
        }
    }
}
