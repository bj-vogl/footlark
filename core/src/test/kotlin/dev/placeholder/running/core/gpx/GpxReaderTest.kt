package dev.placeholder.running.core.gpx

import dev.placeholder.running.core.location.Geo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.InputStream

class GpxReaderTest {
    private fun read(xml: String) = GpxReader.readTrackPoints(xml.byteInputStream())

    @Test
    fun readsPointsWithElevationAndTime() {
        val pts = read(
            """<?xml version="1.0"?>
            <gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1"><trk><trkseg>
              <trkpt lat="52.5" lon="13.4"><ele>34.5</ele><time>2026-11-24T07:00:00Z</time></trkpt>
              <trkpt lat="52.6" lon="13.5"></trkpt>
            </trkseg></trk></gpx>""",
        )
        assertEquals(2, pts.size)
        assertEquals(52.5, pts[0].latitude, 0.0)
        assertEquals(34.5, pts[0].elevationMeters!!, 0.0)
        assertEquals(1_795_503_600_000L, pts[0].timeMillis)
        assertNull(pts[1].elevationMeters)
        assertNull(pts[1].timeMillis)
    }

    /** Code review, 2026-11-27: files with offsets or without a zone were refused as "no times". */
    @Test
    fun readsTimesWithOffsetsAndWithoutZone() {
        val utc = 1_795_161_600_000L // 2026-11-20T08:00:00Z
        assertEquals(utc, GpxReader.parseTime("2026-11-20T08:00:00Z"))
        assertEquals(utc, GpxReader.parseTime("2026-11-20T09:00:00+01:00"))
        assertEquals(utc, GpxReader.parseTime(" 2026-11-20T08:00:00 "))
        assertEquals(utc + 250, GpxReader.parseTime("2026-11-20T08:00:00.250Z"))
        assertNull(GpxReader.parseTime("yesterday"))
        val pts = read(
            """<?xml version="1.0"?>
            <gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1"><trk><trkseg>
              <trkpt lat="52.47" lon="13.40"><time>2026-11-20T09:00:00+01:00</time></trkpt>
              <trkpt lat="52.4701" lon="13.40"><time>2026-11-20T09:00:05+01:00</time></trkpt>
            </trkseg></trk></gpx>""",
        )
        assertEquals(listOf(utc, utc + 5_000), pts.map { it.timeMillis })
    }

    @Test
    fun syntheticLoopFixtureIsAbout2km() {
        val pts = javaClass.getResourceAsStream("/gpx/synthetic-loop-2km.gpx")!!.use { GpxReader.readTrackPoints(it) }
        val fixes = GpxReader.toFixes(pts, startMillis = 0)
        val meters = fixes.zipWithNext { a, b -> Geo.distanceMeters(a, b) }.sum()
        assertEquals(713, pts.size)
        assertTrue("$meters", meters in 2_100.0..2_180.0)
        assertEquals(1_000L, fixes[1].timeMillis - fixes[0].timeMillis)
    }

    /** GPX files are untrusted input: a DOCTYPE with an external entity must not be resolved. */
    @Test(expected = Exception::class)
    fun rejectsDoctypeAndExternalEntities() {
        read(
            """<?xml version="1.0"?>
            <!DOCTYPE gpx [<!ENTITY x SYSTEM "file:///etc/passwd">]>
            <gpx><trk><trkseg><trkpt lat="1" lon="2"><ele>&x;</ele></trkpt></trkseg></trk></gpx>""",
        )
    }

    /** The rejection, wherever the parser put it in the cause chain (Sharing.importGpx does the same). */
    private fun rejection(block: () -> Unit): GpxRejectedException? {
        val e = runCatching(block).exceptionOrNull() ?: return null
        return generateSequence(e) { it.cause }.filterIsInstance<GpxRejectedException>().firstOrNull()
    }

    private val trackPoint = """<trk><trkseg><trkpt lat="1" lon="2"><time>2026-11-24T07:00:00Z</time></trkpt></trkseg></trk>"""

    /** Entity expansion ("billion laughs"): refused before the parser sees the declarations. */
    @Test
    fun rejectsBillionLaughs() {
        val lols = (1..9).joinToString("\n") { i ->
            val prev = "lol${i - 1}"
            """<!ENTITY lol$i "${"&$prev;".repeat(10)}">"""
        }
        val xml = """<?xml version="1.0"?>
            <!DOCTYPE gpx [
            <!ENTITY lol0 "lol">
            $lols
            ]>
            <gpx>$trackPoint<desc>&lol9;</desc></gpx>"""
        val e = rejection { read(xml) }
        assertTrue("expected a GpxRejectedException", e != null)
        assertTrue(e!!.message!!.contains("DOCTYPE"))
    }

    /** A declaration after a long comment is past the first few KB, and still refused. */
    @Test
    fun rejectsDoctypeAfterALongComment() {
        val xml = "<?xml version=\"1.0\"?>\n<!-- ${"x".repeat(10_000)} -->\n<!DOCTYPE gpx>\n<gpx>$trackPoint</gpx>"
        assertTrue(rejection { read(xml) } != null)
    }

    /** UTF-16 puts a zero byte next to every ASCII character; the check still sees the declaration. */
    @Test
    fun rejectsDoctypeInUtf16() {
        val xml = "<?xml version=\"1.0\" encoding=\"UTF-16\"?><!DOCTYPE gpx [<!ENTITY a \"b\">]><gpx>$trackPoint</gpx>"
        val bytes = xml.toByteArray(Charsets.UTF_16)
        assertTrue(rejection { GpxReader.readTrackPoints(bytes.inputStream()) } != null)
    }

    /** An endless stream stops at the size limit instead of filling memory. */
    @Test
    fun rejectsAFileOverTheSizeLimit() {
        val endless = object : java.io.InputStream() {
            private val head = "<?xml version=\"1.0\"?><gpx>".toByteArray()
            private var pos = 0L
            override fun read(): Int = if (pos < head.size) head[pos++.toInt()].toInt() else ' '.code.also { pos++ }
        }
        val e = rejection { GpxReader.readTrackPoints(endless, maxBytes = 64 * 1024) }
        assertTrue("expected a GpxRejectedException", e != null)
        assertTrue(e!!.message!!.contains("larger than"))
        assertEquals(100L * 1024 * 1024, GpxReader.MAX_BYTES)
    }

    @Test
    fun acceptsAFileExactlyAtTheLimit() {
        val bytes = "<?xml version=\"1.0\"?><gpx>$trackPoint</gpx>".toByteArray()
        assertEquals(1, GpxReader.readTrackPoints(bytes.inputStream(), maxBytes = bytes.size.toLong()).size)
        assertTrue(rejection { GpxReader.readTrackPoints(bytes.inputStream(), maxBytes = bytes.size - 1L) } != null)
    }

    /**
     * S-04: a point the map cannot draw (a latitude beyond ±90°, a longitude beyond ±180°, NaN or
     * infinity) is refused. Before, such a run was imported and its summary crashed every time it
     * opened (MapLibre's LatLng throws for them). The edges themselves are fine.
     */
    @Test
    fun rejectsImpossibleCoordinates() {
        fun gpx(lat: String, lon: String) =
            """<?xml version="1.0"?><gpx><trk><trkseg><trkpt lat="$lat" lon="$lon"><time>2026-11-24T07:00:00Z</time></trkpt></trkseg></trk></gpx>"""
        for ((lat, lon) in listOf("95" to "13", "-90.1" to "13", "52" to "200", "52" to "-180.5", "NaN" to "13", "52" to "NaN", "Infinity" to "13", "52" to "-Infinity")) {
            val e = rejection { read(gpx(lat, lon)) }
            assertEquals("lat=$lat lon=$lon", "the file has a point with impossible coordinates", e?.message)
        }
        assertEquals(4, listOf("90" to "180", "-90" to "-180", "0" to "0", "52.5" to "13.4").map { (lat, lon) -> read(gpx(lat, lon)).size }.sum())
    }

    /**
     * What the reader takes from a file's structure, written down before it moved from a DOM tree
     * to a streaming parser (S-02): segments are numbered across all tracks, an empty segment
     * still counts, only points inside a segment count (waypoints and route points do not), any
     * namespace prefix works, elevation and time may sit at any depth, and unknown elements are
     * skipped.
     */
    @Test
    fun readsTheSameStructureAsBefore() {
        val pts = read(
            """<?xml version="1.0" encoding="UTF-8"?>
            <g:gpx xmlns:g="http://www.topografix.com/GPX/1/1" xmlns:x="urn:x">
              <g:wpt lat="1" lon="1"><g:time>2026-11-24T06:00:00Z</g:time></g:wpt>
              <g:rte><g:rtept lat="2" lon="2"/></g:rte>
              <g:trk><g:name>A</g:name>
                <g:trkseg><g:trkpt lat="10" lon="20"><g:ele> 5.5 </g:ele><g:time>2026-11-24T07:00:00Z</g:time></g:trkpt></g:trkseg>
                <g:trkseg/>
              </g:trk>
              <g:trk>
                <g:trkseg>
                  <g:trkpt lat="11" lon="21"><g:extensions><x:hr>150</x:hr></g:extensions><g:ele>not a number</g:ele></g:trkpt>
                  <g:trkpt lat="12" lon="22"><g:extensions><x:wrap><g:time>2026-11-24T07:00:02Z</g:time></x:wrap></g:extensions></g:trkpt>
                </g:trkseg>
              </g:trk>
            </g:gpx>""",
        )
        assertEquals(
            listOf(
                GpxReader.GpxPoint(10.0, 20.0, 5.5, 1_795_503_600_000L, segment = 0),
                GpxReader.GpxPoint(11.0, 21.0, null, null, segment = 2),
                GpxReader.GpxPoint(12.0, 22.0, null, 1_795_503_602_000L, segment = 2),
            ),
            pts,
        )
    }

    /** A GPX file of [count] small points, produced while it is read, so the test never holds it. */
    private fun generatedGpx(count: Int): InputStream = object : InputStream() {
        private var next = 0
        private var chunk = "<?xml version=\"1.0\"?><gpx><trk><trkseg>".toByteArray()
        private var pos = 0

        override fun read(): Int {
            while (pos == chunk.size) {
                if (next > count) return -1
                chunk = (if (next == count) "</trkseg></trk></gpx>" else """<trkpt lat="1" lon="2"/>""").toByteArray()
                next++
                pos = 0
            }
            return chunk[pos++].toInt()
        }
    }

    /**
     * S-02: at most 200,000 points (over 55 hours at one per second, as for a restored run).
     * Before, there was no limit: only the 100 MB size limit, which allows about 4 million.
     */
    @Test
    fun rejectsMoreThan200000Points() {
        assertEquals(200_000, GpxReader.readTrackPoints(generatedGpx(200_000)).size)
        val e = rejection { GpxReader.readTrackPoints(generatedGpx(200_001)) }
        assertEquals("the file has more than 200,000 points", e?.message)
    }

    /**
     * Review follow-up to S-02: the text of `<ele>` and `<time>` is kept only up to
     * [GpxReader.MAX_FIELD_CHARS] characters; a longer value counts as missing. Before, it was
     * collected without limit, so one `<ele>` holding most of a 100 MB file filled memory.
     */
    @Test
    fun ignoresAnOverlongElevationOrTime() {
        val pad = " ".repeat(GpxReader.MAX_FIELD_CHARS)
        val pts = read(
            """<?xml version="1.0"?><gpx><trk><trkseg>
            <trkpt lat="1" lon="2"><ele>1${"0".repeat(GpxReader.MAX_FIELD_CHARS)}</ele><time>${pad}2026-11-24T07:00:00Z</time></trkpt>
            <trkpt lat="1" lon="2"><ele>
                  12.5
                </ele><time>
                  2026-11-24T07:00:01Z
                </time></trkpt>
            </trkseg></trk></gpx>""",
        )
        assertEquals(listOf(null, 12.5), pts.map { it.elevationMeters })
        assertEquals(listOf(null, 1_795_503_601_000L), pts.map { it.timeMillis })
    }

    /** One `<ele>` of 50 MB is read as a stream and dropped, not held. */
    @Test
    fun aHugeElevationIsDropped() {
        val head = "<?xml version=\"1.0\"?><gpx><trk><trkseg><trkpt lat=\"1\" lon=\"2\"><ele>".toByteArray()
        val tail = "</ele></trkpt></trkseg></trk></gpx>".toByteArray()
        val zeros = 50L * 1024 * 1024
        val huge = object : InputStream() {
            private var pos = 0L
            override fun read(): Int = when {
                pos < head.size -> head[pos++.toInt()].toInt()
                pos < head.size + zeros -> '0'.code.also { pos++ }
                pos < head.size + zeros + tail.size -> tail[(pos++ - head.size - zeros).toInt()].toInt()
                else -> -1
            }
        }
        assertEquals(listOf<Double?>(null), GpxReader.readTrackPoints(huge).map { it.elevationMeters })
    }

    /**
     * S-07: the DOCTYPE check reads bytes as ASCII (zero bytes skipped), so only encodings that
     * write "<!DOCTYPE" that way are accepted: UTF-8, UTF-16, US-ASCII and ISO-8859-1. Before,
     * EBCDIC was decoded by the JVM's parser, and a file declared as UTF-7 or UTF-32 reached it.
     */
    @Test
    fun acceptsOnlyEncodingsTheDoctypeCheckCanRead() {
        fun gpx(encoding: String?) =
            "<?xml version=\"1.0\"${encoding?.let { " encoding=\"$it\"" } ?: ""}?><gpx><trk><name>Bärlauch</name>$trackPoint</trk></gpx>"
        for (encoding in listOf("UTF-7", "UTF-32", "IBM037", "x-anything")) {
            val e = rejection { read(gpx(encoding)) }
            assertEquals(encoding, "the file uses the text encoding $encoding, which is not supported", e?.message)
        }
        // EBCDIC: not even "<?xml" is readable as ASCII.
        val ebcdic = gpx("IBM037").toByteArray(charset("IBM037"))
        assertEquals("the file is not a text file in a supported encoding", rejection { GpxReader.readTrackPoints(ebcdic.inputStream()) }?.message)

        val accepted = listOf(
            gpx(null).toByteArray(),
            gpx("UTF-8").toByteArray(),
            byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + gpx("utf-8").toByteArray(), // with a byte order mark
            gpx("UTF-16").toByteArray(Charsets.UTF_16),
            gpx("UTF-16LE").toByteArray(Charsets.UTF_16LE),
            gpx("US-ASCII").toByteArray(Charsets.US_ASCII),
            gpx("ISO-8859-1").toByteArray(Charsets.ISO_8859_1),
            ("\n  " + gpx(null).substringAfter("?>")).toByteArray(), // no declaration, whitespace first
        )
        for (bytes in accepted) assertEquals(1, GpxReader.readTrackPoints(bytes.inputStream()).size)
    }
}
