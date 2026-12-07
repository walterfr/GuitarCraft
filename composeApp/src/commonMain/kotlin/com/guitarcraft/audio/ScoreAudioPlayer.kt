package com.guitarcraft.audio

expect class ScoreAudioPlayer() {
    val loadedSoundFontName: String?

    /** Null when per-track fx are fully applied live; otherwise a pt-BR note on what live playback leaves out. */
    val trackFxLiveNote: String?

    fun load(sequence: SequencedScore)
    fun play(onPosition: (barIndex: Int, beatIndex: Int) -> Unit, onFinished: () -> Unit)
    fun pause()
    fun stop()
    fun setTempoScale(scale: Float)
    fun seekTo(barIndex: Int, beatIndex: Int = 0)
    fun seekToTick(tick: Long)
    fun currentTick(): Long
    fun setLoopRange(startBar: Int?, endBar: Int?)
    fun setMixState(mix: TrackMixState)
    fun setCountInEnabled(enabled: Boolean)
    fun setPlaybackMetronomeEnabled(enabled: Boolean)
    fun setSpeedTrainer(config: SpeedTrainerConfig, onScaleChanged: ((Float) -> Unit)? = null)
    fun loadSoundFont(path: String): Result<String>
    fun close()
}

internal class MetronomeTickCursor {
    private var rangeIdx: Int = -1
    private var beatInBar: Long = 0L
    var nextTick: Long = Long.MAX_VALUE
        private set
    var nextIsDownbeat: Boolean = false
        private set

    fun reset(seq: SequencedScore?, fromTick: Long) {
        val ranges = seq?.barTickRanges
        if (ranges == null || ranges.isEmpty()) {
            rangeIdx = -1
            beatInBar = 0L
            nextTick = Long.MAX_VALUE
            nextIsDownbeat = false
            return
        }
        val ppq = seq.ppq.coerceAtLeast(1).toLong()
        val startIdx = findRangeIndexAtOrAfter(ranges, fromTick)
        if (startIdx < 0) {
            rangeIdx = -1
            beatInBar = 0L
            nextTick = Long.MAX_VALUE
            nextIsDownbeat = false
            return
        }
        val range = ranges[startIdx]
        if (fromTick <= range.startTick) {
            rangeIdx = startIdx
            beatInBar = 0L
            nextTick = range.startTick
            nextIsDownbeat = true
            return
        }
        val offset = fromTick - range.startTick
        val candidateBeat = (offset + ppq - 1L) / ppq
        val candidateTick = range.startTick + candidateBeat * ppq
        if (candidateTick < range.endTick) {
            rangeIdx = startIdx
            beatInBar = candidateBeat
            nextTick = candidateTick
            nextIsDownbeat = (candidateBeat == 0L)
        } else {
            val nextIdx = startIdx + 1
            if (nextIdx < ranges.size) {
                rangeIdx = nextIdx
                beatInBar = 0L
                nextTick = ranges[nextIdx].startTick
                nextIsDownbeat = true
            } else {
                rangeIdx = -1
                beatInBar = 0L
                nextTick = Long.MAX_VALUE
                nextIsDownbeat = false
            }
        }
    }

    fun advance(seq: SequencedScore) {
        val ranges = seq.barTickRanges
        if (rangeIdx !in ranges.indices) {
            nextTick = Long.MAX_VALUE
            nextIsDownbeat = false
            return
        }
        val ppq = seq.ppq.coerceAtLeast(1).toLong()
        val curRange = ranges[rangeIdx]
        val nextBeat = beatInBar + 1L
        val candidateTick = curRange.startTick + nextBeat * ppq
        if (candidateTick < curRange.endTick) {
            beatInBar = nextBeat
            nextTick = candidateTick
            nextIsDownbeat = false
        } else {
            val nextIdx = rangeIdx + 1
            if (nextIdx < ranges.size) {
                rangeIdx = nextIdx
                beatInBar = 0L
                nextTick = ranges[nextIdx].startTick
                nextIsDownbeat = true
            } else {
                rangeIdx = -1
                beatInBar = 0L
                nextTick = Long.MAX_VALUE
                nextIsDownbeat = false
            }
        }
    }

    private fun findRangeIndexAtOrAfter(ranges: List<BarTickRange>, tick: Long): Int {
        var lo = 0
        var hi = ranges.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (ranges[mid].endTick <= tick) {
                lo = mid + 1
            } else {
                hi = mid
            }
        }
        return if (lo < ranges.size) lo else -1
    }
}
