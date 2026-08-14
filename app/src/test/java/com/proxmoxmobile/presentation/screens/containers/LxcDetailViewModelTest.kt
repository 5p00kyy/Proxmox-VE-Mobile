package com.proxmoxmobile.presentation.screens.containers

import com.proxmoxmobile.data.lxc.LxcApi
import com.proxmoxmobile.data.lxc.LxcRepository
import com.proxmoxmobile.data.model.ApiResponse
import com.proxmoxmobile.data.model.ClusterResourceDto
import com.proxmoxmobile.data.model.Container
import com.proxmoxmobile.data.model.ContainerConfigUpdateRequest
import com.proxmoxmobile.data.model.LxcMigrationRequest
import com.proxmoxmobile.data.model.LxcSnapshot
import com.proxmoxmobile.data.model.LxcSnapshotCreateRequest
import com.proxmoxmobile.data.model.TaskReference
import com.proxmoxmobile.data.model.PveNullResponse
import com.proxmoxmobile.data.resource.ResourceIndexApi
import com.proxmoxmobile.data.resource.ResourceIndexRepository
import com.proxmoxmobile.data.task.TaskTracker
import com.proxmoxmobile.data.task.TaskTrackingStatus
import com.proxmoxmobile.data.task.TrackedTask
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
class LxcDetailViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun refreshFailure_keepsPreviouslyLoadedSnapshots() = runTest {
        val api = FakeLxcApi().apply {
            snapshots = listOf(snapshot("before-upgrade"))
        }
        val viewModel = viewModel(api)

        viewModel.loadContainer()
        advanceUntilIdle()
        api.snapshotException = IllegalStateException("temporary failure")

        viewModel.loadSnapshots(showLoading = false)
        advanceUntilIdle()

        assertEquals(listOf(snapshot("before-upgrade")), viewModel.uiState.value.snapshots)
        assertEquals("temporary failure", viewModel.uiState.value.snapshotErrorMessage)
        assertEquals(false, viewModel.uiState.value.isSnapshotsRefreshing)
    }

    @Test
    fun createSnapshot_registersValidUpidWithLxcTaskReference() = runTest {
        val tracker = RecordingTaskTracker()
        val api = FakeLxcApi(createTaskId = "UPID:lab-node:vzsnapshot:201")
        val viewModel = viewModel(api, tracker)

        viewModel.createSnapshot("before-upgrade", "Before upgrade")
        advanceUntilIdle()

        assertEquals(
            listOf(LxcSnapshotCreateRequest("before-upgrade", "Before upgrade")),
            api.createRequests
        )
        assertEquals(
            listOf(TaskReference("lab-node", "UPID:lab-node:vzsnapshot:201")),
            tracker.references
        )
        assertEquals("UPID:lab-node:vzsnapshot:201", viewModel.uiState.value.lastSnapshotTaskNotice?.taskId)
    }

    @Test
    fun currentSnapshot_isBlockedAndDuplicateActionDoesNotReachRepository() = runTest {
        val gate = CompletableDeferred<Unit>()
        val api = FakeLxcApi(createGate = gate).apply {
            snapshots = listOf(snapshot("current"))
        }
        val viewModel = viewModel(api)

        viewModel.loadContainer()
        advanceUntilIdle()
        val current = viewModel.uiState.value.snapshots.single()
        viewModel.deleteSnapshot(current)
        viewModel.rollbackSnapshot(current)
        assertEquals(emptyList<String>(), api.deleteRequests)
        assertEquals(emptyList<String>(), api.rollbackRequests)

        api.snapshots = emptyList()
        viewModel.createSnapshot("safe")
        viewModel.createSnapshot("other")
        assertEquals("safe", viewModel.uiState.value.snapshotActionInProgress?.snapshotName)
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(1, api.createRequests.size)
        assertNull(viewModel.uiState.value.snapshotActionInProgress)
    }

    @Test
    fun configEdit_validatesKnownValuesAndSendsOnlyChangedFields() = runTest {
        val api = FakeLxcApi()
        val viewModel = viewModel(api)
        viewModel.loadContainer()
        advanceUntilIdle()

        assertTrue(
            viewModel.validateConfigEdit(" ", "2", "512", "")
                is LxcConfigEditValidation.Invalid
        )
        val onlyCores = (
            viewModel.validateConfigEdit("demo-lxc", "3", "512", "")
                as LxcConfigEditValidation.Valid
            ).edit
        assertEquals(ContainerConfigUpdateRequest(cores = 3), onlyCores.request)
        val validation = viewModel.validateConfigEdit(
            hostnameInput = "demo-lxc-renamed",
            coresInput = "4",
            memoryMbInput = "1024",
            tagsInput = "production"
        )
        val edit = (validation as LxcConfigEditValidation.Valid).edit
        assertEquals(
            LxcConfigField.values().toList(),
            edit.changedFields
        )

        viewModel.applyConfigEdit(edit)
        advanceUntilIdle()

        assertEquals(
            ContainerConfigUpdateRequest(
                hostname = "demo-lxc-renamed",
                cores = 4,
                memory = 1024,
                tags = "production"
            ),
            api.configRequests.single()
        )
        assertEquals("demo-lxc-renamed", viewModel.uiState.value.container?.name)
        assertEquals(4, viewModel.uiState.value.container?.cpus)
    }

    @Test
    fun migrationUsesOnlineTargetsExcludesSourceAndRegistersSourceTask() = runTest {
        val api = FakeLxcApi(migrationTaskId = "UPID:lab-node:vzmigrate:201")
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
        viewModel.loadContainer()
        advanceUntilIdle()

        assertEquals(listOf("pve-b"), viewModel.uiState.value.migrationTargets)
        assertTrue(viewModel.validateMigrationTarget("lab-node") is MigrationTargetValidation.Invalid)
        viewModel.migrate("pve-b", online = true)
        advanceUntilIdle()

        assertEquals(LxcMigrationRequest(target = "pve-b", online = true), api.migrationRequests.single())
        assertEquals(
            listOf(TaskReference("lab-node", "UPID:lab-node:vzmigrate:201")),
            tracker.references
        )
        assertEquals("UPID:lab-node:vzmigrate:201", viewModel.uiState.value.pendingMigrationNotice?.taskId)
    }

    private fun viewModel(
        api: FakeLxcApi,
        taskTracker: TaskTracker? = null,
        resourceIndexRepository: ResourceIndexRepository? = null
    ): LxcDetailViewModel {
        return LxcDetailViewModel(
            vmid = 201,
            nodeName = "lab-node",
            repository = LxcRepository(api),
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

    private class FakeLxcApi(
        private val createTaskId: String = "UPID:lab-node:vzsnapshot:201",
        private val migrationTaskId: String = "UPID:lab-node:vzmigrate:201",
        var createGate: CompletableDeferred<Unit>? = null
    ) : LxcApi {
        var snapshots: List<LxcSnapshot> = emptyList()
        var snapshotException: Exception? = null
        val createRequests = mutableListOf<LxcSnapshotCreateRequest>()
        val deleteRequests = mutableListOf<String>()
        val rollbackRequests = mutableListOf<String>()
        val configRequests = mutableListOf<ContainerConfigUpdateRequest>()
        val migrationRequests = mutableListOf<LxcMigrationRequest>()

        override suspend fun getContainers(nodeName: String): ApiResponse<List<Container>> {
            return ApiResponse(emptyList())
        }

        override suspend fun getContainerStatus(nodeName: String, vmid: Int): ApiResponse<Container> {
            return ApiResponse(container(vmid))
        }

        override suspend fun updateContainerConfig(
            nodeName: String,
            vmid: Int,
            request: ContainerConfigUpdateRequest
        ): PveNullResponse {
            configRequests += request
            return ApiResponse(null)
        }

        override suspend fun migrateContainer(
            nodeName: String,
            vmid: Int,
            request: LxcMigrationRequest
        ): ApiResponse<String> {
            migrationRequests += request
            return ApiResponse(migrationTaskId)
        }

        override suspend fun performContainerAction(
            nodeName: String,
            vmid: Int,
            action: String
        ): ApiResponse<String> = ApiResponse("UPID:lab-node:$action:$vmid")

        override suspend fun deleteContainer(nodeName: String, vmid: Int): ApiResponse<String> {
            return ApiResponse("UPID:lab-node:vzdestroy:$vmid")
        }

        override suspend fun getLXCSnapshots(nodeName: String, vmid: Int): ApiResponse<List<LxcSnapshot>> {
            snapshotException?.let { throw it }
            return ApiResponse(snapshots)
        }

        override suspend fun createLXCSnapshot(
            nodeName: String,
            vmid: Int,
            request: LxcSnapshotCreateRequest
        ): ApiResponse<String> {
            createGate?.await()
            createRequests += request
            return ApiResponse(createTaskId)
        }

        override suspend fun deleteLXCSnapshot(
            nodeName: String,
            vmid: Int,
            snapshotName: String,
            request: com.proxmoxmobile.data.model.SnapshotDeleteRequest
        ): ApiResponse<String> {
            deleteRequests += snapshotName
            return ApiResponse("UPID:lab-node:vzdelsnapshot:$vmid")
        }

        override suspend fun rollbackLXCSnapshot(
            nodeName: String,
            vmid: Int,
            snapshotName: String,
            start: Boolean?
        ): ApiResponse<String> {
            rollbackRequests += snapshotName
            return ApiResponse("UPID:lab-node:vzrollback:$vmid")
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
        fun snapshot(name: String): LxcSnapshot {
            return LxcSnapshot(
                name = name,
                description = null,
                snaptime = 1L,
                vmstate = 0,
                parent = null
            )
        }

        fun container(vmid: Int): Container {
            return Container(
                vmid = vmid,
                name = "demo-lxc",
                status = "stopped",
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
