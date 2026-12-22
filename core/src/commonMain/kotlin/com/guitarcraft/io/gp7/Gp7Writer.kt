package com.guitarcraft.io.gp7

import com.guitarcraft.io.gpif.GpifWriter
import com.guitarcraft.layout.dynamicMarks
import com.guitarcraft.model.Score

/**
 * Clean-room .gp (GP7/GP8 ZIP container) writer packaging Content/score.gpif and metadata entries.
 */
class Gp7Writer {
    private companion object {
        /**
         * A stylesheet with one entry: a count, the length of the name, the name, the type (0, a flag) and the value (off).
         * Without a stylesheet Guitar Pro 8 shows no dynamics.
         */
        val SHOW_DYNAMICS = "StandardNotation/hideDynamics".let { "\u0000\u0000\u0000\u0001${it.length.toChar()}$it\u0000\u0000" }.encodeToByteArray()
    }

    fun write(score: Score): ByteArray {
        val entries = linkedMapOf(
            "VERSION" to "7.0".encodeToByteArray(),
            "meta.json" to "{}".encodeToByteArray(),
            "Content/score.gpif" to GpifWriter().write(score),
            "Content/Preferences.json" to "{}".encodeToByteArray(),
        )
        // As on our score: a track that is f all along shows none.
        if (score.tracks.any { dynamicMarks(it).isNotEmpty() }) entries["Content/BinaryStylesheet"] = SHOW_DYNAMICS
        return writeZipEntries(entries)
    }
}
