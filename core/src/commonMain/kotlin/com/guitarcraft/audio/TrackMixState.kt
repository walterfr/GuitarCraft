package com.guitarcraft.audio

data class TrackMixState(
    val mutedTracks: Set<Int> = emptySet(),
    val soloTracks: Set<Int> = emptySet(),
    val trackVolumes: Map<Int, Float> = emptyMap(),
) {
    fun effectiveGain(trackIndex: Int): Float {
        if (trackIndex in mutedTracks) return 0f
        if (soloTracks.isNotEmpty() && trackIndex !in soloTracks) return 0f
        return (trackVolumes[trackIndex] ?: 1.0f).coerceIn(0f, 1.5f)
    }

    fun isAudible(trackIndex: Int): Boolean = effectiveGain(trackIndex) > 0.001f
}
