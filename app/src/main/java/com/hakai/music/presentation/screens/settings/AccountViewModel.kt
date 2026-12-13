package com.hakai.music.presentation.screens.settings

import android.app.Activity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hakai.music.data.sync.CloudSyncScheduler
import com.hakai.music.domain.model.UserAccount
import com.hakai.music.domain.repository.AuthRepository
import com.hakai.music.domain.repository.CloudSyncRepository
import com.hakai.music.domain.repository.SignInResult
import com.hakai.music.domain.repository.SyncStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * The account section.
 *
 * It owns the session and nothing else — no screen reads Firebase, and signing in or out changes
 * only whether synchronisation runs. The app behaves identically either way.
 */
@HiltViewModel
class AccountViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val cloudSyncRepository: CloudSyncRepository,
    private val syncScheduler: CloudSyncScheduler,
) : ViewModel() {

    val account: StateFlow<UserAccount?> = authRepository.account

    val syncStatus: StateFlow<SyncStatus> = cloudSyncRepository.status

    val isAvailable: Boolean get() = authRepository.isAvailable

    private val _signInError = MutableStateFlow<String?>(null)
    val signInError: StateFlow<String?> = _signInError.asStateFlow()

    private val _signingIn = MutableStateFlow(false)
    val signingIn: StateFlow<Boolean> = _signingIn.asStateFlow()

    /**
     * Kept as a StateFlow so the section keeps rendering while the picker is up: the credential
     * sheet is a separate system UI and this Activity is still alive underneath it.
     */
    val lastSyncedAtMillis: StateFlow<Long?> = cloudSyncRepository.lastSyncedAtMillis.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = null,
    )

    fun signIn(activity: Activity) {
        if (_signingIn.value) return
        _signingIn.value = true
        _signInError.value = null
        viewModelScope.launch {
            when (val result = authRepository.signInWithGoogle(activity)) {
                SignInResult.Success -> syncScheduler.syncNow()
                // Backing out of the picker is not a failure and is not reported as one.
                SignInResult.Cancelled -> Unit
                SignInResult.Unavailable -> _signInError.value = UNAVAILABLE_MESSAGE
                is SignInResult.Failed -> _signInError.value = result.message ?: GENERIC_MESSAGE
            }
            _signingIn.value = false
        }
    }

    /** Ends the session and stops the schedule. No local data is deleted — downloads included. */
    fun signOut() {
        viewModelScope.launch {
            syncScheduler.stop()
            authRepository.signOut()
        }
    }

    fun syncNow() {
        syncScheduler.syncNow()
    }

    fun dismissError() {
        _signInError.value = null
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
        const val UNAVAILABLE_MESSAGE = "This build has no Firebase configuration."
        const val GENERIC_MESSAGE = "Sign-in did not complete."
    }
}
