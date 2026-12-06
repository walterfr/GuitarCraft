package com.guitarcraft.tools

expect class MetronomePlayer() {
    fun start(bpm: Int, beatsPerBar: Int, onBeat: (beatInBar: Int) -> Unit)
    fun updateBpm(bpm: Int)
    fun updateBeatsPerBar(beatsPerBar: Int)
    fun stop()
    fun close()
}

expect class MicPitchCapturer() {
    fun start(onReading: (TunerReading?) -> Unit, onError: (String) -> Unit)
    fun stop()
    fun close()
}
