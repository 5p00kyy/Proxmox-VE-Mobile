package com.proxmoxmobile.data.resource

import com.google.gson.reflect.TypeToken
import com.proxmoxmobile.data.api.ProxmoxGsonFactory
import com.proxmoxmobile.data.model.ApiResponse
import com.proxmoxmobile.data.model.ClusterResourceDto
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ResourceIndexRepositoryTest {
    @Test
    fun getResourceIndex_mapsSupportedGuestsAndOnlineNodes() = runBlocking {
        val repository = ResourceIndexRepository(
            FakeResourceIndexApi(
                resources = listOf(
                    ClusterResourceDto(type = "node", node = "pve-b", status = "offline"),
                    ClusterResourceDto(type = "node", node = "pve-a", status = "online"),
                    ClusterResourceDto(type = "node", node = "pve-a", status = "ONLINE"),
                    ClusterResourceDto(
                        type = "lxc",
                        node = "pve-b",
                        vmid = 200,
                        name = " api ",
                        status = "running"
                    ),
                    ClusterResourceDto(
                        type = "qemu",
                        node = "pve-a",
                        vmid = 100,
                        name = "web",
                        status = "stopped"
                    ),
                    ClusterResourceDto(type = "storage", node = "pve-a"),
                    ClusterResourceDto(type = "qemu", node = "pve-a", vmid = 0),
                    ClusterResourceDto(type = "qemu", node = "pve-a", vmid = 100, name = "duplicate")
                )
            )
        )

        val result = repository.getResourceIndex()

        assertTrue(result is ResourceIndexResult.Success)
        val index = (result as ResourceIndexResult.Success).data
        assertEquals(listOf("pve-a"), index.onlineNodes)
        assertEquals(listOf(100, 200), index.guests.map { it.identity.vmid })
        assertEquals("qemu", index.guests.first().identity.type.apiValue)
        assertEquals("pve-a", index.guests.first().identity.node)
        assertEquals("api", index.guests.last().name)
    }

    @Test
    fun typedClusterResourcePayload_parsesWithNullableFields() {
        val responseType = object : TypeToken<ApiResponse<List<ClusterResourceDto>>>() {}.type
        val response = ProxmoxGsonFactory.create().fromJson<ApiResponse<List<ClusterResourceDto>>>(
            """
                {
                  "data": [
                    {"id":"qemu/100","type":"qemu","node":"pve-a","vmid":100,"status":"running","name":"web"},
                    {"type":"node","node":"pve-a","status":"online"},
                    {"type":"storage","storage":"local"}
                  ]
                }
            """.trimIndent(),
            responseType
        )

        assertEquals("qemu/100", response.data[0].id)
        assertEquals(100, response.data[0].vmid)
        assertEquals(null, response.data[2].node)
    }

    @Test
    fun getResourceIndex_reportsMissingApiServiceAsNotAuthenticated() = runBlocking {
        val result = ResourceIndexRepository(ProxmoxResourceIndexApi { null }).getResourceIndex()

        assertTrue(result is ResourceIndexResult.Error)
        assertEquals("Not authenticated", (result as ResourceIndexResult.Error).message)
    }

    private class FakeResourceIndexApi(
        private val resources: List<ClusterResourceDto>
    ) : ResourceIndexApi {
        override suspend fun getClusterResources(): ApiResponse<List<ClusterResourceDto>> {
            return ApiResponse(resources)
        }
    }
}
