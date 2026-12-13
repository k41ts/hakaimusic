package com.hakai.music.domain.model

/**
 * The signed-in identity.
 *
 * [uid] is the only field anything is keyed on. Email changes, display names change, and neither is
 * a stable identifier — the cloud data lives under `users/{uid}` and nowhere else.
 */
data class UserAccount(
    val uid: String,
    val displayName: String?,
    val email: String?,
    val photoUrl: String?,
)
