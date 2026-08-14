package com.proxmoxmobile.presentation.screens.network

import com.proxmoxmobile.data.model.ApiResponse
import com.proxmoxmobile.data.model.NetworkInterface
import com.proxmoxmobile.data.network.NetworkApi
import com.proxmoxmobile.data.network.NetworkRepository
import org.junit.Assert.assertEquals
import org.junit.Test

class NetworkViewModelTest {
    @Test
    fun init_usesRequestedNode() {
        val viewModel = networkViewModel(
            nodeName = " pve-b "
        )

        assertEquals("pve-b", viewModel.uiState.value.selectedNodeName)
    }

    @Test
    fun init_doesNotProvideNodeWhenRouteNodeIsBlank() {
        val viewModel = networkViewModel(
            nodeName = " "
        )

        assertEquals(null, viewModel.uiState.value.selectedNodeName)
    }

    private fun networkViewModel(
        nodeName: String
    ): NetworkViewModel {
        return NetworkViewModel(
            nodeName = nodeName,
            repository = NetworkRepository(FakeNetworkApi()),
            noNodesMessage = "No nodes available"
        )
    }

    private class FakeNetworkApi : NetworkApi {
        override suspend fun getNetworkInterfaces(nodeName: String): ApiResponse<List<NetworkInterface>> {
            return ApiResponse(emptyList())
        }
    }
}
