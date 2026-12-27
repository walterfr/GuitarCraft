package com.guitarcraft.app

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.guitarcraft.i18n.I18n
import java.io.File

class MainActivity : ComponentActivity() {
    private var pendingOpenCallback: ((LoadedScoreFile) -> Unit)? = null
    private var pendingSaveBytes: ByteArray? = null
    private var pendingSaveCallback: ((String) -> Unit)? = null
    private var pendingMicCallback: ((Boolean) -> Unit)? = null
    private var pendingAudioCallback: ((String) -> Unit)? = null

    private var recentFiles by mutableStateOf<List<RecentFileEntry>>(emptyList())
    private var dropSeq by mutableStateOf(0)
    private var externalScore by mutableStateOf<LoadedScoreFile?>(null)

    private val openDocLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        val cb = pendingOpenCallback
        pendingOpenCallback = null
        if (uri != null && cb != null) {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
            if (bytes != null) {
                val name = resolveDisplayName(uri, "score.gp")
                try {
                    val recentDir = File(filesDir, "recent").apply { mkdirs() }
                    val cached = File(recentDir, name.replace('/', '_'))
                    cached.writeBytes(bytes)
                    AppPreferences.addRecentFile(name, cached.absolutePath)
                    recentFiles = AppPreferences.loadRecentFiles()
                } catch (_: Throwable) {}
                cb(LoadedScoreFile(name, bytes))
            }
        }
    }

    private val openAudioLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        val cb = pendingAudioCallback
        pendingAudioCallback = null
        if (uri != null && cb != null) {
            val name = resolveDisplayName(uri, "backing.wav").replace('/', '_')
            runCatching {
                val dir = File(cacheDir, "backing").apply { mkdirs() }
                val outFile = File(dir, name)
                contentResolver.openInputStream(uri)?.use { input ->
                    outFile.outputStream().use { output -> input.copyTo(output) }
                }
                outFile.absolutePath
            }.onSuccess { path ->
                cb(path)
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
                cb?.invoke(resolveDisplayName(uri, "score.gp"))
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

    private fun resolveDisplayName(uri: Uri, fallback: String): String {
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val value = cursor.getString(idx)
                        if (!value.isNullOrBlank()) return value
                    }
                }
            }
        } catch (_: Throwable) {}
        return uri.lastPathSegment?.substringAfterLast('/') ?: fallback
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppPreferences.init(applicationContext)
        I18n.language = AppPreferences.getLanguage()
        recentFiles = AppPreferences.loadRecentFiles()
        if (savedInstanceState == null) checkForUpdate()
        val initialLightPaper = AppPreferences.getLightPaperTheme()

        val initial = runCatching {
            assets.open("sample.gp").use { LoadedScoreFile("sample.gp", it.readBytes()) }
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
                onRequestPickBackingTrack = { onPicked ->
                    pendingAudioCallback = onPicked
                    openAudioLauncher.launch(arrayOf("audio/*"))
                },
                recentFiles = recentFiles,
                onOpenRecentFile = { entry ->
                    val f = File(entry.path)
                    if (f.isFile && f.canRead()) {
                        AppPreferences.addRecentFile(f.name, f.absolutePath)
                        recentFiles = AppPreferences.loadRecentFiles()
                        externalScore = LoadedScoreFile(f.name, f.readBytes())
                        dropSeq++
                    }
                },
                onClearRecentFiles = {
                    AppPreferences.clearRecentFiles()
                    recentFiles = emptyList()
                },
                initialLightPaper = initialLightPaper,
                onLightPaperChanged = { AppPreferences.setLightPaperTheme(it) },
                externalDropSeq = dropSeq,
                externalFile = externalScore,
            )
        }
    }
}
