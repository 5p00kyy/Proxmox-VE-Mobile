package com.proxmoxmobile.presentation

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.navigation.compose.rememberNavController
import com.proxmoxmobile.BuildConfig
import com.proxmoxmobile.ProxmoxApplication
import com.proxmoxmobile.presentation.navigation.ProxmoxNavHost
import com.proxmoxmobile.presentation.navigation.Screen
import com.proxmoxmobile.presentation.theme.ProxmoxTheme
import com.proxmoxmobile.presentation.viewmodel.MainViewModel
import com.proxmoxmobile.data.model.ServerConfig
import com.proxmoxmobile.data.security.CredentialAuthMethod

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)

        val app = application as ProxmoxApplication
        val viewModel = ViewModelProvider(this, MainViewModelFactory(app))
            .get(MainViewModel::class.java)
        
        setContent {
            val navController = rememberNavController()
            val sessionExpired by viewModel.sessionExpired.collectAsState()

            LaunchedEffect(sessionExpired) {
                if (sessionExpired) {
                    navController.navigate(Screen.Login.route) {
                        popUpTo(0) { inclusive = true }
                        launchSingleTop = true
                    }
                }
            }
            
            LaunchedEffect(viewModel) {
                viewModel.initialize(applicationContext)
                if (viewModel.currentServer.value == null) {
                    val savedCredentials = viewModel.loadSavedCredentials()
                    if (savedCredentials == null) {
                        return@LaunchedEffect
                    }
                    val verifySsl = savedCredentials.verifySsl || !BuildConfig.ALLOW_INSECURE_TLS
                    val serverConfig = ServerConfig(
                        host = savedCredentials.host,
                        port = savedCredentials.port,
                        username = savedCredentials.username,
                        password = if (savedCredentials.authMethod == CredentialAuthMethod.API_TOKEN) {
                            null
                        } else {
                            savedCredentials.password
                        },
                        apiToken = if (savedCredentials.authMethod == CredentialAuthMethod.API_TOKEN) {
                            "${savedCredentials.username}@${savedCredentials.realm}!${savedCredentials.apiTokenId}=${savedCredentials.apiTokenSecret}"
                        } else {
                            null
                        },
                        realm = savedCredentials.realm,
                        useHttps = savedCredentials.useHttps,
                        verifySsl = verifySsl,
                        certificateFingerprint = savedCredentials.certificateFingerprint.takeIf { it.isNotBlank() }
                    )
                    viewModel.setCurrentServer(serverConfig)
                }
            }
            
            ProxmoxTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    ProxmoxNavHost(
                        navController = navController,
                        viewModel = viewModel
                    )
                }
            }
        }
    }
}

private class MainViewModelFactory(
    private val application: ProxmoxApplication
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (!modelClass.isAssignableFrom(MainViewModel::class.java)) {
            throw IllegalArgumentException("Unsupported ViewModel: ${modelClass.name}")
        }

        @Suppress("UNCHECKED_CAST")
        return MainViewModel(
            authSessionController = application.authSessionController,
            taskTracker = application.taskTracker
        ) as T
    }
}
