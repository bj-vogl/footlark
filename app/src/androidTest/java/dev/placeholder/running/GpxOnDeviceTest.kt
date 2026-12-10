package dev.placeholder.running

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.placeholder.running.core.gpx.GpxReader
import dev.placeholder.running.core.gpx.GpxRejectedException
import dev.placeholder.running.core.gpx.GpxWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.InputStream
import java.io.StringWriter

/**
 * GPX parsing with Android's own XML parser, which differs from the JVM's (unit tests run on the
 * JVM). Found in the emulator: a feature the JVM supports made Android's parser throw.
 */
@RunWith(AndroidJUnit4::class)
class GpxOnDeviceTest {
    private val gpx = """<?xml version="1.0"?>
        <gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1"><trk><trkseg>
          <trkpt lat="52.5" lon="13.4"><ele>34.5</ele><time>2026-11-24T07:00:00Z</time></trkpt>
          <trkpt lat="52.5001" lon="13.4"><time>2026-11-24T07:00:01Z</time></trkpt>
        </trkseg><trkseg>
          <trkpt lat="52.6" lon="13.5"><time>2026-11-24T07:05:00Z</time></trkpt>
        </trkseg></trk></gpx>"""

    @Test
    fun readsGpxWithSegmentsOnAndroid() {
        val points = GpxReader.readTrackPoints(gpx.byteInputStream())
        assertEquals(3, points.size)
        assertEquals(listOf(0, 0, 1), points.map { it.segment })
        val track = GpxReader.toTrackPoints(points)!!
        val out = StringWriter().also { GpxWriter.write(it, "x", track) }.toString()
        assertEquals(3, GpxReader.readTrackPoints(out.byteInputStream()).size)
    }

    /** No external entities on Android either (untrusted files). */
    @Test
    fun doesNotResolveExternalEntities() {
        val evil = """<?xml version="1.0"?>
            <!DOCTYPE gpx [<!ENTITY x SYSTEM "file:///system/build.prop">]>
            <gpx><trk><trkseg><trkpt lat="1" lon="2"><ele>&x;</ele><time>2026-11-24T07:00:00Z</time></trkpt></trkseg></trk></gpx>"""
        val result = runCatching { GpxReader.readTrackPoints(evil.byteInputStream()) }
        // Either rejected, or parsed without the file's content.
        assertTrue(result.isFailure || result.getOrThrow().single().elevationMeters == null)
    }

    /**
     * Entity expansion ("billion laughs") is refused before Android's parser sees the DTD: its
     * parser may ignore the disallow-doctype feature, so the reader's own check is what protects.
     */
    @Test
    fun refusesEntityExpansion() {
        val lols = (1..9).joinToString("\n") { i -> """<!ENTITY lol$i "${"&lol${i - 1};".repeat(10)}">""" }
        val evil = """<?xml version="1.0"?>
            <!DOCTYPE gpx [<!ENTITY lol0 "lol">
            $lols]>
            <gpx><trk><trkseg><trkpt lat="1" lon="2"><desc>&lol9;</desc><time>2026-11-24T07:00:00Z</time></trkpt></trkseg></trk></gpx>"""
        val error = runCatching { GpxReader.readTrackPoints(evil.byteInputStream()) }.exceptionOrNull()
        assertTrue("expected a GpxRejectedException, got $error", generateSequence(error) { it.cause }.any { it is GpxRejectedException })
    }

    /**
     * A GPX file of [count] full points (position, elevation, time; about 100 bytes each), produced
     * while it is read, so the test itself holds none of it.
     */
    private fun generatedGpx(count: Int): InputStream = object : InputStream() {
        private var next = 0
        private var chunk = """<?xml version="1.0" encoding="UTF-8"?><gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1"><trk><trkseg>""".toByteArray()
        private var pos = 0
        private val start = java.time.Instant.parse("2026-11-24T07:00:00Z")

        override fun read(): Int {
            while (pos == chunk.size) {
                if (next > count) return -1
                chunk = if (next == count) {
                    "</trkseg></trk></gpx>".toByteArray()
                } else {
                    val lat = "%.7f".format(java.util.Locale.ROOT, 52.47 + next * 1e-6)
                    """<trkpt lat="$lat" lon="13.4012345"><ele>${40 + next % 50}.5</ele><time>${start.plusSeconds(next.toLong())}</time></trkpt>
""".toByteArray()
                }
                next++
                pos = 0
            }
            return chunk[pos++].toInt() and 0xFF
        }
    }

    /**
     * S-02 on a real Android heap: a long export (190,000 points, about 19 MB) is read, and an
     * 80 MB file (800,000 points) is refused at the point limit. With the DOM tree (about 17x the
     * file's size in memory) both ran out of memory, which `catch (Exception)` does not catch.
     */
    @Test
    fun largeFilesAreReadOrRefusedWithoutRunningOutOfMemory() {
        assertEquals(190_000, GpxReader.readTrackPoints(generatedGpx(190_000)).size)
        val error = runCatching { GpxReader.readTrackPoints(generatedGpx(800_000)) }.exceptionOrNull()
        val rejection = generateSequence(error) { it.cause }.filterIsInstance<GpxRejectedException>().firstOrNull()
        assertEquals("the file has more than 200,000 points", rejection?.message)
    }

    /**
     * The streaming reader with Android's parser (S-02, S-07): a namespace prefix and elevation or
     * time below other elements are read as on the JVM; UTF-16 and ISO-8859-1 are read; an
     * encoding the DOCTYPE check cannot read is refused.
     */
    @Test
    fun readsPrefixesAndSupportedEncodingsOnAndroid() {
        val prefixed = """<?xml version="1.0"?><g:gpx xmlns:g="http://www.topografix.com/GPX/1/1" xmlns:x="urn:x"><g:trk><g:trkseg/><g:trkseg>
            <g:trkpt lat="11" lon="21"><g:extensions><x:wrap><g:time>2026-11-24T07:00:02Z</g:time></x:wrap></g:extensions><g:ele>5.5</g:ele></g:trkpt>
            </g:trkseg></g:trk></g:gpx>"""
        assertEquals(
            listOf(GpxReader.GpxPoint(11.0, 21.0, 5.5, 1_795_503_602_000L, segment = 1)),
            GpxReader.readTrackPoints(prefixed.byteInputStream()),
        )
        fun gpx(encoding: String) = """<?xml version="1.0" encoding="$encoding"?><gpx><trk><name>Bärlauch</name><trkseg><trkpt lat="1" lon="2"><time>2026-11-24T07:00:00Z</time></trkpt></trkseg></trk></gpx>"""
        assertEquals(1, GpxReader.readTrackPoints(gpx("UTF-16").toByteArray(Charsets.UTF_16).inputStream()).size)
        for ((encoding, charset) in listOf("ISO-8859-1" to Charsets.ISO_8859_1, "UTF-16LE" to Charsets.UTF_16LE, "ascii" to Charsets.US_ASCII)) {
            assertEquals(encoding, 1, GpxReader.readTrackPoints(gpx(encoding).toByteArray(charset).inputStream()).size)
        }
        // UTF-16 with a byte order mark and no declaration.
        val bomOnly = gpx("x").substringAfter("?>").toByteArray(Charsets.UTF_16)
        assertEquals(1, GpxReader.readTrackPoints(bomOnly.inputStream()).size)
        val error = runCatching { GpxReader.readTrackPoints(gpx("UTF-7").byteInputStream()) }.exceptionOrNull()
        assertTrue("expected a GpxRejectedException, got $error", generateSequence(error) { it.cause }.any { it is GpxRejectedException })
    }
}
