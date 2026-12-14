package com.hakai.music

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.hakai.music.core.util.DeepLink
import com.hakai.music.core.util.DeepLinkParser
import com.hakai.music.presentation.HakaiApp
import com.hakai.music.presentation.MainViewModel
import com.hakai.music.presentation.theme.HakaiTheme
import com.hakai.music.presentation.theme.HakaiThemeStyle
import androidx.activity.viewModels
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private var pendingDeepLink by mutableStateOf<DeepLink?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        pendingDeepLink = intent?.dataString?.let(DeepLinkParser::parse)

        setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            // Stage is the app's one look, matching the web app; Aurora and Monochrome are no longer
            // offered, whatever an older version stored.
            HakaiTheme(
                style = HakaiThemeStyle.STAGE,
                themeMode = settings.themeMode,
                grayscaleArtwork = false,
            ) {
                HakaiApp(
                    deepLink = pendingDeepLink,
                    onDeepLinkHandled = { pendingDeepLink = null },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.onForeground()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingDeepLink = intent.dataString?.let(DeepLinkParser::parse)
    }
}
