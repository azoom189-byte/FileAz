package com.fileaz.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.fileaz.app.engine.SharedFileStore
import com.fileaz.app.overlay.FloatingWheelService
import com.fileaz.app.ui.FileAzTheme
import com.fileaz.app.ui.MainScreen

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIncomingIntent(intent)

        if (FloatingWheelService.isBubblePrefEnabled(this) &&
            Settings.canDrawOverlays(this) &&
            !FloatingWheelService.isRunning
        ) {
            FloatingWheelService.sendAction(this, FloatingWheelService.ACTION_START)
        }

        setContent {
            FileAzTheme {
                MainScreen(
                    selectedFiles = SharedFileStore.selectedFiles,
                    onAddUris = { uris -> addUris(uris, replace = false) },
                    onRemoveFile = { file -> SharedFileStore.removeFile(file) },
                    onClearFiles = { SharedFileStore.clearFiles() }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (uri != null) {
                    addUris(listOf(uri), replace = true)
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                }
                if (!uris.isNullOrEmpty()) {
                    addUris(uris, replace = true)
                }
            }
        }
    }

    private fun addUris(uris: List<Uri>, replace: Boolean) {
        uris.forEach { uri ->
            runCatching {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }
        SharedFileStore.addUris(this, uris, replace = replace)
    }
}
