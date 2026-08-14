package com.proxmoxmobile.data.model

data class ClusterResourceDto(
    val id: String? = null,
    val type: String? = null,
    val node: String? = null,
    val vmid: Int? = null,
    val status: String? = null,
    val name: String? = null
)

data class ClusterResourceIndex(
    val guests: List<ClusterGuestResource>,
    val onlineNodes: List<String>
)

data class ClusterGuestResource(
    val identity: GuestIdentity,
    val name: String?,
    val status: String?
)
