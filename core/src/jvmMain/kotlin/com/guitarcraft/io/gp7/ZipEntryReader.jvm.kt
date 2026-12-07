package com.guitarcraft.io.gp7

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

internal actual fun readZipEntry(zipBytes: ByteArray, entryName: String): ByteArray? {
    val target = entryName.replace('\\', '/')
    ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
        while (true) {
            val entry = zis.nextEntry ?: break
            val norm = entry.name.replace('\\', '/')
            if (!entry.isDirectory && norm.equals(target, ignoreCase = true)) {
                return zis.readBytes()
            }
        }
    }
    return null
}

internal actual fun writeZipEntries(entries: Map<String, ByteArray>): ByteArray {
    val baos = ByteArrayOutputStream()
    ZipOutputStream(baos).use { zos ->
        for ((name, data) in entries) {
            zos.putNextEntry(ZipEntry(name).apply { time = 0 }) // fixed timestamp: reproducible output
            zos.write(data)
            zos.closeEntry()
        }
    }
    return baos.toByteArray()
}
