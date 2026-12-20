package com.hakai.music.playback.bridge

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.RenderProcessGoneDetail
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.hakai.music.core.config.ConfigProvider
import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import com.hakai.music.core.logging.PlaybackTrace
import com.hakai.music.di.ApplicationScope
import com.hakai.music.di.MainDispatcher
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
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

    /**
     * False until the injected script reports CONNECTED. Commands issued before that point reach a
     * page where `window.hakaiCommand` does not exist yet and are silently discarded, so every
     * sender waits on this instead.
     */
    private val ready = MutableStateFlow(false)

    @Volatile
    private var sessionId: String = UUID.randomUUID().toString()

    private var webView: WebView? = null
    private var bridgeScript: String? = null

    val currentSessionId: String get() = sessionId

    /**
     * True while the playback engine is making sound through the page. The resolver drives the
     * same page — it mutes it and loads another video to read a response — so it has to keep out
     * while this is set, or a download started mid-song silences the song.
     */
    @Volatile
    var playingThroughPage: Boolean = false

    /**
     * Creates the WebView on first use and suspends until the bridge inside it is live.
     *
     * Waiting here is what makes [send] meaningful: page load plus script injection takes about a
     * second on a real device, and anything sent into that window is lost without a trace.
     */
    suspend fun ensureStarted(bootstrapVideoId: String) {
        createIfNeeded(bootstrapVideoId)
        try {
            withTimeout(READY_TIMEOUT_MS) { ready.first { it } }
        } catch (timeout: TimeoutCancellationException) {
            // A page that never reported CONNECTED is not going to start doing so, and
            // createIfNeeded would keep handing this same dead WebView to every later attempt —
            // one failed load turning into a player that can never be started again. Dropping it
            // here costs a page load and makes the next attempt a real one.
            PlaybackTrace.warn(
                PlaybackTrace.Stage.BRIDGE_REJECTED,
                bootstrapVideoId,
                "bridge never became ready, discarding WebView",
            )
            release()
            throw timeout
        }
    }

    private suspend fun createIfNeeded(bootstrapVideoId: String) = withContext(mainDispatcher) {
        if (webView != null) return@withContext
        sessionId = UUID.randomUUID().toString()
        ready.value = false
        PlaybackTrace.log(
            PlaybackTrace.Stage.WEBVIEW_CREATE,
            bootstrapVideoId,
            "session=${sessionId.take(8)} thread=${Thread.currentThread().name}",
        )
        webView = createWebView().also { view ->
            view.loadUrl("$WATCH_BASE?v=$bootstrapVideoId", mapOf("Referer" to ORIGIN))
            PlaybackTrace.log(
                PlaybackTrace.Stage.WEBVIEW_PAGE_STARTED,
                bootstrapVideoId,
                "embed load issued",
            )
        }
    }

    suspend fun send(command: BridgeCommand): Boolean = withContext(mainDispatcher) {
        val view = webView ?: return@withContext false
        if (!ready.value) {
            PlaybackTrace.warn(
                PlaybackTrace.Stage.BRIDGE_REJECTED,
                null,
                "command dropped, bridge not ready",
            )
            return@withContext false
        }
        val payload = json.encodeToString(BridgeCommand.serializer(), command)
        val script = "window.hakaiCommand(" + json.encodeToString(String.serializer(), payload) + ")"
        view.evaluateJavascript(script, null)
        true
    }

    suspend fun release() = withContext(mainDispatcher) {
        ready.value = false
        sessionId = UUID.randomUUID().toString()
        webView?.let { view ->
            view.stopLoading()
            view.removeJavascriptInterface(BRIDGE_OBJECT)
            view.destroy()
        }
        webView = null
    }

    /**
     * Drops the page and the visitor cookies behind it, so the next page is a new visitor. A
     * session YouTube has cut off stays cut off however often it is reloaded. Nothing else in the
     * app keeps cookies in the WebView: signing in goes through Credential Manager.
     */
    suspend fun discardSession() {
        playingThroughPage = false
        release()
        withContext(mainDispatcher) { CookieManager.getInstance().removeAllCookies(null) }
    }

    /**
     * Registers the ad sanitizer to run before any page script.
     *
     * Timing is the whole point. The watch page assigns `ytInitialPlayerResponse` while it is still
     * parsing, so the bridge — injected at `onPageFinished` — cannot reach the first track's
     * response. Document-start injection is the only hook early enough.
     *
     * When the WebView implementation is too old to support it the page is left exactly as it is
     * today: ads, but working playback.
     */
    private fun installSanitizer(view: WebView) {
        val script = runCatching {
            context.assets.open(SANITIZER_ASSET).bufferedReader().use { it.readText() }
        }.getOrElse { failure ->
            HakaiLog.warn(LogArea.WEBVIEW, "sanitizer asset unreadable", failure)
            return
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(view, script, setOf(ORIGIN))
            PlaybackTrace.log(PlaybackTrace.Stage.WEBVIEW_SCRIPT_INJECTED, null, "sanitizer registered")
        } else {
            HakaiLog.warn(LogArea.WEBVIEW, "document-start scripts unsupported, ads not filtered")
        }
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
        installSanitizer(this)
        webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                if (message.message().startsWith(SANITIZER_LOG_PREFIX)) {
                    PlaybackTrace.log(PlaybackTrace.Stage.WEBVIEW_SCRIPT_INJECTED, null, message.message())
                }
                return true
            }
        }
        webViewClient = PlaybackWebViewClient()
    }

    private suspend fun injectBridge(view: WebView) {
        val script = bridgeScript ?: resolveBridgeScript()?.also { bridgeScript = it } ?: return
        withContext(mainDispatcher) {

            val sessionLiteral = json.encodeToString(String.serializer(), sessionId)
            view.evaluateJavascript("window.__hakaiSessionId = $sessionLiteral;", null)
            view.evaluateJavascript(script) { result ->
                PlaybackTrace.log(
                    PlaybackTrace.Stage.WEBVIEW_SCRIPT_INJECTED,
                    null,
                    "chars=${script.length} result=$result",
                )
            }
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
            if (session != sessionId) {
                PlaybackTrace.warn(
                    PlaybackTrace.Stage.BRIDGE_REJECTED,
                    null,
                    "stale session for type=$type",
                )
                return
            }
            if (!isMainFrame) {
                PlaybackTrace.warn(PlaybackTrace.Stage.BRIDGE_REJECTED, null, "iframe origin type=$type")
                return
            }
            if (type == "DIAG" || type == "FAILED" || type == "CONNECTED") {
                // These carry only shapes, counts and status codes, never stream material.
                PlaybackTrace.log(PlaybackTrace.Stage.BRIDGE_EVENT, null, "type=$type payload=$payload")
            } else {
                PlaybackTrace.log(
                    PlaybackTrace.Stage.BRIDGE_EVENT,
                    null,
                    "type=$type payloadChars=${payload?.length ?: 0}",
                )
            }
            val event = parse(type, payload) ?: return
            scope.launch { _events.emit(event) }
        }
    }

    private fun parse(type: String?, payload: String?): BridgeEvent? {
        val body = payload ?: return null
        return runCatching {
            when (type) {
                "CONNECTED" -> {
                    ready.value = true
                    BridgeEvent.Connected(json.decodeFromString<RawConnected>(body).href)
                }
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
                        playing = raw.playing,
                        muted = raw.muted,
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
        playerConfig?.let { put("playerConfig", it) }
    }.jsonObject

    /**
     * Named rather than an object expression so the renderer-death handling is visible to tooling
     * and to anyone reading the class list.
     *
     * The suppression is for a false positive: `onRenderProcessGone` is implemented below with the
     * framework signature and returns true, yet the androidx.webkit check still reports it missing.
     */
    @SuppressLint("MissingOnRenderProcessGone")
    private inner class PlaybackWebViewClient : WebViewClient() {
        override fun onPageFinished(view: WebView, url: String) {
            PlaybackTrace.log(
                PlaybackTrace.Stage.WEBVIEW_PAGE_FINISHED,
                null,
                "url=${PlaybackTrace.safeUrl(url)}",
            )
            scope.launch { injectBridge(view) }
        }

        /**
         * A crashed renderer takes the page with it but leaves the WebView object behind, and
         * `createIfNeeded` would hand that corpse to every later attempt. Discarding it and
         * claiming the crash is what keeps a renderer death from permanently disabling
         * playback — and returning true is what stops it from killing the app process.
         */
        override fun onRenderProcessGone(
            view: WebView,
            detail: RenderProcessGoneDetail,
        ): Boolean {
            PlaybackTrace.warn(
                PlaybackTrace.Stage.BRIDGE_REJECTED,
                null,
                "render process gone crashed=${detail.didCrash()}",
            )
            ready.value = false
            if (webView === view) {
                webView = null
                view.destroy()
            }
            return true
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

    private companion object {
        const val BRIDGE_OBJECT = "hakaiBridge"
        const val BRIDGE_ASSET = "hakai_bridge.js"
        const val SANITIZER_ASSET = "hakai_sanitizer.js"
        const val SANITIZER_LOG_PREFIX = "[HakaiSanitizer]"
        const val ORIGIN = "https://www.youtube.com"

        /**
         * The watch page, not `/embed`.
         *
         * Opened top-level in a WebView the embed player refuses to configure — first error 153,
         * then 152-4 "this video is unavailable", whose own error screen links to the watch page.
         * The reference app works around the same wall from the other side: it loads `/embed` and
         * then rewrites both the history entry and the player's `WEB_EMBEDDED_PLAYER` identity to
         * look like the watch page (see `docs/reference/playback.md`). Loading the watch page
         * directly reaches the same state without patching the player's own script.
         */
        const val WATCH_BASE = "https://www.youtube.com/watch"
        const val READY_TIMEOUT_MS = 15_000L
        const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/125.0.0.0 Safari/537.36"
    }
}
