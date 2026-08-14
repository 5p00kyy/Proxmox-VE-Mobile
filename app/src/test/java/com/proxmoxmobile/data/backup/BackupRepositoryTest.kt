package com.proxmoxmobile.data.backup

import com.proxmoxmobile.data.model.ApiResponse
import com.proxmoxmobile.data.error.AppError
import com.proxmoxmobile.data.model.Backup
import com.proxmoxmobile.data.model.BackupCreateRequest
import com.proxmoxmobile.data.model.BackupVolumeIdentity
import com.proxmoxmobile.data.model.LxcRestoreRequest
import com.proxmoxmobile.data.model.QemuRestoreRequest
import com.proxmoxmobile.data.model.Storage
import com.proxmoxmobile.data.model.StorageContent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupRepositoryTest {
    @Test
    fun archiveValidation_requiresSupportedIdentityPrefixAndFormat() {
        val qemu = validateBackupArchive("local:backup/vzdump-qemu-100.vma.zst")
        val lxc = validateBackupArchive("pbs:backup/vzdump-lxc-200.tar.zst", BackupArchiveType.Lxc)
        val timestamped = validateBackupArchive(
            "local:backup/vzdump-qemu-100-2026_08_14-12_30_00.vma.zst",
            BackupArchiveType.Qemu
        )

        assertTrue(qemu is BackupArchiveValidation.Valid)
        assertEquals(BackupArchiveType.Qemu, (qemu as BackupArchiveValidation.Valid).archive.type)
        assertEquals(100, qemu.archive.vmid)
        assertEquals("vma.zst", qemu.archive.format)
        assertTrue(lxc is BackupArchiveValidation.Valid)
        assertTrue(timestamped is BackupArchiveValidation.Valid)
        assertFalse(
            validateBackupArchive("local:backup/vzdump-qemu-100.qcow2").isValid
        )
        assertFalse(
            validateBackupArchive("local:backup/vzdump-lxc-200.tar.zst", BackupArchiveType.Qemu).isValid
        )
        assertFalse(validateBackupArchive("local:iso/vzdump-qemu-100.vma").isValid)
        assertFalse(validateBackupArchive("local:backup/../vzdump-qemu-100.vma").isValid)
    }

    @Test
    fun archiveValidation_rejectsProtectedAndInvalidMetadata() {
        val protectedBackup = Backup(
            volid = "local:backup/vzdump-qemu-100.vma.zst",
            size = 100,
            format = "vma",
            ctime = 1,
            content = "backup",
            notes = null,
            protectedContent = true
        )
        val invalidBackup = protectedBackup.copy(protectedContent = false, size = -1)

        assertFalse(validateBackupArchive(protectedBackup).isValid)
        assertFalse(validateBackupArchive(invalidBackup).isValid)
    }

    @Test
    fun getBackupInventory_filtersBackupStorageAndInvalidRows() = runBlocking {
        val api = FakeBackupApi(
            storages = listOf(
                storage(storage = "iso-store", content = listOf("iso")),
                storage(storage = "local", content = listOf("backup", "iso")),
                storage(storage = "pbs", content = listOf("vzdump")),
                storage(storage = "", content = listOf("backup"))
            ),
            backupsByStorage = mapOf(
                "local" to listOf(
                    backup(volid = "local:backup/vzdump-qemu-100.vma.zst", ctime = 10),
                    backup(volid = "local:backup/vzdump-qemu-102.vma.zst", protectedContent = true),
                    backup(volid = "", ctime = 30),
                    backup(volid = "local:iso/debian.iso", content = "iso"),
                    backup(volid = "local:backup/missing-format.vma.zst", format = null)
                ),
                "pbs" to listOf(
                    backup(volid = "pbs:backup/vzdump-qemu-101.vma.zst", ctime = 20),
                    backup(volid = "pbs:backup/negative-size.vma.zst", size = -1)
                )
            )
        )
        val repository = BackupRepository(api)

        val result = repository.getBackupInventory("pve")

        assertTrue(result is BackupResult.Success)
        val inventory = (result as BackupResult.Success).data
        assertEquals(listOf("local", "pbs"), inventory.storages.map { it.storage })
        assertEquals(
            listOf(
                "pbs:backup/vzdump-qemu-101.vma.zst",
                "local:backup/vzdump-qemu-100.vma.zst"
            ),
            inventory.backups.map { it.backup.volid }
        )
        assertEquals(listOf("local", "pbs"), api.contentRequests)
    }

    @Test
    fun getBackupInventory_returnsPartialStorageFailuresWithSuccessfulBackups() = runBlocking {
        val repository = BackupRepository(
            FakeBackupApi(
                storages = listOf(
                    storage(storage = "local"),
                    storage(storage = "backup-nfs")
                ),
                backupsByStorage = mapOf(
                    "local" to listOf(backup(volid = "local:backup/vzdump-qemu-100.vma.zst"))
                ),
                failingStorageNames = setOf("backup-nfs")
            )
        )

        val result = repository.getBackupInventory("pve")

        assertTrue(result is BackupResult.Success)
        val inventory = (result as BackupResult.Success).data
        assertEquals(listOf("local:backup/vzdump-qemu-100.vma.zst"), inventory.backups.map { it.backup.volid })
        assertEquals(listOf("backup-nfs"), inventory.storageErrors.map { it.storageName })
    }

    @Test
    fun getBackupInventory_reportsMissingApiServiceAsNotAuthenticated() = runBlocking {
        val repository = BackupRepository(ProxmoxBackupApi { null })

        val result = repository.getBackupInventory("pve")

        assertTrue(result is BackupResult.Error)
        assertEquals("Not authenticated", (result as BackupResult.Error).message)
    }

    @Test
    fun getBackupInventory_reportsBlankNodeAsInvalidRequest() = runBlocking {
        val repository = BackupRepository(FakeBackupApi())

        val result = repository.getBackupInventory(" ")

        assertTrue(result is BackupResult.Error)
        assertEquals("Node name is required", (result as BackupResult.Error).message)
    }

    @Test
    fun getBackupInventory_doesNotConvertCancellationIntoPartialSuccess() {
        assertThrows(CancellationException::class.java) {
            runBlocking {
                BackupRepository(
                    FakeBackupApi(
                        failingStorageNames = setOf("local"),
                        storageException = CancellationException("cancelled")
                    )
                ).getBackupInventory("pve")
            }
        }
    }

    @Test
    fun createBackup_normalizesNodeAndRequestAndReturnsTask() = runBlocking {
        val api = FakeBackupApi(createTaskId = "  UPID:fixture:123:vzdump:100  ")
        val repository = BackupRepository(api)
        val request = BackupCreateRequest(
            vmid = "100",
            storage = " local ",
            compress = "zstd",
            mode = "snapshot",
            notesTemplate = "nightly"
        )

        val result = repository.createBackup(" pve ", request)

        assertTrue(result is BackupResult.Success)
        assertEquals(
            BackupMutationResult(
                action = BackupMutation.Create,
                nodeName = "pve",
                vmid = 100,
                identity = null,
                taskId = "UPID:fixture:123:vzdump:100"
            ),
            (result as BackupResult.Success).data
        )
        assertEquals(
            request.copy(storage = "local"),
            api.createRequests.single().second
        )
        assertEquals("pve", api.createRequests.single().first)
    }

    @Test
    fun asyncMutations_reportUnknownOutcomeWhenTaskIdIsMissingOrInvalid() = runBlocking {
        val api = FakeBackupApi(
            createTaskId = "not-a-upid",
            deleteTaskId = null,
            qemuRestoreTaskId = "not-a-upid",
            lxcRestoreTaskId = "not-a-upid"
        )
        val repository = BackupRepository(api)
        val identity = BackupVolumeIdentity(
            storage = " local ",
            volume = " backup/vzdump-qemu-100.vma.zst "
        )

        val results = listOf(
            repository.createBackup("pve", BackupCreateRequest(vmid = "100", storage = "local")),
            repository.deleteBackup(" pve ", identity),
            repository.restoreQemu(
                "pve",
                QemuRestoreRequest(vmid = 101, archive = "local:backup/vzdump-qemu-100.vma.zst")
            ),
            repository.restoreLxc(
                "pve",
                LxcRestoreRequest(vmid = 201, ostemplate = "local:backup/vzdump-lxc-200.tar.zst")
            )
        )

        results.forEach { result ->
            assertTrue(result is BackupResult.Error)
            assertTrue((result as BackupResult.Error).error is AppError.UnknownOutcome)
        }
        assertEquals(
            Triple("pve", "local", "backup/vzdump-qemu-100.vma.zst"),
            api.deleteRequests.single()
        )
    }

    @Test
    fun restoreQemuAndLxc_forwardNormalizedRestoreRequests() = runBlocking {
        val api = FakeBackupApi(
            qemuRestoreTaskId = "UPID:fixture:123:qmrestore:101",
            lxcRestoreTaskId = "UPID:fixture:123:vzrestore:201"
        )
        val repository = BackupRepository(api)
        val qemuRequest = QemuRestoreRequest(
            vmid = 101,
            archive = " local:backup/vzdump-qemu-100.vma.zst ",
            storage = " local "
        )
        val lxcRequest = LxcRestoreRequest(
            vmid = 201,
            ostemplate = " local:backup/vzdump-lxc-200.tar.zst ",
            storage = " local "
        )

        val qemuResult = repository.restoreQemu(" pve ", qemuRequest)
        val lxcResult = repository.restoreLxc(" pve ", lxcRequest)

        assertEquals("UPID:fixture:123:qmrestore:101", (qemuResult as BackupResult.Success).data.taskId)
        assertEquals(BackupMutation.RestoreQemu, (qemuResult as BackupResult.Success).data.action)
        assertEquals(
            qemuRequest.copy(archive = "local:backup/vzdump-qemu-100.vma.zst", storage = "local"),
            api.qemuRestoreRequests.single().second
        )
        assertEquals("UPID:fixture:123:vzrestore:201", (lxcResult as BackupResult.Success).data.taskId)
        assertEquals(BackupMutation.RestoreLxc, (lxcResult as BackupResult.Success).data.action)
        assertEquals(
            lxcRequest.copy(ostemplate = "local:backup/vzdump-lxc-200.tar.zst", storage = "local"),
            api.lxcRestoreRequests.single().second
        )
    }

    @Test
    fun backupMutations_validateIdentityAndTargetsBeforeCallingApi() = runBlocking {
        val api = FakeBackupApi()
        val repository = BackupRepository(api)

        val results = listOf(
            repository.createBackup(" ", BackupCreateRequest()),
            repository.createBackup("pve", BackupCreateRequest(storage = " ")),
            repository.deleteBackup("pve", BackupVolumeIdentity(" ", "backup/file")),
            repository.deleteBackup("pve", BackupVolumeIdentity("local", " ")),
            repository.restoreQemu("pve", QemuRestoreRequest(vmid = 0, archive = "archive")),
            repository.restoreQemu("pve", QemuRestoreRequest(vmid = 100, archive = " ")),
            repository.restoreLxc("pve", LxcRestoreRequest(vmid = 0, ostemplate = "archive")),
            repository.restoreLxc("pve", LxcRestoreRequest(vmid = 200, ostemplate = " "))
        )

        assertEquals("Node name is required", (results[0] as BackupResult.Error).message)
        assertEquals("Storage name must not be blank", (results[1] as BackupResult.Error).message)
        assertEquals("Storage name is required", (results[2] as BackupResult.Error).message)
        assertEquals("Backup volume is required", (results[3] as BackupResult.Error).message)
        assertEquals("VMID is required", (results[4] as BackupResult.Error).message)
        assertEquals("Archive is required", (results[5] as BackupResult.Error).message)
        assertEquals("VMID is required", (results[6] as BackupResult.Error).message)
        assertEquals("Archive is required", (results[7] as BackupResult.Error).message)
        assertTrue(api.createRequests.isEmpty())
        assertTrue(api.deleteRequests.isEmpty())
        assertTrue(api.qemuRestoreRequests.isEmpty())
        assertTrue(api.lxcRestoreRequests.isEmpty())
    }

    @Test
    fun restoreRejectsForceOverwriteEvenWhenRequestedDirectly() = runBlocking {
        val api = FakeBackupApi()
        val repository = BackupRepository(api)

        val qemuResult = repository.restoreQemu(
            "pve",
            QemuRestoreRequest(
                vmid = 101,
                archive = "local:backup/vzdump-qemu-100.vma.zst",
                force = true
            )
        )
        val lxcResult = repository.restoreLxc(
            "pve",
            LxcRestoreRequest(
                vmid = 201,
                ostemplate = "local:backup/vzdump-lxc-200.tar.zst",
                force = true
            )
        )

        assertEquals("Force overwrite is not supported", (qemuResult as BackupResult.Error).message)
        assertEquals("Force overwrite is not supported", (lxcResult as BackupResult.Error).message)
        assertTrue(api.qemuRestoreRequests.isEmpty())
        assertTrue(api.lxcRestoreRequests.isEmpty())
    }

    private class FakeBackupApi(
        private val storages: List<Storage> = listOf(storage()),
        private val backupsByStorage: Map<String, List<StorageContent>> = mapOf(
            "local" to listOf(backup())
        ),
        private val failingStorageNames: Set<String> = emptySet(),
        private val storageException: Exception = RuntimeException("storage unavailable"),
        private val createTaskId: String = "UPID:fixture:123:vzdump:100",
        private val deleteTaskId: String? = "UPID:fixture:123:delete:100",
        private val qemuRestoreTaskId: String = "UPID:fixture:123:qmrestore:100",
        private val lxcRestoreTaskId: String = "UPID:fixture:123:vzrestore:200"
    ) : BackupApi {
        val contentRequests = mutableListOf<String>()
        val createRequests = mutableListOf<Pair<String, BackupCreateRequest>>()
        val deleteRequests = mutableListOf<Triple<String, String, String>>()
        val qemuRestoreRequests = mutableListOf<Pair<String, QemuRestoreRequest>>()
        val lxcRestoreRequests = mutableListOf<Pair<String, LxcRestoreRequest>>()

        override suspend fun getStorages(nodeName: String): ApiResponse<List<Storage>> {
            return ApiResponse(storages)
        }

        override suspend fun getStorageContent(
            nodeName: String,
            storageName: String
        ): ApiResponse<List<StorageContent>> {
            contentRequests += storageName
            if (storageName in failingStorageNames) {
                throw storageException
            }
            return ApiResponse(backupsByStorage[storageName].orEmpty())
        }

        override suspend fun createBackup(
            nodeName: String,
            request: BackupCreateRequest
        ): ApiResponse<String> {
            createRequests += nodeName to request
            return ApiResponse(createTaskId)
        }

        override suspend fun deleteBackup(
            nodeName: String,
            identity: BackupVolumeIdentity
        ): ApiResponse<String?> {
            deleteRequests += Triple(nodeName, identity.storage, identity.volume)
            return ApiResponse(deleteTaskId)
        }

        override suspend fun restoreQemu(
            nodeName: String,
            request: QemuRestoreRequest
        ): ApiResponse<String> {
            qemuRestoreRequests += nodeName to request
            return ApiResponse(qemuRestoreTaskId)
        }

        override suspend fun restoreLxc(
            nodeName: String,
            request: LxcRestoreRequest
        ): ApiResponse<String> {
            lxcRestoreRequests += nodeName to request
            return ApiResponse(lxcRestoreTaskId)
        }
    }

    companion object {
        private fun storage(
            storage: String = "local",
            content: List<String> = listOf("backup")
        ): Storage {
            return Storage(
                storage = storage,
                type = "dir",
                content = content,
                nodes = null,
                shared = false,
                active = true,
                available = 10L * 1024L * 1024L * 1024L,
                used = 2L * 1024L * 1024L * 1024L,
                total = 12L * 1024L * 1024L * 1024L
            )
        }

        private fun backup(
            volid: String = "local:backup/vzdump-qemu-100.vma.zst",
            content: String = "backup",
            format: String? = "vma",
            size: Long = 1024L * 1024L,
            ctime: Long = 100,
            protectedContent: Boolean? = null
        ): StorageContent {
            return StorageContent(
                volid = volid,
                content = content,
                size = size,
                format = format,
                ctime = ctime,
                notes = null,
                vmid = null,
                used = null,
                parent = null,
                protectedContent = protectedContent
            )
        }
    }
}
