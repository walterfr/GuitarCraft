package com.guitarcraft.audio

expect class BackingTrackPlayer() {
    val loadedName: String?
    val isLoaded: Boolean
    val volume: Float
    val offsetMs: Long

    fun load(pathOrUri: String): Result<String>
    fun playFromMs(positionMs: Long)
    fun pause()
    fun stop()
    fun setVolume(vol: Float)
    fun setOffsetMs(ms: Long)
    fun clear()
    fun close()
}
