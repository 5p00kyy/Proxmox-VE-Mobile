package com.proxmoxmobile.data.backup

import com.proxmoxmobile.data.api.ProxmoxApiService
import com.proxmoxmobile.data.error.AppError
import com.proxmoxmobile.data.error.AppErrorMapper
import com.proxmoxmobile.data.model.ApiResponse
import com.proxmoxmobile.data.model.Backup
import com.proxmoxmobile.data.model.Storage
import com.proxmoxmobile.data.model.StorageContent
import kotlinx.coroutines.CancellationException

class BackupRepository(
    private val api: BackupApi
) {
    suspend fun getBackupInventory(nodeName: String): BackupResult<BackupInventory> {
        return runBackupRequest {
            require(nodeName.isNotBlank()) { "Node name is required" }

            val backupStorages = api.getStorages(nodeName)
                .data
                .filter { it.isValidBackupStorage() }
                .sortedBy { it.storage }

            val storageErrors = mutableListOf<BackupStorageError>()
            val backups = backupStorages
                .flatMap { storage ->
                    try {
                        api.getStorageContent(nodeName, storage.storage)
                            .data
                            .filter { it.isValidBackup() }
                            .map { storageContent ->
                                BackupEntry(
                                    storageName = storage.storage,
                                    backup = storageContent.toBackup()
                                )
                            }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        storageErrors += BackupStorageError(
                            storageName = storage.storage,
                            message = e.toBackupError().message
                        )
                        emptyList()
                    }
                }
                .sortedWith(
                    compareByDescending<BackupEntry> { it.backup.ctime }
                        .thenBy { it.backup.volid }
                )

            BackupInventory(
                storages = backupStorages,
                backups = backups,
                storageErrors = storageErrors
            )
        }
    }

    private suspend fun <T> runBackupRequest(block: suspend () -> T): BackupResult<T> {
        return try {
            BackupResult.Success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            BackupResult.Error(e.toBackupError())
        }
    }

    private fun Storage.isValidBackupStorage(): Boolean {
        return storage.isNotBlank() &&
            type.isNotBlank() &&
            content.any { it.equals("backup", ignoreCase = true) || it.equals("vzdump", ignoreCase = true) }
    }

    private fun StorageContent.isValidBackup(): Boolean {
        return volid.isNotBlank() &&
            content.equals("backup", ignoreCase = true) &&
            !format.isNullOrBlank() &&
            (size ?: -1) >= 0 &&
            (ctime ?: -1) >= 0
    }

    private fun StorageContent.toBackup(): Backup {
        return Backup(
            volid = volid,
            size = size ?: 0,
            format = format.orEmpty(),
            ctime = ctime ?: 0,
            content = content,
            notes = notes
        )
    }

    private fun Exception.toBackupError(): AppError {
        return AppErrorMapper.from(
            exception = this,
            defaultMessage = "Backup request failed",
            notFoundMessage = "Backup endpoint not found",
            isNotAuthenticated = { it is BackupNotAuthenticatedException }
        )
    }
}

interface BackupApi {
    suspend fun getStorages(nodeName: String): ApiResponse<List<Storage>>

    suspend fun getStorageContent(
        nodeName: String,
        storageName: String
    ): ApiResponse<List<StorageContent>>
}

class ProxmoxBackupApi(
    private val apiServiceProvider: () -> ProxmoxApiService?
) : BackupApi {
    override suspend fun getStorages(nodeName: String): ApiResponse<List<Storage>> {
        return apiService().getStorages(nodeName)
    }

    override suspend fun getStorageContent(
        nodeName: String,
        storageName: String
    ): ApiResponse<List<StorageContent>> {
        return apiService().getStorageContent(nodeName, storageName)
    }

    private fun apiService(): ProxmoxApiService {
        return apiServiceProvider() ?: throw BackupNotAuthenticatedException()
    }
}

sealed class BackupResult<out T> {
    data class Success<T>(val data: T) : BackupResult<T>()
    data class Error(val error: AppError) : BackupResult<Nothing>() {
        constructor(message: String) : this(AppError.Unknown(message))
        val message: String get() = error.message
    }
}

data class BackupInventory(
    val storages: List<Storage>,
    val backups: List<BackupEntry>,
    val storageErrors: List<BackupStorageError>
)

data class BackupEntry(
    val storageName: String,
    val backup: Backup
)

data class BackupStorageError(
    val storageName: String,
    val message: String
)

class BackupNotAuthenticatedException : IllegalStateException("Not authenticated")
