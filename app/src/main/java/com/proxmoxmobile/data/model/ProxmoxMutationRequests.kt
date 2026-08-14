package com.proxmoxmobile.data.model

data class VMConfigUpdateRequest(
    val name: String? = null,
    val description: String? = null,
    val cores: Int? = null,
    val sockets: Int? = null,
    val vcpus: Int? = null,
    val memory: Int? = null,
    val balloon: Int? = null,
    val cpu: String? = null,
    val ostype: String? = null,
    val scsihw: String? = null,
    val boot: String? = null,
    val onboot: Boolean? = null,
    val protection: Boolean? = null,
    val agent: String? = null,
    val tags: String? = null,
    val net0: String? = null,
    val scsi0: String? = null,
    val ide2: String? = null,
    val delete: String? = null,
    val digest: String? = null
)

data class ContainerConfigUpdateRequest(
    val hostname: String? = null,
    val description: String? = null,
    val cores: Int? = null,
    val memory: Int? = null,
    val swap: Int? = null,
    val rootfs: String? = null,
    val onboot: Boolean? = null,
    val protection: Boolean? = null,
    val tags: String? = null,
    val net0: String? = null,
    val nameserver: String? = null,
    val searchdomain: String? = null,
    val unprivileged: Boolean? = null,
    val delete: String? = null,
    val digest: String? = null
)

data class VMSnapshotCreateRequest(
    val snapname: String,
    val description: String? = null,
    val vmstate: Boolean? = null
)

data class LxcSnapshotCreateRequest(
    val snapname: String,
    val description: String? = null
)

data class SnapshotRollbackRequest(
    val snapname: String,
    val start: Boolean? = null
)

data class SnapshotDeleteRequest(
    val force: Boolean? = null
)

data class SnapshotConfigUpdateRequest(
    val description: String? = null
)

data class QemuMigrationRequest(
    val target: String,
    val online: Boolean? = null,
    val targetStorage: String? = null,
    val withLocalDisks: Boolean? = null,
    val withConntrackState: Boolean? = null,
    val bwlimit: Int? = null,
    val migrationNetwork: String? = null,
    val migrationType: String? = null,
    val force: Boolean? = null
)

data class LxcMigrationRequest(
    val target: String,
    val online: Boolean? = null,
    val restart: Boolean? = null,
    val targetStorage: String? = null,
    val timeout: Int? = null,
    val bwlimit: Double? = null
)

data class QemuDeleteRequest(
    val force: Boolean? = null,
    val purge: Boolean? = null,
    val destroyUnreferencedDisks: Boolean? = null,
    val skiplock: Boolean? = null
)

data class LxcDeleteRequest(
    val force: Boolean? = null,
    val purge: Boolean? = null
)

data class QemuRestoreRequest(
    val vmid: Int,
    val archive: String,
    val storage: String? = null,
    val force: Boolean? = null,
    val name: String? = null,
    val memory: Int? = null,
    val cores: Int? = null,
    val net0: String? = null
)

data class LxcRestoreRequest(
    val vmid: Int,
    val ostemplate: String,
    val storage: String? = null,
    val force: Boolean? = null,
    val hostname: String? = null,
    val memory: Int? = null,
    val cores: Int? = null,
    val rootfs: String? = null,
    val net0: String? = null,
    val restore: Boolean = true
)

fun LoginRequest.toFormFields(): Map<String, String> = buildMap {
    put("username", username)
    put("password", password)
    putIfNotNull("realm", realm)
    putIfNotNull("otp", otp)
    putIfNotNull("tfa-challenge", tfaChallenge)
}

fun VMCreateRequest.toFormFields(): Map<String, String> = buildMap {
    put("vmid", vmid.toString())
    putIfNotNull("name", name)
    putIfNotNull("cores", cores)
    putIfNotNull("memory", memory)
    putIfNotNull("ostype", ostype)
    putIfNotNull("scsi0", scsi0)
    putIfNotNull("net0", net0)
    putIfNotNull("description", description)
    putIfNotNull("archive", archive)
    putIfNotNull("storage", storage)
    putIfNotNull("force", force)
}

fun ContainerCreateRequest.toFormFields(): Map<String, String> = buildMap {
    put("vmid", vmid.toString())
    put("ostemplate", ostemplate)
    putIfNotNull("hostname", hostname)
    putIfNotNull("cores", cores)
    putIfNotNull("memory", memory)
    putIfNotNull("rootfs", rootfs)
    putIfNotNull("net0", net0)
    putIfNotNull("storage", storage)
    putIfNotNull("password", password)
    putIfNotNull("start", start)
    putIfNotNull("restore", restore)
    putIfNotNull("force", force)
}

fun VMActionRequest.toFormFields(): Map<String, String> = buildMap {
    putIfNotNull("timeout", timeout)
    putIfNotNull("forceStop", forceStop)
    putIfNotNull("keepActive", keepActive)
    putIfNotNull("todisk", todisk)
    putIfNotNull("statestorage", statestorage)
}

fun QemuDeleteRequest.toFormFields(): Map<String, String> = buildMap {
    putIfNotNull("force", force)
    putIfNotNull("purge", purge)
    putIfNotNull("destroy-unreferenced-disks", destroyUnreferencedDisks)
    putIfNotNull("skiplock", skiplock)
}

fun LxcDeleteRequest.toFormFields(): Map<String, String> = buildMap {
    putIfNotNull("force", force)
    putIfNotNull("purge", purge)
}

fun VMConfigUpdateRequest.toFormFields(): Map<String, String> = buildMap {
    putIfNotNull("name", name)
    putIfNotNull("description", description)
    putIfNotNull("cores", cores)
    putIfNotNull("sockets", sockets)
    putIfNotNull("vcpus", vcpus)
    putIfNotNull("memory", memory)
    putIfNotNull("balloon", balloon)
    putIfNotNull("cpu", cpu)
    putIfNotNull("ostype", ostype)
    putIfNotNull("scsihw", scsihw)
    putIfNotNull("boot", boot)
    putIfNotNull("onboot", onboot)
    putIfNotNull("protection", protection)
    putIfNotNull("agent", agent)
    putIfNotNull("tags", tags)
    putIfNotNull("net0", net0)
    putIfNotNull("scsi0", scsi0)
    putIfNotNull("ide2", ide2)
    putIfNotNull("delete", delete)
    putIfNotNull("digest", digest)
}

fun ContainerConfigUpdateRequest.toFormFields(): Map<String, String> = buildMap {
    putIfNotNull("hostname", hostname)
    putIfNotNull("description", description)
    putIfNotNull("cores", cores)
    putIfNotNull("memory", memory)
    putIfNotNull("swap", swap)
    putIfNotNull("rootfs", rootfs)
    putIfNotNull("onboot", onboot)
    putIfNotNull("protection", protection)
    putIfNotNull("tags", tags)
    putIfNotNull("net0", net0)
    putIfNotNull("nameserver", nameserver)
    putIfNotNull("searchdomain", searchdomain)
    putIfNotNull("unprivileged", unprivileged)
    putIfNotNull("delete", delete)
    putIfNotNull("digest", digest)
}

fun VMSnapshotCreateRequest.toFormFields(): Map<String, String> = buildMap {
    put("snapname", snapname)
    putIfNotNull("description", description)
    putIfNotNull("vmstate", vmstate)
}

fun LxcSnapshotCreateRequest.toFormFields(): Map<String, String> = buildMap {
    put("snapname", snapname)
    putIfNotNull("description", description)
}

fun SnapshotRollbackRequest.toFormFields(): Map<String, String> = buildMap {
    put("snapname", snapname)
    putIfNotNull("start", start)
}

fun SnapshotDeleteRequest.toFormFields(): Map<String, String> = buildMap {
    putIfNotNull("force", force)
}

fun SnapshotConfigUpdateRequest.toFormFields(): Map<String, String> = buildMap {
    putIfNotNull("description", description)
}

fun QemuMigrationRequest.toFormFields(): Map<String, String> = buildMap {
    put("target", target)
    putIfNotNull("online", online)
    putIfNotNull("targetstorage", targetStorage)
    putIfNotNull("with-local-disks", withLocalDisks)
    putIfNotNull("with-conntrack-state", withConntrackState)
    putIfNotNull("bwlimit", bwlimit)
    putIfNotNull("migration_network", migrationNetwork)
    putIfNotNull("migration_type", migrationType)
    putIfNotNull("force", force)
}

fun LxcMigrationRequest.toFormFields(): Map<String, String> = buildMap {
    put("target", target)
    putIfNotNull("online", online)
    putIfNotNull("restart", restart)
    putIfNotNull("target-storage", targetStorage)
    putIfNotNull("timeout", timeout)
    putIfNotNull("bwlimit", bwlimit)
}

fun QemuRestoreRequest.toFormFields(): Map<String, String> = buildMap {
    put("vmid", vmid.toString())
    put("archive", archive)
    putIfNotNull("storage", storage)
    putIfNotNull("force", force)
    putIfNotNull("name", name)
    putIfNotNull("memory", memory)
    putIfNotNull("cores", cores)
    putIfNotNull("net0", net0)
}

fun LxcRestoreRequest.toFormFields(): Map<String, String> = buildMap {
    put("vmid", vmid.toString())
    put("ostemplate", ostemplate)
    put("restore", if (restore) "1" else "0")
    putIfNotNull("storage", storage)
    putIfNotNull("force", force)
    putIfNotNull("hostname", hostname)
    putIfNotNull("memory", memory)
    putIfNotNull("cores", cores)
    putIfNotNull("rootfs", rootfs)
    putIfNotNull("net0", net0)
}

fun BackupCreateRequest.toFormFields(): Map<String, String> = buildMap {
    putIfNotNull("vmid", vmid)
    putIfNotNull("storage", storage)
    putIfNotNull("compress", compress)
    putIfNotNull("mode", mode)
    putIfNotNull("notes-template", notesTemplate)
}

private fun MutableMap<String, String>.putIfNotNull(key: String, value: Any?) {
    if (value != null) {
        put(key, when (value) {
            is Boolean -> if (value) "1" else "0"
            else -> value.toString()
        })
    }
}
