package com.wisdomose.journalbuddy.ui.compare

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import com.wisdomose.journalbuddy.AppContainer
import com.wisdomose.journalbuddy.api.models.CompareDto
import com.wisdomose.journalbuddy.api.models.ComparisonDto
import com.wisdomose.journalbuddy.api.models.SetupDto
import com.wisdomose.journalbuddy.data.journal.ActionResult
import com.wisdomose.journalbuddy.ui.accounts.OnlineFormViewModel
import com.wisdomose.journalbuddy.ui.analytics.AnalyticsRange
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * `Mobile — Compare`: the picked items over a period, from `GET /compare` (online only, PLAN.md §9). Each
 * answer is kept in Room under its items and period, like Analytics, so the last one seen shows offline.
 * Saved views (`/comparisons`) are listed the same way; saving and deleting one need a connection.
 */
class CompareViewModel(c: AppContainer, initial: List<ComparePick>) : OnlineFormViewModel(c) {
    /** The phone's setups: the sheet picks from them, and chips are named from them. */
    val setups: StateFlow<List<SetupDto>?> = dao.setups().map { rows -> rows.map { it.body } }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    var picks by mutableStateOf(initial); private set
    var range by mutableStateOf(AnalyticsRange.Default); private set
    var result by mutableStateOf<CompareDto?>(null); private set
    var loading by mutableStateOf(false); private set
    var failed by mutableStateOf(false); private set
    var saved by mutableStateOf<List<ComparisonDto>?>(null); private set
    private var job: Job? = null

    fun today(): LocalDate = LocalDate.now(zone)

    init {
        // Again after each sync, which may have brought trades.
        viewModelScope.launch { sync.map { it.running }.distinctUntilChanged().collect { if (!it) load() } }
        loadSaved()
    }

    fun pick(list: List<ComparePick>) {
        if (list == picks) return
        picks = list
        result = null
        load()
    }

    fun pickRange(from: LocalDate?, to: LocalDate?) {
        val picked = AnalyticsRange.picked(from, to, today())
        if (picked == range) return
        range = picked
        result = null
        load()
    }

    /** A saved view: its items and period. */
    fun open(view: ComparisonDto) {
        val r = savedRange(view, today())
        val p = ComparePick.of(view)
        if (p == picks && r == range) return
        picks = p
        range = r
        result = null
        load()
    }

    /** Shows what was last seen for these items and period, then asks the server. Fewer than two: nothing to ask. */
    fun load() {
        job?.cancel()
        val p = picks
        val r = range
        if (p.size < MIN_PICKS) {
            result = null
            loading = false
            failed = false
            return
        }
        val refs = compareRefs(p)
        job = viewModelScope.launch {
            loading = true
            c.online.cachedCompare(refs, r.key)?.let { result = it }
            val (from, to) = r.days(today())
            when (val answer = c.online.compare(refs, r.key, from?.toString(), to?.toString())) {
                is ActionResult.Ok -> { result = answer.value; failed = false }
                ActionResult.Offline -> failed = false
                is ActionResult.Failed -> failed = result == null
            }
            loading = false
        }
    }

    fun loadSaved() {
        viewModelScope.launch {
            if (saved == null) c.online.cachedComparisons()?.let { saved = it }
            (c.online.comparisons() as? ActionResult.Ok)?.let { saved = it.value }
        }
    }

    /** Saves the picks and the period's days under [name]. */
    fun save(name: String, onDone: () -> Unit) {
        val (from, to) = range.days(today())
        run({ c.online.saveComparison(name, picks.map { it.input }, from?.toString(), to?.toString()) }) { view ->
            saved = listOf(view) + (saved ?: emptyList())
            loadSaved()
            onDone()
        }
    }

    fun delete(view: ComparisonDto) {
        run({ c.online.deleteComparison(view.id) }) {
            saved = saved?.filter { it.id != view.id }
            loadSaved()
        }
    }

    fun retry() = load()

    override fun refresh() {
        super.refresh()
        loadSaved()
    }
}
