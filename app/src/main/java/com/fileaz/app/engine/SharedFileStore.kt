package com.fileaz.app.engine

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf

object SharedFileStore {
    val selectedFiles = mutableStateListOf<SelectedFile>()
    val lastResult = mutableStateOf<ConversionResult?>(null)
    val history = mutableStateListOf<ConversionResult>()

    private val listeners = mutableSetOf<() -> Unit>()

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    private fun notifyListeners() {
        listeners.toList().forEach { it.invoke() }
    }

    fun addUris(context: Context, uris: List<Uri>, replace: Boolean = false) {
        if (replace) selectedFiles.clear()
        uris.forEach { uri ->
            if (selectedFiles.none { it.uri == uri }) {
                selectedFiles.add(FileEngine.inspectUri(context, uri))
            }
        }
        notifyListeners()
    }

    fun removeFile(file: SelectedFile) {
        selectedFiles.remove(file)
        notifyListeners()
    }

    fun clearFiles() {
        selectedFiles.clear()
        notifyListeners()
    }

    fun recordResult(result: ConversionResult) {
        lastResult.value = result
        history.add(0, result)
        if (history.size > 25) {
            history.removeAt(history.lastIndex)
        }
        notifyListeners()
    }
}
