package com.proxmoxmobile.presentation.screens.guestcreation

import com.proxmoxmobile.data.lxc.LxcApi
import com.proxmoxmobile.data.lxc.LxcRepository
import com.proxmoxmobile.data.model.ApiResponse
import com.proxmoxmobile.data.model.ClusterResourceDto
import com.proxmoxmobile.data.model.Container
import com.proxmoxmobile.data.model.ContainerCreateRequest
import com.proxmoxmobile.data.model.GuestType
import com.proxmoxmobile.data.model.LxcSnapshot
import com.proxmoxmobile.data.model.NetworkInterface
import com.proxmoxmobile.data.model.Storage
import com.proxmoxmobile.data.model.StorageContent
import com.proxmoxmobile.data.model.TaskReference
import com.proxmoxmobile.data.model.VMCreateRequest
import com.proxmoxmobile.data.model.VirtualMachine
import com.proxmoxmobile.data.network.NetworkApi
import com.proxmoxmobile.data.network.NetworkRepository
import com.proxmoxmobile.data.resource.ResourceIndexApi
import com.proxmoxmobile.data.resource.ResourceIndexRepository
import com.proxmoxmobile.data.storage.StorageApi
import com.proxmoxmobile.data.storage.StorageRepository
import com.proxmoxmobile.data.task.TaskTracker
import com.proxmoxmobile.data.task.TaskTrackingStatus
import com.proxmoxmobile.data.task.TrackedTask
import com.proxmoxmobile.data.vm.VmApi
import com.proxmoxmobile.data.vm.VmRepository
import com.proxmoxmobile.presentation.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GuestCreationViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun choicesOnlyExposeActiveSupportedStorageBridgesAndTemplates() = runTest {
        val viewModel = viewModel(GuestType.Lxc)

        viewModel.loadChoices()
        advanceUntilIdle()

        assertEquals(listOf("rootfs"), viewModel.uiState.value.storageChoices.map { it.storage })
        assertEquals(listOf("vmbr0"), viewModel.uiState.value.bridgeChoices.map { it.iface })
        assertEquals(listOf("templates:vztmpl/debian-12.tar.zst"), viewModel.uiState.value.templateChoices.map { it.volid })
    }

    @Test
    fun continueBlocksVmidCollisionBeforeCreation() = runTest {
        val api = FakeVmApi()
        val viewModel = viewModel(
            guestType = GuestType.Qemu,
            vmApi = api,
            resources = listOf(
                ClusterResourceDto(type = "node", node = "pve", status = "online"),
                ClusterResourceDto(type = "qemu", node = "pve", vmid = 101)
            )
        )
        viewModel.loadChoices()
        advanceUntilIdle()
        viewModel.updateForm(validForm(GuestType.Qemu, vmid = "101"))

        viewModel.continueToReview()
        advanceUntilIdle()

        assertEquals(GuestCreationStep.Form, viewModel.uiState.value.step)
        assertTrue(viewModel.uiState.value.errorMessage?.contains("already") == true)
        assertTrue(api.createdRequests.isEmpty())
    }

    @Test
    fun offlineNodeBlocksReview() = runTest {
        val viewModel = viewModel(
            guestType = GuestType.Qemu,
            resources = listOf(ClusterResourceDto(type = "node", node = "pve", status = "offline"))
        )
        viewModel.loadChoices()
        advanceUntilIdle()
        viewModel.updateForm(validForm(GuestType.Qemu))

        viewModel.continueToReview()
        advanceUntilIdle()

        assertEquals(GuestCreationStep.Form, viewModel.uiState.value.step)
        assertTrue(viewModel.uiState.value.errorMessage?.contains("online") == true)
    }

    @Test
    fun vmCreationMapsSafeFieldsAndRegistersValidTask() = runTest {
        val api = FakeVmApi(taskId = "UPID:pve:qmcreate:102")
        val tracker = RecordingTaskTracker()
        val viewModel = viewModel(
            guestType = GuestType.Qemu,
            vmApi = api,
            taskTracker = tracker
        )
        viewModel.loadChoices()
        advanceUntilIdle()
        viewModel.updateForm(validForm(GuestType.Qemu, vmid = "102"))
        viewModel.continueToReview()
        advanceUntilIdle()
        viewModel.submit()
        advanceUntilIdle()

        assertEquals(
            VMCreateRequest(
                vmid = 102,
                name = "web",
                cores = 2,
                memory = 2048,
                scsi0 = "images:20G",
                net0 = "virtio,bridge=vmbr0"
            ),
            api.createdRequests.single()
        )
        assertEquals(listOf(TaskReference("pve", "UPID:pve:qmcreate:102")), tracker.references)
        assertEquals(TaskReference("pve", "UPID:pve:qmcreate:102"), viewModel.uiState.value.submission?.taskReference)
        assertFalse(api.createdRequests.single().force == true)
    }

    @Test
    fun lxcCreationMapsTemplateRootfsAndBridgeWithoutPasswordOrForce() = runTest {
        val api = FakeLxcApi(taskId = "UPID:pve:vzcreate:103")
        val viewModel = viewModel(guestType = GuestType.Lxc, lxcApi = api)
        viewModel.loadChoices()
        advanceUntilIdle()
        viewModel.updateForm(validForm(GuestType.Lxc, vmid = "103"))
        viewModel.continueToReview()
        advanceUntilIdle()
        viewModel.submit()
        advanceUntilIdle()

        assertEquals(
            ContainerCreateRequest(
                vmid = 103,
                ostemplate = "templates:vztmpl/debian-12.tar.zst",
                hostname = "web",
                cores = 2,
                memory = 2048,
                rootfs = "rootfs:20G",
                net0 = "name=eth0,bridge=vmbr0"
            ),
            api.createdRequests.single()
        )
        assertEquals(null, api.createdRequests.single().password)
        assertEquals(null, api.createdRequests.single().force)
    }

    @Test
    fun tasklessCreationDoesNotRegisterOrNavigate() = runTest {
        val api = FakeVmApi(taskId = "not-a-upid")
        val tracker = RecordingTaskTracker()
        val viewModel = viewModel(
            guestType = GuestType.Qemu,
            vmApi = api,
            taskTracker = tracker
        )
        viewModel.loadChoices()
        advanceUntilIdle()
        viewModel.updateForm(validForm(GuestType.Qemu, vmid = "104"))
        viewModel.continueToReview()
        advanceUntilIdle()
        viewModel.submit()
        advanceUntilIdle()

        assertTrue(tracker.references.isEmpty())
        assertEquals(null, viewModel.uiState.value.submission)
        assertTrue(viewModel.uiState.value.errorMessage?.contains("task") == true)
    }

    private fun viewModel(
        guestType: GuestType,
        vmApi: FakeVmApi = FakeVmApi(),
        lxcApi: FakeLxcApi = FakeLxcApi(),
        resources: List<ClusterResourceDto> = listOf(
            ClusterResourceDto(type = "node", node = "pve", status = "online")
        ),
        taskTracker: TaskTracker? = null
    ): GuestCreationViewModel {
        return GuestCreationViewModel(
            nodeName = "pve",
            guestType = guestType,
            vmRepository = VmRepository(vmApi),
            lxcRepository = LxcRepository(lxcApi),
            resourceIndexRepository = ResourceIndexRepository(FakeResourceApi(resources)),
            storageRepository = StorageRepository(FakeStorageApi()),
            networkRepository = NetworkRepository(FakeNetworkApi()),
            messages = GuestCreationMessages(
                invalidNode = "Invalid node",
                vmidInvalid = "Invalid VMID",
                nameRequired = "Name required",
                coresInvalid = "Cores invalid",
                memoryInvalid = "Memory invalid",
                diskSizeInvalid = "Disk invalid",
                storageRequired = "Storage required",
                storageUnavailable = "Storage unavailable",
                bridgeRequired = "Bridge required",
                bridgeUnavailable = "Bridge unavailable",
                templateRequired = "Template required",
                templateUnavailable = "Template unavailable",
                indexUnavailable = "Index unavailable",
                nodeOffline = "Node is not online",
                vmidExists = "VMID already exists",
                taskMissing = "Valid task ID missing"
            ),
            taskTracker = taskTracker
        )
    }

    private fun validForm(type: GuestType, vmid: String = "101"): GuestCreationForm {
        return GuestCreationForm(
            vmid = vmid,
            name = "web",
            cores = "2",
            memoryMb = "2048",
            diskSizeGb = "20",
            storage = if (type == GuestType.Qemu) "images" else "rootfs",
            bridge = "vmbr0",
            template = if (type == GuestType.Lxc) "templates:vztmpl/debian-12.tar.zst" else ""
        )
    }

    private class FakeResourceApi(
        private val resources: List<ClusterResourceDto>
    ) : ResourceIndexApi {
        override suspend fun getClusterResources(): ApiResponse<List<ClusterResourceDto>> {
            return ApiResponse(resources)
        }
    }

    private class FakeStorageApi : StorageApi {
        override suspend fun getStorages(nodeName: String): ApiResponse<List<Storage>> {
            return ApiResponse(
                listOf(
                    storage("images", listOf("images")),
                    storage("rootfs", listOf("rootdir")),
                    storage("templates", listOf("vztmpl")),
                    storage("inactive", listOf("images"), active = false),
                    storage("backup", listOf("backup"))
                )
            )
        }

        override suspend fun getStorageContent(
            nodeName: String,
            storageName: String
        ): ApiResponse<List<StorageContent>> {
            return ApiResponse(
                listOf(
                    storageContent("templates:vztmpl/debian-12.tar.zst", "vztmpl"),
                    storageContent("templates:iso/debian.iso", "iso")
                )
            )
        }
    }

    private class FakeNetworkApi : NetworkApi {
        override suspend fun getNetworkInterfaces(nodeName: String): ApiResponse<List<NetworkInterface>> {
            return ApiResponse(
                listOf(
                    networkInterface("vmbr0", active = true),
                    networkInterface("vmbr1", active = false),
                    networkInterface("eno1", type = "eth", active = true)
                )
            )
        }
    }

    private class FakeVmApi(
        private val taskId: String = "UPID:pve:qmcreate:101"
    ) : VmApi {
        val createdRequests = mutableListOf<VMCreateRequest>()

        override suspend fun getVirtualMachines(nodeName: String): ApiResponse<List<VirtualMachine>> =
            ApiResponse(emptyList())

        override suspend fun createVM(
            nodeName: String,
            request: VMCreateRequest
        ): ApiResponse<String> {
            createdRequests += request
            return ApiResponse(taskId)
        }

        override suspend fun getVMStatus(nodeName: String, vmid: Int): ApiResponse<VirtualMachine> {
            error("Not used")
        }

        override suspend fun getVMConfig(nodeName: String, vmid: Int): ApiResponse<Map<String, Any?>> {
            error("Not used")
        }

        override suspend fun performVMAction(
            nodeName: String,
            vmid: Int,
            action: String
        ): ApiResponse<String> = ApiResponse(taskId)

        override suspend fun deleteVM(nodeName: String, vmid: Int): ApiResponse<String> = ApiResponse(taskId)

        override suspend fun getVMSnapshots(nodeName: String, vmid: Int): ApiResponse<List<com.proxmoxmobile.data.model.VmSnapshot>> =
            ApiResponse(emptyList())
    }

    private class FakeLxcApi(
        private val taskId: String = "UPID:pve:vzcreate:101"
    ) : LxcApi {
        val createdRequests = mutableListOf<ContainerCreateRequest>()

        override suspend fun getContainers(nodeName: String): ApiResponse<List<Container>> =
            ApiResponse(emptyList())

        override suspend fun createContainer(
            nodeName: String,
            request: ContainerCreateRequest
        ): ApiResponse<String> {
            createdRequests += request
            return ApiResponse(taskId)
        }

        override suspend fun getContainerStatus(nodeName: String, vmid: Int): ApiResponse<Container> {
            error("Not used")
        }

        override suspend fun performContainerAction(
            nodeName: String,
            vmid: Int,
            action: String
        ): ApiResponse<String> = ApiResponse(taskId)

        override suspend fun deleteContainer(nodeName: String, vmid: Int): ApiResponse<String> = ApiResponse(taskId)

        override suspend fun getLXCSnapshots(nodeName: String, vmid: Int): ApiResponse<List<LxcSnapshot>> =
            ApiResponse(emptyList())
    }

    private class RecordingTaskTracker : TaskTracker {
        private val _tasks = MutableStateFlow<List<TrackedTask>>(emptyList())
        override val tasks: StateFlow<List<TrackedTask>> = _tasks
        val references = mutableListOf<TaskReference>()

        override fun register(
            reference: TaskReference,
            operation: String,
            submittedAtMillis: Long?
        ): TrackedTask {
            references += reference
            return TrackedTask(
                reference = reference,
                operation = operation,
                submittedAtMillis = submittedAtMillis ?: 0L,
                status = TaskTrackingStatus.Submitted
            )
        }

        override fun startForegroundPolling() = Unit

        override fun stopForegroundPolling() = Unit

        override fun clearForSessionChange() = Unit
    }

    companion object {
        private fun storage(name: String, content: List<String>, active: Boolean = true): Storage {
            return Storage(
                storage = name,
                type = "dir",
                content = content,
                nodes = null,
                shared = false,
                active = active,
                available = 100L * 1024L * 1024L * 1024L,
                used = 1L,
                total = 100L * 1024L * 1024L * 1024L
            )
        }

        private fun storageContent(volid: String, content: String): StorageContent {
            return StorageContent(
                volid = volid,
                content = content,
                size = 1L,
                format = null,
                ctime = null,
                notes = null,
                vmid = null,
                used = null,
                parent = null,
                protectedContent = null
            )
        }

        private fun networkInterface(
            iface: String,
            type: String = "bridge",
            active: Boolean
        ): NetworkInterface {
            return NetworkInterface(
                iface = iface,
                type = type,
                method = "manual",
                address = null,
                netmask = null,
                gateway = null,
                active = active,
                autostart = true,
                exists = true,
                families = emptyList()
            )
        }
    }
}
