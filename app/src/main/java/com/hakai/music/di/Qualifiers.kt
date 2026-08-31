package com.hakai.music.di

import javax.inject.Qualifier

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class IoDispatcher

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class DefaultDispatcher

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class MainDispatcher

/** Single-threaded dispatcher that owns playback state mutations, including bridge callbacks. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class PlaybackDispatcher

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationScope

/** Resolves from an InnerTube player response alone, without a page. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class DirectResolver

/** Resolves by driving the embedded YouTube player and reading its player response. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class PageResolver

/** The two above chained: direct first, page behind it. Reaches the network either way. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class NetworkResolver
