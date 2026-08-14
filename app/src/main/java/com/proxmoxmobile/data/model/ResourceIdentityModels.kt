package com.proxmoxmobile.data.model

enum class GuestType(val apiValue: String) {
    Qemu("qemu"),
    Lxc("lxc")
}

data class GuestIdentity(
    val type: GuestType,
    val node: String,
    val vmid: Int
)

data class StorageVolumeIdentity(
    val storage: String,
    val volume: String
)

data class BackupVolumeIdentity(
    val storage: String,
    val volume: String
)

data class TaskReference(
    val node: String,
    val upid: String
) {
    init {
        require(node.isNotBlank()) { "Task node is required" }
        require(upid.isNotBlank()) { "Task UPID is required" }
    }
}
