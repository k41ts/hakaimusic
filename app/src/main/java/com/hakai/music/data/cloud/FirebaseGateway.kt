package com.hakai.music.data.cloud

import android.annotation.SuppressLint
import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.hakai.music.BuildConfig
import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The one place that knows whether this build has a Firebase project behind it.
 *
 * `google-services.json` is not in the repository, and the Gradle plugin that consumes it is applied
 * only when the file is present. Without it there is no Firebase app to initialise, so every cloud
 * feature has to be able to say "not available here" rather than crash. Everything Firebase-shaped
 * goes through this object so that check happens exactly once.
 */
@Singleton
class FirebaseGateway @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {

    private val app: FirebaseApp? by lazy {
        if (!BuildConfig.FIREBASE_CONFIGURED) {
            HakaiLog.info(LogArea.CLOUD) { "no Firebase configuration in this build" }
            return@lazy null
        }
        runCatching { FirebaseApp.initializeApp(context) ?: FirebaseApp.getInstance() }
            .onFailure { HakaiLog.warn(LogArea.CLOUD, "Firebase failed to initialise", it) }
            .getOrNull()
    }

    val isConfigured: Boolean get() = app != null

    val auth: FirebaseAuth? get() = app?.let { FirebaseAuth.getInstance(it) }

    val firestore: FirebaseFirestore? get() = app?.let { FirebaseFirestore.getInstance(it) }

    /**
     * The OAuth web client id the google-services plugin writes into resources.
     *
     * Looked up by name rather than through `R.string`: the resource does not exist in a build
     * without `google-services.json`, and referencing it directly would stop that build compiling.
     */
    @SuppressLint("DiscouragedApi") // deliberate, for the reason above
    fun googleWebClientId(): String? {
        val id = context.resources.getIdentifier(
            "default_web_client_id",
            "string",
            context.packageName,
        )
        return if (id == 0) null else context.getString(id)
    }
}
