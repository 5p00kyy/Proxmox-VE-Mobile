package com.proxmoxmobile.data.api

import com.google.gson.reflect.TypeToken
import com.proxmoxmobile.data.model.ApiResponse
import com.proxmoxmobile.data.model.BackupCreateRequest
import com.proxmoxmobile.data.model.ContainerCreateRequest
import com.proxmoxmobile.data.model.LxcDeleteRequest
import com.proxmoxmobile.data.model.LxcRestoreRequest
import com.proxmoxmobile.data.model.LoginRequest
import com.proxmoxmobile.data.model.QemuMigrationRequest
import com.proxmoxmobile.data.model.QemuRestoreRequest
import com.proxmoxmobile.data.model.QemuDeleteRequest
import com.proxmoxmobile.data.model.SnapshotRollbackRequest
import com.proxmoxmobile.data.model.VMConfigUpdateRequest
import com.proxmoxmobile.data.model.VMCreateRequest
import com.proxmoxmobile.data.model.VMSnapshotCreateRequest
import com.proxmoxmobile.data.model.toFormFields
import java.lang.reflect.Method
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.http.FormUrlEncoded
import retrofit2.http.HTTP
import retrofit2.http.POST

class ProxmoxMutationContractTest {
    private val gson = ProxmoxGsonFactory.create()

    @Test
    fun requestDtosUsePveFieldNamesAndOmitUnsetValues() {
        assertEquals(
            mapOf("username" to "root", "password" to "secret", "realm" to "pam"),
            LoginRequest("root", "secret").toFormFields()
        )
        assertEquals(
            mapOf("vmid" to "100", "name" to "web", "memory" to "2048", "net0" to "virtio,bridge=vmbr0"),
            VMCreateRequest(vmid = 100, name = "web", memory = 2048, net0 = "virtio,bridge=vmbr0")
                .toFormFields()
        )
        assertEquals(
            mapOf("vmid" to "101", "ostemplate" to "local:vztmpl/debian.tar.zst", "start" to "1"),
            ContainerCreateRequest(
                vmid = 101,
                ostemplate = "local:vztmpl/debian.tar.zst",
                start = true
            ).toFormFields()
        )
        assertEquals(
            mapOf("memory" to "4096", "delete" to "net0,disk0"),
            VMConfigUpdateRequest(memory = 4096, delete = "net0,disk0").toFormFields()
        )
        assertEquals(
            mapOf("snapname" to "before-upgrade", "vmstate" to "1"),
            VMSnapshotCreateRequest(snapname = "before-upgrade", vmstate = true).toFormFields()
        )
        assertEquals(
            mapOf("target" to "pve2", "targetstorage" to "local-lvm", "online" to "1"),
            QemuMigrationRequest(target = "pve2", targetStorage = "local-lvm", online = true)
                .toFormFields()
        )
        assertEquals(
            mapOf("vmid" to "100", "storage" to "backup"),
            BackupCreateRequest(vmid = "100", storage = "backup").toFormFields()
        )
        assertEquals(
            mapOf("force" to "1", "purge" to "0", "destroy-unreferenced-disks" to "1"),
            QemuDeleteRequest(force = true, purge = false, destroyUnreferencedDisks = true).toFormFields()
        )
        assertEquals(
            mapOf("force" to "1", "purge" to "0"),
            LxcDeleteRequest(force = true, purge = false).toFormFields()
        )
        assertEquals(
            mapOf(
                "vmid" to "102",
                "archive" to "local:backup/vzdump-qemu-100.vma.zst",
                "storage" to "local-lvm",
                "name" to "restored"
            ),
            QemuRestoreRequest(
                vmid = 102,
                archive = "local:backup/vzdump-qemu-100.vma.zst",
                storage = "local-lvm",
                name = "restored"
            ).toFormFields()
        )
        assertEquals(
            mapOf("snapname" to "before-upgrade", "start" to "1"),
            SnapshotRollbackRequest(snapname = "before-upgrade", start = true).toFormFields()
        )
        assertEquals(
            mapOf(
                "vmid" to "101",
                "ostemplate" to "local:backup/vzdump-lxc-100.tar.zst",
                "restore" to "1"
            ),
            LxcRestoreRequest(
                vmid = 101,
                ostemplate = "local:backup/vzdump-lxc-100.tar.zst"
            ).toFormFields()
        )
    }

    @Test
    fun prioritizedMutationMethodsAreFormEncoded() {
        listOf(
            "login",
            "createVM",
            "performVMAction",
            "deleteVM",
            "updateVMConfig",
            "createContainer",
            "performContainerAction",
            "deleteContainer",
            "updateContainerConfig",
            "createBackup",
            "createVMSnapshot",
            "deleteVMSnapshot",
            "rollbackVMSnapshot",
            "updateVMSnapshotConfig",
            "createLXCSnapshot",
            "deleteLXCSnapshot",
            "rollbackLXCSnapshot",
            "updateLXCSnapshotConfig",
            "migrateVM",
            "migrateContainer"
        ).forEach { methodName ->
            assertTrue("$methodName must use form encoding", method(methodName).isAnnotationPresent(FormUrlEncoded::class.java))
        }
    }

    @Test
    fun pveNullMutationResponseParsesJsonNull() {
        val responseType = object : TypeToken<ApiResponse<Unit?>>() {}.type
        val response = gson.fromJson<ApiResponse<Unit?>>("{\"data\":null,\"success\":true}", responseType)

        assertEquals(null, response.data)
    }

    @Test
    fun taskMutationResponseRemainsScalar() {
        val responseType = object : TypeToken<ApiResponse<String>>() {}.type
        val response = gson.fromJson<ApiResponse<String>>(
            "{\"data\":\"UPID:pve:0001:0002:0003:qmstart:100:fixture@pam:\"}",
            responseType
        )

        assertEquals("UPID:pve:0001:0002:0003:qmstart:100:fixture@pam:", response.data)
        assertFalse(response.data.isBlank())
    }

    @Test
    fun snapshotRollbackUsesTheDocumentedResourceRollbackEndpoints() {
        val vmRollback = requireNotNull(method("rollbackVMSnapshot").getAnnotation(POST::class.java))
        val lxcRollback = requireNotNull(method("rollbackLXCSnapshot").getAnnotation(POST::class.java))

        assertEquals(
            "api2/json/nodes/{node}/qemu/{vmid}/rollback",
            vmRollback.value
        )
        assertEquals(
            "api2/json/nodes/{node}/lxc/{vmid}/rollback",
            lxcRollback.value
        )
    }

    @Test
    fun qemuAndLxcDeleteMethodsUseDistinctFormContracts() {
        val qemuDelete = method("deleteVM")
        val lxcDelete = method("deleteContainer")
        val qemuHttp = requireNotNull(qemuDelete.getAnnotation(HTTP::class.java))
        val lxcHttp = requireNotNull(lxcDelete.getAnnotation(HTTP::class.java))

        assertEquals("DELETE", qemuHttp.method)
        assertEquals("api2/json/nodes/{node}/qemu/{vmid}", qemuHttp.path)
        assertEquals("DELETE", lxcHttp.method)
        assertEquals("api2/json/nodes/{node}/lxc/{vmid}", lxcHttp.path)
    }

    private fun method(name: String): Method {
        return ProxmoxApiService::class.java.declaredMethods.single { it.name == name }
    }
}
