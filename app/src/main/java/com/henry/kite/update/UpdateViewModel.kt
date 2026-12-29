package com.henry.kite.update

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.util.Log
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.henry.kite.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

internal sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object Current : UpdateState
    data class Available(val release: GitHubRelease) : UpdateState
    data class Downloading(val progress: Int) : UpdateState
    data class Ready(val apk: File, val waitingForPermission: Boolean = false) : UpdateState
    data class Failed(@param:StringRes val message: Int) : UpdateState
}

internal class UpdateViewModel(application: Application) : AndroidViewModel(application) {
    private val updater = GitHubUpdater(application)
    private val mutableState = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state = mutableState.asStateFlow()
    private var task: Job? = null

    fun check() {
        if (mutableState.value != UpdateState.Idle) return
        mutableState.value = UpdateState.Checking
        task = runUpdate(R.string.update_check_failed) {
            val release = updater.check()
            mutableState.value = release?.let(UpdateState::Available) ?: UpdateState.Current
        }
    }

    fun download() {
        val current = mutableState.value as? UpdateState.Available ?: return
        mutableState.value = UpdateState.Downloading(0)
        task = runUpdate(R.string.update_download_failed) {
            val apk = updater.download(current.release) { percent ->
                mutableState.update { if (it is UpdateState.Downloading) UpdateState.Downloading(percent) else it }
            }
            mutableState.value = UpdateState.Ready(apk)
        }
    }

    private fun runUpdate(@StringRes errorMessage: Int, action: suspend () -> Unit): Job = viewModelScope.launch {
        try {
            action()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ensureActive()
            Log.w(TAG, "Update request failed", e)
            val message = if (e is InvalidUpdate) R.string.update_invalid_release else errorMessage
            mutableState.value = UpdateState.Failed(message)
        }
    }

    fun install(context: Context) {
        val ready = mutableState.value as? UpdateState.Ready ?: return
        try {
            if (updater.canInstall()) {
                context.startActivity(updater.installIntent(ready.apk))
                mutableState.value = UpdateState.Idle
            } else {
                mutableState.value = ready.copy(waitingForPermission = true)
                context.startActivity(updater.installPermissionIntent())
            }
        } catch (e: ActivityNotFoundException) {
            installFailed(e)
        } catch (e: SecurityException) {
            installFailed(e)
        }
    }

    fun resumeInstall(context: Context) {
        val state = mutableState.value
        if (state is UpdateState.Ready && state.waitingForPermission && updater.canInstall()) install(context)
    }

    fun dismiss() {
        task?.cancel()
        mutableState.value = UpdateState.Idle
    }

    private fun installFailed(error: Exception) {
        Log.w(TAG, "Could not open the system installer", error)
        mutableState.value = UpdateState.Failed(R.string.update_install_failed)
    }

    private companion object {
        const val TAG = "KiteUpdate"
    }
}
