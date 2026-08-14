package com.proxmoxmobile.data.api

import com.proxmoxmobile.data.model.ServerConfig
import org.junit.Assert.assertFalse
import org.junit.Test

class ProxmoxApiFactoryTest {
    @Test
    fun createOkHttpClient_disablesTransparentConnectionRetries() {
        val client = ProxmoxApiFactory().createOkHttpClient(
            serverConfig = ServerConfig(host = "example.invalid", username = "fixture@pam", port = 8006),
            auth = ProxmoxAuth.None,
            onUnauthorized = {}
        )

        assertFalse(client.retryOnConnectionFailure)
    }
}
