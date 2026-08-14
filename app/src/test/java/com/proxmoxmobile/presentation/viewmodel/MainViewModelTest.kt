package com.proxmoxmobile.presentation.viewmodel

import com.proxmoxmobile.data.model.Node
import com.proxmoxmobile.data.model.ServerConfig
import com.proxmoxmobile.presentation.MainDispatcherRule
import com.proxmoxmobile.presentation.auth.AuthSessionController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class MainViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun cachedNodes_areUnavailableAfterServerChangeOrLogout() {
        val controller = AuthSessionController()
        val viewModel = MainViewModel(controller)
        val serverA = server("pve-a.example.test")
        val serverB = server("pve-b.example.test")

        controller.setCurrentServer(serverA)
        viewModel.setCachedNodes(listOf(node("pve-a")))
        assertEquals(listOf(node("pve-a")), viewModel.getCachedNodes())

        controller.setCurrentServer(serverB)
        assertNull(viewModel.getCachedNodes())

        viewModel.setCachedNodes(listOf(node("pve-b")))
        assertEquals(listOf(node("pve-b")), viewModel.getCachedNodes())

        controller.setCurrentServer(null)
        assertNull(viewModel.getCachedNodes())
        controller.close()
    }

    private fun server(host: String): ServerConfig {
        return ServerConfig(host = host, username = "fixture@pam")
    }

    private fun node(name: String): Node {
        return Node(
            node = name,
            status = "online",
            cpu = 0.0,
            level = "",
            maxcpu = 1,
            maxmem = 1,
            mem = 0,
            ssl_fingerprint = "",
            uptime = 0
        )
    }
}
