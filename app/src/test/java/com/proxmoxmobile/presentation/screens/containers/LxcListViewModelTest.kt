package com.proxmoxmobile.presentation.screens.containers

import com.proxmoxmobile.data.lxc.LxcApi
import com.proxmoxmobile.data.lxc.LxcPowerAction
import com.proxmoxmobile.data.lxc.LxcRepository
import com.proxmoxmobile.data.model.ApiResponse
import com.proxmoxmobile.data.model.Container
import com.proxmoxmobile.data.model.LxcSnapshot
import com.proxmoxmobile.data.model.TaskReference
import com.proxmoxmobile.data.task.TaskTracker
import com.proxmoxmobile.data.task.TaskTrackingStatus
import com.proxmoxmobile.data.task.TrackedTask
import com.proxmoxmobile.presentation.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LxcListViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun startContainer_keepsReturnedTaskNoticeForDetailHandoff() = runTest {
        val api = FakeLxcApi(actionTaskId = "UPID:lab-node:vzstart:201")
        val tracker = RecordingTaskTracker()
        val viewModel = viewModel(api, taskTracker = tracker)

        viewModel.startContainer(container(status = "stopped"))

        val state = viewModel.uiState.value
        assertEquals(listOf("start"), api.actionRequests)
        assertEquals(1, api.listRequests)
        assertNull(state.actionInProgress)
        assertEquals(LxcPowerAction.Start, state.pendingActionNotice?.action)
        assertEquals("UPID:lab-node:vzstart:201", state.pendingActionNotice?.taskId)
        assertEquals("UPID:lab-node:vzstart:201", state.lastTaskNotice?.taskId)
        assertEquals(listOf(TaskReference("lab-node", "UPID:lab-node:vzstart:201")), tracker.references)
    }

    @Test
    fun lifecycleContainerActions_keepReturnedTaskNoticeForDetailHandoff() = runTest {
        val cases = listOf(
            LxcPowerAction.Shutdown to LxcListViewModel::shutdownContainer,
            LxcPowerAction.Stop to LxcListViewModel::stopContainer,
            LxcPowerAction.Reboot to LxcListViewModel::rebootContainer
        )

        cases.forEach { (action, runAction) ->
            val taskId = "UPID:lab-node:${action.apiValue}:201"
            val api = FakeLxcApi(actionTaskId = taskId)
            val tracker = RecordingTaskTracker()
            val viewModel = viewModel(api, taskTracker = tracker)

            runAction(viewModel, container(status = "running"))

            val state = viewModel.uiState.value
            assertEquals("action ${action.apiValue}", listOf(action.apiValue), api.actionRequests)
            assertEquals("refresh ${action.apiValue}", 1, api.listRequests)
            assertNull("progress ${action.apiValue}", state.actionInProgress)
            assertEquals("pending action ${action.apiValue}", action, state.pendingActionNotice?.action)
            assertEquals("pending task ${action.apiValue}", taskId, state.pendingActionNotice?.taskId)
            assertEquals("last task ${action.apiValue}", taskId, state.lastTaskNotice?.taskId)
            assertEquals(
                "tracked task ${action.apiValue}",
                listOf(TaskReference("lab-node", taskId)),
                tracker.references
            )
        }
    }

    @Test
    fun actionWithBlankTaskId_reportsUnknownOutcomeWithoutTaskHandoff() = runTest {
        val api = FakeLxcApi(actionTaskId = "")
        val viewModel = viewModel(api)

        viewModel.startContainer(container(status = "stopped"))

        val state = viewModel.uiState.value
        assertEquals(listOf("start"), api.actionRequests)
        assertEquals(LxcPowerAction.Start, state.pendingActionNotice?.action)
        assertTrue(state.errorMessage?.contains("no task ID") == true)
        assertNull(state.pendingActionNotice?.taskId)
        assertNull(state.lastTaskNotice)
    }

    @Test
    fun duplicateActionWhileFirstIsInProgress_isSuppressed() = runTest {
        val gate = CompletableDeferred<Unit>()
        val api = FakeLxcApi(actionTaskId = "UPID:lab-node:vzstart:201").apply {
            actionGate = gate
        }
        val viewModel = viewModel(api)

        viewModel.startContainer(container(status = "stopped"))
        viewModel.startContainer(container(status = "stopped"))

        assertEquals(LxcPowerAction.Start, viewModel.uiState.value.actionInProgress?.action)
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf("start"), api.actionRequests)
        assertEquals(1, api.listRequests)
        assertNull(viewModel.uiState.value.actionInProgress)
    }

    @Test
    fun failedActionClearsStaleLastTaskNotice() = runTest {
        val api = FakeLxcApi(actionTaskId = "UPID:lab-node:vzstart:201")
        val viewModel = viewModel(api)
        viewModel.startContainer(container(status = "stopped"))
        assertEquals("UPID:lab-node:vzstart:201", viewModel.uiState.value.lastTaskNotice?.taskId)

        api.actionException = IllegalStateException("Proxmox action failed")
        viewModel.shutdownContainer(container(status = "running"))

        val state = viewModel.uiState.value
        assertEquals("Proxmox action failed", state.errorMessage)
        assertEquals(LxcPowerAction.Shutdown, state.pendingActionNotice?.action)
        assertEquals("Proxmox action failed", state.pendingActionNotice?.errorMessage)
        assertNull(state.pendingActionNotice?.taskId)
        assertNull(state.lastTaskNotice)
    }

    @Test
    fun deleteRunningContainer_stopsBeforeRepositoryCall() = runTest {
        val api = FakeLxcApi(actionTaskId = "UPID:lab-node:vzstart:201")
        val viewModel = viewModel(api, deleteRequiresStoppedMessage = "Stop the container before deletion")
        viewModel.startContainer(container(status = "stopped"))
        assertEquals("UPID:lab-node:vzstart:201", viewModel.uiState.value.lastTaskNotice?.taskId)

        viewModel.deleteContainer(container(status = "running"))

        val state = viewModel.uiState.value
        assertEquals(emptyList<Int>(), api.deleteRequests)
        assertEquals("Stop the container before deletion", state.errorMessage)
        assertEquals(LxcPowerAction.Delete, state.pendingActionNotice?.action)
        assertEquals("Stop the container before deletion", state.pendingActionNotice?.errorMessage)
        assertNull(state.lastTaskNotice)
    }

    @Test
    fun deleteContainer_allowsOnlyStoppedStatusIgnoringCase() = runTest {
        listOf("stopped", "STOPPED").forEach { status ->
            val api = FakeLxcApi(deleteTaskId = "UPID:lab-node:vzdestroy:201")
            val viewModel = viewModel(api)

            viewModel.deleteContainer(container(status = status))

            assertEquals("delete allowed for $status", listOf(201), api.deleteRequests)
            assertEquals("UPID:lab-node:vzdestroy:201", viewModel.uiState.value.lastTaskNotice?.taskId)
        }

        listOf("running", "paused", "unknown", "").forEach { status ->
            val api = FakeLxcApi()
            val viewModel = viewModel(api)

            viewModel.deleteContainer(container(status = status))

            assertEquals("delete blocked for $status", emptyList<Int>(), api.deleteRequests)
            assertEquals("Stop the container before deletion", viewModel.uiState.value.errorMessage)
            assertNull(viewModel.uiState.value.lastTaskNotice)
        }
    }

    @Test
    fun deleteStoppedContainer_usesDeleteEndpointAndKeepsTaskNotice() = runTest {
        val api = FakeLxcApi(deleteTaskId = "UPID:lab-node:vzdestroy:201")
        val tracker = RecordingTaskTracker()
        val viewModel = viewModel(api, taskTracker = tracker)

        viewModel.deleteContainer(container(status = "stopped"))

        val state = viewModel.uiState.value
        assertEquals(listOf(201), api.deleteRequests)
        assertEquals(emptyList<String>(), api.actionRequests)
        assertEquals(LxcPowerAction.Delete, state.pendingActionNotice?.action)
        assertEquals("UPID:lab-node:vzdestroy:201", state.lastTaskNotice?.taskId)
        assertEquals(listOf(TaskReference("lab-node", "UPID:lab-node:vzdestroy:201")), tracker.references)
    }

    private fun viewModel(
        api: FakeLxcApi,
        invalidNodeMessage: String = "Invalid node",
        deleteRequiresStoppedMessage: String = "Stop the container before deletion",
        taskTracker: TaskTracker? = null
    ): LxcListViewModel {
        return LxcListViewModel(
            nodeName = "lab-node",
            repository = LxcRepository(api),
            invalidNodeMessage = invalidNodeMessage,
            deleteRequiresStoppedMessage = deleteRequiresStoppedMessage,
            taskTracker = taskTracker
        )
    }

    private class RecordingTaskTracker : TaskTracker {
        private val _tasks = MutableStateFlow<List<TrackedTask>>(emptyList())
        val references = mutableListOf<TaskReference>()
        override val tasks: StateFlow<List<TrackedTask>> = _tasks

        override fun register(reference: TaskReference, operation: String, submittedAtMillis: Long?): TrackedTask {
            references += reference
            return TrackedTask(reference, operation, submittedAtMillis ?: 0L, TaskTrackingStatus.Submitted)
        }

        override fun startForegroundPolling() = Unit
        override fun stopForegroundPolling() = Unit
        override fun clearForSessionChange() = Unit
    }

    private class FakeLxcApi(
        private val actionTaskId: String = "UPID:lab-node:action:201",
        private val deleteTaskId: String = "UPID:lab-node:delete:201",
        private val deleteStatus: String = "stopped",
        var actionException: Exception? = null,
        var deleteException: Exception? = null,
        var actionGate: CompletableDeferred<Unit>? = null
    ) : LxcApi {
        val actionRequests = mutableListOf<String>()
        val deleteRequests = mutableListOf<Int>()
        var listRequests = 0
            private set

        override suspend fun getContainers(nodeName: String): ApiResponse<List<Container>> {
            listRequests += 1
            return ApiResponse(listOf(container(status = "running")))
        }

        override suspend fun getContainerStatus(nodeName: String, vmid: Int): ApiResponse<Container> {
            return ApiResponse(container(vmid = vmid, status = deleteStatus))
        }

        override suspend fun performContainerAction(
            nodeName: String,
            vmid: Int,
            action: String
        ): ApiResponse<String> {
            actionException?.let { throw it }
            actionGate?.await()
            actionRequests += action
            return ApiResponse(actionTaskId)
        }

        override suspend fun deleteContainer(nodeName: String, vmid: Int): ApiResponse<String> {
            deleteException?.let { throw it }
            deleteRequests += vmid
            return ApiResponse(deleteTaskId)
        }

        override suspend fun getLXCSnapshots(
            nodeName: String,
            vmid: Int
        ): ApiResponse<List<LxcSnapshot>> {
            return ApiResponse(emptyList())
        }
    }

    companion object {
        private fun container(
            vmid: Int = 201,
            name: String = "demo-lxc",
            status: String = "running"
        ): Container {
            return Container(
                vmid = vmid,
                name = name,
                status = status,
                cpu = 0.0,
                maxcpu = 2,
                mem = 0,
                maxmem = 536_870_912,
                uptime = 0,
                template = false,
                cpus = 2,
                disk = 0,
                diskread = 0,
                diskwrite = 0,
                netin = 0,
                netout = 0,
                tags = null
            )
        }
    }
}
