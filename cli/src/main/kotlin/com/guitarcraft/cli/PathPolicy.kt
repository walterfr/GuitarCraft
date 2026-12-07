package com.guitarcraft.cli

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/** Confines every file access to one read root and one write root (canonical real paths). */
class PathPolicy(readRoot: Path, writeRoot: Path) {
    private val read: Path = readRoot.toRealPath()
    private val write: Path = writeRoot.toRealPath()

    /** Existing file inside the read root. */
    fun readable(raw: String): Path {
        val real = resolve(raw, read).toRealPath()
        require(real.startsWith(read)) { "Path outside read root: $raw" }
        return real
    }

    /** File (existing or new) inside the write root; missing parent directories are created inside it. */
    fun writable(raw: String): Path {
        val target = resolve(raw, write)
        // Follow links for the deepest existing ancestor, then re-append the not-yet-existing tail.
        var existing: Path = target
        while (!Files.exists(existing, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            existing = existing.parent ?: error("Invalid path: $raw")
        }
        val real = existing.toRealPath().resolve(existing.relativize(target).toString()).normalize()
        require(real.startsWith(write) && real != write) { "Path outside write root: $raw" }
        Files.createDirectories(real.parent)
        require(real.parent.toRealPath().startsWith(write)) { "Path outside write root: $raw" }
        return real
    }

    private fun resolve(raw: String, root: Path): Path {
        require(raw.isNotBlank() && '\u0000' !in raw) { "Invalid path" }
        val p = Paths.get(raw)
        // Any ".." is refused outright: lexical normalisation can disagree with symlink resolution.
        require(p.none { it.toString() == ".." }) { "'..' not allowed in path: $raw" }
        return if (p.isAbsolute) p else root.resolve(p)
    }
}
