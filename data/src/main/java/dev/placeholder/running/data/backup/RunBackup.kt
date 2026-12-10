package dev.placeholder.running.data.backup

import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import androidx.room.withTransaction
import dev.placeholder.running.core.location.Geo
import dev.placeholder.running.core.recording.RunStatus
import dev.placeholder.running.data.Plausible
import dev.placeholder.running.data.RunRepository
import dev.placeholder.running.data.db.BadgeAwardEntity
import dev.placeholder.running.data.db.ContractEntity
import dev.placeholder.running.data.db.ExplorationGoalEntity
import dev.placeholder.running.data.db.GoalPauseEntity
import dev.placeholder.running.data.db.RunEntity
import dev.placeholder.running.data.db.RunningDatabase
import dev.placeholder.running.data.db.TrackPointEntity
import dev.placeholder.running.data.db.WeeklyGoalEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * A backup of everything the user recorded or set up in the database: every
 * finished run with all its fields (effort, feeling, notes, walk-run plan, steps) and track points,
 * plus badges, weekly goals, goal pauses, contracts and monthly square goals. Android's own backup
 * is off (data never leaves the phone unless the user saves this file somewhere).
 *
 * Gzip-compressed JSON, written and read as a stream so long histories never sit in memory at
 * once. Not included: derived data that is recomputed from the points (exploration squares, data
 * quality, best efforts), unfinished runs, and the app's settings.
 *
 * Restoring only adds: a run that is already in the app (same start time) is skipped, and nothing
 * in the app is changed or deleted.
 */
class RunBackup(
    private val db: RunningDatabase,
    private val repository: RunRepository = RunRepository(db),
    private val maxRestoreBytes: Long = MAX_RESTORE_BYTES,
    private val maxItemBytes: Long = MAX_ITEM_BYTES,
    private val maxPointsPerRun: Int = MAX_POINTS_PER_RUN,
) {
    data class ExportResult(val runs: Int, val points: Int)

    data class RestoreResult(val added: Int, val alreadyThere: Int)

    /** Not a backup from this app, or a newer format than this app knows. */
    class BadBackup(message: String) : Exception(message)

    /** [onProgress] gets (runs done, runs total). The stream is closed when done. */
    suspend fun export(out: OutputStream, now: Long, appVersion: String, onProgress: (Int, Int) -> Unit = { _, _ -> }): ExportResult =
        withContext(Dispatchers.IO) {
            var points = 0
            JsonWriter(OutputStreamWriter(GZIPOutputStream(out.buffered()), Charsets.UTF_8)).use { w ->
                val runs = db.runDao().finishedRuns() // inside use: the stream is closed also when this fails
                w.beginObject()
                w.name("format").value(FORMAT)
                w.name("version").value(VERSION)
                w.name("createdAt").value(now)
                w.name("appVersion").value(appVersion)
                w.name("runCount").value(runs.size)
                w.name("pointFields").beginArray()
                POINT_FIELDS.forEach { w.value(it) }
                w.endArray()
                w.name("runs").beginArray()
                runs.forEachIndexed { i, run ->
                    val pts = db.runDao().points(run.id)
                    points += pts.size
                    writeRun(w, run, pts)
                    onProgress(i + 1, runs.size)
                }
                w.endArray()
                val g = db.gamificationDao()
                w.name("badges").beginArray()
                g.awards().forEach { a ->
                    w.beginObject()
                    w.name("badgeId").value(a.badgeId)
                    w.name("runId").num(a.runId)
                    w.name("awardedAt").value(a.awardedAt)
                    w.name("createdAt").value(a.createdAt)
                    w.endObject()
                }
                w.endArray()
                w.name("weeklyGoals").beginArray()
                g.goals().forEach { goal ->
                    w.beginObject()
                    w.name("type").value(goal.type)
                    w.name("target").value(goal.target)
                    w.name("validFromEpochDay").value(goal.validFromEpochDay)
                    w.name("createdAt").value(goal.createdAt)
                    w.endObject()
                }
                w.endArray()
                w.name("goalPauses").beginArray()
                g.pauses().forEach { p ->
                    w.beginObject()
                    w.name("fromEpochDay").value(p.fromEpochDay)
                    w.name("toEpochDay").value(p.toEpochDay)
                    w.name("createdAt").value(p.createdAt)
                    w.endObject()
                }
                w.endArray()
                val e = db.explorationDao()
                w.name("contracts").beginArray()
                e.contracts().forEach { c ->
                    w.beginObject()
                    w.name("weekStartEpochDay").value(c.weekStartEpochDay)
                    w.name("offers").value(c.offers)
                    w.name("chosenIndex").num(c.chosenIndex)
                    w.name("redraws").value(c.redraws)
                    w.name("startLat").value(c.startLat)
                    w.name("startLon").value(c.startLon)
                    w.endObject()
                }
                w.endArray()
                w.name("explorationGoals").beginArray()
                e.explorationGoals().forEach { goal ->
                    w.beginObject()
                    w.name("month").value(goal.month)
                    w.name("target").value(goal.target)
                    w.endObject()
                }
                w.endArray()
                w.endObject()
                ExportResult(runs.size, points)
            }
        }

    /**
     * Adds the backup's runs that are not in the app yet. Badges, contracts and monthly square
     * goals are added where the app has none of the same kind for that badge, week or month;
     * weekly goals and pauses only when the app has none at all (they form one timeline). Goals,
     * pauses and contracts the app could not have written are dropped (see [Plausible]).
     * [onProgress] gets (runs done, runs total). The stream is closed when done.
     */
    suspend fun restore(input: InputStream, onProgress: (Int, Int) -> Unit = { _, _ -> }): RestoreResult = withContext(Dispatchers.IO) {
        val buffered = BufferedInputStream(input)
        buffered.mark(2)
        val gzip = buffered.read() == 0x1f && buffered.read() == 0x8b
        buffered.reset()
        // Counts the unpacked bytes, so a gzip bomb stops with BadBackup (see MAX_RESTORE_BYTES).
        val stream = LimitedInputStream(if (gzip) GZIPInputStream(buffered) else buffered, maxRestoreBytes, maxItemBytes)
        val runIds = HashMap<Long, Long>() // backup id → id in this app
        var added = 0
        var alreadyThere = 0
        var total = 0
        var done = 0
        val badges = mutableListOf<BadgeAwardEntity>()
        val goals = mutableListOf<WeeklyGoalEntity>()
        val pauses = mutableListOf<GoalPauseEntity>()
        val contracts = mutableListOf<ContractEntity>()
        val explorationGoals = mutableListOf<ExplorationGoalEntity>()
        var formatSeen = false
        JsonReader(InputStreamReader(stream, Charsets.UTF_8)).use { r ->
            try {
                if (r.peek() != JsonToken.BEGIN_OBJECT) throw BadBackup("not a backup")
                r.beginObject()
                while (r.hasNext()) {
                    stream.checkpoint()
                    val name = r.nextName()
                    if (!formatSeen && name != "format") throw BadBackup("not a backup")
                    when (name) {
                        "format" -> {
                            if (r.nextString() !in ACCEPTED_FORMATS) throw BadBackup("not a backup")
                            formatSeen = true
                        }
                        "version" -> if (r.nextInt() > VERSION) throw BadBackup("made by a newer version of the app")
                        "runCount" -> total = r.nextInt()
                        "runs" -> {
                            r.beginArray()
                            while (r.hasNext()) {
                                stream.checkpoint()
                                val (run, points) = readRun(r)
                                val existing = db.runDao().finishedRunStartedAt(run.startedAt)
                                if (existing != null) {
                                    runIds[run.id] = existing
                                    alreadyThere++
                                } else {
                                    runIds[run.id] = insertRun(run, points)
                                    added++
                                }
                                onProgress(++done, maxOf(total, done))
                            }
                            r.endArray()
                        }
                        "badges" -> r.objects(stream) {
                            var badgeId = ""
                            var runId: Long? = null
                            var awardedAt = 0L
                            var createdAt = 0L
                            fields { n ->
                                when (n) {
                                    "badgeId" -> badgeId = nextString()
                                    "runId" -> runId = longOrNull()
                                    "awardedAt" -> awardedAt = nextLong()
                                    "createdAt" -> createdAt = nextLong()
                                    else -> skipValue()
                                }
                            }
                            badges += BadgeAwardEntity(badgeId, runId, awardedAt, createdAt)
                        }
                        "weeklyGoals" -> r.objects(stream) {
                            var type = ""
                            var target = 0.0
                            var from = 0L
                            var createdAt = 0L
                            fields { n ->
                                when (n) {
                                    "type" -> type = nextString()
                                    "target" -> target = nextDouble()
                                    "validFromEpochDay" -> from = nextLong()
                                    "createdAt" -> createdAt = nextLong()
                                    else -> skipValue()
                                }
                            }
                            val goal = WeeklyGoalEntity(type = type, target = target, validFromEpochDay = from, createdAt = createdAt)
                            if (Plausible.goal(goal)) goals += goal
                        }
                        "goalPauses" -> r.objects(stream) {
                            var from = 0L
                            var to = 0L
                            var createdAt = 0L
                            fields { n ->
                                when (n) {
                                    "fromEpochDay" -> from = nextLong()
                                    "toEpochDay" -> to = nextLong()
                                    "createdAt" -> createdAt = nextLong()
                                    else -> skipValue()
                                }
                            }
                            val pause = GoalPauseEntity(fromEpochDay = from, toEpochDay = to, createdAt = createdAt)
                            if (Plausible.pause(pause)) pauses += pause
                        }
                        "contracts" -> r.objects(stream) {
                            var week = 0L
                            var offers = ""
                            var chosen: Int? = null
                            var redraws = 0
                            var lat = 0.0
                            var lon = 0.0
                            fields { n ->
                                when (n) {
                                    "weekStartEpochDay" -> week = nextLong()
                                    "offers" -> offers = nextString()
                                    "chosenIndex" -> chosen = longOrNull()?.toInt()
                                    "redraws" -> redraws = nextInt()
                                    "startLat" -> lat = nextDouble()
                                    "startLon" -> lon = nextDouble()
                                    else -> skipValue()
                                }
                            }
                            val contract = ContractEntity(week, offers, chosen, redraws, lat, lon)
                            if (Plausible.contract(contract)) contracts += contract
                        }
                        "explorationGoals" -> r.objects(stream) {
                            var month = 0
                            var target = 0
                            fields { n ->
                                when (n) {
                                    "month" -> month = nextInt()
                                    "target" -> target = nextInt()
                                    else -> skipValue()
                                }
                            }
                            explorationGoals += ExplorationGoalEntity(month, target)
                        }
                        else -> r.skipValue()
                    }
                }
                r.endObject()
            } catch (e: BadBackup) {
                throw e
            } catch (e: CancellationException) {
                throw e // left the screen: cancelled, not a damaged file (code review, 2026-11-27)
            } catch (e: Exception) {
                // Truncated or broken file: the runs read so far stay (each was added whole).
                if (generateSequence<Throwable>(e) { it.cause }.any { it is TooLarge }) {
                    throw BadBackup("the file is too large to be a backup from this app")
                }
                throw BadBackup(if (formatSeen) "the file is damaged" else "not a backup")
            }
        }
        db.withTransaction {
            val g = db.gamificationDao()
            // A badge's run must exist here; a badge without a run (goal streaks) is kept as it is.
            g.insertAwards(badges.mapNotNull { b -> if (b.runId == null) b else runIds[b.runId]?.let { b.copy(runId = it) } })
            if (g.goals().isEmpty()) goals.forEach { g.insertGoal(it) }
            if (g.pauses().isEmpty()) pauses.forEach { g.insertPause(it) }
            val e = db.explorationDao()
            contracts.forEach { e.insertContractIfAbsent(it) }
            explorationGoals.forEach { e.insertGoalIfAbsent(it) }
        }
        RestoreResult(added, alreadyThere)
    }

    /** One run and its points, in one transaction; squares and data quality are recomputed from the points. */
    private suspend fun insertRun(run: RunEntity, points: List<TrackPointEntity>): Long = db.withTransaction {
        val id = db.runDao().insertRun(run.copy(id = 0, status = RunStatus.FINISHED.name))
        db.runDao().insertPoints(points.map { it.copy(runId = id) })
        if (points.isNotEmpty()) repository.refreshDerived(id)
        id
    }

    private fun writeRun(w: JsonWriter, r: RunEntity, points: List<TrackPointEntity>) {
        w.beginObject()
        w.name("id").value(r.id)
        w.name("startedAt").value(r.startedAt)
        w.name("endedAt").num(r.endedAt)
        w.name("title").value(r.title)
        w.name("note").value(r.note)
        w.name("distanceM").value(r.distanceM)
        w.name("movingTimeMs").value(r.movingTimeMs)
        w.name("elapsedTimeMs").value(r.elapsedTimeMs)
        w.name("avgPaceSecPerKm").num(r.avgPaceSecPerKm)
        w.name("bestKmPaceSecPerKm").num(r.bestKmPaceSecPerKm)
        w.name("avgCadenceSpm").num(r.avgCadenceSpm)
        w.name("steps").num(r.steps)
        w.name("avgHeartRate").num(r.avgHeartRate)
        w.name("best5kMs").num(r.best5kMs)
        w.name("best10kMs").num(r.best10kMs)
        w.name("bestHalfMs").num(r.bestHalfMs)
        w.name("bestMarathonMs").num(r.bestMarathonMs)
        w.name("effortRpe").num(r.effortRpe)
        w.name("feeling").value(r.feeling)
        w.name("qualityConfirmed").value(r.qualityConfirmed)
        w.name("droppedPoints").num(r.droppedPoints)
        w.name("intervalPlan").value(r.intervalPlan)
        w.name("planMode").value(r.planMode)
        w.name("updatedAt").value(r.updatedAt)
        w.name("points").beginArray()
        for (p in points) {
            w.beginArray()
            w.value(p.seq.toLong()).value(p.segment.toLong()).value(p.time).value(p.lat).value(p.lon)
            w.num(p.altitudeM).num(p.accuracyM).num(p.speedMps).num(p.bearing).num(p.pressureHpa).num(p.cadenceSpm).num(p.heartRateBpm)
            w.endArray()
        }
        w.endArray()
        w.endObject()
    }

    private fun readRun(r: JsonReader): Pair<RunEntity, List<TrackPointEntity>> {
        var run = RunEntity(startedAt = 0, status = RunStatus.FINISHED.name, updatedAt = 0)
        val points = mutableListOf<TrackPointEntity>()
        var hasStart = false
        r.beginObject()
        while (r.hasNext()) {
            when (r.nextName()) {
                "id" -> run = run.copy(id = r.nextLong())
                "startedAt" -> { run = run.copy(startedAt = r.nextLong()); hasStart = true }
                "endedAt" -> run = run.copy(endedAt = r.longOrNull())
                "title" -> run = run.copy(title = r.stringOrNull())
                "note" -> run = run.copy(note = r.stringOrNull())
                "distanceM" -> run = run.copy(distanceM = r.nextDouble())
                "movingTimeMs" -> run = run.copy(movingTimeMs = r.nextLong())
                "elapsedTimeMs" -> run = run.copy(elapsedTimeMs = r.nextLong())
                "avgPaceSecPerKm" -> run = run.copy(avgPaceSecPerKm = r.doubleOrNull())
                "bestKmPaceSecPerKm" -> run = run.copy(bestKmPaceSecPerKm = r.doubleOrNull())
                "avgCadenceSpm" -> run = run.copy(avgCadenceSpm = r.doubleOrNull())
                "steps" -> run = run.copy(steps = r.longOrNull()?.toInt())
                "avgHeartRate" -> run = run.copy(avgHeartRate = r.doubleOrNull())
                "best5kMs" -> run = run.copy(best5kMs = r.longOrNull())
                "best10kMs" -> run = run.copy(best10kMs = r.longOrNull())
                "bestHalfMs" -> run = run.copy(bestHalfMs = r.longOrNull())
                "bestMarathonMs" -> run = run.copy(bestMarathonMs = r.longOrNull())
                "effortRpe" -> run = run.copy(effortRpe = r.longOrNull()?.toInt()?.takeIf { it in 1..10 })
                "feeling" -> run = run.copy(feeling = r.stringOrNull())
                "qualityConfirmed" -> run = run.copy(qualityConfirmed = r.nextBoolean())
                "droppedPoints" -> run = run.copy(droppedPoints = r.longOrNull()?.toInt())
                "intervalPlan" -> run = run.copy(intervalPlan = r.stringOrNull())
                "planMode" -> run = run.copy(planMode = r.stringOrNull())
                "updatedAt" -> run = run.copy(updatedAt = r.nextLong())
                "points" -> {
                    r.beginArray()
                    while (r.hasNext()) {
                        r.beginArray()
                        val p = TrackPointEntity(
                            runId = 0, seq = r.nextInt(), segment = r.nextInt(), time = r.nextLong(), lat = r.nextDouble(), lon = r.nextDouble(),
                            altitudeM = r.doubleOrNull(), accuracyM = r.doubleOrNull()?.toFloat(), speedMps = r.doubleOrNull()?.toFloat(),
                            bearing = r.doubleOrNull()?.toFloat(), pressureHpa = r.doubleOrNull()?.toFloat(), cadenceSpm = r.doubleOrNull()?.toFloat(),
                            heartRateBpm = r.longOrNull()?.toInt(),
                        )
                        while (r.hasNext()) r.skipValue() // fields added by a later version
                        r.endArray()
                        if (!Geo.isValid(p.lat, p.lon)) throw BadBackup("the file is damaged") // the map can't show it (S-04)
                        points += p
                        if (points.size > maxPointsPerRun) throw TooLarge()
                    }
                    r.endArray()
                }
                else -> r.skipValue()
            }
        }
        r.endObject()
        if (!hasStart) throw BadBackup("the file is damaged")
        return run to points
    }

    /** Reads each item of a list; more than [MAX_LIST_ITEMS] fails with [TooLarge] (S-03). */
    private inline fun JsonReader.objects(stream: LimitedInputStream, read: JsonReader.() -> Unit) {
        beginArray()
        var count = 0
        while (hasNext()) {
            if (++count > MAX_LIST_ITEMS) throw TooLarge()
            stream.checkpoint()
            read()
        }
        endArray()
    }

    /** A limit in [LimitedInputStream], [readRun] or [objects] was passed; restore reports it as [BadBackup]. */
    private class TooLarge : IOException("backup too large")

    /**
     * Fails with [TooLarge] once more than [maxTotal] bytes were read in all, or more than
     * [maxWindow] since the last [checkpoint]. The restore calls [checkpoint] before each run and
     * each other item, so no single value (a huge note, say) can grow past [maxWindow] in memory.
     * The reader's own buffers read a few KB ahead, so the window is not exact; it need not be.
     */
    private class LimitedInputStream(input: InputStream, private val maxTotal: Long, private val maxWindow: Long) : FilterInputStream(input) {
        private var total = 0L
        private var window = 0L

        fun checkpoint() {
            window = 0
        }

        override fun read(): Int = super.read().also { if (it >= 0) count(1) }

        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) count(it.toLong()) }

        override fun skip(n: Long): Long = super.skip(n).also { if (it > 0) count(it) }

        private fun count(n: Long) {
            total += n
            window += n
            if (total > maxTotal || window > maxWindow) throw TooLarge()
        }
    }

    private inline fun JsonReader.fields(field: JsonReader.(String) -> Unit) {
        beginObject()
        while (hasNext()) field(nextName())
        endObject()
    }

    private fun JsonReader.stringOrNull(): String? = if (peek() == JsonToken.NULL) { nextNull(); null } else nextString()

    private fun JsonReader.doubleOrNull(): Double? = if (peek() == JsonToken.NULL) { nextNull(); null } else nextDouble()

    private fun JsonReader.longOrNull(): Long? = if (peek() == JsonToken.NULL) { nextNull(); null } else nextLong()

    /** Writes a number or null; Floats through their own toString ("4.1", not 4.099999904632568). */
    private fun JsonWriter.num(v: Number?): JsonWriter = when (v) {
        null -> nullValue()
        is Float -> value(v as Number)
        is Double -> value(v)
        else -> value(v.toLong())
    }

    companion object {
        /** Written into every new backup. */
        const val FORMAT = "footlark-backup"

        /**
         * The ID backups had before the app was renamed to Footlark. Still accepted, so a backup
         * made before the rename restores; never written.
         */
        const val OLD_FORMAT = "open-run-tracker-backup"

        val ACCEPTED_FORMATS = setOf(FORMAT, OLD_FORMAT)
        const val VERSION = 1
        const val MIME = "application/gzip"

        /**
         * Most unpacked bytes a restore reads (4 GiB). A track point takes about 100 bytes in the
         * file, so 10,000 one-hour runs at one point per second come to about 3.6 GB: far more than
         * any real history, yet a gzip bomb (a few KB that unpack to terabytes) stops here instead
         * of filling the phone's storage.
         */
        const val MAX_RESTORE_BYTES = 4L * 1024 * 1024 * 1024

        /**
         * Most bytes of one run, or of one other item, between checkpoints (32 MiB): a 24-hour run
         * at one point per second is about 9 MB. Keeps a single value from filling memory.
         */
        const val MAX_ITEM_BYTES = 32L * 1024 * 1024

        /** Most points in one run: over 55 hours at one point per second. Keeps one run's list in memory small. */
        const val MAX_POINTS_PER_RUN = 200_000

        /**
         * Most items in each list other than runs: badges, weekly goals, pauses, contracts and
         * monthly square goals. They are held in memory until the end of the restore. A century
         * of weekly goals or contracts is about 5,300; there are a few dozen badges.
         */
        const val MAX_LIST_ITEMS = 10_000

        val POINT_FIELDS = listOf(
            "seq", "segment", "time", "lat", "lon", "altitudeM", "accuracyM", "speedMps", "bearing", "pressureHpa", "cadenceSpm", "heartRate",
        )

        fun fileName(date: java.time.LocalDate) = "footlark-backup-$date.json.gz"
    }
}
