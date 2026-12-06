package com.guitarcraft.app

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts

class MainActivity : ComponentActivity() {
    private var pendingOpenCallback: ((LoadedScoreFile) -> Unit)? = null
    private var pendingSaveBytes: ByteArray? = null
    private var pendingSaveCallback: ((String) -> Unit)? = null
    private var pendingMicCallback: ((Boolean) -> Unit)? = null

    private val openDocLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        val cb = pendingOpenCallback
        pendingOpenCallback = null
        if (uri != null && cb != null) {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
            if (bytes != null) {
                cb(LoadedScoreFile(uri.lastPathSegment ?: "score.gp", bytes))
            }
        }
    }

    private val createDocLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri: Uri? ->
        val bytes = pendingSaveBytes
        val cb = pendingSaveCallback
        pendingSaveBytes = null
        pendingSaveCallback = null
        if (uri != null && bytes != null) {
            runCatching {
                contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
            }.onSuccess {
                cb?.invoke(uri.lastPathSegment ?: "score.gp")
            }
        }
    }

    private val requestMicLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted: Boolean ->
        val cb = pendingMicCallback
        pendingMicCallback = null
        cb?.invoke(granted)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initial = runCatching {
            assets.open("sample.gp5").use { LoadedScoreFile("sample.gp5", it.readBytes()) }
        }.getOrNull()

        setContent {
            GuitarCraftApp(
                initialFile = initial,
                onRequestOpenFile = { onLoaded ->
                    pendingOpenCallback = onLoaded
                    openDocLauncher.launch(arrayOf("*/*"))
                },
                onRequestSaveFile = { suggestedName, bytes, onSaved ->
                    pendingSaveBytes = bytes
                    pendingSaveCallback = onSaved
                    createDocLauncher.launch(suggestedName)
                },
                onRequestMicPermission = { onResult ->
                    val granted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                        PackageManager.PERMISSION_GRANTED
                    if (granted) {
                        onResult(true)
                    } else {
                        pendingMicCallback = onResult
                        requestMicLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
            )
        }
    }
}
