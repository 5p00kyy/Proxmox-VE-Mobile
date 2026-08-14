package com.proxmoxmobile.presentation.navigation

import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import com.proxmoxmobile.data.model.GuestType

sealed class Screen(val route: String) {
    object Login : Screen("login")
    object ServerList : Screen("server_list")
    object Dashboard : Screen("dashboard")
    object VMList : Screen("vm_list") {
        const val pattern = "vm_list/{nodeName}"

        fun createRoute(nodeName: String): String {
            return "vm_list/${nodeName.asRouteSegment()}"
        }
    }
    object ContainerList : Screen("container_list") {
        const val pattern = "container_list/{nodeName}"

        fun createRoute(nodeName: String): String {
            return "container_list/${nodeName.asRouteSegment()}"
        }
    }
    object GuestCreate : Screen("guest_create/{node}/{guestType}") {
        const val pattern = "guest_create/{node}/{guestType}"

        fun createRoute(node: String, guestType: GuestType): String {
            return "guest_create/${node.asRouteSegment()}/${guestType.apiValue}"
        }
    }
    object Storage : Screen("storage") {
        const val pattern = "storage/{nodeName}"

        fun createRoute(nodeName: String): String {
            return "storage/${nodeName.asRouteSegment()}"
        }
    }
    object Network : Screen("network/{node}") {
        fun createRoute(node: String): String {
            return "network/${node.asRouteSegment()}"
        }
    }
    object Users : Screen("users")
    object Backups : Screen("backups/{node}") {
        fun createRoute(node: String): String {
            return "backups/${node.asRouteSegment()}"
        }
    }
    object Tasks : Screen("tasks")
    object NodeTasks : Screen("tasks/{node}") {
        fun createRoute(node: String): String {
            return "tasks/${node.asRouteSegment()}"
        }
    }
    object ResourceTasks : Screen("tasks/{node}/{vmid}") {
        fun createRoute(node: String, vmid: Int): String {
            return "tasks/${node.asRouteSegment()}/$vmid"
        }
    }
    object Cluster : Screen("cluster")
    object Settings : Screen("settings")
    
    // Detail screens
    object VMDetail : Screen("vm_detail/{node}/{vmid}") {
        fun createRoute(node: String, vmid: Int): String {
            return "vm_detail/${node.asRouteSegment()}/$vmid"
        }
    }

    object ContainerDetail : Screen("container_detail/{node}/{vmid}") {
        fun createRoute(node: String, vmid: Int): String {
            return "container_detail/${node.asRouteSegment()}/$vmid"
        }
    }
    
    object NodeDetail : Screen("node_detail/{node}") {
        fun createRoute(node: String): String {
            return "node_detail/${node.asRouteSegment()}"
        }
    }
    
    object StorageDetail : Screen("storage_detail/{storage}") {
        fun createRoute(storage: String) = "storage_detail/${storage.asRouteSegment()}"
    }
    
    object UserDetail : Screen("user_detail/{userid}") {
        fun createRoute(userid: String) = "user_detail/${userid.asRouteSegment()}"
    }
    
    object TaskDetail : Screen("task_detail/{node}/{upid}") {
        fun createRoute(node: String, upid: String): String {
            return "task_detail/${node.asRouteSegment()}/${upid.asRouteSegment()}"
        }
    }

    companion object {
        val betaRegisteredRoutePatterns: List<String> by lazy {
            listOf(
                Login.route,
                ServerList.route,
                Dashboard.route,
                VMList.pattern,
                ContainerList.pattern,
                GuestCreate.route,
                Storage.pattern,
                Network.route,
                Users.route,
                Backups.route,
                Tasks.route,
                NodeTasks.route,
                ResourceTasks.route,
                Cluster.route,
                Settings.route,
                VMDetail.route,
                ContainerDetail.route,
                NodeDetail.route,
                TaskDetail.route
            )
        }

        val plannedRoutePatterns: List<String> by lazy {
            listOf(
                StorageDetail.route,
                UserDetail.route
            )
        }

        val betaRegisteredRoutes: Set<String> by lazy { betaRegisteredRoutePatterns.toSet() }
        val plannedRoutes: Set<String> by lazy { plannedRoutePatterns.toSet() }
        val allKnownRoutePatterns: List<String> by lazy { betaRegisteredRoutePatterns + plannedRoutePatterns }
        val allKnownRoutes: Set<String> by lazy { betaRegisteredRoutes + plannedRoutes }
    }
}

internal fun String.asRouteSegment(): String {
    return URLEncoder.encode(this, StandardCharsets.UTF_8.toString())
        .replace("+", "%20")
}
