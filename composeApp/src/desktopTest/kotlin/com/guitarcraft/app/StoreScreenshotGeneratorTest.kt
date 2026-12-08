package com.guitarcraft.app

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.guitarcraft.i18n.I18n
import com.guitarcraft.io.gp7.Gp7Writer
import com.guitarcraft.model.Bar
import com.guitarcraft.model.BarlineStyle
import com.guitarcraft.model.Beat
import com.guitarcraft.model.BendPoint
import com.guitarcraft.model.Duration
import com.guitarcraft.model.LyricLine
import com.guitarcraft.model.Marker
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.Note
import com.guitarcraft.model.NoteEffects
import com.guitarcraft.model.Score
import com.guitarcraft.model.TimeSignature
import com.guitarcraft.model.Track
import com.guitarcraft.model.Tuplet
import com.guitarcraft.model.Voice
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class StoreScreenshotGeneratorTest {
    private fun buildShowcaseScore(): Score {
        val masterBars = listOf(
            MasterBar(0, TimeSignature(4, 4), marker = Marker("Intro", 0x60A5FA)),
            MasterBar(1, TimeSignature(4, 4)),
            MasterBar(2, TimeSignature(4, 4), marker = Marker("Chorus", 0xE8A23A)),
            MasterBar(3, TimeSignature(4, 4)),
            MasterBar(4, TimeSignature(4, 4)),
            MasterBar(5, TimeSignature(4, 4)),
            MasterBar(6, TimeSignature(4, 4)),
            MasterBar(7, TimeSignature(4, 4), barline = BarlineStyle.FINAL),
        )

        val fullBend = NoteEffects(
            bendPoints = listOf(BendPoint(0, 0), BendPoint(50, 100), BendPoint(100, 100)),
        )
        val guitarBars = listOf(
            Bar(
                0,
                listOf(
                    Voice(
                        listOf(
                            Beat(Duration.QUARTER, chordName = "Am", notes = listOf(Note(5, 0), Note(2, 1), Note(1, 0))),
                            Beat(Duration.QUARTER, notes = listOf(Note(1, 3, effects = fullBend))),
                            Beat(Duration.QUARTER, notes = listOf(Note(1, 5))),
                            Beat(Duration.QUARTER, notes = listOf(Note(1, 7))),
                        ),
                    ),
                ),
            ),
            Bar(
                1,
                listOf(
                    Voice(
                        listOf(
                            Beat(Duration.EIGHTH, chordName = "G", tuplet = Tuplet(3, 2), notes = listOf(Note(6, 3), Note(1, 8))),
                            Beat(Duration.EIGHTH, tuplet = Tuplet(3, 2), notes = listOf(Note(1, 7))),
                            Beat(Duration.EIGHTH, tuplet = Tuplet(3, 2), notes = listOf(Note(1, 5))),
                            Beat(Duration.QUARTER, notes = listOf(Note(2, 5))),
                            Beat(Duration.HALF, notes = listOf(Note(2, 3))),
                        ),
                    ),
                ),
            ),
            Bar(
                2,
                listOf(
                    Voice(
                        listOf(
                            Beat(Duration.QUARTER, chordName = "F", notes = listOf(Note(6, 1), Note(2, 1))),
                            Beat(Duration.QUARTER, notes = listOf(Note(2, 3))),
                            Beat(Duration.QUARTER, chordName = "E7", notes = listOf(Note(6, 0), Note(3, 1))),
                            Beat(Duration.QUARTER, notes = listOf(Note(3, 2))),
                        ),
                    ),
                ),
            ),
            Bar(
                3,
                listOf(
                    Voice(
                        listOf(
                            Beat(Duration.HALF, chordName = "Am", notes = listOf(Note(5, 0), Note(3, 2), Note(2, 1))),
                            Beat(Duration.HALF, notes = listOf(Note(1, 0))),
                        ),
                    ),
                ),
            ),
            Bar(4, listOf(Voice(emptyList()))),
            Bar(5, listOf(Voice(emptyList()))),
            Bar(6, listOf(Voice(emptyList()))),
            Bar(
                7,
                listOf(
                    Voice(
                        listOf(
                            Beat(
                                Duration.WHOLE,
                                chordName = "Am",
                                notes = listOf(Note(5, 0), Note(4, 2), Note(3, 2), Note(2, 1), Note(1, 0)),
                            ),
                        ),
                    ),
                ),
            ),
        )
        val guitarTrack = Track(
            index = 0,
            name = "Guitar",
            isPercussion = false,
            strings = listOf(64, 59, 55, 50, 45, 40),
            bars = guitarBars,
            lyrics = listOf(
                LyricLine(0, "A-las my love you do me wrong"),
                LyricLine(0, "To cast me off dis-cour-teous-ly"),
            ),
        )

        val pianoBars = listOf(
            Bar(
                0,
                listOf(
                    Voice(
                        listOf(
                            Beat(Duration.QUARTER, notes = listOf(Note(1, 12), Note(5, 0))),
                            Beat(Duration.QUARTER, notes = listOf(Note(1, 8), Note(4, 2))),
                            Beat(Duration.QUARTER, notes = listOf(Note(1, 10), Note(5, 0))),
                            Beat(Duration.QUARTER, notes = listOf(Note(1, 12), Note(4, 2))),
                        ),
                    ),
                ),
            ),
            Bar(
                1,
                listOf(
                    Voice(
                        listOf(
                            Beat(Duration.HALF, notes = listOf(Note(1, 7), Note(6, 3))),
                            Beat(Duration.HALF, notes = listOf(Note(2, 8), Note(5, 2))),
                        ),
                    ),
                ),
            ),
            Bar(
                2,
                listOf(
                    Voice(
                        listOf(
                            Beat(Duration.HALF, notes = listOf(Note(1, 5), Note(6, 1))),
                            Beat(Duration.HALF, notes = listOf(Note(2, 5), Note(6, 0))),
                        ),
                    ),
                ),
            ),
            Bar(
                3,
                listOf(
                    Voice(
                        listOf(
                            Beat(Duration.WHOLE, notes = listOf(Note(1, 5), Note(2, 5), Note(5, 0))),
                        ),
                    ),
                ),
            ),
            Bar(4, listOf(Voice(emptyList()))),
            Bar(5, listOf(Voice(emptyList()))),
            Bar(6, listOf(Voice(emptyList()))),
            Bar(
                7,
                listOf(
                    Voice(
                        listOf(
                            Beat(Duration.WHOLE, notes = listOf(Note(1, 12), Note(2, 5), Note(5, 0))),
                        ),
                    ),
                ),
            ),
        )
        val pianoTrack = Track(
            index = 1,
            name = "Piano",
            isPercussion = false,
            strings = listOf(64, 59, 55, 50, 45, 40),
            bars = pianoBars,
            grandStaff = true,
        )

        return Score(
            title = "Greensleeves",
            artist = "Traditional",
            tempo = 104,
            masterBars = masterBars,
            tracks = listOf(guitarTrack, pianoTrack),
        )
    }

    private fun captureAppScreenshot(
        width: Int,
        height: Int,
        language: String,
        outFile: File,
        loadedFile: LoadedScoreFile,
        initialLightPaper: Boolean = false,
        afterLoad: ComposeUiTest.() -> Unit = {},
    ) {
        val saved = I18n.language
        try {
            I18n.language = language
            runDesktopComposeUiTest(width = width, height = height) {
                setContent {
                    GuitarCraftApp(
                        initialFile = loadedFile,
                        onRequestOpenFile = {},
                        initialLightPaper = initialLightPaper,
                    )
                }
                waitForIdle()
                afterLoad()
                waitForIdle()
                val awtImg = onRoot().captureToImage().toAwtImage()
                outFile.parentFile.mkdirs()
                ImageIO.write(awtImg, "png", outFile)
            }
        } finally {
            I18n.language = saved
        }
    }

    @Test
    fun generateStoreScreenshotsWhenRequested() {
        if (System.getenv("GUITARCRAFT_GENERATE_SCREENSHOTS") != "1" &&
            System.getProperty("guitarcraft.generateScreenshots") != "true"
        ) {
            return
        }

        val root = if (File("fastlane").isDirectory) File(".") else File("..")
        val bytes = Gp7Writer().write(buildShowcaseScore())
        val loadedFile = LoadedScoreFile("Greensleeves_Showcase.gp", bytes)

        val phoneLocales = listOf(
            Triple("en", "en-US", "Palette" to "Fretboard"),
            Triple("pt", "pt-BR", "Paleta" to "Braço"),
        )
        for ((lang, fastlaneLocale, labels) in phoneLocales) {
            val (paletteLabel, fretboardLabel) = labels
            val dir = File(root, "fastlane/metadata/android/$fastlaneLocale/images/phoneScreenshots")
            captureAppScreenshot(540, 960, lang, File(dir, "1_score.png"), loadedFile)
            captureAppScreenshot(540, 960, lang, File(dir, "2_palette.png"), loadedFile) {
                onNodeWithText(paletteLabel).performScrollTo().performClick()
            }
            captureAppScreenshot(540, 960, lang, File(dir, "3_fretboard.png"), loadedFile) {
                onNodeWithText(fretboardLabel).performScrollTo().performClick()
            }
        }

        val storeDir = File(root, "assets/app-icon/store")
        captureAppScreenshot(1280, 720, "en", File(storeDir, "itch-screenshot-1-studio.png"), loadedFile) {
            onNodeWithText("Palette").performScrollTo().performClick()
            onNodeWithText("Fretboard").performScrollTo().performClick()
        }
        captureAppScreenshot(1280, 720, "en", File(storeDir, "itch-screenshot-2-grandstaff-lyrics.png"), loadedFile) {
            onNodeWithText("Score").performScrollTo().performClick()
        }
        captureAppScreenshot(
            width = 1280,
            height = 720,
            language = "en",
            outFile = File(storeDir, "itch-screenshot-3-light-paper.png"),
            loadedFile = loadedFile,
            initialLightPaper = true,
        )
    }
}
