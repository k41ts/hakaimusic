package com.hakai.music.domain.model

data class SearchHistoryEntry(
    val id: Long,
    val query: String,
    val searchedAt: Long,
)
