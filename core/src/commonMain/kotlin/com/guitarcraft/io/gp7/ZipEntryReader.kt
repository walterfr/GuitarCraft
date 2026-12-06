package com.guitarcraft.io.gp7

internal expect fun readZipEntry(zipBytes: ByteArray, entryName: String): ByteArray?

internal expect fun writeZipEntries(entries: Map<String, ByteArray>): ByteArray
