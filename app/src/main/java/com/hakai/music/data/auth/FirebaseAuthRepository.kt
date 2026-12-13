package com.hakai.music.data.auth

import android.app.Activity
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import com.hakai.music.data.cloud.FirebaseGateway
import com.hakai.music.domain.model.UserAccount
import com.hakai.music.domain.repository.AuthRepository
import com.hakai.music.domain.repository.SignInResult
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await

/**
 * Google sign-in through Credential Manager, exchanged for a Firebase session.
 *
 * Credential Manager rather than the retired `GoogleSignInClient`: the system owns the account
 * picker, this app never sees a password, and there is nothing to store locally — Firebase persists
 * its own session, which is what makes the account survive a restart.
 *
 * Every failure path returns a [SignInResult] instead of throwing. A user who cancels the picker has
 * not hit an error and is not told they have.
 */
@Singleton
class FirebaseAuthRepository @Inject constructor(
    private val gateway: FirebaseGateway,
) : AuthRepository {

    private val _account = MutableStateFlow(gateway.auth?.currentUser?.toAccount())
    override val account: StateFlow<UserAccount?> = _account.asStateFlow()

    override val isAvailable: Boolean get() = gateway.isConfigured

    init {
        // The session outlives the process, so the restored user arrives through this listener
        // rather than being asked for at every call site.
        gateway.auth?.addAuthStateListener { auth ->
            _account.value = auth.currentUser?.toAccount()
        }
    }

    override suspend fun signInWithGoogle(activity: Activity): SignInResult {
        val auth = gateway.auth ?: return SignInResult.Unavailable
        val serverClientId = gateway.googleWebClientId() ?: return SignInResult.Unavailable

        val request = GetCredentialRequest.Builder()
            .addCredentialOption(
                GetGoogleIdOption.Builder()
                    .setServerClientId(serverClientId)
                    // False so the picker also offers accounts that have never used this app;
                    // filtering to previously authorised ones makes a first sign-in impossible.
                    .setFilterByAuthorizedAccounts(false)
                    .build(),
            )
            .build()

        return try {
            val response = CredentialManager.create(activity).getCredential(activity, request)
            val credential = response.credential
            val idToken = GoogleIdTokenCredential.createFrom(credential.data).idToken
            auth.signInWithCredential(GoogleAuthProvider.getCredential(idToken, null)).await()
            HakaiLog.info(LogArea.CLOUD) { "signed in" }
            SignInResult.Success
        } catch (cancelled: GetCredentialCancellationException) {
            HakaiLog.info(LogArea.CLOUD) { "sign-in dismissed by the user" }
            SignInResult.Cancelled
        } catch (none: NoCredentialException) {
            // The device has no Google account to offer. Nothing went wrong, and the message has to
            // say what to do rather than report a failure the user cannot act on.
            HakaiLog.info(LogArea.CLOUD) { "no Google account available on this device" }
            SignInResult.Failed(NO_ACCOUNT_MESSAGE)
        } catch (failure: GetCredentialException) {
            HakaiLog.warn(LogArea.CLOUD, "no usable Google credential", failure)
            SignInResult.Failed(failure.message)
        } catch (failure: Exception) {
            HakaiLog.warn(LogArea.CLOUD, "sign-in failed", failure)
            SignInResult.Failed(failure.message)
        }
    }

    /** Ends the Firebase session. Nothing local is deleted — see [AuthRepository.signOut]. */
    override suspend fun signOut() {
        gateway.auth?.signOut()
        _account.value = null
    }

    private companion object {
        const val NO_ACCOUNT_MESSAGE =
            "No Google account on this device. Add one in Android Settings, then try again."
    }

    private fun FirebaseUser.toAccount() = UserAccount(
        uid = uid,
        displayName = displayName,
        email = email,
        photoUrl = photoUrl?.toString(),
    )
}
