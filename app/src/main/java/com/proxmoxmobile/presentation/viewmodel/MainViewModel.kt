package com.proxmoxmobile.presentation.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.proxmoxmobile.data.api.ProxmoxApiService
import com.proxmoxmobile.data.model.ServerConfig
import com.proxmoxmobile.data.security.CredentialAuthMethod
import com.proxmoxmobile.data.security.CredentialSaveRequest
import com.proxmoxmobile.data.security.CredentialStore
import com.proxmoxmobile.data.security.SavedCredentials
import com.proxmoxmobile.data.security.SecureStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import android.util.Log
import android.content.Context
import com.proxmoxmobile.data.model.Node
import com.proxmoxmobile.data.security.ServerCertificateInfo
import com.proxmoxmobile.presentation.auth.AuthSessionController
import com.proxmoxmobile.presentation.auth.AuthPresentationState
import com.proxmoxmobile.data.task.TaskTracker

class MainViewModel(
    authSessionController: AuthSessionController? = null,
    val taskTracker: TaskTracker? = null
) : ViewModel() {
    private val sessionController = authSessionController ?: AuthSessionController()
    private val ownsAuthSessionController = authSessionController == null

    companion object {
        private const val TAG = "MainViewModel"
    }

    // In-memory cache for nodes
    private var cachedNodes: List<Node>? = null
    fun getCachedNodes(): List<Node>? = cachedNodes
    fun setCachedNodes(nodes: List<Node>) { cachedNodes = nodes }

    val isAuthenticated: StateFlow<Boolean> = sessionController.isAuthenticated
    val currentServer: StateFlow<ServerConfig?> = sessionController.currentServer
    val authToken: StateFlow<String?> = sessionController.authToken
    val csrfToken: StateFlow<String?> = sessionController.csrfToken
    val isLoading: StateFlow<Boolean> = sessionController.isLoading
    val errorMessage: StateFlow<String?> = sessionController.errorMessage
    val untrustedServerCertificate: StateFlow<ServerCertificateInfo?> = sessionController.untrustedServerCertificate
    val sessionExpired: StateFlow<Boolean> = sessionController.sessionExpired
    val authPresentationState: StateFlow<AuthPresentationState> = sessionController.presentationState

    private val _showConfirmationDialog = MutableStateFlow<ConfirmationDialog?>(null)
    val showConfirmationDialog: StateFlow<ConfirmationDialog?> = _showConfirmationDialog.asStateFlow()

    private var credentialStore: CredentialStore? = null

    data class ConfirmationDialog(
        val title: String,
        val message: String,
        val onConfirm: () -> Unit,
        val onDismiss: () -> Unit = {}
    )

    fun showConfirmationDialog(dialog: ConfirmationDialog) {
        _showConfirmationDialog.value = dialog
    }

    fun hideConfirmationDialog() {
        _showConfirmationDialog.value = null
    }

    fun initialize(context: Context) {
        credentialStore = SecureStorage(context)
    }

    fun saveCredentials(
        serverConfig: ServerConfig,
        password: String?,
        saveCredentials: Boolean,
        authMethod: String = CredentialAuthMethod.PASSWORD,
        apiTokenId: String? = null,
        apiTokenSecret: String? = null
    ) {
        credentialStore?.saveCredentials(
            CredentialSaveRequest(
                serverConfig = serverConfig,
                password = password,
                saveCredentials = saveCredentials,
                authMethod = authMethod,
                apiTokenId = apiTokenId,
                apiTokenSecret = apiTokenSecret
            )
        )
    }

    fun loadSavedCredentials(): SavedCredentials? {
        return credentialStore?.loadSavedCredentials()
    }

    fun clearSavedCredentials() {
        credentialStore?.clearSavedCredentials()
    }

    fun hasSavedCredentials(): Boolean {
        return credentialStore?.hasSavedCredentials() ?: false
    }

    fun authenticate(serverConfig: ServerConfig, onSuccess: (() -> Unit)? = null) {
        Log.d(TAG, "Starting authentication process")
        viewModelScope.launch {
            if (sessionController.authenticate(serverConfig)) {
                onSuccess?.invoke()
            }
        }
    }

    fun getApiService(): ProxmoxApiService? {
        return sessionController.createApiService()
    }

    fun setAuthenticated(authenticated: Boolean) {
        sessionController.setAuthenticated(authenticated)
    }

    fun setCurrentServer(server: ServerConfig?) {
        sessionController.setCurrentServer(server)
    }

    fun setLoading(loading: Boolean) {
        sessionController.setLoading(loading)
    }

    fun setErrorMessage(message: String?) {
        sessionController.setErrorMessage(message)
    }

    fun clearError() {
        sessionController.clearError()
    }

    fun clearUntrustedServerCertificate() {
        sessionController.clearUntrustedServerCertificate()
    }

    fun cancelTfaChallenge() {
        sessionController.cancelTfaChallenge()
    }

    fun completeTfa(otp: String, onSuccess: (() -> Unit)? = null) {
        viewModelScope.launch {
            if (sessionController.completeTfa(otp)) {
                onSuccess?.invoke()
            }
        }
    }

    fun logout() {
        Log.d(TAG, "Logging out user")
        viewModelScope.launch {
            sessionController.logout()
        }
    }

    override fun onCleared() {
        if (ownsAuthSessionController) {
            sessionController.close()
        }
        super.onCleared()
    }
}
