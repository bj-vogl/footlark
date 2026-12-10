package dev.placeholder.running

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test

class UserAgentInterceptorTest {
    @Test
    fun replacesMapLibresUserAgent() {
        var seen: String? = null
        // The second interceptor answers locally, so no network is used.
        val client = OkHttpClient.Builder()
            .addInterceptor(UserAgentInterceptor("Footlark/0.0.1 (io.github.bj_vogl.runtracker; Android)"))
            .addInterceptor { chain ->
                seen = chain.request().header("User-Agent")
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("".toResponseBody())
                    .build()
            }
            .build()
        val request = Request.Builder()
            .url("https://tiles.openfreemap.org/styles/liberty")
            .header("User-Agent", "MapLibre/13.7.1 (default)")
            .build()

        client.newCall(request).execute().close()

        assertEquals("Footlark/0.0.1 (io.github.bj_vogl.runtracker; Android)", seen)
    }

    @Test
    fun userAgentNamesAppAndVersion() {
        assertEquals(
            "Footlark/${BuildConfig.VERSION_NAME} (${BuildConfig.APPLICATION_ID}; Android)",
            RunningApp.USER_AGENT,
        )
    }
}
