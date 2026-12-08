package com.guitarcraft.app

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.guitarcraft.io.ScoreLoader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainActivityInstrumentedTest {
    @Test
    fun appPackageAndBundledAssetsAreReadable() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals("com.guitarcraft.app", context.packageName)

        val sampleBytes = context.assets.open("sample.gp").use { it.readBytes() }
        val score = ScoreLoader().read(sampleBytes)
        assertTrue(score.tracks.isNotEmpty())

        val fontSize = context.assets.open("fonts/Bravura.otf").use { it.readBytes().size }
        assertTrue(fontSize > 1024)
    }

    @Test
    fun mainActivityLaunchesAndResumesCleanly() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                assertNotNull(activity)
            }
        }
    }
}
