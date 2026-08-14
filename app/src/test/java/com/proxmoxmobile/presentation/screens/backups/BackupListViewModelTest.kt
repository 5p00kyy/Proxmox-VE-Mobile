package com.proxmoxmobile.presentation.screens.backups

import com.proxmoxmobile.data.backup.BackupApi
import com.proxmoxmobile.data.backup.BackupEntry
import com.proxmoxmobile.data.backup.BackupRepository
import com.proxmoxmobile.data.backup.BackupResult
import com.proxmoxmobile.data.model.ApiResponse
import com.proxmoxmobile.data.model.Backup
import com.proxmoxmobile.data.model.BackupCreateRequest
import com.proxmoxmobile.data.model.BackupVolumeIdentity
import com.proxmoxmobile.data.model.ClusterResourceDto
import com.proxmoxmobile.data.model.LxcRestoreRequest
import com.proxmoxmobile.data.model.QemuRestoreRequest
import com.proxmoxmobile.data.model.Storage
import com.proxmoxmobile.data.model.StorageContent
import com.proxmoxmobile.data.model.TaskReference
import com.proxmoxmobile.data.resource.ResourceIndexApi
import com.proxmoxmobile.data.resource.ResourceIndexRepository
import com.proxmoxmobile.data.storage.StorageApi
import com.proxmoxmobile.data.storage.StorageRepository
import com.proxmoxmobile.data.task.TaskTracker
import com.proxmoxmobile.data.task.TaskTrackingStatus
import com.proxmoxmobile.data.task.TrackedTask
import com.proxmoxmobile.presentation.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BackupListViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun restoreBlocksVmidCollisionBeforeCallingRepository() = runTest {
        val api = FakeBackupApi()
        val viewModel = viewModel(
            api = api,
            resources = listOf(ClusterResourceDto(type = "qemu", node = "pve", vmid = 100))
        )
        viewModel.loadBackups()
        advanceUntilIdle()

        val entry = viewModel.uiState.value.backupEntries.single()
        val validation = viewModel.validateRestore(entry, 100, "images")
        viewModel.restoreQemu(entry, 100, "images")
        advanceUntilIdle()

        assertTrue(validation is BackupRestoreValidation.Invalid)
        assertTrue(api.qemuRestoreRequests.isEmpty())
        assertTrue(viewModel.uiState.value.actionErrorMessage?.contains("already exists") == true)
    }

    @Test
    fun restoreBlocksWhenResourceIndexFails() = runTest {
        val api = FakeBackupApi()
        val viewModel = viewModel(api = api, resourceFailure = IllegalStateException("index offline"))
        viewModel.loadBackups()
        advanceUntilIdle()

        val entry = viewModel.uiState.value.backupEntries.single()
        val validation = viewModel.validateRestore(entry, 101, "images")

        assertEquals("index offline", (validation as BackupRestoreValidation.Invalid).message)
        viewModel.restoreQemu(entry, 101, "images")
        advanceUntilIdle()
        assertTrue(api.qemuRestoreRequests.isEmpty())
    }

    @Test
    fun restoreFiltersTargetStorageAndRegistersTaskWithoutForce() = runTest {
        val api = FakeBackupApi(qemuRestoreTaskId = "UPID:pve:qmrestore:101")
        val tracker = RecordingTaskTracker()
        val viewModel = viewModel(api = api, taskTracker = tracker)
        viewModel.loadBackups()
        advanceUntilIdle()

        assertEquals(listOf("images"), viewModel.restoreTargetStorages(
            com.proxmoxmobile.data.backup.BackupArchiveType.Qemu
        ).map { it.storage })
        val entry = viewModel.uiState.value.backupEntries.single()
        viewModel.restoreQemu(entry, 101, "images", name = "restored")
        advanceUntilIdle()

        assertEquals(
            QemuRestoreRequest(
                vmid = 101,
                archive = "local:backup/vzdump-qemu-100.vma.zst",
                storage = "images",
                force = null,
                name = "restored"
            ),
            api.qemuRestoreRequests.single()
        )
        assertEquals(
            listOf(TaskReference("pve", "UPID:pve:qmrestore:101")),
            tracker.references
        )
    }

    @Test
    fun lxcRestoreUsesRootdirStorageAndDoesNotEnableForce() = runTest {
        val api = FakeBackupApi()
        val tracker = RecordingTaskTracker()
        val viewModel = viewModel(api, taskTracker = tracker)
        viewModel.loadBackups()
        advanceUntilIdle()
        val entry = BackupEntry(
            storageName = "local",
            backup = Backup(
                volid = "local:backup/vzdump-lxc-200.tar.zst",
                size = 1_024,
                format = "tar",
                ctime = 100,
                content = "backup",
                notes = null
            )
        )

        viewModel.restoreLxc(entry, 201, "rootfs", hostname = "restored-lxc")
        advanceUntilIdle()

        assertEquals(
            LxcRestoreRequest(
                vmid = 201,
                ostemplate = "local:backup/vzdump-lxc-200.tar.zst",
                storage = "rootfs",
                force = null,
                hostname = "restored-lxc",
                restore = true
            ),
            api.lxcRestoreRequests.single()
        )
        assertEquals(listOf(TaskReference("pve", "UPID:pve:vzrestore:201")), tracker.references)
    }

    @Test
    fun createAndDeleteRegisterReturnedTasks() = runTest {
        val api = FakeBackupApi(
            createTaskId = "UPID:pve:vzdump:101",
            deleteTaskId = "UPID:pve:delete:100"
        )
        val tracker = RecordingTaskTracker()
        val viewModel = viewModel(api = api, taskTracker = tracker)

        viewModel.createBackup(BackupCreateRequest(vmid = "101", storage = "local"))
        advanceUntilIdle()
        val entry = viewModel.uiState.value.backupEntries.single()
        viewModel.deleteBackup(entry)
        advanceUntilIdle()

        assertEquals(
            listOf(
                TaskReference("pve", "UPID:pve:vzdump:101"),
                TaskReference("pve", "UPID:pve:delete:100")
            ),
            tracker.references
        )
        assertEquals(BackupVolumeIdentity("local", "backup/vzdump-qemu-100.vma.zst"), api.deletedIdentity)
    }

    private fun viewModel(
        api: FakeBackupApi,
        resources: List<ClusterResourceDto> = emptyList(),
        resourceFailure: Exception? = null,
        taskTracker: TaskTracker? = null
    ): BackupListViewModel {
        return BackupListViewModel(
            nodeName = "pve",
            repository = BackupRepository(api),
            noNodesMessage = "No nodes",
            taskTracker = taskTracker,
            resourceIndexRepository = ResourceIndexRepository(
                FakeResourceApi(resources, resourceFailure)
            ),
            storageRepository = StorageRepository(FakeStorageApi())
        )
    }

    private class FakeBackupApi(
        private val createTaskId: String = "UPID:pve:vzdump:101",
        private val deleteTaskId: String = "UPID:pve:delete:100",
        private val qemuRestoreTaskId: String = "UPID:pve:qmrestore:101"
    ) : BackupApi {
        val qemuRestoreRequests = mutableListOf<QemuRestoreRequest>()
        val lxcRestoreRequests = mutableListOf<LxcRestoreRequest>()
        var deletedIdentity: BackupVolumeIdentity? = null

        override suspend fun getStorages(nodeName: String): ApiResponse<List<Storage>> {
            return ApiResponse(listOf(storage("local", "backup")))
        }

        override suspend fun getStorageContent(
            nodeName: String,
            storageName: String
        ): ApiResponse<List<StorageContent>> {
            return ApiResponse(listOf(content()))
        }

        override suspend fun createBackup(
            nodeName: String,
            request: BackupCreateRequest
        ): ApiResponse<String> = ApiResponse(createTaskId)

        override suspend fun deleteBackup(
            nodeName: String,
            identity: BackupVolumeIdentity
        ): ApiResponse<String?> {
            deletedIdentity = identity
            return ApiResponse(deleteTaskId)
        }

        override suspend fun restoreQemu(
            nodeName: String,
            request: QemuRestoreRequest
        ): ApiResponse<String> {
            qemuRestoreRequests += request
            return ApiResponse(qemuRestoreTaskId)
        }

        override suspend fun restoreLxc(
            nodeName: String,
            request: LxcRestoreRequest
        ): ApiResponse<String> {
            lxcRestoreRequests += request
            return ApiResponse("UPID:pve:vzrestore:201")
        }
    }

    private class FakeResourceApi(
        private val resources: List<ClusterResourceDto>,
        private val failure: Exception?
    ) : ResourceIndexApi {
        override suspend fun getClusterResources(): ApiResponse<List<ClusterResourceDto>> {
            failure?.let { throw it }
            return ApiResponse(resources)
        }
    }

    private class FakeStorageApi : StorageApi {
        override suspend fun getStorages(nodeName: String): ApiResponse<List<Storage>> {
            return ApiResponse(
                listOf(
                    storage("backup-only", "backup"),
                    storage("images", "images"),
                    storage("rootfs", "rootdir"),
                    storage("offline", "images", active = false)
                )
            )
        }

        override suspend fun getStorageContent(
            nodeName: String,
            storageName: String
        ): ApiResponse<List<StorageContent>> = ApiResponse(emptyList())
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
            return TrackedTask(reference, operation, submittedAtMillis ?: 0L, TaskTrackingStatus.Submitted)
        }

        override fun startForegroundPolling() = Unit
        override fun stopForegroundPolling() = Unit
        override fun clearForSessionChange() = Unit
    }

    private companion object {
        fun storage(name: String, content: String, active: Boolean = true): Storage {
            return Storage(
                storage = name,
                type = "dir",
                content = listOf(content),
                nodes = null,
                shared = false,
                active = active,
                available = 1_000,
                used = 100,
                total = 1_100
            )
        }

        fun content(): StorageContent {
            return StorageContent(
                volid = "local:backup/vzdump-qemu-100.vma.zst",
                content = "backup",
                size = 1_024,
                format = "vma",
                ctime = 100,
                notes = null,
                vmid = 100,
                used = null,
                parent = null,
                protectedContent = false
            )
        }
    }
}
