package dev.placeholder.running

import okhttp3.OkHttp
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OkHttp carries every map request (MapLibre uses the app's client). 4.12.1 is the first 4.x
 * release that refuses the eight compromised eMudhra intermediate certificates (October 2026);
 * older Android trust stores still trust their roots. This keeps a dependency from pulling the
 * app back to an older OkHttp.
 */
class OkHttpVersionTest {
    @Test
    fun okHttpBlocksTheCompromisedEmudhraIntermediates() {
        val version = OkHttp.VERSION.split('.').map { it.takeWhile(Char::isDigit).toInt() }
        assertTrue("OkHttp ${OkHttp.VERSION} is older than 4.12.1", compareValuesBy(version, listOf(4, 12, 1), { it[0] }, { it[1] }, { it[2] }) >= 0)
    }
}
