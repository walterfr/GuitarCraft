package com.guitarcraft.io.gp7

import com.guitarcraft.io.gpif.GpifReader
import com.guitarcraft.model.Score

/**
 * Clean-room .gp (GP7/GP8 ZIP container) reader: extracts Content/score.gpif and delegates to GpifReader.
 */
class Gp7Reader {
    fun read(bytes: ByteArray): Score {
        val gpifBytes = readZipEntry(bytes, "Content/score.gpif")
            ?: readZipEntry(bytes, "score.gpif")
            ?: error("Missing Content/score.gpif inside .gp ZIP container")
        return GpifReader().read(gpifBytes)
    }
}
