package dev.placeholder.running.map

import android.content.Context
import dev.placeholder.running.core.maps.GeoBox
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineRegionError
import org.maplibre.android.offline.OfflineRegionStatus
import org.maplibre.android.offline.OfflineTilePyramidRegionDefinition
import kotlin.coroutines.resume

/** A saved map area as the screens show it. [bytes] is what it takes on the phone. */
data class SavedArea(
    val id: Long,
    val name: String,
    val box: GeoBox,
    val savedAtMillis: Long,
    val bytes: Long,
    val complete: Boolean,
    val styleUrl: String,
    /** OpenFreeMap data version it was saved with (TileVersion); null for other styles. */
    val tilesVersion: String? = null,
)

/** Download progress: [done] of [required] resources, [bytes] so far. */
data class DownloadProgress(val done: Long, val required: Long, val bytes: Long, val complete: Boolean, val error: String? = null)

/**
 * Saved map areas through MapLibre's offline storage (API checked in the MapLibre source,
 * 2026-11-25). Saved areas are never evicted, unlike the ambient cache (50 MB by default).
 * Downloads only ever start from a tap (OpenFreeMap ToS: user-started, at most 3,000 tiles and
 * 50 MB, at most 4 parallel requests, set in RunningApp's HTTP client).
 */
class OfflineMaps(context: Context) {
    private val manager = OfflineManager.getInstance(context.applicationContext)

    suspend fun list(): List<SavedArea> {
        val regions = suspendCancellableCoroutine<Array<OfflineRegion>> { cont ->
            manager.listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
                override fun onList(offlineRegions: Array<OfflineRegion>?) = cont.resume(offlineRegions ?: emptyArray())
                override fun onError(error: String) = cont.resume(emptyArray())
            })
        }
        return regions.mapNotNull { r ->
            val def = r.definition as? OfflineTilePyramidRegionDefinition ?: return@mapNotNull null
            val meta = runCatching { JSONObject(String(r.metadata)) }.getOrNull()
            val status = status(r)
            val b = def.bounds ?: return@mapNotNull null
            SavedArea(
                id = r.id,
                name = meta?.optString("name").orEmpty(),
                box = GeoBox(b.latitudeSouth, b.longitudeWest, b.latitudeNorth, b.longitudeEast),
                savedAtMillis = meta?.optLong("savedAt") ?: 0,
                bytes = status?.completedResourceSize ?: 0,
                complete = status?.isComplete == true,
                styleUrl = def.styleURL.orEmpty(),
                tilesVersion = meta?.optString("tilesVersion")?.takeIf { it.isNotBlank() },
            )
        }
    }

    private suspend fun status(r: OfflineRegion): OfflineRegionStatus? = suspendCancellableCoroutine { cont ->
        r.getStatus(object : OfflineRegion.OfflineRegionStatusCallback {
            override fun onStatus(status: OfflineRegionStatus?) = cont.resume(status)
            override fun onError(error: String?) = cont.resume(null)
        })
    }

    /** Starts the download of [box] for [styleUrl]; emits progress until complete or failed. */
    fun download(box: GeoBox, styleUrl: String, name: String, pixelRatio: Float, nowMillis: Long, tilesVersion: String?): Flow<DownloadProgress> = callbackFlow {
        val definition = OfflineTilePyramidRegionDefinition(
            styleUrl,
            LatLngBounds.from(box.north, box.east, box.south, box.west),
            dev.placeholder.running.core.maps.OfflineArea.MIN_ZOOM.toDouble(),
            dev.placeholder.running.core.maps.OfflineArea.MAX_ZOOM.toDouble(),
            pixelRatio,
        )
        val meta = JSONObject().put("name", name).put("savedAt", nowMillis).put("tilesVersion", tilesVersion ?: "").toString().toByteArray()
        var region: OfflineRegion? = null
        manager.createOfflineRegion(definition, meta, object : OfflineManager.CreateOfflineRegionCallback {
            override fun onCreate(offlineRegion: OfflineRegion) {
                region = offlineRegion
                offlineRegion.setObserver(object : OfflineRegion.OfflineRegionObserver {
                    override fun onStatusChanged(status: OfflineRegionStatus) {
                        // Safeguard for OpenFreeMap's 50 MB rule; the estimate keeps areas well below it.
                        if (!status.isComplete && status.completedResourceSize > dev.placeholder.running.core.maps.OfflineArea.MAX_BYTES) {
                            offlineRegion.setDownloadState(OfflineRegion.STATE_INACTIVE)
                            // An incomplete area would show holes offline: remove it (the user chooses a smaller one).
                            offlineRegion.setObserver(null)
                            region = null // deleted: no more calls on it (MapLibre)
                            offlineRegion.delete(object : OfflineRegion.OfflineRegionDeleteCallback {
                                override fun onDelete() = Unit
                                override fun onError(error: String) = Unit
                            })
                            trySend(DownloadProgress(status.completedResourceCount, status.requiredResourceCount, status.completedResourceSize, false, "50 MB"))
                            close()
                            return
                        }
                        trySend(DownloadProgress(status.completedResourceCount, status.requiredResourceCount, status.completedResourceSize, status.isComplete))
                        if (status.isComplete) {
                            offlineRegion.setDownloadState(OfflineRegion.STATE_INACTIVE)
                            close()
                        }
                    }

                    override fun onError(error: OfflineRegionError) {
                        trySend(DownloadProgress(0, 0, 0, false, "${error.reason}: ${error.message}"))
                    }

                    override fun mapboxTileCountLimitExceeded(limit: Long) = Unit // not for OpenFreeMap
                })
                offlineRegion.setDownloadState(OfflineRegion.STATE_ACTIVE)
            }

            override fun onError(error: String) {
                trySend(DownloadProgress(0, 0, 0, false, error))
                close()
            }
        })
        // Leaving the screen pauses the download (nothing in the background); the area stays, incomplete.
        awaitClose { region?.setDownloadState(OfflineRegion.STATE_INACTIVE) }
    }
        // MapLibre reports every resource (3,000+ updates in seconds); a buffered channel dropped the
        // final "complete" when full, and the download looked unfinished (emulator, 2026-11-25).
        // Only the latest progress matters, so keep just that.
        .conflate()

    suspend fun delete(id: Long): Boolean {
        val region = suspendCancellableCoroutine<OfflineRegion?> { cont ->
            manager.listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
                override fun onList(offlineRegions: Array<OfflineRegion>?) = cont.resume(offlineRegions?.firstOrNull { it.id == id })
                override fun onError(error: String) = cont.resume(null)
            })
        } ?: return false
        return suspendCancellableCoroutine { cont ->
            region.delete(object : OfflineRegion.OfflineRegionDeleteCallback {
                override fun onDelete() = cont.resume(true)
                override fun onError(error: String) = cont.resume(false)
            })
        }
    }
}
