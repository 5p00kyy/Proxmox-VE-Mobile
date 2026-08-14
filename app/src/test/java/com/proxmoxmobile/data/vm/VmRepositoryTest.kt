package com.proxmoxmobile.data.vm

import com.proxmoxmobile.data.model.ApiResponse
import com.proxmoxmobile.data.error.AppError
import com.proxmoxmobile.data.model.QemuMigrationRequest
import com.proxmoxmobile.data.model.PveNullResponse
import com.proxmoxmobile.data.model.SnapshotConfigUpdateRequest
import com.proxmoxmobile.data.model.SnapshotDeleteRequest
import com.proxmoxmobile.data.model.VMConfigUpdateRequest
import com.proxmoxmobile.data.model.VMCreateRequest
import com.proxmoxmobile.data.model.VirtualMachine
import com.proxmoxmobile.data.model.VMSnapshotCreateRequest
import com.proxmoxmobile.data.model.VmSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VmRepositoryTest {
    @Test
    fun getVirtualMachines_filtersInvalidPayloadRows() = runBlocking {
        val repository = VmRepository(
            FakeVmApi(
                vms = listOf(
                    vm(vmid = 100, name = "db", status = "running"),
                    vm(vmid = 0, name = "invalid-id", status = "running"),
                    vm(vmid = 101, name = "", status = "running"),
                    vm(vmid = 102, name = "missing-status", status = "")
                )
            )
        )

        val result = repository.getVirtualMachines("pve")

        assertTrue(result is VmResult.Success)
        val vms = (result as VmResult.Success).data
        assertEquals(1, vms.size)
        assertEquals(100, vms.single().vmid)
    }

    @Test
    fun createVirtualMachine_normalizesIdentityForwardsRequestAndReturnsTask() = runBlocking {
        val api = FakeVmApi(createTaskId = "  UPID:fixture:123:qmcreate:100  ")
        val repository = VmRepository(api)
        val request = VMCreateRequest(
            vmid = 100,
            name = " web ",
            memory = 2048,
            scsi0 = " local-lvm:32 ",
            net0 = " virtio,bridge=vmbr0 "
        )

        val result = repository.createVirtualMachine(" pve ", request)

        assertTrue(result is VmResult.Success)
        assertEquals(
            VmCreateResult(
                nodeName = "pve",
                vmid = 100,
                taskId = "UPID:fixture:123:qmcreate:100"
            ),
            (result as VmResult.Success).data
        )
        assertEquals(
            "pve" to request.copy(name = "web"),
            api.createRequests.single()
        )
    }

    @Test
    fun createVirtualMachine_requiresValidIdentityBeforeCallingApi() = runBlocking {
        val api = FakeVmApi()
        val repository = VmRepository(api)
        val validRequest = VMCreateRequest(vmid = 100, name = "web")

        val results = listOf(
            repository.createVirtualMachine(" ", validRequest),
            repository.createVirtualMachine("pve", validRequest.copy(vmid = 0)),
            repository.createVirtualMachine("pve", validRequest.copy(name = " "))
        )

        assertEquals("Node name is required", (results[0] as VmResult.Error).message)
        assertEquals("VMID is required", (results[1] as VmResult.Error).message)
        assertEquals("VM name is required", (results[2] as VmResult.Error).message)
        assertTrue(api.createRequests.isEmpty())
    }

    @Test
    fun performAction_returnsTaskId() = runBlocking {
        val api = FakeVmApi(actionTaskId = "UPID:fixture:123:start:100")
        val repository = VmRepository(api)

        val result = repository.performAction("pve", 100, VmPowerAction.Start)

        assertTrue(result is VmResult.Success)
        val action = (result as VmResult.Success).data
        assertEquals(VmPowerAction.Start, action.action)
        assertEquals(100, action.vmid)
        assertEquals("UPID:fixture:123:start:100", action.taskId)
        assertEquals(listOf("start"), api.actionRequests)
    }

    @Test
    fun performAction_sendsRebootApiValue() = runBlocking {
        val api = FakeVmApi(actionTaskId = "UPID:fixture:123:reboot:100")
        val repository = VmRepository(api)

        val result = repository.performAction("pve", 100, VmPowerAction.Reboot)

        assertTrue(result is VmResult.Success)
        val action = (result as VmResult.Success).data
        assertEquals(VmPowerAction.Reboot, action.action)
        assertEquals("UPID:fixture:123:reboot:100", action.taskId)
        assertEquals(listOf("reboot"), api.actionRequests)
    }

    @Test
    fun performAction_sendsShutdownApiValue() = runBlocking {
        val api = FakeVmApi(actionTaskId = "UPID:fixture:123:shutdown:100")
        val repository = VmRepository(api)

        val result = repository.performAction("pve", 100, VmPowerAction.Shutdown)

        assertTrue(result is VmResult.Success)
        val action = (result as VmResult.Success).data
        assertEquals(VmPowerAction.Shutdown, action.action)
        assertEquals("UPID:fixture:123:shutdown:100", action.taskId)
        assertEquals(listOf("shutdown"), api.actionRequests)
    }

    @Test
    fun asyncMutations_reportUnknownOutcomeWhenTaskIdIsInvalid() = runBlocking {
        val validRepository = VmRepository(FakeVmApi(actionTaskId = "  UPID:fixture:123:start:100  "))
        val invalidRepository = VmRepository(
            FakeVmApi(
                vms = listOf(vm(status = "stopped")),
                createTaskId = "not-a-upid",
                actionTaskId = "not-a-upid",
                deleteTaskId = "not-a-upid",
                createSnapshotTaskId = "not-a-upid",
                deleteSnapshotTaskId = "not-a-upid",
                rollbackSnapshotTaskId = "not-a-upid",
                migrationTaskId = "not-a-upid"
            )
        )

        val validResult = validRepository.performAction("pve", 100, VmPowerAction.Start)
        val invalidResults = listOf(
            invalidRepository.createVirtualMachine("pve", VMCreateRequest(vmid = 100, name = "web")),
            invalidRepository.performAction("pve", 100, VmPowerAction.Start),
            invalidRepository.deleteVirtualMachine("pve", 100),
            invalidRepository.createSnapshot("pve", 100, VMSnapshotCreateRequest("snapshot")),
            invalidRepository.deleteSnapshot("pve", 100, "snapshot"),
            invalidRepository.rollbackSnapshot("pve", 100, "snapshot"),
            invalidRepository.migrateVM("pve-a", 100, QemuMigrationRequest(target = "pve-b"))
        )

        assertEquals("UPID:fixture:123:start:100", (validResult as VmResult.Success).data.taskId)
        invalidResults.forEach { result ->
            assertTrue(result is VmResult.Error)
            assertTrue((result as VmResult.Error).error is AppError.UnknownOutcome)
        }
    }

    @Test
    fun deleteVirtualMachine_returnsTaskIdAndUsesDeleteEndpoint() = runBlocking {
        val api = FakeVmApi(
            vms = listOf(vm(status = "stopped")),
            deleteTaskId = "UPID:fixture:123:qmdestroy:100"
        )
        val repository = VmRepository(api)

        val result = repository.deleteVirtualMachine("pve", 100)

        assertTrue(result is VmResult.Success)
        val action = (result as VmResult.Success).data
        assertEquals(VmPowerAction.Delete, action.action)
        assertEquals(100, action.vmid)
        assertEquals("UPID:fixture:123:qmdestroy:100", action.taskId)
        assertEquals(listOf(100), api.deleteRequests)
        assertEquals(emptyList<String>(), api.actionRequests)
    }

    @Test
    fun deleteVirtualMachine_rechecksStoppedStateOnTheRequestedNode() = runBlocking {
        val api = FakeVmApi(
            vmsByNode = mapOf("pve-a" to listOf(vm(status = "running")))
        )

        val result = VmRepository(api).deleteVirtualMachine("pve-a", 100)

        assertTrue(result is VmResult.Error)
        assertEquals("VM must be stopped before deletion", (result as VmResult.Error).message)
        assertEquals(listOf("pve-a"), api.statusRequests)
        assertTrue(api.deleteRequests.isEmpty())
    }

    @Test
    fun getVirtualMachineDetail_usesRequestedNode() = runBlocking {
        val api = FakeVmApi(
            vmsByNode = mapOf(
                "pve-a" to listOf(vm(vmid = 100, name = "on-a")),
                "pve-b" to listOf(vm(vmid = 100, name = "on-b"))
            )
        )
        val repository = VmRepository(api)

        val result = repository.getVirtualMachineDetail(
            nodeName = "pve-b",
            vmid = 100
        )

        assertTrue(result is VmResult.Success)
        val detail = (result as VmResult.Success).data
        assertEquals("pve-b", detail.nodeName)
        assertEquals("on-b", detail.virtualMachine.name)
        assertEquals(listOf("pve-b"), api.statusRequests)
    }

    @Test
    fun getVirtualMachineDetail_doesNotProbeOtherNodes() = runBlocking {
        val api = FakeVmApi(
            vmsByNode = mapOf(
                "pve-a" to emptyList(),
                "pve-b" to listOf(vm(vmid = 101, name = "web"))
            )
        )
        val repository = VmRepository(api)

        val result = repository.getVirtualMachineDetail(
            nodeName = "pve-a",
            vmid = 101
        )

        assertTrue(result is VmResult.Error)
        assertEquals("VM not found", (result as VmResult.Error).message)
        assertEquals(listOf("pve-a"), api.statusRequests)
    }

    @Test
    fun getVirtualMachineDetail_reportsVmNotFound() = runBlocking {
        val repository = VmRepository(
            FakeVmApi(vmsByNode = mapOf("pve" to emptyList()))
        )

        val result = repository.getVirtualMachineDetail(
            nodeName = "pve",
            vmid = 404
        )

        assertTrue(result is VmResult.Error)
        assertEquals("VM not found", (result as VmResult.Error).message)
    }

    @Test
    fun getVirtualMachineDetail_preservesCancellationWhileSearchingNodes() {
        assertThrows(CancellationException::class.java) {
            runBlocking {
                val repository = VmRepository(object : VmApi by FakeVmApi() {
                    override suspend fun getVMStatus(nodeName: String, vmid: Int): ApiResponse<VirtualMachine> {
                        throw CancellationException("cancelled")
                    }
                })

                repository.getVirtualMachineDetail(nodeName = "pve-a", vmid = 100)
            }
        }
    }

    @Test
    fun getVirtualMachineDetail_reportsMissingNode() = runBlocking {
        val repository = VmRepository(FakeVmApi())

        val result = repository.getVirtualMachineDetail(
            nodeName = " ",
            vmid = 100
        )

        assertTrue(result is VmResult.Error)
        assertEquals("Node name is required", (result as VmResult.Error).message)
    }

    @Test
    fun getVirtualMachines_reportsMissingApiServiceAsNotAuthenticated() = runBlocking {
        val repository = VmRepository(
            ProxmoxVmApi { null }
        )

        val result = repository.getVirtualMachines("pve")

        assertTrue(result is VmResult.Error)
        assertEquals("Not authenticated", (result as VmResult.Error).message)
    }

    @Test
    fun getVirtualMachineDetail_reportsMissingApiServiceAsNotAuthenticated() = runBlocking {
        val repository = VmRepository(
            ProxmoxVmApi { null }
        )

        val result = repository.getVirtualMachineDetail(
            nodeName = "pve",
            vmid = 100
        )

        assertTrue(result is VmResult.Error)
        assertEquals("Not authenticated", (result as VmResult.Error).message)
    }

    @Test
    fun getSnapshots_filtersInvalidRowsAndSortsCurrentThenNewest() = runBlocking {
        val repository = VmRepository(
            FakeVmApi(
                snapshotsByNodeAndVmid = mapOf(
                    "pve" to mapOf(
                        100 to listOf(
                            snapshot(name = "older", snaptime = 10),
                            snapshot(name = "", snaptime = 30),
                            snapshot(name = "newer", snaptime = 30),
                            snapshot(name = "invalid-time", snaptime = -1),
                            snapshot(name = "current", snaptime = null)
                        )
                    )
                )
            )
        )

        val result = repository.getSnapshots("pve", 100)

        assertTrue(result is VmResult.Success)
        assertEquals(
            listOf("current", "newer", "older"),
            (result as VmResult.Success).data.map { it.name }
        )
    }

    @Test
    fun getSnapshots_reportsInvalidRequest() = runBlocking {
        val repository = VmRepository(FakeVmApi())

        val blankNodeResult = repository.getSnapshots(" ", 100)
        val invalidVmidResult = repository.getSnapshots("pve", 0)

        assertTrue(blankNodeResult is VmResult.Error)
        assertEquals("Node name is required", (blankNodeResult as VmResult.Error).message)
        assertTrue(invalidVmidResult is VmResult.Error)
        assertEquals("VMID is required", (invalidVmidResult as VmResult.Error).message)
    }

    @Test
    fun getSnapshots_reportsMissingApiServiceAsNotAuthenticated() = runBlocking {
        val repository = VmRepository(ProxmoxVmApi { null })

        val result = repository.getSnapshots("pve", 100)

        assertTrue(result is VmResult.Error)
        assertEquals("Not authenticated", (result as VmResult.Error).message)
    }

    @Test
    fun createSnapshot_normalizesTargetForTypedApiAndMapsUpid() = runBlocking {
        val api = FakeVmApi(createSnapshotTaskId = "  UPID:fixture:123:qmsnapshot:100  ")
        val repository = VmRepository(api)

        val result = repository.createSnapshot(
            nodeName = " pve ",
            vmid = 100,
            request = VMSnapshotCreateRequest(
                snapname = " before-upgrade ",
                description = "Before upgrade",
                vmstate = true
            )
        )

        assertTrue(result is VmResult.Success)
        val action = (result as VmResult.Success).data
        assertEquals(100, action.vmid)
        assertEquals("before-upgrade", action.snapshotName)
        assertEquals(VmSnapshotAction.Create, action.action)
        assertEquals("UPID:fixture:123:qmsnapshot:100", action.taskId)
        assertEquals("pve", api.createSnapshotNode)
        assertEquals(
            VMSnapshotCreateRequest(
                snapname = "before-upgrade",
                description = "Before upgrade",
                vmstate = true
            ),
            api.createSnapshotRequest
        )
    }

    @Test
    fun deleteAndRollbackSnapshot_forwardTypedOptionsAndMapUpids() = runBlocking {
        val api = FakeVmApi(
            deleteSnapshotTaskId = "UPID:fixture:123:qmdelsnapshot:100",
            rollbackSnapshotTaskId = "UPID:fixture:123:qmrollback:100"
        )
        val repository = VmRepository(api)

        val deleteResult = repository.deleteSnapshot(
            nodeName = "pve",
            vmid = 100,
            snapshotName = "before-upgrade",
            force = true
        )
        val rollbackResult = repository.rollbackSnapshot(
            nodeName = "pve",
            vmid = 100,
            snapshotName = "before-upgrade",
            start = true
        )

        val deleteAction = (deleteResult as VmResult.Success).data
        assertEquals(VmSnapshotAction.Delete, deleteAction.action)
        assertEquals("UPID:fixture:123:qmdelsnapshot:100", deleteAction.taskId)
        assertEquals(true, api.deleteSnapshotRequest?.force)
        val rollbackAction = (rollbackResult as VmResult.Success).data
        assertEquals(VmSnapshotAction.Rollback, rollbackAction.action)
        assertEquals("UPID:fixture:123:qmrollback:100", rollbackAction.taskId)
        assertEquals("before-upgrade", api.rollbackSnapshotName)
        assertEquals(true, api.rollbackSnapshotStart)
    }

    @Test
    fun updateSnapshotDescription_returnsSuccessfulNonTaskResult() = runBlocking {
        val api = FakeVmApi()
        val repository = VmRepository(api)

        val result = repository.updateSnapshotDescription(
            nodeName = " pve ",
            vmid = 100,
            snapshotName = " before-upgrade ",
            description = "Updated description"
        )

        assertTrue(result is VmResult.Success)
        val action = (result as VmResult.Success).data
        assertEquals(VmSnapshotAction.UpdateDescription, action.action)
        assertNull(action.taskId)
        assertEquals("pve", api.updateSnapshotNode)
        assertEquals("before-upgrade", api.updateSnapshotName)
        assertEquals(
            SnapshotConfigUpdateRequest(description = "Updated description"),
            api.updateSnapshotRequest
        )
    }

    @Test
    fun snapshotMutations_validateNodeVmidNameAndCurrentBeforeCallingApi() = runBlocking {
        val api = FakeVmApi()
        val repository = VmRepository(api)

        val results = listOf(
            repository.createSnapshot(" ", 100, VMSnapshotCreateRequest("snap")),
            repository.createSnapshot("pve", 0, VMSnapshotCreateRequest("snap")),
            repository.createSnapshot("pve", 100, VMSnapshotCreateRequest(" ")),
            repository.createSnapshot("pve", 100, VMSnapshotCreateRequest("current")),
            repository.deleteSnapshot("pve", 100, "CURRENT"),
            repository.rollbackSnapshot("pve", 100, "current"),
            repository.updateSnapshotDescription("pve", 100, "current", null)
        )

        assertEquals(7, results.count { it is VmResult.Error })
        assertEquals("Node name is required", (results[0] as VmResult.Error).message)
        assertEquals("VMID is required", (results[1] as VmResult.Error).message)
        assertEquals("Snapshot name is required", (results[2] as VmResult.Error).message)
        assertEquals("Snapshot 'current' is reserved", (results[3] as VmResult.Error).message)
        assertEquals(0, api.snapshotMutationCalls)
    }

    @Test
    fun getConfig_mapsSortedEntriesAndRedactsSensitiveValues() = runBlocking {
        val repository = VmRepository(
            FakeVmApi(
                configsByNodeAndVmid = mapOf(
                    "pve" to mapOf(
                        100 to mapOf(
                            "net0" to "virtio=AA:BB:CC,bridge=vmbr0",
                            "memory" to 2048.0,
                            "cipassword" to "super-secret",
                            "" to "ignored",
                            "empty" to "",
                            "cores" to 2
                        )
                    )
                )
            )
        )

        val result = repository.getConfig("pve", 100)

        assertTrue(result is VmResult.Success)
        val config = (result as VmResult.Success).data
        assertEquals(
            listOf("memory", "cores", "cipassword", "net0"),
            config.map { it.key }
        )
        assertEquals("2048", config.first { it.key == "memory" }.value)
        assertEquals("2", config.first { it.key == "cores" }.value)
        assertEquals("[redacted]", config.first { it.key == "cipassword" }.value)
    }

    @Test
    fun getConfig_reportsInvalidRequest() = runBlocking {
        val repository = VmRepository(FakeVmApi())

        val blankNodeResult = repository.getConfig(" ", 100)
        val invalidVmidResult = repository.getConfig("pve", 0)

        assertTrue(blankNodeResult is VmResult.Error)
        assertEquals("Node name is required", (blankNodeResult as VmResult.Error).message)
        assertTrue(invalidVmidResult is VmResult.Error)
        assertEquals("VMID is required", (invalidVmidResult as VmResult.Error).message)
    }

    @Test
    fun getConfig_reportsMissingApiServiceAsNotAuthenticated() = runBlocking {
        val repository = VmRepository(ProxmoxVmApi { null })

        val result = repository.getConfig("pve", 100)

        assertTrue(result is VmResult.Error)
        assertEquals("Not authenticated", (result as VmResult.Error).message)
    }

    @Test
    fun updateVMConfig_forwardsCommonChangesIncludingAutostart() = runBlocking {
        val api = FakeVmApi()
        val repository = VmRepository(api)

        val result = repository.updateVMConfig(
            nodeName = " pve ",
            vmid = 100,
            request = VMConfigUpdateRequest(
                name = "web-renamed",
                description = "Updated description",
                tags = "production;web",
                cores = 4,
                memory = 4096,
                onboot = true
            )
        )

        assertTrue(result is VmResult.Success)
        assertEquals(
            listOf(
                Triple(
                    "pve",
                    100,
                    VMConfigUpdateRequest(
                        name = "web-renamed",
                        description = "Updated description",
                        tags = "production;web",
                        cores = 4,
                        memory = 4096,
                        onboot = true
                    )
                )
            ),
            api.configUpdateRequests
        )
    }

    @Test
    fun updateVMConfig_rejectsNoChangeBlankNameAndInvalidResources() = runBlocking {
        val api = FakeVmApi()
        val repository = VmRepository(api)

        val typedResult = repository.updateVMConfig(
            nodeName = "pve",
            vmid = 100,
            request = VMConfigUpdateRequest(name = "web-renamed")
        )
        val noChangeResult = repository.updateVMConfig(
            nodeName = "pve",
            vmid = 100,
            request = VMConfigUpdateRequest()
        )
        val blankNameResult = repository.updateVMConfig(
            nodeName = "pve",
            vmid = 100,
            request = VMConfigUpdateRequest(name = " ")
        )
        val invalidCoresResult = repository.updateVMConfig(
            nodeName = "pve",
            vmid = 100,
            request = VMConfigUpdateRequest(cores = 0)
        )
        val invalidMemoryResult = repository.updateVMConfig(
            nodeName = "pve",
            vmid = 100,
            request = VMConfigUpdateRequest(memory = -1)
        )

        assertTrue(typedResult is VmResult.Success)
        assertEquals(
            VMConfigUpdateRequest(name = "web-renamed"),
            api.configUpdateRequests.single().third
        )
        assertEquals(
            "At least one VM configuration change is required",
            (noChangeResult as VmResult.Error).message
        )
        assertEquals("Name must not be blank", (blankNameResult as VmResult.Error).message)
        assertEquals("Cores must be greater than zero", (invalidCoresResult as VmResult.Error).message)
        assertEquals("Memory must be greater than zero", (invalidMemoryResult as VmResult.Error).message)
        assertEquals(1, api.configUpdateRequests.size)
    }

    @Test
    fun migrateVM_normalizesTargetForTypedApiAndReturnsTaskResult() = runBlocking {
        val api = FakeVmApi(migrationTaskId = "  UPID:fixture:123:qmigrate:100  ")
        val repository = VmRepository(api)

        val result = repository.migrateVM(
            nodeName = " pve-a ",
            vmid = 100,
            request = QemuMigrationRequest(
                target = " pve-b ",
                online = true,
                targetStorage = "local-lvm"
            )
        )

        assertTrue(result is VmResult.Success)
        assertEquals(
            VmMigrationResult(
                sourceNodeName = "pve-a",
                targetNodeName = "pve-b",
                vmid = 100,
                taskId = "UPID:fixture:123:qmigrate:100"
            ),
            (result as VmResult.Success).data
        )
        assertEquals(
            listOf(
                Triple(
                    "pve-a",
                    100,
                    QemuMigrationRequest(target = "pve-b", online = true, targetStorage = "local-lvm")
                )
            ),
            api.migrationRequests
        )
    }

    @Test
    fun migrateVM_validatesSourceIdentityAndRequiresDifferentTargetBeforeCallingApi() = runBlocking {
        val api = FakeVmApi()
        val repository = VmRepository(api)

        val results = listOf(
            repository.migrateVM(" ", 100, QemuMigrationRequest(target = "pve-b")),
            repository.migrateVM("pve-a", 0, QemuMigrationRequest(target = "pve-b")),
            repository.migrateVM("pve-a", 100, QemuMigrationRequest(target = " ")),
            repository.migrateVM("pve-a", 100, QemuMigrationRequest(target = " pve-a "))
        )

        assertEquals("Node name is required", (results[0] as VmResult.Error).message)
        assertEquals("VMID is required", (results[1] as VmResult.Error).message)
        assertEquals("Migration target is required", (results[2] as VmResult.Error).message)
        assertEquals(
            "Migration target must differ from source node",
            (results[3] as VmResult.Error).message
        )
        assertTrue(api.migrationRequests.isEmpty())
    }

    private class FakeVmApi(
        private val vms: List<VirtualMachine> = listOf(vm()),
        private val vmsByNode: Map<String, List<VirtualMachine>> = emptyMap(),
        private val snapshotsByNodeAndVmid: Map<String, Map<Int, List<VmSnapshot>>> = emptyMap(),
        private val configsByNodeAndVmid: Map<String, Map<Int, Map<String, Any?>>> = emptyMap(),
        private val createTaskId: String = "UPID:fixture:123:qmcreate:100",
        private val actionTaskId: String = "UPID:fixture:123:action:100",
        private val deleteTaskId: String = "UPID:fixture:123:delete:100",
        private val createSnapshotTaskId: String = "UPID:fixture:123:qmsnapshot:100",
        private val deleteSnapshotTaskId: String = "UPID:fixture:123:qmdelsnapshot:100",
        private val rollbackSnapshotTaskId: String = "UPID:fixture:123:qmrollback:100",
        private val migrationTaskId: String = "UPID:fixture:123:qmigrate:100"
    ) : VmApi {
        val statusRequests = mutableListOf<String>()
        val createRequests = mutableListOf<Pair<String, VMCreateRequest>>()
        val actionRequests = mutableListOf<String>()
        val deleteRequests = mutableListOf<Int>()
        var createSnapshotNode: String? = null
        var createSnapshotRequest: VMSnapshotCreateRequest? = null
        var deleteSnapshotRequest: SnapshotDeleteRequest? = null
        var rollbackSnapshotName: String? = null
        var rollbackSnapshotStart: Boolean? = null
        var updateSnapshotNode: String? = null
        var updateSnapshotName: String? = null
        var updateSnapshotRequest: SnapshotConfigUpdateRequest? = null
        var snapshotMutationCalls: Int = 0
        val configUpdateRequests = mutableListOf<Triple<String, Int, VMConfigUpdateRequest>>()
        val migrationRequests = mutableListOf<Triple<String, Int, QemuMigrationRequest>>()

        override suspend fun getVirtualMachines(nodeName: String): ApiResponse<List<VirtualMachine>> {
            return ApiResponse(vmsByNode[nodeName] ?: vms)
        }

        override suspend fun createVM(
            nodeName: String,
            request: VMCreateRequest
        ): ApiResponse<String> {
            createRequests += nodeName to request
            return ApiResponse(createTaskId)
        }

        override suspend fun getVMStatus(
            nodeName: String,
            vmid: Int
        ): ApiResponse<VirtualMachine> {
            statusRequests += nodeName
            val vm = (vmsByNode[nodeName] ?: vms).firstOrNull { it.vmid == vmid }
                ?: throw IllegalArgumentException("not found")
            return ApiResponse(vm)
        }

        override suspend fun getVMConfig(
            nodeName: String,
            vmid: Int
        ): ApiResponse<Map<String, Any?>> {
            return ApiResponse(configsByNodeAndVmid[nodeName]?.get(vmid).orEmpty())
        }

        override suspend fun updateVMConfig(
            nodeName: String,
            vmid: Int,
            request: VMConfigUpdateRequest
        ): PveNullResponse {
            configUpdateRequests += Triple(nodeName, vmid, request)
            return ApiResponse(null)
        }

        override suspend fun migrateVM(
            nodeName: String,
            vmid: Int,
            request: QemuMigrationRequest
        ): ApiResponse<String> {
            migrationRequests += Triple(nodeName, vmid, request)
            return ApiResponse(migrationTaskId)
        }

        override suspend fun performVMAction(
            nodeName: String,
            vmid: Int,
            action: String
        ): ApiResponse<String> {
            actionRequests += action
            return ApiResponse(actionTaskId)
        }

        override suspend fun deleteVM(nodeName: String, vmid: Int): ApiResponse<String> {
            deleteRequests += vmid
            return ApiResponse(deleteTaskId)
        }

        override suspend fun getVMSnapshots(
            nodeName: String,
            vmid: Int
        ): ApiResponse<List<VmSnapshot>> {
            return ApiResponse(snapshotsByNodeAndVmid[nodeName]?.get(vmid).orEmpty())
        }

        override suspend fun createVMSnapshot(
            nodeName: String,
            vmid: Int,
            request: VMSnapshotCreateRequest
        ): ApiResponse<String> {
            snapshotMutationCalls += 1
            createSnapshotNode = nodeName
            createSnapshotRequest = request
            return ApiResponse(createSnapshotTaskId)
        }

        override suspend fun deleteVMSnapshot(
            nodeName: String,
            vmid: Int,
            snapshotName: String,
            request: SnapshotDeleteRequest
        ): ApiResponse<String> {
            snapshotMutationCalls += 1
            deleteSnapshotRequest = request
            return ApiResponse(deleteSnapshotTaskId)
        }

        override suspend fun rollbackVMSnapshot(
            nodeName: String,
            vmid: Int,
            snapshotName: String,
            start: Boolean?
        ): ApiResponse<String> {
            snapshotMutationCalls += 1
            rollbackSnapshotName = snapshotName
            rollbackSnapshotStart = start
            return ApiResponse(rollbackSnapshotTaskId)
        }

        override suspend fun updateVMSnapshotConfig(
            nodeName: String,
            vmid: Int,
            snapshotName: String,
            request: SnapshotConfigUpdateRequest
        ): PveNullResponse {
            snapshotMutationCalls += 1
            updateSnapshotNode = nodeName
            updateSnapshotName = snapshotName
            updateSnapshotRequest = request
            return ApiResponse(null)
        }
    }

    companion object {
        private fun vm(
            vmid: Int = 100,
            name: String = "web",
            status: String = "running"
        ): VirtualMachine {
            return VirtualMachine(
                vmid = vmid,
                name = name,
                status = status,
                cpu = 0.1,
                maxcpu = 2,
                mem = 512L * 1024L * 1024L,
                maxmem = 1024L * 1024L * 1024L,
                uptime = 3600,
                template = false,
                cpus = 2,
                disk = 10L * 1024L * 1024L * 1024L,
                diskread = 0,
                diskwrite = 0,
                netin = 0,
                netout = 0,
                qmpstatus = "running",
                running_machine = null,
                running_qemu = null,
                tags = null
            )
        }

        private fun snapshot(
            name: String = "before-upgrade",
            snaptime: Long? = 100
        ): VmSnapshot {
            return VmSnapshot(
                name = name,
                description = null,
                snaptime = snaptime,
                vmstate = 0,
                parent = null
            )
        }
    }
}
