package com.hakai.music.data.cloud

import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Query
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.tasks.await

/** One playlist as it is stored in the cloud, membership included. */
data class CloudPlaylist(
    val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    /** Ordered, and deduplicated on the way in, which is what keeps playlistId+trackId unique. */
    val trackIds: List<String>,
    /** Enough metadata for another device to show the playlist before it has played anything. */
    val tracks: List<CloudTrack>,
)

data class CloudTrack(
    val id: String,
    val title: String,
    val artist: String?,
    val channelId: String?,
    val thumbnailUrl: String?,
    val durationMs: Long?,
)

data class CloudListeningEvent(
    val eventId: String,
    val trackId: String,
    val startedAt: Long,
    val playDurationMs: Long,
    val completed: Boolean,
    /**
     * The track the event was about, carried with it.
     *
     * The listening log is joined to `tracks` before the ranking can read it, so an event that
     * arrives on a device with no row for its track would contribute nothing. Carrying a small
     * snapshot is what lets a second device inherit a taste profile rather than an empty log.
     */
    val track: CloudTrack?,
)

data class CloudNotInterested(
    val id: String,
    val trackId: String,
    val artist: String?,
    val createdAt: Long,
    val section: String,
)

data class CloudDeletion(
    val entityId: String,
    val entityType: String,
    val deletedAt: Long,
)

/**
 * Every read and write of a user's cloud documents, and the only class that speaks Firestore.
 *
 * Everything lives under `users/{uid}`. The uid comes from the signed-in Firebase session and is
 * never accepted from a caller, which is the same boundary the security rules enforce on the server
 * side — a client that lies about its uid is refused there, not here.
 *
 * There is no audio in here and there never will be: this is metadata only. Downloaded files stay
 * on the device.
 */
@Singleton
class FirestoreUserDataSource @Inject constructor(
    private val gateway: FirebaseGateway,
) {

    val isAvailable: Boolean get() = gateway.isConfigured

    private fun db(): FirebaseFirestore? = gateway.firestore

    private fun user(uid: String): DocumentReference? = db()?.collection(USERS)?.document(uid)

    private fun collection(uid: String, name: String): CollectionReference? =
        user(uid)?.collection(name)

    suspend fun playlists(uid: String): List<CloudPlaylist> {
        val snapshot = collection(uid, PLAYLISTS)?.get()?.await() ?: return emptyList()
        return snapshot.documents.mapNotNull { document ->
            val title = document.getString("title") ?: return@mapNotNull null
            @Suppress("UNCHECKED_CAST")
            val rawTracks = document.get("tracks") as? List<Map<String, Any?>> ?: emptyList()
            CloudPlaylist(
                id = document.id,
                title = title,
                createdAt = document.getLong("createdAt") ?: 0L,
                updatedAt = document.getLong("updatedAt") ?: 0L,
                trackIds = (document.get("trackIds") as? List<*>).orEmpty().filterIsInstance<String>(),
                tracks = rawTracks.mapNotNull { it.toCloudTrack() },
            )
        }
    }

    suspend fun writePlaylist(uid: String, playlist: CloudPlaylist) {
        collection(uid, PLAYLISTS)?.document(playlist.id)?.set(
            mapOf(
                "title" to playlist.title,
                "createdAt" to playlist.createdAt,
                "updatedAt" to playlist.updatedAt,
                "trackIds" to playlist.trackIds,
                "tracks" to playlist.tracks.map { it.toMap() },
            ),
        )?.await()
    }

    /**
     * The newest [limit] events.
     *
     * The order is not cosmetic. Without it Firestore answers in document-id order, and the ids
     * are random UUIDs, so past [limit] events the pull kept an arbitrary sample of history and
     * could leave out exactly the recent listening the taste profile weighs most.
     *
     * With [since], only events that started at or after it: a sync after the first one reads what
     * is new instead of paying for the same [limit] documents again.
     */
    suspend fun listeningEvents(uid: String, limit: Long, since: Long? = null): List<CloudListeningEvent> {
        val events = collection(uid, EVENTS) ?: return emptyList()
        val filtered = if (since != null) events.whereGreaterThanOrEqualTo("startedAt", since) else events
        val snapshot = filtered
            .orderBy("startedAt", Query.Direction.DESCENDING)
            .limit(limit)
            .get().await()
        return snapshot.documents.mapNotNull { document ->
            @Suppress("UNCHECKED_CAST")
            val track = (document.get("track") as? Map<String, Any?>)?.toCloudTrack()
            CloudListeningEvent(
                eventId = document.id,
                trackId = document.getString("trackId") ?: return@mapNotNull null,
                startedAt = document.getLong("startedAt") ?: return@mapNotNull null,
                playDurationMs = document.getLong("playDurationMs") ?: 0L,
                completed = document.getBoolean("completed") ?: false,
                track = track,
            )
        }
    }

    /**
     * One document per event id. Writing the same event again lands on the same document, which is
     * what makes a retried or repeated push idempotent instead of duplicating history.
     */
    suspend fun writeListeningEvents(uid: String, events: List<CloudListeningEvent>) {
        val collection = collection(uid, EVENTS) ?: return
        val batch = db()?.batch() ?: return
        events.forEach { event ->
            batch.set(
                collection.document(event.eventId),
                mapOf(
                    "trackId" to event.trackId,
                    "startedAt" to event.startedAt,
                    "playDurationMs" to event.playDurationMs,
                    "completed" to event.completed,
                    "track" to event.track?.toMap(),
                ),
            )
        }
        batch.commit().await()
    }

    suspend fun notInterested(uid: String): List<CloudNotInterested> {
        val snapshot = collection(uid, NOT_INTERESTED)?.get()?.await() ?: return emptyList()
        return snapshot.documents.mapNotNull { document ->
            CloudNotInterested(
                id = document.id,
                trackId = document.getString("trackId") ?: return@mapNotNull null,
                artist = document.getString("artist"),
                createdAt = document.getLong("createdAt") ?: 0L,
                section = document.getString("section") ?: "DISCOVERY",
            )
        }
    }

    suspend fun writeNotInterested(uid: String, feedback: List<CloudNotInterested>) {
        val collection = collection(uid, NOT_INTERESTED) ?: return
        val batch = db()?.batch() ?: return
        feedback.forEach { item ->
            batch.set(
                collection.document(item.id),
                mapOf(
                    "trackId" to item.trackId,
                    "artist" to item.artist,
                    "createdAt" to item.createdAt,
                    "section" to item.section,
                ),
            )
        }
        batch.commit().await()
    }

    /**
     * When the user last reset their recommendations (from the web app), or null if never.
     * Everything learned before it, on any device, no longer counts.
     */
    suspend fun tasteResetAt(uid: String): Long? =
        user(uid)?.get()?.await()?.getLong(TASTE_RESET_AT)

    /** Records a reset made on this device, so the web app and other phones apply it too. */
    suspend fun writeTasteResetAt(uid: String, at: Long) {
        user(uid)?.set(mapOf(TASTE_RESET_AT to at), SetOptions.merge())?.await()
    }

    suspend fun deletions(uid: String): List<CloudDeletion> {
        val snapshot = collection(uid, DELETIONS)?.get()?.await() ?: return emptyList()
        return snapshot.documents.mapNotNull { document ->
            CloudDeletion(
                entityId = document.id,
                entityType = document.getString("entityType") ?: return@mapNotNull null,
                deletedAt = document.getLong("deletedAt") ?: 0L,
            )
        }
    }

    /**
     * Tombstones travel like anything else, and they take the document they refer to with them.
     * Without this a delete on one device would be undone by the next pull on another.
     */
    suspend fun writeDeletions(uid: String, deletions: List<CloudDeletion>) {
        val batch = db()?.batch() ?: return
        val tombstones = collection(uid, DELETIONS) ?: return
        deletions.forEach { deletion ->
            batch.set(
                tombstones.document(deletion.entityId),
                mapOf("entityType" to deletion.entityType, "deletedAt" to deletion.deletedAt),
            )
            collectionFor(uid, deletion.entityType)?.let { target ->
                batch.delete(target.document(deletion.entityId))
            }
        }
        batch.commit().await()
    }

    private fun collectionFor(uid: String, entityType: String): CollectionReference? =
        when (entityType) {
            TYPE_PLAYLIST -> collection(uid, PLAYLISTS)
            TYPE_NOT_INTERESTED -> collection(uid, NOT_INTERESTED)
            else -> null
        }

    private fun CloudTrack.toMap(): Map<String, Any?> = mapOf(
        "id" to id,
        "title" to title,
        "artist" to artist,
        "channelId" to channelId,
        "thumbnailUrl" to thumbnailUrl,
        "durationMs" to durationMs,
    )

    private fun Map<String, Any?>.toCloudTrack(): CloudTrack? {
        val id = this["id"] as? String ?: return null
        return CloudTrack(
            id = id,
            title = this["title"] as? String ?: id,
            artist = this["artist"] as? String,
            channelId = this["channelId"] as? String,
            thumbnailUrl = this["thumbnailUrl"] as? String,
            durationMs = (this["durationMs"] as? Number)?.toLong(),
        )
    }

    companion object {
        const val TYPE_PLAYLIST = "playlist"
        const val TYPE_NOT_INTERESTED = "not_interested"

        private const val USERS = "users"
        private const val PLAYLISTS = "playlists"
        private const val EVENTS = "listeningEvents"
        private const val NOT_INTERESTED = "notInterested"
        private const val DELETIONS = "deletions"
        private const val TASTE_RESET_AT = "tasteResetAt"
    }
}
