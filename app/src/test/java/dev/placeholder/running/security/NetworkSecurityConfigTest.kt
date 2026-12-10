package dev.placeholder.running.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * S-08: no plain HTTP, on every Android version the app runs on. Android 9 and later block it by
 * default, but Android 8.0 and 8.1 (minSdk 26) allow it, so http:// resources inside a custom
 * map style would load unencrypted there. Checked in the source files: on the API 36 emulator
 * and in Robolectric the result is "blocked" with or without the setting, so it can't show this.
 */
class NetworkSecurityConfigTest {
    private val android = "http://schemas.android.com/apk/res/android"

    private fun parse(path: String): Element {
        val file = File(path)
        assertTrue("$path is missing", file.exists())
        return DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(file).documentElement
    }

    @Test
    fun theAppUsesTheNetworkSecurityConfig() {
        val application = parse("src/main/AndroidManifest.xml").getElementsByTagName("application").item(0) as Element
        assertEquals("@xml/network_security_config", application.getAttributeNS(android, "networkSecurityConfig"))
    }

    @Test
    fun theConfigForbidsCleartextEverywhere() {
        val config = parse("src/main/res/xml/network_security_config.xml")
        val base = config.getElementsByTagName("base-config")
        assertEquals(1, base.length)
        assertEquals("false", (base.item(0) as Element).getAttribute("cleartextTrafficPermitted"))
        assertEquals("no exceptions for single domains", 0, config.getElementsByTagName("domain-config").length)
    }
}
