package com.fileaz.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateListOf
import com.fileaz.app.engine.FileEngine
import com.fileaz.app.engine.SelectedFile
import com.fileaz.app.ui.FileAzTheme
import com.fileaz.app.ui.MainScreen

class MainActivity : ComponentActivity() {

    private val selectedFiles = mutableStateListOf<SelectedFile>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIncomingIntent(intent)

        setContent {
            FileAzTheme {
                MainScreen(
                    selectedFiles = selectedFiles,
                    onAddUris = { uris -> addUris(uris) },
                    onRemoveFile = { file -> selectedFiles.remove(file) },
                    onClearFiles = { selectedFiles.clear() }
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
                    selectedFiles.clear()
                    addUris(listOf(uri))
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
                    selectedFiles.clear()
                    addUris(uris)
                }
            }
        }
    }

    private fun addUris(uris: List<Uri>) {
        uris.forEach { uri ->
            if (selectedFiles.none { it.uri == uri }) {
                selectedFiles.add(FileEngine.inspectUri(this, uri))
            }
        }
    }
}
