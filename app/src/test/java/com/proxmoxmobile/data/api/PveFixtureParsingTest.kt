package com.proxmoxmobile.data.api

import com.google.gson.reflect.TypeToken
import com.google.gson.JsonParser
import com.proxmoxmobile.data.model.ApiResponse
import com.proxmoxmobile.data.model.Container
import com.proxmoxmobile.data.model.LxcSnapshot
import com.proxmoxmobile.data.model.Node
import com.proxmoxmobile.data.model.Task
import com.proxmoxmobile.data.model.TaskLogEntry
import com.proxmoxmobile.data.model.VirtualMachine
import com.proxmoxmobile.data.model.VmSnapshot
import java.lang.reflect.Type
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PveFixtureParsingTest {
    private val gson = ProxmoxGsonFactory.create()

    @Test
    fun versionedReadFixtures_parseNodesVirtualMachinesAndTasks() {
        FixtureVersion.entries.forEach { version ->
            val nodes = parse<List<Node>>(
                version.fixture("read", "nodes.json"),
                object : TypeToken<ApiResponse<List<Node>>>() {}.type
            )
            val virtualMachines = parse<List<VirtualMachine>>(
                version.fixture("read", "virtual-machines.json"),
                object : TypeToken<ApiResponse<List<VirtualMachine>>>() {}.type
            )
            val tasks = parse<List<Task>>(
                version.fixture("read", "tasks.json"),
                object : TypeToken<ApiResponse<List<Task>>>() {}.type
            )

            assertEquals(version.nodeName, nodes.data.single().node)
            assertEquals(version.cpu, nodes.data.single().cpu, 0.0001)
            assertEquals(version.vmid, virtualMachines.data.single().vmid)
            assertEquals(version.vmName, virtualMachines.data.single().name)
            assertEquals(version.vmStatus, virtualMachines.data.single().status)
            assertEquals(version.vmid.toString(), tasks.data.single().id)
            assertEquals(version.nodeName, tasks.data.single().node)
            assertEquals(version.taskStatus, tasks.data.single().status)
            assertEquals(version.taskExitStatus, tasks.data.single().exitstatus)
        }
    }

    @Test
    fun versionedLifecycleFixtures_parseTaskIdResponse() {
        FixtureVersion.entries.forEach { version ->
            val response = parse<String>(
                version.fixture("lifecycle", version.lifecycleFixture),
                object : TypeToken<ApiResponse<String>>() {}.type
            )

            assertEquals(version.lifecycleTaskId, response.data)
        }
    }

    @Test
    fun versionedMutationFixtures_parseTaskIdResponse() {
        FixtureVersion.entries.forEach { version ->
            val response = parse<String>(
                version.fixture("mutation", "qemu-create.json"),
                object : TypeToken<ApiResponse<String>>() {}.type
            )

            assertEquals(version.mutationTaskId, response.data)
        }
    }

    @Test
    fun pve8OperationalReadFixtures_parseGuestSnapshotsConfigPermissionsAndTaskFailures() {
        val containers = parse<List<Container>>(
            pve8Fixture("read", "containers.json"),
            object : TypeToken<ApiResponse<List<Container>>>() {}.type
        )
        val vmSnapshots = parse<List<VmSnapshot>>(
            pve8Fixture("read", "vm-snapshots.json"),
            object : TypeToken<ApiResponse<List<VmSnapshot>>>() {}.type
        )
        val lxcSnapshots = parse<List<LxcSnapshot>>(
            pve8Fixture("read", "lxc-snapshots.json"),
            object : TypeToken<ApiResponse<List<LxcSnapshot>>>() {}.type
        )
        val vmConfig = parse<Map<String, Any?>>(
            pve8Fixture("read", "vm-config.json"),
            object : TypeToken<ApiResponse<Map<String, Any?>>>() {}.type
        )
        val lxcConfig = parse<Map<String, Any?>>(
            pve8Fixture("read", "lxc-config.json"),
            object : TypeToken<ApiResponse<Map<String, Any?>>>() {}.type
        )
        val permissions = parse<Map<String, Map<String, Boolean>>>(
            pve8Fixture("read", "access-permissions.json"),
            object : TypeToken<ApiResponse<Map<String, Map<String, Boolean>>>>() {}.type
        )
        val failedTask = parse<Task>(
            pve8Fixture("read", "task-status-failed.json"),
            object : TypeToken<ApiResponse<Task>>() {}.type
        )
        val taskLog = parse<List<TaskLogEntry>>(
            pve8Fixture("read", "task-log.json"),
            object : TypeToken<ApiResponse<List<TaskLogEntry>>>() {}.type
        )

        assertEquals(110, containers.data.single().vmid)
        assertEquals("before-upgrade", vmSnapshots.data.last().name)
        assertEquals("before-maintenance", lxcSnapshots.data.last().name)
        assertEquals("fixture-vm", vmConfig.data["name"])
        assertEquals("fixture-lxc", lxcConfig.data["hostname"])
        assertTrue(permissions.data.getValue("/vms/100").getValue("VM.PowerMgmt"))
        assertEquals("ERROR: synthetic task failure", failedTask.data.exitstatus)
        assertEquals("ERROR: synthetic task failure", taskLog.data.last().text)
    }

    @Test
    fun pve8ErrorFixture_preservesTheDocumentedDataAndErrorsEnvelope() {
        val response = JsonParser.parseString(pve8Fixture("read", "error-response.json")).asJsonObject

        assertTrue(response.get("data").isJsonNull)
        assertEquals("synthetic validation failure", response.getAsJsonObject("errors").get("vmid").asString)
    }

    @Test
    fun pve8MutationFixtures_parseAsyncTaskAndSynchronousNullResponses() {
        val taskFixtures = listOf(
            "lxc-create.json",
            "qemu-snapshot-create.json",
            "qemu-snapshot-delete.json",
            "qemu-snapshot-rollback.json",
            "lxc-snapshot-create.json",
            "lxc-snapshot-delete.json",
            "lxc-snapshot-rollback.json",
            "qemu-migrate.json",
            "lxc-migrate.json",
            "backup-create.json",
            "backup-delete.json",
            "qemu-restore.json",
            "lxc-restore.json"
        )
        val taskResponseType = object : TypeToken<ApiResponse<String>>() {}.type
        val nullResponseType = object : TypeToken<ApiResponse<Unit?>>() {}.type

        val lifecycleResponse = parse<String>(
            pve8Fixture("lifecycle", "lxc-start.json"),
            taskResponseType
        )
        assertTrue(lifecycleResponse.data.contains(":vzstart:"))

        taskFixtures.forEach { fixtureName ->
            val response = parse<String>(pve8Fixture("mutation", fixtureName), taskResponseType)
            assertTrue("$fixtureName must return a UPID", response.data.startsWith("UPID:"))
        }

        listOf("qemu-config-update.json", "lxc-config-update.json").forEach { fixtureName ->
            val response = parse<Unit?>(pve8Fixture("mutation", fixtureName), nullResponseType)
            assertEquals(null, response.data)
        }
    }

    private fun <T> parse(json: String, type: Type): ApiResponse<T> {
        return gson.fromJson(json, type)
    }

    private fun pve8Fixture(family: String, fileName: String): String {
        return FixtureVersion.PVE_8.fixture(family, fileName)
    }

    private enum class FixtureVersion(
        private val directory: String,
        val nodeName: String,
        val vmid: Int,
        val vmName: String,
        val vmStatus: String,
        val cpu: Double,
        val taskStatus: String,
        val taskExitStatus: String?,
        val lifecycleFixture: String,
        val lifecycleTaskId: String,
        val mutationTaskId: String
    ) {
        PVE_8(
            directory = "pve8",
            nodeName = "pve8-node",
            vmid = 100,
            vmName = "web",
            vmStatus = "running",
            cpu = 0.0312,
            taskStatus = "stopped",
            taskExitStatus = "OK",
            lifecycleFixture = "qemu-start.json",
            lifecycleTaskId = "UPID:pve8-node:00000002:00000002:00000002:qmstart:100:fixture@pam:",
            mutationTaskId = "UPID:pve8-node:00000003:00000003:00000003:qmcreate:101:fixture@pam:"
        ),
        PVE_9(
            directory = "pve9",
            nodeName = "pve9-node",
            vmid = 200,
            vmName = "api",
            vmStatus = "stopped",
            cpu = 0.0625,
            taskStatus = "running",
            taskExitStatus = null,
            lifecycleFixture = "qemu-stop.json",
            lifecycleTaskId = "UPID:pve9-node:00000012:00000012:00000012:qmstop:200:fixture@pam:",
            mutationTaskId = "UPID:pve9-node:00000013:00000013:00000013:qmcreate:201:fixture@pam:"
        );

        fun fixture(family: String, fileName: String): String {
            val path = "/proxmox/$directory/$family/$fileName"
            return requireNotNull(PveFixtureParsingTest::class.java.getResourceAsStream(path)) {
                "Missing fixture resource: $path"
            }.bufferedReader().use { it.readText() }
        }
    }
}
