package dev.placeholder.running.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.placeholder.running.core.stats.RunFacts
import dev.placeholder.running.core.stats.Totals
import dev.placeholder.running.data.RunRepository
import dev.placeholder.running.data.db.RunEntity
import dev.placeholder.running.data.db.effectiveQuality
import dev.placeholder.running.core.Format
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOn
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/** Filter: everything, one year, or one month. */
data class HistoryFilter(val year: Int? = null, val month: Int? = null)

/** One list row, prepared off the main thread so scrolling only draws. */
data class RunRowData(val id: Long, val title: String, val subtitle: String?, val stats: String, val shape: ThumbnailShape?, val suspect: Boolean = false)

data class MonthGroup(val month: YearMonth, val totals: Totals, val runs: List<RunRowData>)

data class HistoryState(
    val filter: HistoryFilter = HistoryFilter(),
    val years: List<Int> = emptyList(),
    val monthsOfYear: List<Int> = emptyList(),
    val groups: List<MonthGroup> = emptyList(),
    val loaded: Boolean = false,
)

class HistoryViewModel(repository: RunRepository, private val zone: ZoneId = ZoneId.systemDefault()) : ViewModel() {
    private val filter = MutableStateFlow(HistoryFilter())
    private val dayFormat = DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", Locale.ENGLISH)

    /** Thumbnails decoded once per run and polyline; reused across filter changes and list updates. */
    private val shapes = HashMap<Pair<Long, String?>, ThumbnailShape?>()

    private fun row(r: RunEntity): RunRowData {
        val date = Instant.ofEpochMilli(r.startedAt).atZone(zone).format(dayFormat)
        val shape = synchronized(shapes) { shapes.getOrPut(r.id to r.polylineEncoded) { ThumbnailShape.of(r.polylineEncoded) } }
        return RunRowData(
            id = r.id,
            title = r.title ?: date,
            subtitle = if (r.title != null) date else null,
            stats = "${Format.distanceKm(r.distanceM)} km · ${Format.duration(r.movingTimeMs)} · ${Format.pace(r.avgPaceSecPerKm)} min/km",
            shape = shape,
            suspect = r.effectiveQuality == "SUSPECT",
        )
    }

    val state: StateFlow<HistoryState> = combine(repository.observeFinishedRuns(), filter) { runs, f ->
        fun monthOf(r: RunEntity) = YearMonth.from(Instant.ofEpochMilli(r.startedAt).atZone(zone))
        val years = runs.map { monthOf(it).year }.distinct().sortedDescending()
        val inYear = if (f.year == null) runs else runs.filter { monthOf(it).year == f.year }
        val months = inYear.map { monthOf(it).monthValue }.distinct().sortedDescending()
        val shown = if (f.month == null) inYear else inYear.filter { monthOf(it).monthValue == f.month }
        // Runs come newest first from the database; groups keep that order.
        val groups = shown.groupBy { monthOf(it) }.map { (month, list) ->
            MonthGroup(month, Totals.of(list.map { RunFacts(it.id, it.startedAt, it.distanceM, it.movingTimeMs) }), list.map(::row))
        }
        HistoryState(f, years, if (f.year == null) emptyList() else months, groups, loaded = true)
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HistoryState())

    fun selectYear(year: Int?) {
        filter.value = HistoryFilter(year = year)
    }

    fun selectMonth(month: Int?) {
        filter.value = filter.value.copy(month = month)
    }
}
