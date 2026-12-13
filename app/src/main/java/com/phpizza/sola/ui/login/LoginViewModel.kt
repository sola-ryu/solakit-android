package com.phpizza.sola.ui.login

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.phpizza.sola.data.auth.ServerPreferences
import com.phpizza.sola.data.network.ApiClient
import com.phpizza.sola.data.network.model.LoginRequestDto
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class LoginViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = ServerPreferences(application)

    private val _uiState = MutableStateFlow(
        LoginUiState(
            serverUrl = prefs.serverUrl,
            rememberConnection = prefs.isLoggedIn
        )
    )
    val uiState: StateFlow<LoginUiState> = _uiState.asStateFlow()

    fun onServerUrlChanged(newUrl: String) {
        _uiState.update { it.copy(serverUrl = newUrl, errorMessage = null) }
    }

    fun onPasswordChanged(newPassword: String) {
        _uiState.update { it.copy(password = newPassword, errorMessage = null) }
    }

    fun togglePasswordVisibility() {
        _uiState.update { it.copy(isPasswordVisible = !it.isPasswordVisible) }
    }

    fun onRememberConnectionChanged(remember: Boolean) {
        _uiState.update { it.copy(rememberConnection = remember) }
    }

    fun connect() {
        if (_uiState.value.isLoading) return
        val url = _uiState.value.serverUrl.trim()
        val password = _uiState.value.password

        val parsedUrl = url.toHttpUrlOrNull()
        if (parsedUrl == null) {
            _uiState.update { it.copy(errorMessage = "Enter a valid HTTP or HTTPS endpoint URL") }
            return
        }

        if (password.isBlank()) {
            _uiState.update { it.copy(errorMessage = "Password cannot be empty") }
            return
        }
        val remember = _uiState.value.rememberConnection
        _uiState.update { it.copy(isLoading = true, errorMessage = null) }

        viewModelScope.launch {
            try {
                // Configure ApiClient with the specified server URL
                ApiClient.configure(url, "")

                // Authenticate against the new login endpoint using bearer transport,
                // then keep the issued token for subsequent requests.
                val apiService = ApiClient.getService(url)
                val response = apiService.login(LoginRequestDto(password = password))
                if (!response.isSuccessful) {
                    throw LoginFailedException(response.code(), response.errorBody()?.string())
                }
                val authToken = response.body()
                    ?.get("token")?.takeIf { it.isJsonPrimitive }?.asString
                ApiClient.configure(url, authToken ?: "")

                // Verify the session is usable before proceeding
                apiService.getSessionInfo()

                // Save credentials if remember option is enabled
                if (remember) {
                    prefs.serverUrl = url
                    prefs.apiToken = authToken ?: ""
                    prefs.isLoggedIn = true
                } else {
                    prefs.clear()
                }

                _uiState.update { it.copy(isLoading = false, isSuccess = true) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: LoginFailedException) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = describeServerError(e.code, e.errorBody),
                        isSuccess = false
                    )
                }
            } catch (e: Exception) {
                // Login failed - surface user-friendly message
                val errorMsg = when {
                    e.message?.contains("ConnectException", ignoreCase = true) == true ->
                        "Could not connect to $url. Check server status and network."
                    else -> "Login failed: ${e.localizedMessage ?: "Unknown error"}"
                }

                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = errorMsg,
                        isSuccess = false
                    )
                }
            }
        }
    }

    /**
     * Maps the API's structured error envelope ({"error":{"code":...,"message":...}})
     * to a user-facing message; falls back to the HTTP status when no envelope is present.
     */
    private fun describeServerError(code: Int, errorBody: String?): String {
        val serverMessage = runCatching {
            JSONObject(errorBody.orEmpty())
                .optJSONObject("error")
                ?.optString("message")
                ?.takeIf { it.isNotBlank() }
        }.getOrNull()

        return when {
            serverMessage != null -> "Login failed ($code): $serverMessage"
            code == 401 || code == 403 -> "Authentication failed. Please check your password."
            code == 429 -> "Too many login attempts. Please wait a moment and try again."
            code >= 500 -> "The server encountered an error. Please try again later."
            else -> "Login failed with status $code"
        }
    }

    private class LoginFailedException(
        val code: Int,
        val errorBody: String?
    ) : Exception("Login failed with status $code")
}