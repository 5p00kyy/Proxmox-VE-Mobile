package com.proxmoxmobile.presentation.screens.vms

import com.proxmoxmobile.data.model.ApiResponse
import com.proxmoxmobile.data.model.VirtualMachine
import com.proxmoxmobile.data.model.VmSnapshot
import com.proxmoxmobile.data.model.TaskReference
import com.proxmoxmobile.data.task.TaskTracker
import com.proxmoxmobile.data.task.TaskTrackingStatus
import com.proxmoxmobile.data.task.TrackedTask
import com.proxmoxmobile.data.vm.VmApi
import com.proxmoxmobile.data.vm.VmPowerAction
import com.proxmoxmobile.data.vm.VmRepository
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
class VmListViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun startVirtualMachine_keepsReturnedTaskNoticeForDetailHandoff() = runTest {
        val api = FakeVmApi(actionTaskId = "UPID:lab-node:qmstart:101")
        val tracker = RecordingTaskTracker()
        val viewModel = viewModel(api, taskTracker = tracker)

        viewModel.startVirtualMachine(vm(status = "stopped"))

        val state = viewModel.uiState.value
        assertEquals(listOf("start"), api.actionRequests)
        assertEquals(1, api.listRequests)
        assertNull(state.actionInProgress)
        assertEquals(VmPowerAction.Start, state.pendingActionNotice?.action)
        assertEquals("UPID:lab-node:qmstart:101", state.pendingActionNotice?.taskId)
        assertEquals("UPID:lab-node:qmstart:101", state.lastTaskNotice?.taskId)
        assertEquals(listOf(TaskReference("lab-node", "UPID:lab-node:qmstart:101")), tracker.references)
    }

    @Test
    fun lifecycleVirtualMachineActions_keepReturnedTaskNoticeForDetailHandoff() = runTest {
        val cases = listOf(
            VmPowerAction.Shutdown to VmListViewModel::shutdownVirtualMachine,
            VmPowerAction.Stop to VmListViewModel::stopVirtualMachine,
            VmPowerAction.Reboot to VmListViewModel::rebootVirtualMachine
        )

        cases.forEach { (action, runAction) ->
            val taskId = "UPID:lab-node:${action.apiValue}:101"
            val api = FakeVmApi(actionTaskId = taskId)
            val tracker = RecordingTaskTracker()
            val viewModel = viewModel(api, taskTracker = tracker)

            runAction(viewModel, vm(status = "running"))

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
        val api = FakeVmApi(actionTaskId = "")
        val viewModel = viewModel(api)

        viewModel.startVirtualMachine(vm(status = "stopped"))

        val state = viewModel.uiState.value
        assertEquals(listOf("start"), api.actionRequests)
        assertEquals(VmPowerAction.Start, state.pendingActionNotice?.action)
        assertTrue(state.errorMessage?.contains("no task ID") == true)
        assertNull(state.pendingActionNotice?.taskId)
        assertNull(state.lastTaskNotice)
    }

    @Test
    fun duplicateActionWhileFirstIsInProgress_isSuppressed() = runTest {
        val gate = CompletableDeferred<Unit>()
        val api = FakeVmApi(actionTaskId = "UPID:lab-node:qmstart:101").apply {
            actionGate = gate
        }
        val viewModel = viewModel(api)

        viewModel.startVirtualMachine(vm(status = "stopped"))
        viewModel.startVirtualMachine(vm(status = "stopped"))

        assertEquals(VmPowerAction.Start, viewModel.uiState.value.actionInProgress?.action)
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf("start"), api.actionRequests)
        assertEquals(1, api.listRequests)
        assertNull(viewModel.uiState.value.actionInProgress)
    }

    @Test
    fun failedActionClearsStaleLastTaskNotice() = runTest {
        val api = FakeVmApi(actionTaskId = "UPID:lab-node:qmstart:101")
        val viewModel = viewModel(api)
        viewModel.startVirtualMachine(vm(status = "stopped"))
        assertEquals("UPID:lab-node:qmstart:101", viewModel.uiState.value.lastTaskNotice?.taskId)

        api.actionException = IllegalStateException("Proxmox action failed")
        viewModel.shutdownVirtualMachine(vm(status = "running"))

        val state = viewModel.uiState.value
        assertEquals("Proxmox action failed", state.errorMessage)
        assertEquals(VmPowerAction.Shutdown, state.pendingActionNotice?.action)
        assertEquals("Proxmox action failed", state.pendingActionNotice?.errorMessage)
        assertNull(state.pendingActionNotice?.taskId)
        assertNull(state.lastTaskNotice)
    }

    @Test
    fun deleteRunningVirtualMachine_stopsBeforeRepositoryCall() = runTest {
        val api = FakeVmApi(actionTaskId = "UPID:lab-node:qmstart:101")
        val viewModel = viewModel(api, deleteRequiresStoppedMessage = "Stop the VM before deletion")
        viewModel.startVirtualMachine(vm(status = "stopped"))
        assertEquals("UPID:lab-node:qmstart:101", viewModel.uiState.value.lastTaskNotice?.taskId)

        viewModel.deleteVirtualMachine(vm(status = "running"))

        val state = viewModel.uiState.value
        assertEquals(emptyList<Int>(), api.deleteRequests)
        assertEquals("Stop the VM before deletion", state.errorMessage)
        assertEquals(VmPowerAction.Delete, state.pendingActionNotice?.action)
        assertEquals("Stop the VM before deletion", state.pendingActionNotice?.errorMessage)
        assertNull(state.lastTaskNotice)
    }

    @Test
    fun deleteVirtualMachine_allowsOnlyStoppedStatusIgnoringCase() = runTest {
        listOf("stopped", "STOPPED").forEach { status ->
            val api = FakeVmApi(deleteTaskId = "UPID:lab-node:qmdestroy:101")
            val viewModel = viewModel(api)

            viewModel.deleteVirtualMachine(vm(status = status))

            assertEquals("delete allowed for $status", listOf(101), api.deleteRequests)
            assertEquals("UPID:lab-node:qmdestroy:101", viewModel.uiState.value.lastTaskNotice?.taskId)
        }

        listOf("running", "paused", "unknown", "").forEach { status ->
            val api = FakeVmApi()
            val viewModel = viewModel(api)

            viewModel.deleteVirtualMachine(vm(status = status))

            assertEquals("delete blocked for $status", emptyList<Int>(), api.deleteRequests)
            assertEquals("Stop the VM before deletion", viewModel.uiState.value.errorMessage)
            assertNull(viewModel.uiState.value.lastTaskNotice)
        }
    }

    @Test
    fun deleteStoppedVirtualMachine_usesDeleteEndpointAndKeepsTaskNotice() = runTest {
        val api = FakeVmApi(deleteTaskId = "UPID:lab-node:qmdestroy:101")
        val tracker = RecordingTaskTracker()
        val viewModel = viewModel(api, taskTracker = tracker)

        viewModel.deleteVirtualMachine(vm(status = "stopped"))

        val state = viewModel.uiState.value
        assertEquals(listOf(101), api.deleteRequests)
        assertEquals(emptyList<String>(), api.actionRequests)
        assertEquals(VmPowerAction.Delete, state.pendingActionNotice?.action)
        assertEquals("UPID:lab-node:qmdestroy:101", state.lastTaskNotice?.taskId)
        assertEquals(listOf(TaskReference("lab-node", "UPID:lab-node:qmdestroy:101")), tracker.references)
    }

    private fun viewModel(
        api: FakeVmApi,
        deleteRequiresStoppedMessage: String = "Stop the VM before deletion",
        taskTracker: TaskTracker? = null
    ): VmListViewModel {
        return VmListViewModel(
            nodeName = "lab-node",
            repository = VmRepository(api),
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

    private class FakeVmApi(
        private val actionTaskId: String = "UPID:lab-node:action:101",
        private val deleteTaskId: String = "UPID:lab-node:delete:101",
        private val deleteStatus: String = "stopped",
        var actionException: Exception? = null,
        var deleteException: Exception? = null,
        var actionGate: CompletableDeferred<Unit>? = null
    ) : VmApi {
        val actionRequests = mutableListOf<String>()
        val deleteRequests = mutableListOf<Int>()
        var listRequests = 0
            private set

        override suspend fun getVirtualMachines(nodeName: String): ApiResponse<List<VirtualMachine>> {
            listRequests += 1
            return ApiResponse(listOf(vm(status = "running")))
        }

        override suspend fun getVMStatus(nodeName: String, vmid: Int): ApiResponse<VirtualMachine> {
            return ApiResponse(vm(vmid = vmid, status = deleteStatus))
        }

        override suspend fun getVMConfig(nodeName: String, vmid: Int): ApiResponse<Map<String, Any?>> {
            return ApiResponse(emptyMap())
        }

        override suspend fun performVMAction(
            nodeName: String,
            vmid: Int,
            action: String
        ): ApiResponse<String> {
            actionException?.let { throw it }
            actionGate?.await()
            actionRequests += action
            return ApiResponse(actionTaskId)
        }

        override suspend fun deleteVM(nodeName: String, vmid: Int): ApiResponse<String> {
            deleteException?.let { throw it }
            deleteRequests += vmid
            return ApiResponse(deleteTaskId)
        }

        override suspend fun getVMSnapshots(
            nodeName: String,
            vmid: Int
        ): ApiResponse<List<VmSnapshot>> {
            return ApiResponse(emptyList())
        }
    }

    companion object {
        private fun vm(
            vmid: Int = 101,
            name: String = "demo-vm",
            status: String = "running"
        ): VirtualMachine {
            return VirtualMachine(
                vmid = vmid,
                name = name,
                status = status,
                cpu = 0.0,
                maxcpu = 2,
                mem = 0,
                maxmem = 1_073_741_824,
                uptime = 0,
                template = false,
                cpus = 2,
                disk = 0,
                diskread = 0,
                diskwrite = 0,
                netin = 0,
                netout = 0,
                qmpstatus = status,
                running_machine = null,
                running_qemu = null,
                tags = null
            )
        }
    }
}
