package com.hakai.music.presentation.components

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

/**
 * Wraps a download action with the one permission it can need: Android 9 and older ask before an
 * app may write to the Music folder. The download runs whatever the answer; refused, the song is
 * kept in the app's own folder instead.
 */
@Composable
fun rememberDownloadAction(onDownload: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val download by rememberUpdatedState(onDownload)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { download() }
    return {
        val mustAsk = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        if (mustAsk) launcher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE) else download()
    }
}
