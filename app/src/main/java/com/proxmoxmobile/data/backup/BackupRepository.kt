package com.proxmoxmobile.data.backup

import com.proxmoxmobile.data.api.ProxmoxApiService
import com.proxmoxmobile.data.api.createBackup
import com.proxmoxmobile.data.api.restoreContainer
import com.proxmoxmobile.data.api.restoreVM
import com.proxmoxmobile.data.error.AppError
import com.proxmoxmobile.data.error.MutationTaskMissingException
import com.proxmoxmobile.data.error.AppErrorMapper
import com.proxmoxmobile.data.model.ApiResponse
import com.proxmoxmobile.data.model.Backup
import com.proxmoxmobile.data.model.BackupCreateRequest
import com.proxmoxmobile.data.model.BackupVolumeIdentity
import com.proxmoxmobile.data.model.LxcRestoreRequest
import com.proxmoxmobile.data.model.PveOptionalTaskResponse
import com.proxmoxmobile.data.model.PveTaskResponse
import com.proxmoxmobile.data.model.QemuRestoreRequest
import com.proxmoxmobile.data.model.Storage
import com.proxmoxmobile.data.model.StorageContent
import kotlinx.coroutines.CancellationException
import java.util.Locale

private val BACKUP_ARCHIVE_PATTERN = Regex(
    "^([A-Za-z0-9][A-Za-z0-9_.-]*):backup/(vzdump-(qemu|lxc)-([1-9][0-9]*)(?:-[0-9][0-9_-]*)?\\.(vma(?:\\.(?:gz|lzo|zst))?|tar(?:\\.(?:gz|lzo|zst))?))$",
    RegexOption.IGNORE_CASE
)

private val SUPPORTED_QEMU_FORMATS = setOf("vma", "vma.gz", "vma.lzo", "vma.zst")
private val SUPPORTED_LXC_FORMATS = setOf("tar", "tar.gz", "tar.lzo", "tar.zst")

enum class BackupArchiveType {
    Qemu,
    Lxc
}

data class ValidBackupArchive(
    val identity: BackupVolumeIdentity,
    val type: BackupArchiveType,
    val vmid: Int,
    val format: String
)

sealed class BackupArchiveValidation {
    data class Valid(val archive: ValidBackupArchive) : BackupArchiveValidation()
    data class Invalid(val message: String) : BackupArchiveValidation()

    val isValid: Boolean
        get() = this is Valid
}

/** Pure validation for the storage volume identity used by Proxmox backup archives. */
fun validateBackupArchive(
    archive: String,
    expectedType: BackupArchiveType? = null
): BackupArchiveValidation {
    val match = BACKUP_ARCHIVE_PATTERN.matchEntire(archive)
        ?: return BackupArchiveValidation.Invalid("Archive identity is invalid")
    val type = when (match.groupValues[3].lowercase(Locale.ROOT)) {
        "qemu" -> BackupArchiveType.Qemu
        "lxc" -> BackupArchiveType.Lxc
        else -> return BackupArchiveValidation.Invalid("Archive type is unsupported")
    }
    if (expectedType != null && type != expectedType) {
        return BackupArchiveValidation.Invalid("Archive type does not match the restore target")
    }

    val format = match.groupValues[5].lowercase(Locale.ROOT)
    val supportedFormats = when (type) {
        BackupArchiveType.Qemu -> SUPPORTED_QEMU_FORMATS
        BackupArchiveType.Lxc -> SUPPORTED_LXC_FORMATS
    }
    if (format !in supportedFormats) {
        return BackupArchiveValidation.Invalid("Archive format is unsupported")
    }

    val vmid = match.groupValues[4].toIntOrNull()
        ?: return BackupArchiveValidation.Invalid("Archive VMID is invalid")

    return BackupArchiveValidation.Valid(
        ValidBackupArchive(
            identity = BackupVolumeIdentity(
                storage = match.groupValues[1],
                volume = "backup/${match.groupValues[2]}"
            ),
            type = type,
            vmid = vmid,
            format = format
        )
    )
}

fun validateBackupArchive(
    backup: Backup,
    expectedType: BackupArchiveType? = null,
    expectedStorageName: String? = null
): BackupArchiveValidation {
    if (backup.protectedContent) {
        return BackupArchiveValidation.Invalid("Protected backups cannot be used")
    }
    if (!backup.content.equals("backup", ignoreCase = true)) {
        return BackupArchiveValidation.Invalid("Content is not a backup archive")
    }
    if (backup.size < 0 || backup.ctime < 0) {
        return BackupArchiveValidation.Invalid("Backup metadata is invalid")
    }

    val validation = validateBackupArchive(backup.volid, expectedType)
    if (validation !is BackupArchiveValidation.Valid) return validation

    expectedStorageName?.trim()?.takeIf { it.isNotBlank() }?.let { storageName ->
        if (!validation.archive.identity.storage.equals(storageName, ignoreCase = true)) {
            return BackupArchiveValidation.Invalid("Archive storage does not match its inventory")
        }
    }

    val declaredFormat = backup.format.trim().lowercase(Locale.ROOT)
    val acceptedDeclaredFormats = when (validation.archive.type) {
        BackupArchiveType.Qemu -> SUPPORTED_QEMU_FORMATS
        BackupArchiveType.Lxc -> SUPPORTED_LXC_FORMATS
    }
    if (declaredFormat !in acceptedDeclaredFormats) {
        return BackupArchiveValidation.Invalid("Archive format is unsupported")
    }
    if (declaredFormat != validation.archive.format &&
        declaredFormat != validation.archive.format.substringBefore('.')) {
        return BackupArchiveValidation.Invalid("Archive format does not match its identity")
    }
    return validation
}

class BackupRepository(
    private val api: BackupApi
) {
    suspend fun getBackupInventory(nodeName: String): BackupResult<BackupInventory> {
        return runBackupRequest {
            val normalizedNodeName = validateNodeName(nodeName)

            val backupStorages = api.getStorages(normalizedNodeName)
                .data
                .filter { it.isValidBackupStorage() }
                .sortedBy { it.storage }

            val storageErrors = mutableListOf<BackupStorageError>()
            val backups = backupStorages
                .flatMap { storage ->
                    try {
                        api.getStorageContent(normalizedNodeName, storage.storage)
                            .data
                            .filter { it.isValidBackup(storage.storage) }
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

    suspend fun createBackup(
        nodeName: String,
        request: BackupCreateRequest
    ): BackupResult<BackupMutationResult> {
        return runBackupRequest {
            val normalizedNodeName = validateNodeName(nodeName)
            val normalizedRequest = validateCreateRequest(request)
            val response = api.createBackup(normalizedNodeName, normalizedRequest)

            BackupMutationResult(
                action = BackupMutation.Create,
                nodeName = normalizedNodeName,
                vmid = normalizedRequest.vmid?.toIntOrNull(),
                identity = null,
                taskId = response.data.requireProxmoxTaskId()
            )
        }
    }

    suspend fun deleteBackup(
        nodeName: String,
        identity: BackupVolumeIdentity
    ): BackupResult<BackupMutationResult> {
        return runBackupRequest {
            val normalizedNodeName = validateNodeName(nodeName)
            val normalizedIdentity = validateBackupIdentity(identity)
            val response = api.deleteBackup(normalizedNodeName, normalizedIdentity)

            BackupMutationResult(
                action = BackupMutation.Delete,
                nodeName = normalizedNodeName,
                vmid = null,
                identity = normalizedIdentity,
                taskId = response.data.requireProxmoxTaskId()
            )
        }
    }

    suspend fun restoreQemu(
        nodeName: String,
        request: QemuRestoreRequest
    ): BackupResult<BackupMutationResult> {
        return runBackupRequest {
            val normalizedNodeName = validateNodeName(nodeName)
            val normalizedRequest = validateQemuRestoreRequest(request)
            val response = api.restoreQemu(normalizedNodeName, normalizedRequest)

            BackupMutationResult(
                action = BackupMutation.RestoreQemu,
                nodeName = normalizedNodeName,
                vmid = normalizedRequest.vmid,
                identity = null,
                taskId = response.data.requireProxmoxTaskId()
            )
        }
    }

    suspend fun restoreLxc(
        nodeName: String,
        request: LxcRestoreRequest
    ): BackupResult<BackupMutationResult> {
        return runBackupRequest {
            val normalizedNodeName = validateNodeName(nodeName)
            val normalizedRequest = validateLxcRestoreRequest(request)
            val response = api.restoreLxc(normalizedNodeName, normalizedRequest)

            BackupMutationResult(
                action = BackupMutation.RestoreLxc,
                nodeName = normalizedNodeName,
                vmid = normalizedRequest.vmid,
                identity = null,
                taskId = response.data.requireProxmoxTaskId()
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

    private fun StorageContent.isValidBackup(storageName: String): Boolean {
        if (format.isNullOrBlank() || size == null || ctime == null) return false
        return validateBackupArchive(
            backup = Backup(
                volid = volid,
                size = size,
                format = format,
                ctime = ctime,
                content = content,
                notes = notes,
                protectedContent = protectedContent == true
            ),
            expectedStorageName = storageName
        ).isValid
    }

    private fun StorageContent.toBackup(): Backup {
        return Backup(
            volid = volid,
            size = size ?: 0,
            format = format.orEmpty(),
            ctime = ctime ?: 0,
            content = content,
            notes = notes,
            protectedContent = protectedContent == true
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

    private fun validateNodeName(nodeName: String): String {
        return nodeName.trim().also {
            require(it.isNotBlank()) { "Node name is required" }
        }
    }

    private fun validateCreateRequest(request: BackupCreateRequest): BackupCreateRequest {
        return request.copy(
            vmid = request.vmid.normalizedOptional("VMID"),
            storage = request.storage.normalizedOptional("Storage name"),
            compress = request.compress.normalizedOptional("Compression"),
            mode = request.mode.normalizedOptional("Backup mode"),
            notesTemplate = request.notesTemplate.normalizedOptional("Notes template")
        ).also { normalized ->
            normalized.vmid?.let { vmid ->
                require(vmid.toIntOrNull()?.let { it > 0 } == true) {
                    "VMID must be greater than zero"
                }
            }
        }
    }

    private fun validateQemuRestoreRequest(request: QemuRestoreRequest): QemuRestoreRequest {
        require(request.vmid > 0) { "VMID is required" }
        require(request.force != true) { "Force overwrite is not supported" }
        val normalizedArchive = request.archive.trim()
        require(normalizedArchive.isNotBlank()) { "Archive is required" }
        require(
            validateBackupArchive(normalizedArchive, BackupArchiveType.Qemu) is BackupArchiveValidation.Valid
        ) { "Archive identity or format is invalid" }
        return request.copy(
            archive = normalizedArchive,
            storage = request.storage.normalizedOptional("Storage name"),
            name = request.name.normalizedOptional("VM name"),
            net0 = request.net0.normalizedOptional("Network configuration")
        )
    }

    private fun validateLxcRestoreRequest(request: LxcRestoreRequest): LxcRestoreRequest {
        require(request.vmid > 0) { "VMID is required" }
        require(request.force != true) { "Force overwrite is not supported" }
        return request.copy(
            ostemplate = request.ostemplate.trim().also {
                require(it.isNotBlank()) { "Archive is required" }
                require(
                    validateBackupArchive(it, BackupArchiveType.Lxc) is BackupArchiveValidation.Valid
                ) { "Archive identity or format is invalid" }
            },
            storage = request.storage.normalizedOptional("Storage name"),
            hostname = request.hostname.normalizedOptional("Hostname"),
            rootfs = request.rootfs.normalizedOptional("Root filesystem"),
            net0 = request.net0.normalizedOptional("Network configuration")
        )
    }

    private fun validateBackupIdentity(identity: BackupVolumeIdentity): BackupVolumeIdentity {
        val normalized = BackupVolumeIdentity(
            storage = identity.storage.trim().also {
                require(it.isNotBlank()) { "Storage name is required" }
            },
            volume = identity.volume.trim().also {
                require(it.isNotBlank()) { "Backup volume is required" }
            }
        )
        require(
            validateBackupArchive("${normalized.storage}:${normalized.volume}") is BackupArchiveValidation.Valid
        ) { "Backup volume identity is invalid" }
        return normalized
    }

    private fun String?.normalizedOptional(label: String): String? {
        return this?.trim()?.also {
            require(it.isNotBlank()) { "$label must not be blank" }
        }
    }
}

interface BackupApi {
    suspend fun getStorages(nodeName: String): ApiResponse<List<Storage>>

    suspend fun getStorageContent(
        nodeName: String,
        storageName: String
    ): ApiResponse<List<StorageContent>>

    suspend fun createBackup(
        nodeName: String,
        request: BackupCreateRequest
    ): PveTaskResponse {
        throw UnsupportedOperationException("Backup creation is not implemented")
    }

    suspend fun deleteBackup(
        nodeName: String,
        identity: BackupVolumeIdentity
    ): PveOptionalTaskResponse {
        throw UnsupportedOperationException("Backup deletion is not implemented")
    }

    suspend fun restoreQemu(
        nodeName: String,
        request: QemuRestoreRequest
    ): PveTaskResponse {
        throw UnsupportedOperationException("QEMU restore is not implemented")
    }

    suspend fun restoreLxc(
        nodeName: String,
        request: LxcRestoreRequest
    ): PveTaskResponse {
        throw UnsupportedOperationException("LXC restore is not implemented")
    }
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

    override suspend fun createBackup(
        nodeName: String,
        request: BackupCreateRequest
    ): PveTaskResponse {
        return apiService().createBackup(nodeName, request)
    }

    override suspend fun deleteBackup(
        nodeName: String,
        identity: BackupVolumeIdentity
    ): PveOptionalTaskResponse {
        return apiService().deleteBackup(nodeName, identity.storage, identity.volume)
    }

    override suspend fun restoreQemu(
        nodeName: String,
        request: QemuRestoreRequest
    ): PveTaskResponse {
        return apiService().restoreVM(nodeName, request)
    }

    override suspend fun restoreLxc(
        nodeName: String,
        request: LxcRestoreRequest
    ): PveTaskResponse {
        return apiService().restoreContainer(nodeName, request)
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

enum class BackupMutation {
    Create,
    Delete,
    RestoreQemu,
    RestoreLxc
}

data class BackupMutationResult(
    val action: BackupMutation,
    val nodeName: String,
    val vmid: Int?,
    val identity: BackupVolumeIdentity?,
    val taskId: String?
) {
    val upid: String?
        get() = taskId
}

class BackupNotAuthenticatedException : IllegalStateException("Not authenticated")

private fun String?.requireProxmoxTaskId(): String {
    return this?.trim()?.takeIf { it.startsWith("UPID:") }
        ?: throw MutationTaskMissingException()
}
