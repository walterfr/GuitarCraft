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

    /** The same mix after tracks were added, deleted or moved; `sources[i]` is where track `i` was, null for a new one. */
    fun follow(sources: List<Int?>): TrackMixState {
        val now = sources.withIndex().filter { it.value != null }
        return TrackMixState(
            mutedTracks = now.filter { it.value in mutedTracks }.map { it.index }.toSet(),
            soloTracks = now.filter { it.value in soloTracks }.map { it.index }.toSet(),
            trackVolumes = now.mapNotNull { (i, source) -> trackVolumes[source]?.let { i to it } }.toMap(),
        )
    }

    fun isAudible(trackIndex: Int): Boolean = effectiveGain(trackIndex) > 0.001f
}
