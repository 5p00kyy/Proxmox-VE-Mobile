package com.proxmoxmobile.data.lxc

import com.proxmoxmobile.data.model.ApiResponse
import com.proxmoxmobile.data.error.AppError
import com.proxmoxmobile.data.model.Container
import com.proxmoxmobile.data.model.ContainerConfigUpdateRequest
import com.proxmoxmobile.data.model.ContainerCreateRequest
import com.proxmoxmobile.data.model.LxcMigrationRequest
import com.proxmoxmobile.data.model.LxcSnapshot
import com.proxmoxmobile.data.model.LxcSnapshotCreateRequest
import com.proxmoxmobile.data.model.PveNullResponse
import com.proxmoxmobile.data.model.SnapshotConfigUpdateRequest
import com.proxmoxmobile.data.model.SnapshotDeleteRequest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LxcRepositoryTest {
    @Test
    fun getContainers_filtersInvalidPayloadRowsAndSortsById() = runBlocking {
        val repository = LxcRepository(
            FakeLxcApi(
                containers = listOf(
                    container(vmid = 300, name = "app", status = "running"),
                    container(vmid = 100, name = "db", status = "stopped"),
                    container(vmid = 0, name = "invalid-id", status = "running"),
                    container(vmid = 200, name = "", status = "running"),
                    container(vmid = 201, name = "missing-status", status = "")
                )
            )
        )

        val result = repository.getContainers("pve")

        assertTrue(result is LxcResult.Success)
        val containers = (result as LxcResult.Success).data
        assertEquals(listOf(100, 300), containers.map { it.vmid })
    }

    @Test
    fun createContainer_normalizesIdentityForwardsRequestAndReturnsTask() = runBlocking {
        val api = FakeLxcApi(createTaskId = "  UPID:fixture:123:vzcreate:100  ")
        val repository = LxcRepository(api)
        val request = ContainerCreateRequest(
            vmid = 100,
            ostemplate = " local:vztmpl/debian.tar.zst ",
            hostname = " web ",
            memory = 2048,
            rootfs = " local-lvm:8 ",
            net0 = " name=eth0,bridge=vmbr0 "
        )

        val result = repository.createContainer(" pve ", request)

        assertTrue(result is LxcResult.Success)
        assertEquals(
            LxcCreateResult(
                nodeName = "pve",
                vmid = 100,
                taskId = "UPID:fixture:123:vzcreate:100"
            ),
            (result as LxcResult.Success).data
        )
        assertEquals(
            "pve" to request.copy(
                ostemplate = "local:vztmpl/debian.tar.zst",
                hostname = "web"
            ),
            api.createRequests.single()
        )
    }

    @Test
    fun createContainer_requiresValidIdentityAndTemplateBeforeCallingApi() = runBlocking {
        val api = FakeLxcApi()
        val repository = LxcRepository(api)
        val validRequest = ContainerCreateRequest(
            vmid = 100,
            ostemplate = "local:vztmpl/debian.tar.zst",
            hostname = "web"
        )

        val results = listOf(
            repository.createContainer(" ", validRequest),
            repository.createContainer("pve", validRequest.copy(vmid = 0)),
            repository.createContainer("pve", validRequest.copy(hostname = " ")),
            repository.createContainer("pve", validRequest.copy(ostemplate = " "))
        )

        assertEquals("Node name is required", (results[0] as LxcResult.Error).message)
        assertEquals("Container ID is required", (results[1] as LxcResult.Error).message)
        assertEquals("Hostname is required", (results[2] as LxcResult.Error).message)
        assertEquals("LXC template is required", (results[3] as LxcResult.Error).message)
        assertTrue(api.createRequests.isEmpty())
    }

    @Test
    fun performAction_returnsTaskId() = runBlocking {
        val api = FakeLxcApi(actionTaskId = "UPID:fixture:123:start:100")
        val repository = LxcRepository(api)

        val result = repository.performAction("pve", 100, LxcPowerAction.Start)

        assertTrue(result is LxcResult.Success)
        val action = (result as LxcResult.Success).data
        assertEquals(LxcPowerAction.Start, action.action)
        assertEquals(100, action.vmid)
        assertEquals("UPID:fixture:123:start:100", action.taskId)
        assertEquals(listOf("start"), api.actionRequests)
    }

    @Test
    fun performAction_sendsRebootApiValue() = runBlocking {
        val api = FakeLxcApi(actionTaskId = "UPID:fixture:123:reboot:100")
        val repository = LxcRepository(api)

        val result = repository.performAction("pve", 100, LxcPowerAction.Reboot)

        assertTrue(result is LxcResult.Success)
        val action = (result as LxcResult.Success).data
        assertEquals(LxcPowerAction.Reboot, action.action)
        assertEquals("UPID:fixture:123:reboot:100", action.taskId)
        assertEquals(listOf("reboot"), api.actionRequests)
    }

    @Test
    fun performAction_sendsShutdownApiValue() = runBlocking {
        val api = FakeLxcApi(actionTaskId = "UPID:fixture:123:shutdown:100")
        val repository = LxcRepository(api)

        val result = repository.performAction("pve", 100, LxcPowerAction.Shutdown)

        assertTrue(result is LxcResult.Success)
        val action = (result as LxcResult.Success).data
        assertEquals(LxcPowerAction.Shutdown, action.action)
        assertEquals("UPID:fixture:123:shutdown:100", action.taskId)
        assertEquals(listOf("shutdown"), api.actionRequests)
    }

    @Test
    fun asyncMutations_reportUnknownOutcomeWhenTaskIdIsInvalid() = runBlocking {
        val validRepository = LxcRepository(FakeLxcApi(actionTaskId = "  UPID:fixture:123:start:100  "))
        val invalidRepository = LxcRepository(
            FakeLxcApi(
                containers = listOf(container(status = "stopped")),
                createTaskId = "not-a-upid",
                actionTaskId = "not-a-upid",
                deleteTaskId = "not-a-upid",
                migrationTaskId = "not-a-upid",
                snapshotCreateTaskId = "not-a-upid",
                snapshotDeleteTaskId = "not-a-upid",
                snapshotRollbackTaskId = "not-a-upid"
            )
        )

        val validResult = validRepository.performAction("pve", 100, LxcPowerAction.Start)
        val invalidResults = listOf(
            invalidRepository.createContainer(
                "pve",
                ContainerCreateRequest(vmid = 100, ostemplate = "local:vztmpl/debian.tar.zst", hostname = "web")
            ),
            invalidRepository.performAction("pve", 100, LxcPowerAction.Start),
            invalidRepository.deleteContainer("pve", 100),
            invalidRepository.migrateContainer("pve-a", 100, LxcMigrationRequest(target = "pve-b")),
            invalidRepository.createSnapshot("pve", 100, LxcSnapshotCreateRequest("snapshot")),
            invalidRepository.deleteSnapshot("pve", 100, "snapshot"),
            invalidRepository.rollbackSnapshot("pve", 100, "snapshot")
        )

        assertEquals("UPID:fixture:123:start:100", (validResult as LxcResult.Success).data.taskId)
        invalidResults.forEach { result ->
            assertTrue(result is LxcResult.Error)
            assertTrue((result as LxcResult.Error).error is AppError.UnknownOutcome)
        }
    }

    @Test
    fun deleteContainer_returnsTaskIdAndUsesDeleteEndpoint() = runBlocking {
        val api = FakeLxcApi(
            containers = listOf(container(status = "stopped")),
            deleteTaskId = "UPID:fixture:123:vzdestroy:100"
        )
        val repository = LxcRepository(api)

        val result = repository.deleteContainer("pve", 100)

        assertTrue(result is LxcResult.Success)
        val action = (result as LxcResult.Success).data
        assertEquals(LxcPowerAction.Delete, action.action)
        assertEquals(100, action.vmid)
        assertEquals("UPID:fixture:123:vzdestroy:100", action.taskId)
        assertEquals(listOf(100), api.deleteRequests)
        assertEquals(emptyList<String>(), api.actionRequests)
    }

    @Test
    fun deleteContainer_rechecksStoppedStateOnTheRequestedNode() = runBlocking {
        val api = FakeLxcApi(
            containersByNode = mapOf("pve-a" to listOf(container(status = "running")))
        )

        val result = LxcRepository(api).deleteContainer("pve-a", 100)

        assertTrue(result is LxcResult.Error)
        assertEquals("Container must be stopped before deletion", (result as LxcResult.Error).message)
        assertEquals(listOf("pve-a"), api.statusRequests)
        assertTrue(api.deleteRequests.isEmpty())
    }

    @Test
    fun updateContainerConfig_forwardsCommonChangesAndMapsNullResponse() = runBlocking {
        val api = FakeLxcApi()
        val repository = LxcRepository(api)
        val request = ContainerConfigUpdateRequest(
            hostname = "web-prod",
            description = "Production web",
            tags = "production;web",
            cores = 4,
            memory = 4096,
            onboot = true
        )

        val result = repository.updateContainerConfig(" pve ", 100, request)

        assertTrue(result is LxcResult.Success)
        assertEquals(Unit, (result as LxcResult.Success).data)
        assertEquals(Triple("pve", 100, request), api.configRequests.single())
    }

    @Test
    fun updateContainerConfig_validatesSourceAndChangesBeforeCallingApi() = runBlocking {
        val api = FakeLxcApi()
        val repository = LxcRepository(api)

        val results = listOf(
            repository.updateContainerConfig(" ", 100, ContainerConfigUpdateRequest(description = "x")),
            repository.updateContainerConfig("pve", 0, ContainerConfigUpdateRequest(description = "x")),
            repository.updateContainerConfig("pve", 100, ContainerConfigUpdateRequest()),
            repository.updateContainerConfig("pve", 100, ContainerConfigUpdateRequest(hostname = " ")),
            repository.updateContainerConfig("pve", 100, ContainerConfigUpdateRequest(cores = 0)),
            repository.updateContainerConfig("pve", 100, ContainerConfigUpdateRequest(memory = 0))
        )

        assertEquals("Node name is required", (results[0] as LxcResult.Error).message)
        assertEquals("Container ID is required", (results[1] as LxcResult.Error).message)
        assertEquals(
            "At least one LXC configuration change is required",
            (results[2] as LxcResult.Error).message
        )
        assertEquals("Hostname must not be blank", (results[3] as LxcResult.Error).message)
        assertEquals("Cores must be greater than zero", (results[4] as LxcResult.Error).message)
        assertEquals("Memory must be greater than zero", (results[5] as LxcResult.Error).message)
        assertTrue(api.configRequests.isEmpty())
    }

    @Test
    fun migrateContainer_normalizesIdentityForwardsTypedRequestAndReturnsTask() = runBlocking {
        val api = FakeLxcApi(migrationTaskId = "  UPID:fixture:123:vzmigrate:100  ")
        val repository = LxcRepository(api)
        val request = LxcMigrationRequest(
            target = " pve-b ",
            online = true,
            restart = false,
            targetStorage = "local-lvm",
            timeout = 30,
            bwlimit = 25.0
        )

        val result = repository.migrateContainer(" pve-a ", 100, request)

        assertTrue(result is LxcResult.Success)
        assertEquals(
            LxcMigrationResult(
                vmid = 100,
                sourceNodeName = "pve-a",
                targetNodeName = "pve-b",
                taskId = "UPID:fixture:123:vzmigrate:100"
            ),
            (result as LxcResult.Success).data
        )
        assertEquals(
            Triple(
                "pve-a",
                100,
                request.copy(target = "pve-b")
            ),
            api.migrationRequests.single()
        )
    }

    @Test
    fun migrateContainer_requiresValidSourceAndDistinctTargetBeforeCallingApi() = runBlocking {
        val api = FakeLxcApi()
        val repository = LxcRepository(api)

        val results = listOf(
            repository.migrateContainer(" ", 100, LxcMigrationRequest(target = "pve-b")),
            repository.migrateContainer("pve-a", 0, LxcMigrationRequest(target = "pve-b")),
            repository.migrateContainer("pve-a", 100, LxcMigrationRequest(target = " ")),
            repository.migrateContainer("pve-a", 100, LxcMigrationRequest(target = "PVE-A"))
        )

        assertEquals("Node name is required", (results[0] as LxcResult.Error).message)
        assertEquals("Container ID is required", (results[1] as LxcResult.Error).message)
        assertEquals("Migration target is required", (results[2] as LxcResult.Error).message)
        assertEquals(
            "Migration target must differ from source node",
            (results[3] as LxcResult.Error).message
        )
        assertTrue(api.migrationRequests.isEmpty())
    }

    @Test
    fun getContainerDetail_usesRequestedNode() = runBlocking {
        val api = FakeLxcApi(
            containersByNode = mapOf(
                "pve-a" to listOf(container(vmid = 100, name = "on-a")),
                "pve-b" to listOf(container(vmid = 100, name = "on-b"))
            )
        )
        val repository = LxcRepository(api)

        val result = repository.getContainerDetail(
            nodeName = "pve-b",
            vmid = 100
        )

        assertTrue(result is LxcResult.Success)
        val detail = (result as LxcResult.Success).data
        assertEquals("pve-b", detail.nodeName)
        assertEquals("on-b", detail.container.name)
        assertEquals(listOf("pve-b"), api.statusRequests)
    }

    @Test
    fun getContainerDetail_doesNotProbeOtherNodes() = runBlocking {
        val api = FakeLxcApi(
            containersByNode = mapOf(
                "pve-a" to emptyList(),
                "pve-b" to listOf(container(vmid = 101, name = "web"))
            )
        )
        val repository = LxcRepository(api)

        val result = repository.getContainerDetail(
            nodeName = "pve-a",
            vmid = 101
        )

        assertTrue(result is LxcResult.Error)
        assertEquals("Container not found", (result as LxcResult.Error).message)
        assertEquals(listOf("pve-a"), api.statusRequests)
    }

    @Test
    fun getContainerDetail_reportsContainerNotFound() = runBlocking {
        val repository = LxcRepository(
            FakeLxcApi(containersByNode = mapOf("pve" to emptyList()))
        )

        val result = repository.getContainerDetail(
            nodeName = "pve",
            vmid = 404
        )

        assertTrue(result is LxcResult.Error)
        assertEquals("Container not found", (result as LxcResult.Error).message)
    }

    @Test
    fun getContainerDetail_reportsMissingNode() = runBlocking {
        val repository = LxcRepository(FakeLxcApi())

        val result = repository.getContainerDetail(
            nodeName = " ",
            vmid = 100
        )

        assertTrue(result is LxcResult.Error)
        assertEquals("Node name is required", (result as LxcResult.Error).message)
    }

    @Test
    fun getContainers_reportsMissingApiServiceAsNotAuthenticated() = runBlocking {
        val repository = LxcRepository(
            ProxmoxLxcApi { null }
        )

        val result = repository.getContainers("pve")

        assertTrue(result is LxcResult.Error)
        assertEquals("Not authenticated", (result as LxcResult.Error).message)
    }

    @Test
    fun getContainerDetail_reportsMissingApiServiceAsNotAuthenticated() = runBlocking {
        val repository = LxcRepository(
            ProxmoxLxcApi { null }
        )

        val result = repository.getContainerDetail(
            nodeName = "pve",
            vmid = 100
        )

        assertTrue(result is LxcResult.Error)
        assertEquals("Not authenticated", (result as LxcResult.Error).message)
    }

    @Test
    fun getSnapshots_filtersInvalidRowsAndSortsCurrentThenNewest() = runBlocking {
        val repository = LxcRepository(
            FakeLxcApi(
                snapshotsByNodeAndVmid = mapOf(
                    "pve" to mapOf(
                        100 to listOf(
                            snapshot(name = "before-upgrade", snaptime = 10),
                            snapshot(name = "", snaptime = 30),
                            snapshot(name = "post-config", snaptime = 30),
                            snapshot(name = "invalid-time", snaptime = -1),
                            snapshot(name = "current", snaptime = null)
                        )
                    )
                )
            )
        )

        val result = repository.getSnapshots("pve", 100)

        assertTrue(result is LxcResult.Success)
        assertEquals(
            listOf("current", "post-config", "before-upgrade"),
            (result as LxcResult.Success).data.map { it.name }
        )
    }

    @Test
    fun getSnapshots_reportsInvalidRequest() = runBlocking {
        val repository = LxcRepository(FakeLxcApi())

        val blankNodeResult = repository.getSnapshots(" ", 100)
        val invalidVmidResult = repository.getSnapshots("pve", 0)

        assertTrue(blankNodeResult is LxcResult.Error)
        assertEquals("Node name is required", (blankNodeResult as LxcResult.Error).message)
        assertTrue(invalidVmidResult is LxcResult.Error)
        assertEquals("Container ID is required", (invalidVmidResult as LxcResult.Error).message)
    }

    @Test
    fun getSnapshots_reportsMissingApiServiceAsNotAuthenticated() = runBlocking {
        val repository = LxcRepository(ProxmoxLxcApi { null })

        val result = repository.getSnapshots("pve", 100)

        assertTrue(result is LxcResult.Error)
        assertEquals("Not authenticated", (result as LxcResult.Error).message)
    }

    @Test
    fun snapshotMutations_forwardTypedRequestsAndMapUpids() = runBlocking {
        val api = FakeLxcApi(
            snapshotCreateTaskId = "  UPID:fixture:123:vz snapshot:100  ",
            snapshotDeleteTaskId = "UPID:fixture:123:vzdelsnapshot:100",
            snapshotRollbackTaskId = "UPID:fixture:123:vzrollback:100"
        )
        val repository = LxcRepository(api)

        val createResult = repository.createSnapshot(
            nodeName = " pve ",
            vmid = 100,
            request = LxcSnapshotCreateRequest(
                snapname = " before-upgrade ",
                description = "Before upgrade"
            )
        )
        val deleteResult = repository.deleteSnapshot(
            nodeName = " pve ",
            vmid = 100,
            snapshotName = " before-upgrade ",
            force = true
        )
        val rollbackResult = repository.rollbackSnapshot(
            nodeName = " pve ",
            vmid = 100,
            snapshotName = " before-upgrade ",
            start = true
        )

        assertEquals(
            "UPID:fixture:123:vz snapshot:100",
            (createResult as LxcResult.Success).data.taskId
        )
        assertEquals(
            "UPID:fixture:123:vzdelsnapshot:100",
            (deleteResult as LxcResult.Success).data.taskId
        )
        assertEquals(
            "UPID:fixture:123:vzrollback:100",
            (rollbackResult as LxcResult.Success).data.taskId
        )
        assertEquals(
            Triple(
                "pve",
                100,
                LxcSnapshotCreateRequest("before-upgrade", "Before upgrade")
            ),
            api.snapshotCreateRequests.single()
        )
        assertEquals(
            Triple("pve", "before-upgrade", SnapshotDeleteRequest(force = true)),
            api.snapshotDeleteRequests.single()
        )
        assertEquals(
            Triple("pve", "before-upgrade", true),
            api.snapshotRollbackRequests.single()
        )
    }

    @Test
    fun updateSnapshotDescription_forwardsNullableDescription() = runBlocking {
        val api = FakeLxcApi()
        val repository = LxcRepository(api)

        val result = repository.updateSnapshotDescription(
            nodeName = " pve ",
            vmid = 100,
            snapshotName = " before-upgrade ",
            description = null
        )

        assertTrue(result is LxcResult.Success)
        val action = (result as LxcResult.Success).data
        assertEquals(LxcSnapshotAction.UpdateDescription, action.action)
        assertNull(action.taskId)
        assertEquals(
            Triple("pve", "before-upgrade", SnapshotConfigUpdateRequest(description = null)),
            api.snapshotDescriptionRequests.single()
        )
    }

    @Test
    fun snapshotMutations_validateTargetAndRejectCurrentSnapshot() = runBlocking {
        val api = FakeLxcApi()
        val repository = LxcRepository(api)
        val createRequest = LxcSnapshotCreateRequest(snapname = "checkpoint")

        val blankNodeResult = repository.createSnapshot(" ", 100, createRequest)
        val invalidIdResult = repository.createSnapshot("pve", 0, createRequest)
        val blankNameResult = repository.createSnapshot(
            "pve",
            100,
            LxcSnapshotCreateRequest(snapname = " ")
        )
        val currentCreateResult = repository.createSnapshot(
            "pve",
            100,
            LxcSnapshotCreateRequest(snapname = "current")
        )
        val currentDeleteResult = repository.deleteSnapshot("pve", 100, "CURRENT")
        val currentRollbackResult = repository.rollbackSnapshot("pve", 100, "current")
        val currentUpdateResult = repository.updateSnapshotDescription(
            "pve",
            100,
            "current",
            "description"
        )

        assertEquals("Node name is required", (blankNodeResult as LxcResult.Error).message)
        assertEquals("Container ID is required", (invalidIdResult as LxcResult.Error).message)
        assertEquals("Snapshot name is required", (blankNameResult as LxcResult.Error).message)
        assertEquals(
            "Snapshot 'current' is reserved",
            (currentCreateResult as LxcResult.Error).message
        )
        assertEquals(
            "Snapshot 'current' is reserved",
            (currentDeleteResult as LxcResult.Error).message
        )
        assertEquals(
            "Snapshot 'current' is reserved",
            (currentRollbackResult as LxcResult.Error).message
        )
        assertEquals(
            "Snapshot 'current' is reserved",
            (currentUpdateResult as LxcResult.Error).message
        )
        assertTrue(api.snapshotCreateRequests.isEmpty())
        assertTrue(api.snapshotDeleteRequests.isEmpty())
        assertTrue(api.snapshotRollbackRequests.isEmpty())
        assertTrue(api.snapshotDescriptionRequests.isEmpty())
    }

    private class FakeLxcApi(
        private val containers: List<Container> = listOf(container()),
        private val containersByNode: Map<String, List<Container>> = emptyMap(),
        private val snapshotsByNodeAndVmid: Map<String, Map<Int, List<LxcSnapshot>>> = emptyMap(),
        private val createTaskId: String = "UPID:fixture:123:vzcreate:100",
        private val actionTaskId: String = "UPID:fixture:123:action:100",
        private val deleteTaskId: String = "UPID:fixture:123:delete:100",
        private val migrationTaskId: String = "UPID:fixture:123:vzmigrate:100",
        private val snapshotCreateTaskId: String = "UPID:fixture:123:vzcreate:100",
        private val snapshotDeleteTaskId: String = "UPID:fixture:123:vzdelete:100",
        private val snapshotRollbackTaskId: String = "UPID:fixture:123:vzrollback:100"
    ) : LxcApi {
        val statusRequests = mutableListOf<String>()
        val createRequests = mutableListOf<Pair<String, ContainerCreateRequest>>()
        val actionRequests = mutableListOf<String>()
        val deleteRequests = mutableListOf<Int>()
        val configRequests = mutableListOf<Triple<String, Int, ContainerConfigUpdateRequest>>()
        val migrationRequests = mutableListOf<Triple<String, Int, LxcMigrationRequest>>()
        val snapshotCreateRequests = mutableListOf<Triple<String, Int, LxcSnapshotCreateRequest>>()
        val snapshotDeleteRequests = mutableListOf<Triple<String, String, SnapshotDeleteRequest>>()
        val snapshotRollbackRequests = mutableListOf<Triple<String, String, Boolean?>>()
        val snapshotDescriptionRequests =
            mutableListOf<Triple<String, String, SnapshotConfigUpdateRequest>>()

        override suspend fun getContainers(nodeName: String): ApiResponse<List<Container>> {
            return ApiResponse(containersByNode[nodeName] ?: containers)
        }

        override suspend fun createContainer(
            nodeName: String,
            request: ContainerCreateRequest
        ): ApiResponse<String> {
            createRequests += nodeName to request
            return ApiResponse(createTaskId)
        }

        override suspend fun getContainerStatus(
            nodeName: String,
            vmid: Int
        ): ApiResponse<Container> {
            statusRequests += nodeName
            val container = (containersByNode[nodeName] ?: containers).firstOrNull { it.vmid == vmid }
                ?: throw IllegalArgumentException("not found")
            return ApiResponse(container)
        }

        override suspend fun performContainerAction(
            nodeName: String,
            vmid: Int,
            action: String
        ): ApiResponse<String> {
            actionRequests += action
            return ApiResponse(actionTaskId)
        }

        override suspend fun deleteContainer(nodeName: String, vmid: Int): ApiResponse<String> {
            deleteRequests += vmid
            return ApiResponse(deleteTaskId)
        }

        override suspend fun updateContainerConfig(
            nodeName: String,
            vmid: Int,
            request: ContainerConfigUpdateRequest
        ): PveNullResponse {
            configRequests += Triple(nodeName, vmid, request)
            return ApiResponse(null)
        }

        override suspend fun migrateContainer(
            nodeName: String,
            vmid: Int,
            request: LxcMigrationRequest
        ): ApiResponse<String> {
            migrationRequests += Triple(nodeName, vmid, request)
            return ApiResponse(migrationTaskId)
        }

        override suspend fun getLXCSnapshots(
            nodeName: String,
            vmid: Int
        ): ApiResponse<List<LxcSnapshot>> {
            return ApiResponse(snapshotsByNodeAndVmid[nodeName]?.get(vmid).orEmpty())
        }

        override suspend fun createLXCSnapshot(
            nodeName: String,
            vmid: Int,
            request: LxcSnapshotCreateRequest
        ): ApiResponse<String> {
            snapshotCreateRequests += Triple(nodeName, vmid, request)
            return ApiResponse(snapshotCreateTaskId)
        }

        override suspend fun deleteLXCSnapshot(
            nodeName: String,
            vmid: Int,
            snapshotName: String,
            request: SnapshotDeleteRequest
        ): ApiResponse<String> {
            snapshotDeleteRequests += Triple(nodeName, snapshotName, request)
            return ApiResponse(snapshotDeleteTaskId)
        }

        override suspend fun rollbackLXCSnapshot(
            nodeName: String,
            vmid: Int,
            snapshotName: String,
            start: Boolean?
        ): ApiResponse<String> {
            snapshotRollbackRequests += Triple(nodeName, snapshotName, start)
            return ApiResponse(snapshotRollbackTaskId)
        }

        override suspend fun updateLXCSnapshotConfig(
            nodeName: String,
            vmid: Int,
            snapshotName: String,
            request: SnapshotConfigUpdateRequest
        ): ApiResponse<Unit?> {
            snapshotDescriptionRequests += Triple(nodeName, snapshotName, request)
            return ApiResponse(null)
        }
    }

    companion object {
        private fun container(
            vmid: Int = 100,
            name: String = "web",
            status: String = "running"
        ): Container {
            return Container(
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
                tags = null
            )
        }

        private fun snapshot(
            name: String = "before-upgrade",
            snaptime: Long? = 100
        ): LxcSnapshot {
            return LxcSnapshot(
                name = name,
                description = null,
                snaptime = snaptime,
                vmstate = 0,
                parent = null
            )
        }
    }
}
