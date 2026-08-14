package com.proxmoxmobile.presentation.screens.vms

import com.proxmoxmobile.data.model.ApiResponse
import com.proxmoxmobile.data.model.ClusterResourceDto
import com.proxmoxmobile.data.model.PveNullResponse
import com.proxmoxmobile.data.model.TaskReference
import com.proxmoxmobile.data.model.QemuMigrationRequest
import com.proxmoxmobile.data.model.VMConfigUpdateRequest
import com.proxmoxmobile.data.model.VMSnapshotCreateRequest
import com.proxmoxmobile.data.model.VirtualMachine
import com.proxmoxmobile.data.model.VmSnapshot
import com.proxmoxmobile.data.task.TaskTracker
import com.proxmoxmobile.data.task.TaskTrackingStatus
import com.proxmoxmobile.data.task.TrackedTask
import com.proxmoxmobile.data.resource.ResourceIndexApi
import com.proxmoxmobile.data.resource.ResourceIndexRepository
import com.proxmoxmobile.data.vm.VmApi
import com.proxmoxmobile.data.vm.VmRepository
import com.proxmoxmobile.presentation.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VmDetailViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun refreshFailure_keepsPreviouslyLoadedSnapshots() = runTest {
        val api = FakeVmApi().apply {
            snapshots = listOf(snapshot("before-upgrade"))
        }
        val viewModel = viewModel(api)

        viewModel.loadVirtualMachine()
        advanceUntilIdle()
        api.snapshotException = IllegalStateException("temporary failure")

        viewModel.loadSnapshots(showLoading = false)
        advanceUntilIdle()

        assertEquals(listOf(snapshot("before-upgrade")), viewModel.uiState.value.snapshots)
        assertEquals("temporary failure", viewModel.uiState.value.snapshotErrorMessage)
        assertEquals(false, viewModel.uiState.value.isSnapshotsRefreshing)
    }

    @Test
    fun createSnapshot_registersOnlyValidUpidAndKeepsTaskNotice() = runTest {
        val api = FakeVmApi(createTaskId = "UPID:lab-node:qmsnapshot:101")
        val tracker = RecordingTaskTracker()
        val viewModel = viewModel(api, tracker)

        viewModel.createSnapshot("before-upgrade", "Before upgrade")
        advanceUntilIdle()

        assertEquals(
            listOf(VMSnapshotCreateRequest("before-upgrade", "Before upgrade")),
            api.createRequests
        )
        assertEquals(
            listOf(TaskReference("lab-node", "UPID:lab-node:qmsnapshot:101")),
            tracker.references
        )
        assertEquals("UPID:lab-node:qmsnapshot:101", viewModel.uiState.value.pendingSnapshotActionNotice?.taskId)
        assertEquals("UPID:lab-node:qmsnapshot:101", viewModel.uiState.value.lastSnapshotTaskNotice?.taskId)
    }

    @Test
    fun invalidTaskId_isNotRegisteredOrExposedForTaskHandoff() = runTest {
        val api = FakeVmApi(createTaskId = "not-a-upid")
        val tracker = RecordingTaskTracker()
        val viewModel = viewModel(api, tracker)

        viewModel.createSnapshot("safe")
        advanceUntilIdle()

        assertEquals(emptyList<TaskReference>(), tracker.references)
        assertNull(viewModel.uiState.value.pendingSnapshotActionNotice?.taskId)
        assertNull(viewModel.uiState.value.lastSnapshotTaskNotice)
    }

    @Test
    fun currentSnapshot_isBlockedBeforeDeleteOrRollbackRepositoryCalls() = runTest {
        val api = FakeVmApi().apply { snapshots = listOf(snapshot("current")) }
        val viewModel = viewModel(api)
        viewModel.loadVirtualMachine()
        advanceUntilIdle()

        val current = viewModel.uiState.value.snapshots.single()
        viewModel.deleteSnapshot(current)
        viewModel.rollbackSnapshot(current)
        advanceUntilIdle()

        assertEquals(emptyList<String>(), api.deleteRequests)
        assertEquals(emptyList<String>(), api.rollbackRequests)
        assertEquals("The current snapshot cannot be changed", viewModel.uiState.value.snapshotErrorMessage)
    }

    @Test
    fun duplicateSnapshotAction_isSuppressedWhileFirstActionIsRunning() = runTest {
        val gate = CompletableDeferred<Unit>()
        val api = FakeVmApi(createGate = gate)
        val viewModel = viewModel(api)

        viewModel.createSnapshot("safe")
        viewModel.createSnapshot("other")

        assertEquals("safe", viewModel.uiState.value.snapshotActionInProgress?.snapshotName)
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(1, api.createRequests.size)
        assertEquals("safe", api.createRequests.single().snapname)
        assertNull(viewModel.uiState.value.snapshotActionInProgress)
    }

    @Test
    fun configEdit_validatesKnownValuesAndSendsOnlyChangedFields() = runTest {
        val api = FakeVmApi()
        val viewModel = viewModel(api)
        viewModel.loadVirtualMachine()
        advanceUntilIdle()

        assertTrue(
            viewModel.validateConfigEdit(" ", "2", "1024", "")
                is VmConfigEditValidation.Invalid
        )
        val onlyCores = (
            viewModel.validateConfigEdit("demo-vm", "3", "1024", "")
                as VmConfigEditValidation.Valid
            ).edit
        assertEquals(VMConfigUpdateRequest(cores = 3), onlyCores.request)
        val validation = viewModel.validateConfigEdit(
            nameInput = "demo-vm-renamed",
            coresInput = "4",
            memoryMbInput = "2048",
            tagsInput = "production"
        )
        val edit = (validation as VmConfigEditValidation.Valid).edit
        assertEquals(
            VmConfigField.values().toList(),
            edit.changedFields
        )

        viewModel.applyConfigEdit(edit)
        advanceUntilIdle()

        assertEquals(
            VMConfigUpdateRequest(
                name = "demo-vm-renamed",
                cores = 4,
                memory = 2048,
                tags = "production"
            ),
            api.configRequests.single()
        )
        assertEquals("demo-vm-renamed", viewModel.uiState.value.virtualMachine?.name)
        assertEquals(4, viewModel.uiState.value.virtualMachine?.cpus)
    }

    @Test
    fun migrationUsesOnlineTargetsExcludesSourceAndRegistersSourceTask() = runTest {
        val api = FakeVmApi(migrationTaskId = "UPID:lab-node:qmmigrate:101")
        val tracker = RecordingTaskTracker()
        val viewModel = viewModel(
            api = api,
            taskTracker = tracker,
            resourceIndexRepository = ResourceIndexRepository(
                FakeResourceIndexApi(
                    listOf(
                        ClusterResourceDto(type = "node", node = "lab-node", status = "online"),
                        ClusterResourceDto(type = "node", node = "pve-b", status = "online"),
                        ClusterResourceDto(type = "node", node = "pve-c", status = "offline")
                    )
                )
            )
        )
        viewModel.loadVirtualMachine()
        advanceUntilIdle()

        assertEquals(listOf("pve-b"), viewModel.uiState.value.migrationTargets)
        assertTrue(viewModel.validateMigrationTarget("lab-node") is MigrationTargetValidation.Invalid)
        viewModel.migrate("pve-b", online = true)
        advanceUntilIdle()

        assertEquals(QemuMigrationRequest(target = "pve-b", online = true), api.migrationRequests.single())
        assertEquals(
            listOf(TaskReference("lab-node", "UPID:lab-node:qmmigrate:101")),
            tracker.references
        )
        assertEquals("UPID:lab-node:qmmigrate:101", viewModel.uiState.value.pendingMigrationNotice?.taskId)
    }

    private fun viewModel(
        api: FakeVmApi,
        taskTracker: TaskTracker? = null,
        resourceIndexRepository: ResourceIndexRepository? = null
    ): VmDetailViewModel {
        return VmDetailViewModel(
            vmid = 101,
            nodeName = "lab-node",
            repository = VmRepository(api),
            taskTracker = taskTracker,
            resourceIndexRepository = resourceIndexRepository
        )
    }

    private class RecordingTaskTracker : TaskTracker {
        private val _tasks = MutableStateFlow<List<TrackedTask>>(emptyList())
        val references = mutableListOf<TaskReference>()
        override val tasks: StateFlow<List<TrackedTask>> = _tasks

        override fun register(
            reference: TaskReference,
            operation: String,
            submittedAtMillis: Long?
        ): TrackedTask {
            references += reference
            return TrackedTask(
                reference = reference,
                operation = operation,
                submittedAtMillis = submittedAtMillis ?: 0L,
                status = TaskTrackingStatus.Submitted
            )
        }

        override fun startForegroundPolling() = Unit
        override fun stopForegroundPolling() = Unit
        override fun clearForSessionChange() = Unit
    }

    private class FakeVmApi(
        private val createTaskId: String = "UPID:lab-node:qmsnapshot:101",
        private val deleteTaskId: String = "UPID:lab-node:qmdelsnapshot:101",
        private val rollbackTaskId: String = "UPID:lab-node:qmrollback:101",
        private val migrationTaskId: String = "UPID:lab-node:qmmigrate:101",
        var createGate: CompletableDeferred<Unit>? = null
    ) : VmApi {
        var snapshots: List<VmSnapshot> = emptyList()
        var snapshotException: Exception? = null
        val createRequests = mutableListOf<VMSnapshotCreateRequest>()
        val deleteRequests = mutableListOf<String>()
        val rollbackRequests = mutableListOf<String>()
        val configRequests = mutableListOf<VMConfigUpdateRequest>()
        val migrationRequests = mutableListOf<QemuMigrationRequest>()

        override suspend fun getVirtualMachines(nodeName: String): ApiResponse<List<VirtualMachine>> {
            return ApiResponse(emptyList())
        }

        override suspend fun getVMStatus(nodeName: String, vmid: Int): ApiResponse<VirtualMachine> {
            return ApiResponse(vm(vmid))
        }

        override suspend fun getVMConfig(nodeName: String, vmid: Int): ApiResponse<Map<String, Any?>> {
            return ApiResponse(emptyMap())
        }

        override suspend fun updateVMConfig(
            nodeName: String,
            vmid: Int,
            request: VMConfigUpdateRequest
        ): PveNullResponse {
            configRequests += request
            return ApiResponse(null)
        }

        override suspend fun migrateVM(
            nodeName: String,
            vmid: Int,
            request: QemuMigrationRequest
        ): ApiResponse<String> {
            migrationRequests += request
            return ApiResponse(migrationTaskId)
        }

        override suspend fun performVMAction(
            nodeName: String,
            vmid: Int,
            action: String
        ): ApiResponse<String> = ApiResponse("UPID:lab-node:$action:$vmid")

        override suspend fun deleteVM(nodeName: String, vmid: Int): ApiResponse<String> {
            return ApiResponse("UPID:lab-node:qmdestroy:$vmid")
        }

        override suspend fun getVMSnapshots(nodeName: String, vmid: Int): ApiResponse<List<VmSnapshot>> {
            snapshotException?.let { throw it }
            return ApiResponse(snapshots)
        }

        override suspend fun createVMSnapshot(
            nodeName: String,
            vmid: Int,
            request: VMSnapshotCreateRequest
        ): ApiResponse<String> {
            createGate?.await()
            createRequests += request
            return ApiResponse(createTaskId)
        }

        override suspend fun deleteVMSnapshot(
            nodeName: String,
            vmid: Int,
            snapshotName: String,
            request: com.proxmoxmobile.data.model.SnapshotDeleteRequest
        ): ApiResponse<String> {
            deleteRequests += snapshotName
            return ApiResponse(deleteTaskId)
        }

        override suspend fun rollbackVMSnapshot(
            nodeName: String,
            vmid: Int,
            snapshotName: String,
            start: Boolean?
        ): ApiResponse<String> {
            rollbackRequests += snapshotName
            return ApiResponse(rollbackTaskId)
        }
    }

    private class FakeResourceIndexApi(
        private val resources: List<ClusterResourceDto>
    ) : ResourceIndexApi {
        override suspend fun getClusterResources(): ApiResponse<List<ClusterResourceDto>> {
            return ApiResponse(resources)
        }
    }

    private companion object {
        fun snapshot(name: String): VmSnapshot {
            return VmSnapshot(
                name = name,
                description = null,
                snaptime = 1L,
                vmstate = 0,
                parent = null
            )
        }

        fun vm(vmid: Int): VirtualMachine {
            return VirtualMachine(
                vmid = vmid,
                name = "demo-vm",
                status = "stopped",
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
                qmpstatus = "stopped",
                running_machine = null,
                running_qemu = null,
                tags = null
            )
        }
    }
}
