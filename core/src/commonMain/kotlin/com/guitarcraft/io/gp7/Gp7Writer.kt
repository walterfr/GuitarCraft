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
         * A stylesheet: the number of entries, then for each the length of its name, the name, the type (0, a flag) and the value.
         * Without a stylesheet Guitar Pro 8 shows no dynamics; with one it needs the two bold flags to keep its usual look.
         */
        val SHOW_DYNAMICS = listOf("Global/Font/Artist/bold" to 1, "Global/Font/Tempo/bold" to 1, "StandardNotation/hideDynamics" to 0)
            .let { flags -> flags.joinToString("", "\u0000\u0000\u0000${flags.size.toChar()}") { (name, on) -> "${name.length.toChar()}$name\u0000${on.toChar()}" } }
            .encodeToByteArray()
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
