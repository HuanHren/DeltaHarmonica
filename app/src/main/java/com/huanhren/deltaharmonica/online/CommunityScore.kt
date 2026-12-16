package com.huanhren.deltaharmonica.online

import com.huanhren.deltaharmonica.midi.MidiNote
import com.huanhren.deltaharmonica.midi.MidiParser
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Normalize timed notes to the same DFHS1 representation used for local replay and re-conversion. */
internal object CommunityScore {
    private val degrees = intArrayOf(0, 2, 4, 5, 7, 9, 11)
    private val keyGroup = Regex("(?:[AB][1-7]|C1){1,15}")
    private val whitespace = Regex("\\s+")
    private const val PPQ = 960

    fun skyNotes(tokens: String): List<MidiNote> {
        require(tokens.length in 1..160_000)
        var time = 0L
        val notes = mutableListOf<MidiNote>()
        for (token in whitespace.splitToSequence(tokens.trim())) {
            val keys = token.substringBefore(':')
            val duration = token.substringAfter(':', "500").toLong()
            require(duration in 1..60_000 && time < 86_400_000)
            if (keys != "_") {
                require(keyGroup.matches(keys))
                for (i in keys.indices step 2) {
                    val pitch = 48 + (keys[i] - 'A') * 12 + degrees[keys[i + 1] - '1']
                    notes += MidiNote(time, duration, pitch, 90, 0)
                }
            }
            time += duration
        }
        require(notes.size in 1..100_000)
        return notes
    }

    fun midi(entry: OnlineEntry, bytes: ByteArray): OnlineScore {
        val midi = MidiParser.parse(bytes)
        require(!midi.requiresConfirmation) { "该 MIDI 需要手动导入确认" }
        // Keep the timeline from the MIDI parser, including tempo changes. The existing
        // monophony policy resolves chords, as it does for native online scores.
        val notes = midi.tracks.flatMap { it.notes }.sortedBy { it.startMs }.map { note ->
            var pitch = note.pitch
            while (pitch < 48) pitch += 12
            while (pitch > 84) pitch -= 12
            if (pitch == note.pitch) note else note.copy(pitch = pitch)
        }
        val tempo = midi.tempos.firstOrNull()?.microsecondsPerQuarter ?: 500_000
        val bpm = (60_000_000.0 / tempo).coerceIn(1.0, 1000.0)
        return score(entry.copy(bpm = bpm), notes)
    }

    fun score(entry: OnlineEntry, notes: List<MidiNote>): OnlineScore {
        require(notes.size in 1..100_000)
        val bpm100 = ((entry.bpm.takeIf { it > 0 } ?: 120.0) * 100).roundToInt()
        require(bpm100 in 1..100_000)
        val end = notes.maxOf { it.startMs + it.durationMs }
        require(end in 1..86_400_000)
        fun tick(ms: Long) = (ms.toDouble() * PPQ * bpm100 / 6_000_000).roundToLong()
        val compressed = ByteArrayOutputStream()
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
        try {
            DeflaterOutputStream(compressed, deflater).use { out ->
                fun writeNumber(number: Long) {
                    require(number >= 0)
                    var value = number
                    while (value >= 128) {
                        out.write((value.toInt() and 127) or 128)
                        value = value ushr 7
                    }
                    out.write(value.toInt())
                }
                out.write("DFHS".toByteArray())
                out.write(1)
                writeNumber(PPQ.toLong())
                writeNumber(0) // No additional transposition.
                writeNumber(1)
                writeNumber(0)
                writeNumber(bpm100.toLong())
                writeNumber(0) // No time signature or measure data.
                writeNumber(0)
                writeNumber(notes.size.toLong())
                var last = 0L
                for (note in notes) {
                    val start = tick(note.startMs)
                    writeNumber(start - last)
                    writeNumber((tick(note.startMs + note.durationMs) - start).coerceAtLeast(1))
                    out.write(note.pitch)
                    last = start
                }
            }
        } finally {
            deflater.end()
        }
        require(compressed.size() <= 192 * 1024)
        return OnlineScore(entry.copy(durationMs = end, noteCount = notes.size),
            Base64.getUrlEncoder().withoutPadding().encodeToString(compressed.toByteArray()), stale = false)
    }
}
