package com.proxmoxmobile.data.api

import com.google.gson.reflect.TypeToken
import com.proxmoxmobile.data.model.ApiResponse
import com.proxmoxmobile.data.model.Node
import com.proxmoxmobile.data.model.Task
import com.proxmoxmobile.data.model.VirtualMachine
import java.lang.reflect.Type
import org.junit.Assert.assertEquals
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

    private fun <T> parse(json: String, type: Type): ApiResponse<T> {
        return gson.fromJson(json, type)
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
