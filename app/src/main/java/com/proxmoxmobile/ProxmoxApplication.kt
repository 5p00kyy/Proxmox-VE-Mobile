package com.proxmoxmobile

import android.app.Application
import com.proxmoxmobile.data.model.Task
import com.proxmoxmobile.data.model.TaskReference
import com.proxmoxmobile.data.session.AuthSessionService
import com.proxmoxmobile.data.session.SessionManager
import com.proxmoxmobile.data.session.SessionState
import com.proxmoxmobile.data.task.InMemoryTaskTracker
import com.proxmoxmobile.data.task.ProxmoxTaskApi
import com.proxmoxmobile.data.task.TaskNotAuthenticatedException
import com.proxmoxmobile.data.task.TaskRepository
import com.proxmoxmobile.data.task.TaskResult
import com.proxmoxmobile.data.task.TaskStatusProvider
import com.proxmoxmobile.data.task.TaskStatusUpdate
import com.proxmoxmobile.data.task.TaskTrackingStatus
import com.proxmoxmobile.presentation.auth.AuthSessionController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

class ProxmoxApplication : Application() {
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val sessionManager = SessionManager()
    val authSessionController = AuthSessionController(sessionManager)

    private val taskRepository = TaskRepository(
        ProxmoxTaskApi { sessionManager.createApiService() }
    )

    val taskTracker = InMemoryTaskTracker(
        statusProvider = SessionTaskStatusProvider(sessionManager, taskRepository),
        scope = applicationScope
    )

    init {
        applicationScope.launch {
            sessionManager.sessionState.collect { state ->
                when (state) {
                    is SessionState.Authenticated -> {
                        taskTracker.startForegroundPolling()
                    }
                    SessionState.SignedOut,
                    SessionState.Expired -> {
                        taskTracker.clearForSessionChange()
                    }
                }
            }
        }
    }
}

internal class SessionTaskStatusProvider(
    private val sessionManager: AuthSessionService,
    private val taskRepository: TaskRepository
) : TaskStatusProvider {
    override suspend fun getTaskStatus(reference: TaskReference): TaskStatusUpdate {
        if (sessionManager.currentSession() == null) {
            throw TaskNotAuthenticatedException()
        }

        return when (val result = taskRepository.getTaskDetail(reference.node, reference.upid)) {
            is TaskResult.Success -> result.data.task.toTaskStatusUpdate()
            is TaskResult.Error -> throw IllegalStateException(result.message)
        }
    }
}

private fun Task.toTaskStatusUpdate(): TaskStatusUpdate {
    return when {
        status.equals("running", ignoreCase = true) -> {
            TaskStatusUpdate(TaskTrackingStatus.Running)
        }
        status.equals("stopped", ignoreCase = true) -> {
            val exitStatus = exitstatus?.trim()
            if (exitStatus.isNullOrBlank() || exitStatus.equals("OK", ignoreCase = true)) {
                TaskStatusUpdate(TaskTrackingStatus.Completed)
            } else {
                TaskStatusUpdate(TaskTrackingStatus.Failed, error = exitStatus)
            }
        }
        else -> TaskStatusUpdate(TaskTrackingStatus.Submitted)
    }
}
