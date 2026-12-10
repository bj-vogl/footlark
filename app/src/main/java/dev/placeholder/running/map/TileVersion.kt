package dev.placeholder.running.map

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/**
 * The version of OpenFreeMap's map data, from the tile addresses in its TileJSON
 * (`https://tiles.openfreemap.org/planet/20261122_124456_pt/{z}/{x}/{y}.pbf`, checked 2026-11-25).
 * The addresses change with every data update, so a saved area works offline only while the
 * map still uses its version.
 */
object TileVersion {
    const val TILEJSON_URL = "https://tiles.openfreemap.org/planet"

    /** The current version, or null offline, for other map styles, or if the answer is unexpected. */
    suspend fun current(client: OkHttpClient): String? = withContext(Dispatchers.IO) {
        runCatching {
            client.newCall(Request.Builder().url(TILEJSON_URL).build()).execute().use { r ->
                if (!r.isSuccessful) return@use null
                val tiles = JSONObject(r.body?.string() ?: return@use null).getJSONArray("tiles").getString(0)
                fromTileUrl(tiles)
            }
        }.getOrNull()
    }

    /**
     * "…/planet/20261122_124456_pt/{z}/…" → "20261122_124456_pt". Only letters, digits and "_":
     * the version goes into the tile addresses of saved areas, so a server answer must not be able
     * to add path, query or other URL characters.
     */
    fun fromTileUrl(url: String): String? = Regex("/planet/([A-Za-z0-9_]+)/\\{z\\}").find(url)?.groupValues?.get(1)
}

/**
 * Measures how much map detail an area has before it is saved: the
 * compressed size of a few zoom-14 tiles spread over it (OfflineArea.sampleTiles). "Accept-Encoding:
 * gzip" set by hand keeps OkHttp from unpacking them, so the sizes match what the download stores.
 */
object TileSampler {
    /** Average bytes of the sampled tiles, or null if none could be fetched (offline, other style). */
    suspend fun averageZ14Bytes(client: OkHttpClient, version: String, tiles: List<Pair<Int, Int>>): Long? = withContext(Dispatchers.IO) {
        val sizes = tiles.mapNotNull { (x, y) ->
            runCatching {
                val url = "https://tiles.openfreemap.org/planet/$version/${dev.placeholder.running.core.maps.OfflineArea.MAX_ZOOM}/$x/$y.pbf"
                client.newCall(Request.Builder().url(url).header("Accept-Encoding", "gzip").build()).execute().use { r ->
                    when {
                        r.code == 204 || r.code == 404 -> 0L // no data there (sea, empty land)
                        r.isSuccessful -> r.body?.bytes()?.size?.toLong()
                        else -> null
                    }
                }
            }.getOrNull()
        }
        if (sizes.isEmpty()) null else sizes.sum() / sizes.size
    }
}
