package com.guitarcraft.audio

import kotlin.test.Test
import kotlin.test.assertEquals

class TrackMixStateTest {
    @Test
    fun mixFollowsItsTracks() {
        val mix = TrackMixState(mutedTracks = setOf(0), soloTracks = setOf(2), trackVolumes = mapOf(1 to 0.5f))
        assertEquals(mix, mix.follow(listOf(0, 1, 2)))
        assertEquals(TrackMixState(setOf(1), setOf(2), mapOf(0 to 0.5f)), mix.follow(listOf(1, 0, 2)), "0 and 1 swapped")
        assertEquals(TrackMixState(emptySet(), setOf(1), mapOf(0 to 0.5f)), mix.follow(listOf(1, 2)), "0 deleted")
        assertEquals(mix, mix.follow(listOf(0, 1, 2, null)), "one added")
    }
}
