package com.guitarcraft.audio

import com.guitarcraft.model.Score

class MidiWriter {
    fun write(score: Score): ByteArray {
        val sequence = ScoreSequencer().sequence(score)
        val maxIdx = score.tracks.maxOfOrNull { it.index } ?: -1
        val trackNames = if (maxIdx >= 0) {
            val map = score.tracks.associateBy { it.index }
            List(maxIdx + 1) { idx -> map[idx]?.name ?: "" }
        } else {
            emptyList()
        }
        return write(sequence, trackNames)
    }

    fun write(sequence: SequencedScore, trackNames: List<String> = emptyList()): ByteArray {
        val eventsByTrack = LinkedHashMap<Int, MutableList<MidiEvent>>()
        val tempoChanges = ArrayList<MidiEvent.TempoChange>()
        for (ev in sequence.events) {
            when (ev) {
                is MidiEvent.ProgramChange -> eventsByTrack.getOrPut(ev.trackIndex) { ArrayList() }.add(ev)
                is MidiEvent.NoteOn -> eventsByTrack.getOrPut(ev.trackIndex) { ArrayList() }.add(ev)
                is MidiEvent.NoteOff -> eventsByTrack.getOrPut(ev.trackIndex) { ArrayList() }.add(ev)
                is MidiEvent.PitchBend -> eventsByTrack.getOrPut(ev.trackIndex) { ArrayList() }.add(ev)
                is MidiEvent.TempoChange -> tempoChanges.add(ev)
                is MidiEvent.BeatMarker -> Unit
            }
        }
        val trackIndices = eventsByTrack.keys.sorted()

        val out = ByteBuf(1024)
        // MThd header (Format 1)
        out.writeAscii("MThd")
        out.writeInt32(6)
        out.writeInt16(1)
        out.writeInt16(1 + trackIndices.size)
        out.writeInt16(sequence.ppq.coerceIn(1, 0x7FFF))

        // Track 0: tempo + end-of-track
        val tempoTrack = buildTempoTrack(sequence.tempoBpm, tempoChanges)
        out.writeAscii("MTrk")
        out.writeInt32(tempoTrack.size)
        out.writeBytes(tempoTrack)

        // Track 1..N: one MTrk per trackIndex
        for (trackIdx in trackIndices) {
            val trackName = trackNames.getOrNull(trackIdx)?.takeIf { it.isNotEmpty() }
                ?: "Track ${trackIdx + 1}"
            val trackData = buildChannelTrack(
                trackName = trackName,
                events = eventsByTrack[trackIdx].orEmpty(),
            )
            out.writeAscii("MTrk")
            out.writeInt32(trackData.size)
            out.writeBytes(trackData)
        }

        return out.toByteArray()
    }

    private fun buildTempoTrack(
        tempoBpm: Int,
        tempoChanges: List<MidiEvent.TempoChange> = emptyList(),
    ): ByteArray {
        val buf = ByteBuf(32 + tempoChanges.size * 8)
        writeTempoMeta(buf, delta = 0L, bpm = tempoBpm)
        var prevTick = 0L
        for (tc in tempoChanges.sortedBy { it.tick }) {
            val tick = tc.tick.coerceAtLeast(prevTick)
            val delta = tick - prevTick
            prevTick = tick
            writeTempoMeta(buf, delta = delta, bpm = tc.tempoBpm)
        }

        writeVlq(buf, 0L)
        buf.writeByte(0xFF)
        buf.writeByte(0x2F)
        buf.writeByte(0x00)
        return buf.toByteArray()
    }

    private fun writeTempoMeta(buf: ByteBuf, delta: Long, bpm: Int) {
        val usPerQuarter = (60_000_000L / bpm.coerceAtLeast(1)).coerceIn(1L, 0xFFFFFFL)
        writeVlq(buf, delta)
        buf.writeByte(0xFF)
        buf.writeByte(0x51)
        buf.writeByte(0x03)
        buf.writeByte(((usPerQuarter shr 16) and 0xFFL).toInt())
        buf.writeByte(((usPerQuarter shr 8) and 0xFFL).toInt())
        buf.writeByte((usPerQuarter and 0xFFL).toInt())
    }

    private fun buildChannelTrack(
        trackName: String,
        events: List<MidiEvent>,
    ): ByteArray {
        val buf = ByteBuf(events.size * 6 + 32)
        val nameBytes = trackName.encodeToByteArray()
        writeVlq(buf, 0L)
        buf.writeByte(0xFF)
        buf.writeByte(0x03)
        writeVlq(buf, nameBytes.size.toLong())
        buf.writeBytes(nameBytes)

        var prevTick = 0L
        for (ev in events) {
            val tick = ev.tick.coerceAtLeast(prevTick)
            val delta = tick - prevTick
            prevTick = tick

            when (ev) {
                is MidiEvent.ProgramChange -> {
                    writeVlq(buf, delta)
                    buf.writeByte(0xC0 or (ev.channel and 0x0F))
                    buf.writeByte(ev.program.coerceIn(0, 127))
                }
                is MidiEvent.NoteOn -> {
                    writeVlq(buf, delta)
                    buf.writeByte(0x90 or (ev.channel and 0x0F))
                    buf.writeByte(ev.pitch.coerceIn(0, 127))
                    buf.writeByte(ev.velocity.coerceIn(1, 127))
                }
                is MidiEvent.NoteOff -> {
                    writeVlq(buf, delta)
                    buf.writeByte(0x80 or (ev.channel and 0x0F))
                    buf.writeByte(ev.pitch.coerceIn(0, 127))
                    buf.writeByte(0x00)
                }
                is MidiEvent.PitchBend -> {
                    val v = ev.value.coerceIn(0, 16383)
                    val lsb = v and 0x7F
                    val msb = (v shr 7) and 0x7F
                    writeVlq(buf, delta)
                    buf.writeByte(0xE0 or (ev.channel and 0x0F))
                    buf.writeByte(lsb)
                    buf.writeByte(msb)
                }
                is MidiEvent.BeatMarker, is MidiEvent.TempoChange -> Unit
            }
        }

        writeVlq(buf, 0L)
        buf.writeByte(0xFF)
        buf.writeByte(0x2F)
        buf.writeByte(0x00)
        return buf.toByteArray()
    }

    private fun writeVlq(buf: ByteBuf, value: Long) {
        var v = value.coerceAtLeast(0L)
        var packed = v and 0x7FL
        while (true) {
            v = v ushr 7
            if (v == 0L) break
            packed = (packed shl 8) or ((v and 0x7FL) or 0x80L)
        }
        while (true) {
            buf.writeByte((packed and 0xFFL).toInt())
            if ((packed and 0x80L) != 0L) {
                packed = packed ushr 8
            } else {
                break
            }
        }
    }

    private class ByteBuf(initialCapacity: Int) {
        private var data = ByteArray(initialCapacity.coerceAtLeast(16))
        var size: Int = 0
            private set

        private fun ensure(extra: Int) {
            val needed = size + extra
            if (needed <= data.size) return
            var newCap = data.size * 2
            while (newCap < needed) newCap *= 2
            data = data.copyOf(newCap)
        }

        fun writeByte(b: Int) {
            ensure(1)
            data[size++] = (b and 0xFF).toByte()
        }

        fun writeBytes(bytes: ByteArray) {
            if (bytes.isEmpty()) return
            ensure(bytes.size)
            bytes.copyInto(data, destinationOffset = size)
            size += bytes.size
        }

        fun writeAscii(s: String) {
            ensure(s.length)
            for (i in s.indices) {
                data[size++] = s[i].code.toByte()
            }
        }

        fun writeInt16(v: Int) {
            ensure(2)
            data[size++] = ((v ushr 8) and 0xFF).toByte()
            data[size++] = (v and 0xFF).toByte()
        }

        fun writeInt32(v: Int) {
            ensure(4)
            data[size++] = ((v ushr 24) and 0xFF).toByte()
            data[size++] = ((v ushr 16) and 0xFF).toByte()
            data[size++] = ((v ushr 8) and 0xFF).toByte()
            data[size++] = (v and 0xFF).toByte()
        }

        fun toByteArray(): ByteArray = data.copyOf(size)
    }
}
