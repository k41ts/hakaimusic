package com.hakai.music.playback.bridge

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.hakai.music.core.config.ConfigProvider
import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import com.hakai.music.di.ApplicationScope
import com.hakai.music.di.MainDispatcher
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject

/**
 * Owns the single headless WebView that hosts the real YouTube player.
 *
 * The user never sees this surface: it is never attached to a window. It exists because the
 * embedded player is the only place stream URLs come out already signed, and because it is the
 * fallback playback engine when a resolved URL is rejected.
 */
@Singleton
class YouTubeWebViewHost @Inject constructor(
    @param:ApplicationContext private val context: Context,
    @param:MainDispatcher private val mainDispatcher: CoroutineDispatcher,
    @param:ApplicationScope private val scope: CoroutineScope,
    private val configProvider: ConfigProvider,
    private val json: Json,
) {

    private val _events = MutableSharedFlow<BridgeEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<BridgeEvent> = _events

    @Volatile
    private var sessionId: String = UUID.randomUUID().toString()

    private var webView: WebView? = null
    private var bridgeScript: String? = null

    val currentSessionId: String get() = sessionId

    /** Creates the WebView on first use. Safe to call repeatedly. */
    suspend fun ensureStarted(bootstrapVideoId: String) = withContext(mainDispatcher) {
        if (webView != null) return@withContext
        sessionId = UUID.randomUUID().toString()
        webView = createWebView().also { view ->
            view.loadUrl("$EMBED_BASE/$bootstrapVideoId?$EMBED_QUERY")
        }
    }

    suspend fun send(command: BridgeCommand): Boolean = withContext(mainDispatcher) {
        val view = webView ?: return@withContext false
        val payload = json.encodeToString(BridgeCommand.serializer(), command)
        val script = "window.hakaiCommand(" + json.encodeToString(String.serializer(), payload) + ")"
        view.evaluateJavascript(script, null)
        true
    }

    suspend fun release() = withContext(mainDispatcher) {
        sessionId = UUID.randomUUID().toString()
        webView?.let { view ->
            view.stopLoading()
            view.removeJavascriptInterface(BRIDGE_OBJECT)
            view.destroy()
        }
        webView = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView = WebView(context).apply {
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = WebSettings.LOAD_DEFAULT
            userAgentString = DESKTOP_USER_AGENT
        }
        addJavascriptInterface(BridgeReceiver(), BRIDGE_OBJECT)
        webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                scope.launch { injectBridge(view) }
            }

            /**
             * The page is a playback surface, not a browser. Anything that tries to navigate off
             * the YouTube origin is refused rather than followed.
             */
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest,
            ): Boolean = request.url.host?.endsWith("youtube.com") != true
        }
    }

    private suspend fun injectBridge(view: WebView) {
        val script = bridgeScript ?: resolveBridgeScript()?.also { bridgeScript = it } ?: return
        withContext(mainDispatcher) {

            val sessionLiteral = json.encodeToString(String.serializer(), sessionId)
            view.evaluateJavascript("window.__hakaiSessionId = $sessionLiteral;", null)
            view.evaluateJavascript(script, null)
        }
    }

    /**
     * A remote script is used only when config declares a SHA-256 for it and the download matches;
     * otherwise the bundled asset is used. An unverified script is never injected.
     */
    private suspend fun resolveBridgeScript(): String? {
        configProvider.fetchVerifiedBridgeScript()?.let { return it }
        return runCatching {
            context.assets.open(BRIDGE_ASSET).bufferedReader().use { it.readText() }
        }.onFailure {
            HakaiLog.error(LogArea.WEBVIEW, "bridge script missing", it)
        }.getOrNull()
    }

    private inner class BridgeReceiver {

        /**
         * Called on a WebView-owned thread. Nothing here mutates playback state directly: the event
         * is validated, then handed to the playback layer through [events].
         */
        @JavascriptInterface
        fun postMessage(session: String?, type: String?, payload: String?, isMainFrame: Boolean) {
            if (session != sessionId) return
            if (!isMainFrame) return
            val event = parse(type, payload) ?: return
            scope.launch { _events.emit(event) }
        }
    }

    private fun parse(type: String?, payload: String?): BridgeEvent? {
        val body = payload ?: return null
        return runCatching {
            when (type) {
                "CONNECTED" -> BridgeEvent.Connected(json.decodeFromString<RawConnected>(body).href)
                "STATE_CHANGED" -> json.decodeFromString<RawStateChanged>(body).let { raw ->
                    BridgeEvent.StateChanged(
                        state = BridgeState.entries.firstOrNull { it.name == raw.state } ?: BridgeState.IDLE,
                        playing = raw.playing,
                        videoId = raw.videoId,
                    )
                }

                "PROGRESS" -> json.decodeFromString<RawProgress>(body).let { raw ->
                    BridgeEvent.Progress(
                        videoId = raw.videoId,
                        positionMs = raw.positionMs.coerceAtLeast(0L),
                        durationMs = raw.durationMs.coerceAtLeast(0L),
                        bufferedFraction = raw.bufferedFraction.coerceIn(0f, 1f),
                    )
                }

                "PLAYER_RESPONSE" -> json.decodeFromString<RawPlayerResponse>(body).let { raw ->
                    if (raw.videoId.isBlank()) {
                        null
                    } else {
                        BridgeEvent.PlayerResponse(raw.videoId, raw.toJsonObject())
                    }
                }

                "FAILED" -> json.decodeFromString<RawFailed>(body).let {
                    BridgeEvent.Failed(it.where, it.detail)
                }

                else -> null
            }
        }.onFailure {
            HakaiLog.warn(LogArea.WEBVIEW, "dropped malformed bridge event of type $type")
        }.getOrNull()
    }

    private fun RawPlayerResponse.toJsonObject(): JsonObject = buildJsonObject {
        playabilityStatus?.let { put("playabilityStatus", it) }
        videoDetails?.let { put("videoDetails", it) }
        streamingData?.let { put("streamingData", it) }
    }.jsonObject

    private companion object {
        const val BRIDGE_OBJECT = "hakaiBridge"
        const val BRIDGE_ASSET = "hakai_bridge.js"
        const val EMBED_BASE = "https://www.youtube.com/embed"
        const val EMBED_QUERY = "enablejsapi=1&autoplay=0&playsinline=1&controls=0&rel=0"
        const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/125.0.0.0 Safari/537.36"
    }
}
