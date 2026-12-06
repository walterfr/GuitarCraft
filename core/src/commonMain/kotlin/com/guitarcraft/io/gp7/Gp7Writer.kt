package com.guitarcraft.io.gp7

import com.guitarcraft.io.gpif.GpifWriter
import com.guitarcraft.model.Score

/**
 * Clean-room .gp (GP7/GP8 ZIP container) writer packaging Content/score.gpif and metadata entries.
 */
class Gp7Writer {
    fun write(score: Score): ByteArray {
        val entries = linkedMapOf(
            "VERSION" to "7.0".encodeToByteArray(),
            "meta.json" to "{}".encodeToByteArray(),
            "Content/score.gpif" to GpifWriter().write(score),
            "Content/Preferences.json" to "{}".encodeToByteArray(),
        )
        return writeZipEntries(entries)
    }
}
