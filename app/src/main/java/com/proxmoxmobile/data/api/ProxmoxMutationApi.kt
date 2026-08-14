package com.proxmoxmobile.data.api

import com.proxmoxmobile.data.model.BackupCreateRequest
import com.proxmoxmobile.data.model.ContainerConfigUpdateRequest
import com.proxmoxmobile.data.model.ContainerCreateRequest
import com.proxmoxmobile.data.model.LxcMigrationRequest
import com.proxmoxmobile.data.model.LxcDeleteRequest
import com.proxmoxmobile.data.model.LxcRestoreRequest
import com.proxmoxmobile.data.model.LxcSnapshotCreateRequest
import com.proxmoxmobile.data.model.QemuMigrationRequest
import com.proxmoxmobile.data.model.QemuRestoreRequest
import com.proxmoxmobile.data.model.SnapshotConfigUpdateRequest
import com.proxmoxmobile.data.model.SnapshotDeleteRequest
import com.proxmoxmobile.data.model.SnapshotRollbackRequest
import com.proxmoxmobile.data.model.VMActionRequest
import com.proxmoxmobile.data.model.QemuDeleteRequest
import com.proxmoxmobile.data.model.VMConfigUpdateRequest
import com.proxmoxmobile.data.model.VMCreateRequest
import com.proxmoxmobile.data.model.VMSnapshotCreateRequest
import com.proxmoxmobile.data.model.toFormFields

suspend fun ProxmoxApiService.createVM(node: String, request: VMCreateRequest) =
    createVM(node, request.toFormFields())

suspend fun ProxmoxApiService.performVMAction(node: String, vmid: Int, request: VMActionRequest) =
    performVMAction(node, vmid, request.action, request.toFormFields())

suspend fun ProxmoxApiService.deleteVM(node: String, vmid: Int, request: QemuDeleteRequest) =
    deleteVM(node, vmid, request.toFormFields())

suspend fun ProxmoxApiService.updateVMConfig(node: String, vmid: Int, request: VMConfigUpdateRequest) =
    updateVMConfig(node, vmid, request.toFormFields())

suspend fun ProxmoxApiService.createContainer(node: String, request: ContainerCreateRequest) =
    createContainer(node, request.toFormFields())

suspend fun ProxmoxApiService.performContainerAction(
    node: String,
    vmid: Int,
    action: String,
    request: VMActionRequest = VMActionRequest(action)
) = performContainerAction(node, vmid, action, request.toFormFields())

suspend fun ProxmoxApiService.deleteContainer(node: String, vmid: Int, request: LxcDeleteRequest) =
    deleteContainer(node, vmid, request.toFormFields())

suspend fun ProxmoxApiService.updateContainerConfig(
    node: String,
    vmid: Int,
    request: ContainerConfigUpdateRequest
) = updateContainerConfig(node, vmid, request.toFormFields())

suspend fun ProxmoxApiService.createBackup(node: String, request: BackupCreateRequest) =
    createBackup(node, request.toFormFields())

suspend fun ProxmoxApiService.createVMSnapshot(
    node: String,
    vmid: Int,
    request: VMSnapshotCreateRequest
) = createVMSnapshot(node, vmid, request.toFormFields())

suspend fun ProxmoxApiService.deleteVMSnapshot(
    node: String,
    vmid: Int,
    snapname: String,
    request: SnapshotDeleteRequest = SnapshotDeleteRequest()
) = deleteVMSnapshot(node, vmid, snapname, request.toFormFields())

suspend fun ProxmoxApiService.rollbackVMSnapshot(
    node: String,
    vmid: Int,
    snapname: String,
    start: Boolean? = null
) = rollbackVMSnapshot(node, vmid, SnapshotRollbackRequest(snapname, start).toFormFields())

suspend fun ProxmoxApiService.updateVMSnapshotConfig(
    node: String,
    vmid: Int,
    snapname: String,
    request: SnapshotConfigUpdateRequest
) = updateVMSnapshotConfig(node, vmid, snapname, request.toFormFields())

suspend fun ProxmoxApiService.createLXCSnapshot(
    node: String,
    vmid: Int,
    request: LxcSnapshotCreateRequest
) = createLXCSnapshot(node, vmid, request.toFormFields())

suspend fun ProxmoxApiService.deleteLXCSnapshot(
    node: String,
    vmid: Int,
    snapname: String,
    request: SnapshotDeleteRequest = SnapshotDeleteRequest()
) = deleteLXCSnapshot(node, vmid, snapname, request.toFormFields())

suspend fun ProxmoxApiService.rollbackLXCSnapshot(
    node: String,
    vmid: Int,
    snapname: String,
    start: Boolean? = null
) = rollbackLXCSnapshot(node, vmid, SnapshotRollbackRequest(snapname, start).toFormFields())

suspend fun ProxmoxApiService.updateLXCSnapshotConfig(
    node: String,
    vmid: Int,
    snapname: String,
    request: SnapshotConfigUpdateRequest
) = updateLXCSnapshotConfig(node, vmid, snapname, request.toFormFields())

suspend fun ProxmoxApiService.migrateVM(node: String, vmid: Int, request: QemuMigrationRequest) =
    migrateVM(node, vmid, request.toFormFields())

suspend fun ProxmoxApiService.migrateContainer(node: String, vmid: Int, request: LxcMigrationRequest) =
    migrateContainer(node, vmid, request.toFormFields())

suspend fun ProxmoxApiService.restoreVM(node: String, request: QemuRestoreRequest) =
    createVM(node, request.toFormFields())

suspend fun ProxmoxApiService.restoreContainer(node: String, request: LxcRestoreRequest) =
    createContainer(node, request.toFormFields())
