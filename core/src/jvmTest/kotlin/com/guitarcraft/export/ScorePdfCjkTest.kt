package com.guitarcraft.export

import com.guitarcraft.io.ScoreLoader
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScorePdfCjkTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }

    private fun pdf(path: String) = ScorePdfWriter().write(ScoreLoader().read(root.resolve(path).readBytes()), 0)

    /** `cjk.musicxml` is our own sample; the Rust test compares the same hash. */
    @Test
    fun cjkTextUsesCidFontsAsTheRustAppDoes() {
        val bytes = pdf("rust/crates/export/tests/data/cjk.musicxml")
        val text = bytes.decodeToString()
        assertTrue(text.startsWith("%PDF-1.5"))
        // The title's Han and surrogate pair, a hangul lyric, a kana lyric.
        listOf("<97F3697D> Tj", "D842DFB7", "/UniGB-UTF16-H", "<B178B798> Tj", "/UniKS-UTF16-H", "<3046305F> Tj", "/UniJIS-UTF16-H", "/ToUnicode")
            .forEach { assertTrue(it in text, it) }
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals(root.resolve("rust/crates/export/tests/data/cjk.pdf.sha256").readText().trim(), hash)

        val latin = pdf("fixtures/formats/json_solo.json").decodeToString()
        assertTrue(latin.startsWith("%PDF-1.4") && "/Type0" !in latin)
    }
}
