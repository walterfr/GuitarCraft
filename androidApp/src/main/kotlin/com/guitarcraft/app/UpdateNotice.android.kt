package com.guitarcraft.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.guitarcraft.i18n.tr
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

private const val RELEASES = "https://github.com/walterfr/GuitarCraft/releases"
private const val RELEASES_API = "https://api.github.com/repos/walterfr/GuitarCraft/releases?per_page=10"
private const val DAY_MS = 24 * 60 * 60 * 1000L
private const val MAX_ANSWER = 2 * 1024 * 1024

/** Asks GitHub once a day whether a newer release exists and offers its page. Offline, it says nothing. */
fun Activity.checkForUpdate() {
    val prefs = getSharedPreferences("guitarcraft_updates", Context.MODE_PRIVATE)
    val running = packageManager.getPackageInfo(packageName, 0).versionName ?: return
    val now = System.currentTimeMillis()
    if (running.endsWith("-dev") || now - prefs.getLong("checked", 0L) in 0 until DAY_MS) return
    thread(isDaemon = true, name = "update-check") {
        val newer = runCatching { newerAndroidRelease(fetchReleases(), running) }
            .onSuccess { prefs.edit().putLong("checked", now).apply() }
            .getOrNull()
        if (newer != null && newer != prefs.getString("skipped", null)) {
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    AlertDialog.Builder(this)
                        .setTitle(tr("New version"))
                        .setMessage(tr("GuitarCraft %1 is available. You have %2.", newer, running))
                        .setPositiveButton(tr("Open download page")) { _, _ ->
                            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("$RELEASES/tag/v$newer"))) }
                        }
                        .setNegativeButton(tr("Later"), null)
                        .setNeutralButton(tr("Skip this version")) { _, _ -> prefs.edit().putString("skipped", newer).apply() }
                        .show()
                }
            }
        }
    }
}

private fun fetchReleases(): String {
    val connection = URL(RELEASES_API).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.setRequestProperty("User-Agent", "GuitarCraft/Update")
        return connection.inputStream.bufferedReader().use { reader ->
            val text = StringBuilder()
            val buffer = CharArray(8192)
            while (true) {
                val read = reader.read(buffer)
                if (read < 0) break
                text.append(buffer, 0, read)
                check(text.length <= MAX_ANSWER) { "answer too long" }
            }
            text.toString()
        }
    } finally {
        connection.disconnect()
    }
}
