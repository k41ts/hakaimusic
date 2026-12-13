package com.hakai.music.domain.repository

import android.app.Activity
import com.hakai.music.domain.model.UserAccount
import kotlinx.coroutines.flow.StateFlow

/** What came back from a sign-in attempt, in terms the UI can act on without knowing about Firebase. */
sealed interface SignInResult {
    data object Success : SignInResult

    /** The user backed out of the account picker. Not an error, and not reported as one. */
    data object Cancelled : SignInResult

    /** No Firebase project is configured in this build. */
    data object Unavailable : SignInResult

    data class Failed(val message: String?) : SignInResult
}

/**
 * The account session.
 *
 * Signing in is entirely optional: everything in HakaiMusic works without it, and this repository
 * reporting `null` forever is a supported state, not a degraded one. Nothing outside the data layer
 * ever sees a Firebase type.
 */
interface AuthRepository {

    /** Null while signed out. Restored from the persisted Firebase session at process start. */
    val account: StateFlow<UserAccount?>

    /** False when the build has no Firebase configuration, which makes signing in impossible. */
    val isAvailable: Boolean

    /** Needs an Activity: the credential picker is a UI flow the system hosts on top of one. */
    suspend fun signInWithGoogle(activity: Activity): SignInResult

    /**
     * Ends the session and nothing else. No local data is touched — not downloads, not playlists,
     * not the listening log. Signing out is a statement about an account, not about this device.
     */
    suspend fun signOut()
}
