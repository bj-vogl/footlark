package dev.placeholder.running.core.gpx

import dev.placeholder.running.core.location.Geo
import dev.placeholder.running.core.location.LocationFix
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.BufferedInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeParseException
import java.util.Locale
import javax.xml.XMLConstants
import javax.xml.parsers.SAXParserFactory

/**
 * Minimal GPX 1.1 reader: track points with position, elevation and time (GPX is simple
 * enough to hand-write). Used for GPX import, test fixtures and emulator replay.
 * javax.xml is part of both the JVM and Android, so no library is needed. The file is read as a
 * stream (SAX): only the points are kept, never a tree of the whole document, which took about
 * 17 times the file's size in memory (S-02).
 */
object GpxReader {
    /** [segment]: index of the `<trkseg>` (all tracks counted in order); a new segment means a pause. */
    data class GpxPoint(val latitude: Double, val longitude: Double, val elevationMeters: Double?, val timeMillis: Long?, val segment: Int = 0)

    /** Largest GPX file read: a 10-hour run with one point per second is about 5 MB. */
    const val MAX_BYTES = 100L * 1024 * 1024

    /** Most points read: over 55 hours at one point per second, the same as a restored run. */
    const val MAX_POINTS = 200_000

    /**
     * Longest `<ele>` or `<time>` text kept, whitespace included; a longer one counts as missing.
     * Real values are under 40 characters even when pretty-printed.
     */
    const val MAX_FIELD_CHARS = 256

    /**
     * All `<trkpt>` elements inside a `<trkseg>`, in document order (all tracks and segments
     * joined). Elevation and time are the first `<ele>` and `<time>` inside the point.
     *
     * Throws [GpxRejectedException] for a file over [maxBytes] or [MAX_POINTS] points, one in a
     * text encoding the DOCTYPE check cannot read, one with a DOCTYPE or ENTITY declaration, or
     * one with a point that is not a position on Earth ([Geo.isValid]). GPX never needs a DTD,
     * and refusing one is the real protection against entity expansion ("billion laughs"): the
     * parser features below are set on a best-effort basis, and Android's parser may ignore them.
     */
    fun readTrackPoints(input: InputStream, maxBytes: Long = MAX_BYTES): List<GpxPoint> {
        val factory = SAXParserFactory.newInstance().apply {
            isNamespaceAware = true
            // GPX files can come from anywhere: no external entities or DTDs (XXE protection).
            // Each feature is optional: Android's parser rejects some of them (it does not resolve
            // external entities at all; see GpxOnDeviceTest), the JVM's supports them all.
            trySetFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            trySetFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            trySetFeature("http://xml.org/sax/features/external-general-entities", false)
            trySetFeature("http://xml.org/sax/features/external-parameter-entities", false)
        }
        val handler = TrackPointHandler()
        factory.newSAXParser().parse(checkedSource(GuardedGpxInputStream(input, maxBytes)), handler)
        return handler.points
    }

    /** Collects the points while the parser reads; keeps only the point being read and the list. */
    private class TrackPointHandler : DefaultHandler() {
        val points = ArrayList<GpxPoint>()
        private var segment = -1
        private var segmentDepth = 0 // open <trkseg> elements
        private var lat = 0.0
        private var lon = 0.0
        private var inPoint = false
        private var ele: String? = null
        private var time: String? = null
        private var field: String? = null // "ele" or "time" while its text is read
        private var fieldDepth = 0 // elements open inside that field
        private val text = StringBuilder()

        override fun startElement(uri: String?, localName: String, qName: String?, attributes: Attributes) {
            if (field != null) {
                fieldDepth++
                return
            }
            when {
                localName == "trkseg" -> {
                    segment++
                    segmentDepth++
                }
                localName == "trkpt" && segmentDepth > 0 && !inPoint -> {
                    if (points.size >= MAX_POINTS) throw GpxRejectedException("the file has more than ${"%,d".format(Locale.ROOT, MAX_POINTS)} points")
                    lat = (attributes.getValue("lat") ?: "").toDouble()
                    lon = (attributes.getValue("lon") ?: "").toDouble()
                    if (!Geo.isValid(lat, lon)) throw GpxRejectedException("the file has a point with impossible coordinates")
                    inPoint = true
                    ele = null
                    time = null
                }
                inPoint && ((localName == "ele" && ele == null) || (localName == "time" && time == null)) -> {
                    field = localName
                    fieldDepth = 0
                    text.setLength(0)
                }
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            // One character past the limit marks the value as too long; the rest is not kept.
            if (field != null && text.length <= MAX_FIELD_CHARS) text.append(ch, start, minOf(length, MAX_FIELD_CHARS + 1 - text.length))
        }

        override fun endElement(uri: String?, localName: String, qName: String?) {
            if (field != null) {
                if (fieldDepth-- > 0) return
                val value = if (text.length > MAX_FIELD_CHARS) "" else text.toString().trim()
                if (field == "ele") ele = value else time = value
                field = null
                return
            }
            when {
                localName == "trkpt" && inPoint -> {
                    points += GpxPoint(lat, lon, ele?.toDoubleOrNull(), time?.let(::parseTime), segment)
                    inPoint = false
                }
                localName == "trkseg" && segmentDepth > 0 -> segmentDepth--
            }
        }
    }

    /**
     * Text encodings whose "<!DOCTYPE" the byte check in [GuardedGpxInputStream] can see (S-07),
     * each with the name Android's parser (Expat) knows it by.
     */
    private val ENCODINGS = mapOf(
        "UTF-8" to "UTF-8", "UTF-16" to "UTF-16", "UTF-16LE" to "UTF-16LE", "UTF-16BE" to "UTF-16BE",
        "US-ASCII" to "US-ASCII", "ASCII" to "US-ASCII", "ISO-8859-1" to "ISO-8859-1",
    )

    /**
     * Refuses a file in a text encoding the DOCTYPE check cannot read (S-07): one whose start is not
     * readable as ASCII with zero bytes skipped (EBCDIC, for example), or whose XML declaration
     * names another encoding (UTF-7, UTF-32, ...). The source starts at byte 0 and carries the
     * encoding found: Android's parser ignores the declaration and reads UTF-8 unless told.
     */
    private fun checkedSource(input: InputStream): InputSource {
        val buffered = BufferedInputStream(input, PROLOG_BYTES)
        buffered.mark(PROLOG_BYTES)
        val head = ByteArray(PROLOG_BYTES)
        var n = 0
        while (n < head.size) {
            val r = buffered.read(head, n, head.size - n)
            if (r < 0) break
            n += r
        }
        buffered.reset()
        val source = InputSource(buffered)
        val raw = String(head, 0, n, Charsets.ISO_8859_1)
        val utf16Bom = raw.startsWith("\u00FE\u00FF") || raw.startsWith("\u00FF\u00FE")
        val start = raw.replace("\u0000", "").removePrefix("\u00EF\u00BB\u00BF").removePrefix("\u00FE\u00FF").removePrefix("\u00FF\u00FE")
        if (start.isBlank()) return source // empty: the parser says so
        if (!start.trimStart().startsWith("<")) throw GpxRejectedException("the file is not a text file in a supported encoding")
        val declared = if (start.startsWith("<?xml")) {
            Regex("""encoding\s*=\s*["']([^"']*)["']""").find(start.substringBefore("?>"))?.groupValues?.get(1)
        } else {
            null
        }
        if (declared != null) {
            source.encoding = ENCODINGS[declared.uppercase(Locale.ROOT)]
                ?: throw GpxRejectedException("the file uses the text encoding $declared, which is not supported")
        } else if (utf16Bom) {
            source.encoding = "UTF-16"
        }
        return source
    }

    /** Bytes looked at for the XML declaration; it is short, even in UTF-16. */
    private const val PROLOG_BYTES = 1024

    /**
     * A GPX time (xsd:dateTime): with Z, with an offset like +01:00, or without a zone (read as UTC,
     * as GPX 1.1 asks). Instant.parse took only Z on older Android (code review, 2026-11-27).
     */
    internal fun parseTime(text: String): Long? {
        val t = text.trim()
        return try {
            OffsetDateTime.parse(t).toInstant().toEpochMilli()
        } catch (_: DateTimeParseException) {
            try {
                LocalDateTime.parse(t).toInstant(ZoneOffset.UTC).toEpochMilli()
            } catch (_: DateTimeParseException) {
                null
            }
        }
    }

    /**
     * Track points for importing a run: the file's own times and segments. Null if any point has
     * no time, because a run without times has no pace or duration.
     */
    fun toTrackPoints(points: List<GpxPoint>): List<dev.placeholder.running.core.recording.TrackPoint>? {
        if (points.isEmpty() || points.any { it.timeMillis == null }) return null
        return points.mapIndexed { i, p ->
            dev.placeholder.running.core.recording.TrackPoint(
                seq = i,
                segment = p.segment,
                fix = LocationFix(p.latitude, p.longitude, accuracyMeters = null, timeMillis = p.timeMillis!!, altitudeMeters = p.elevationMeters),
            )
        }
    }

    /** Converts GPX points into fixes, one second apart from [startMillis] when the file has no times. */
    fun toFixes(points: List<GpxPoint>, startMillis: Long, accuracyMeters: Float = 5f): List<LocationFix> {
        val firstTime = points.firstOrNull()?.timeMillis
        return points.mapIndexed { i, p ->
            val time = if (p.timeMillis != null && firstTime != null) startMillis + (p.timeMillis - firstTime) else startMillis + i * 1000L
            LocationFix(p.latitude, p.longitude, accuracyMeters, time, altitudeMeters = p.elevationMeters)
        }
    }

    private fun SAXParserFactory.trySetFeature(name: String, value: Boolean) {
        runCatching { setFeature(name, value) }
    }
}

/** A GPX file refused before or while parsing; the message is shown to the user after "Could not import this file:". */
class GpxRejectedException(message: String) : IOException(message)

/**
 * Passes the file through to the parser, but fails as soon as more than [maxBytes] were read or
 * the bytes `<!DOCTYPE` or `<!ENTITY` appear anywhere. Every byte is checked before the parser
 * gets it, so a declaration is refused before the parser can expand anything, wherever it sits
 * in the file (a check of only the first few KB would miss one after a long comment). Zero bytes
 * are skipped while matching, so the check also works for UTF-16 files.
 */
internal class GuardedGpxInputStream(input: InputStream, private val maxBytes: Long) : FilterInputStream(input) {
    private var count = 0L
    private val matched = IntArray(FORBIDDEN.size)

    override fun read(): Int {
        val b = super.read()
        if (b >= 0) inspect(b)
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val n = super.read(b, off, len)
        for (i in off until off + n) inspect(b[i].toInt() and 0xFF)
        return n
    }

    // FilterInputStream.skip would pass bytes by unchecked.
    override fun skip(n: Long): Long {
        val buffer = ByteArray(8192)
        var left = n
        while (left > 0) {
            val read = read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            if (read < 0) break
            left -= read
        }
        return n - left
    }

    override fun markSupported() = false

    private fun inspect(b: Int) {
        if (++count > maxBytes) throw GpxRejectedException("the file is larger than ${maxBytes / (1024 * 1024)} MB")
        if (b == 0) return
        for (p in FORBIDDEN.indices) {
            val pattern = FORBIDDEN[p]
            // '<' appears only at the start of each pattern, so a mismatch restarts the match simply.
            matched[p] = when {
                b == pattern[matched[p]].toInt() -> matched[p] + 1
                b == '<'.code -> 1
                else -> 0
            }
            if (matched[p] == pattern.size) {
                throw GpxRejectedException("the file contains a DOCTYPE or ENTITY declaration, which GPX files never need")
            }
        }
    }

    private companion object {
        val FORBIDDEN = listOf("<!DOCTYPE", "<!ENTITY").map { it.toByteArray(Charsets.US_ASCII) }
    }
}

/**
 * GPX 1.1 writer (every run can be exported, so the data is never locked in).
 * One `<trkseg>` per segment, so pauses survive a round trip. Times in UTC, coordinates with
 * 7 decimals (about 1 cm), elevation with 1 decimal.
 */
object GpxWriter {
    fun write(out: java.io.Writer, name: String?, points: List<dev.placeholder.running.core.recording.TrackPoint>) {
        out.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        out.write("<gpx version=\"1.1\" creator=\"Footlark\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
        out.write("  <trk>\n")
        if (!name.isNullOrBlank()) out.write("    <name>${escape(name)}</name>\n")
        for ((_, seg) in points.sortedBy { it.seq }.groupBy { it.segment }.toSortedMap()) {
            out.write("    <trkseg>\n")
            for (p in seg) {
                val f = p.fix
                out.write("      <trkpt lat=\"${"%.7f".format(java.util.Locale.ROOT, f.latitude)}\" lon=\"${"%.7f".format(java.util.Locale.ROOT, f.longitude)}\">")
                f.altitudeMeters?.let { out.write("<ele>${"%.1f".format(java.util.Locale.ROOT, it)}</ele>") }
                out.write("<time>${Instant.ofEpochMilli(f.timeMillis)}</time>")
                out.write("</trkpt>\n")
            }
            out.write("    </trkseg>\n")
        }
        out.write("  </trk>\n</gpx>\n")
    }

    private fun escape(text: String) = text
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")
}
