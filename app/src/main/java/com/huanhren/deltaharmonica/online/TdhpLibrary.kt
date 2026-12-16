package com.huanhren.deltaharmonica.online

import com.huanhren.deltaharmonica.midi.MidiNote
import com.huanhren.deltaharmonica.midi.ScoreConversionCache.sha256
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Base64
import kotlin.math.roundToLong
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Pin GitHub entries to a commit. The alternative CDN index provides per-file SHA-256 instead. */
internal object TdhpLibrary {
    private const val REPO = "KanzakiD/To-DeltaHarmonicaPlayer"
    private const val DIRECTORY = "src/DeltaHarmonica/scores/"
    const val TREE = "https://api.github.com/repos/$REPO/git/trees/main?recursive=1"
    const val MIRROR = "https://data.jsdelivr.com/v1/package/gh/$REPO@main/flat"
    private val revision = Regex("[a-f0-9]{40}")
    private val token = Regex("(#?)([0-7])(,|'{1,2})?(_{0,2})([.]?)(-{0,32})")
    private val degrees = intArrayOf(0, 2, 4, 5, 7, 9, 11)
    private val spaces = Regex("\\s+")

    fun catalog(text: String, mirror: Boolean = false): CommunityLibrary.Snapshot {
        val json = Json.parseToJsonElement(text).jsonObject
        val commit = if (mirror) null else {
            require(!json.getValue("truncated").jsonPrimitive.boolean)
            json.getValue("sha").jsonPrimitive.content.also { require(revision.matches(it)) }
        }
        val hashes = mutableMapOf<String, String>()
        val entries = json.getValue(if (mirror) "files" else "tree").jsonArray.mapNotNull { element ->
            val row = element.jsonObject
            if (!mirror && row.getValue("type").jsonPrimitive.content != "blob") return@mapNotNull null
            val path = if (mirror) row.getValue("name").jsonPrimitive.content.removePrefix("/")
                else row.getValue("path").jsonPrimitive.content
            if (!path.startsWith(DIRECTORY) || !path.endsWith(".txt")) return@mapNotNull null
            val title = path.removePrefix(DIRECTORY).removeSuffix(".txt")
            require(validTitle(title))
            val id = OnlineSource.TDHP.prefix + sha256(title.toByteArray()).take(24)
            if (mirror) {
                val hash = row.getValue("hash").jsonPrimitive.content
                require(hash.length == 44 && Base64.getDecoder().decode(hash).size == 32)
                hashes[id] = hash
            }
            OnlineEntry(id, title, "", "TDHP", listOf("三角洲口琴"), 0, 0.0, 0, 0, 0)
        }
        require(entries.size in 1..5000 && entries.distinctBy { it.id }.size == entries.size)
        return CommunityLibrary.Snapshot(entries, commit = commit, hashes = hashes)
    }

    private fun validTitle(title: String) = title.length in 1..160 && title.isNotBlank() &&
        title.none { it == '/' || it == '\\' || it.isISOControl() }

    fun scoreUrl(commit: String?, title: String, cdn: Boolean = true): String {
        require((commit == null || revision.matches(commit)) && validTitle(title))
        val name = URLEncoder.encode(title, "UTF-8").replace("+", "%20")
        val ref = commit ?: "main"
        val base = if (cdn) "https://cdn.jsdelivr.net/gh/$REPO@$ref" else "https://raw.githubusercontent.com/$REPO/$ref"
        return "$base/$DIRECTORY$name.txt"
    }

    fun verify(data: ByteArray, hash: String) {
        val digest = MessageDigest.getInstance("SHA-256").digest(data)
        require(Base64.getEncoder().encodeToString(digest) == hash)
    }

    fun score(entry: OnlineEntry, text: String): OnlineScore {
        val normalized = text.removePrefix("\uFEFF").replace("\r\n", "\n")
        val header = normalized.substringBefore("\n\n").lineSequence()
            .filter { it.startsWith('@') }.associate { it.substringBefore('=') to it.substringAfter('=') }
        require(header["@format"] == "DHScore/1")
        val bpm = header.getValue("@bpm").toDouble()
        val gap = header.getValue("@gap").toLong()
        require(bpm in 1.0..1000.0 && gap in 0..5000)
        val notes = mutableListOf<MidiNote>()
        // Eighths of a beat represent every dotted subdivision exactly. Round the
        // absolute note boundaries, so rounding errors don't accumulate over a song.
        var units = 0L
        var start = 0L
        for (word in spaces.splitToSequence(normalized.substringAfter("\n\n", "").trim())) {
            val (sharp, degree, octave, halves, dot, extension) = requireNotNull(token.matchEntire(word)).destructured
            units += ((if (dot.isEmpty()) 8 else 12) shr halves.length) + extension.length * 8
            val end = (units * 7500.0 / bpm).roundToLong()
            require(end <= 86_400_000)
            if (degree != "0") {
                val offset = if (octave == ",") -12 else octave.length * 12
                val pitch = 60 + degrees[degree.toInt() - 1] + offset + sharp.length
                require(pitch in 48..85)
                notes += MidiNote(start, (end - start - gap).coerceAtLeast(1), pitch, 90, 0)
            } else require(sharp.isEmpty() && octave.isEmpty())
            start = end
        }
        return CommunityScore.score(entry.copy(bpm = bpm), notes)
    }
}
