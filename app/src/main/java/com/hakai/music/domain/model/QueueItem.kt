package com.hakai.music.domain.model

data class QueueItem(
    val uid: Long,
    val track: Track,
)

data class QueueSnapshot(
    val items: List<QueueItem>,
    val currentIndex: Int,
    val positionMs: Long,
    val repeatMode: RepeatMode,
    val shuffleEnabled: Boolean,
) {
    val currentItem: QueueItem? get() = items.getOrNull(currentIndex)

    companion object {
        val EMPTY = QueueSnapshot(
            items = emptyList(),
            currentIndex = -1,
            positionMs = 0L,
            repeatMode = RepeatMode.OFF,
            shuffleEnabled = false,
        )
    }
}

enum class RepeatMode {
    OFF,
    ONE,
    ALL,
}
