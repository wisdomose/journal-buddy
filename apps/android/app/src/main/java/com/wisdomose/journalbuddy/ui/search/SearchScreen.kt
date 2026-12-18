package com.wisdomose.journalbuddy.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.wisdomose.journalbuddy.AppContainer
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.api.models.SearchDto
import com.wisdomose.journalbuddy.api.models.SearchReviewDto
import com.wisdomose.journalbuddy.api.models.SearchTagDto
import com.wisdomose.journalbuddy.api.models.SearchTradeDto
import com.wisdomose.journalbuddy.data.journal.ActionResult
import com.wisdomose.journalbuddy.ui.Format
import com.wisdomose.journalbuddy.ui.components.AppScreen
import com.wisdomose.journalbuddy.ui.components.Divider
import com.wisdomose.journalbuddy.ui.components.EmptyNote
import com.wisdomose.journalbuddy.ui.components.ErrorNote
import com.wisdomose.journalbuddy.ui.components.JbIcons
import com.wisdomose.journalbuddy.ui.components.ListPanel
import com.wisdomose.journalbuddy.ui.components.LoadingNote
import com.wisdomose.journalbuddy.ui.components.LucideIcon
import com.wisdomose.journalbuddy.ui.components.OfflineNote
import com.wisdomose.journalbuddy.ui.components.SectionLabel
import com.wisdomose.journalbuddy.ui.components.resultColor
import com.wisdomose.journalbuddy.ui.components.text
import com.wisdomose.journalbuddy.ui.containerViewModel
import com.wisdomose.journalbuddy.ui.main.JournalViewModel
import com.wisdomose.journalbuddy.ui.main.LocalShell
import com.wisdomose.journalbuddy.ui.theme.JbColors
import com.wisdomose.journalbuddy.ui.theme.JbShapes
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * `GET /search` as the user types (PLAN.md §7), a moment after they stop. It needs a connection (§9); the last
 * answer is kept, so offline the screen opens on it and shows it again for the same words.
 */
@OptIn(FlowPreview::class)
class SearchViewModel(c: AppContainer) : JournalViewModel(c) {
    enum class Status { Idle, Loading, Done, Offline, Failed }

    private val query = MutableStateFlow("")
    var result by mutableStateOf<SearchDto?>(null); private set
    var status by mutableStateOf(Status.Idle); private set

    /** Offline at the start, the last search is put back in the box. */
    var restored by mutableStateOf<String?>(null); private set
    private var cached: SearchDto? = null

    init {
        viewModelScope.launch {
            cached = c.folders.lastSearch()
            if (!online.value) cached?.let { restored = it.q; query.value = it.q }
            combine(query.map(SearchText::key).distinctUntilChanged().debounce(300), online) { key, on -> key to on }
                .distinctUntilChanged()
                .collectLatest { (key, _) -> search(key) }
        }
    }

    fun setQuery(q: String) {
        query.value = q
    }

    private suspend fun search(key: String) {
        if (key.isEmpty()) {
            result = null
            status = Status.Idle
            return
        }
        SearchText.cachedFor(key, cached).let { result = it }
        status = Status.Loading
        status = when (val r = c.folders.search(key)) {
            is ActionResult.Ok -> { result = r.value; cached = r.value; Status.Done }
            ActionResult.Offline -> Status.Offline
            // bad_query: nothing in it to search for.
            is ActionResult.Failed -> if (r.status == 400) { result = null; Status.Idle } else Status.Failed
        }
    }

    fun retry() {
        val q = query.value
        viewModelScope.launch { search(SearchText.key(q)) }
    }
}

/** `Mobile — Search`: trades, then notes and reviews (daily reviews and tags), best match first. */
@Composable
fun SearchScreen(onBack: () -> Unit, onReview: (String) -> Unit) {
    val vm = containerViewModel { SearchViewModel(it) }
    val shell = LocalShell.current
    val online by vm.online.collectAsStateWithLifecycle()
    AppScreen(header = { SearchBar(vm, onBack) }) {
        if (!online) item { OfflineNote(readOnly = true) }
        val r = vm.result
        when {
            r != null -> results(r, open = shell.openTrade, onReview = onReview)
            vm.status == SearchViewModel.Status.Loading -> item { LoadingNote() }
            vm.status == SearchViewModel.Status.Offline -> item { EmptyNote(stringResource(R.string.search_offline)) }
            vm.status == SearchViewModel.Status.Failed -> item { ErrorNote(vm::retry) }
        }
    }
}

/** The search bar p=[6,2]: a field radius 12 with a black border (search 17, text 14, clear 16), then Cancel. */
@Composable
private fun SearchBar(vm: SearchViewModel, onBack: () -> Unit) {
    val state = rememberTextFieldState(vm.restored.orEmpty())
    val focus = remember { FocusRequester() }
    LaunchedEffect(vm.restored) { vm.restored?.let { if (state.text.isEmpty()) state.edit { replace(0, length, it) } } }
    LaunchedEffect(state) { snapshotFlow { state.text.toString() }.collect(vm::setQuery) }
    LaunchedEffect(Unit) { try { focus.requestFocus() } catch (_: IllegalStateException) { } }
    Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            state = state,
            lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = text(14),
            cursorBrush = SolidColor(JbColors.text),
            modifier = Modifier.weight(1f).focusRequester(focus).testTag("search-field"),
            decorator = TextFieldDecorator { inner ->
                Row(
                    Modifier.fillMaxWidth().background(JbColors.app, JbShapes.button).border(1.dp, JbColors.black, JbShapes.button).padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LucideIcon(JbIcons.search, JbColors.sub, 17.dp)
                    Box(Modifier.weight(1f)) {
                        if (state.text.isEmpty()) Text(stringResource(R.string.search_placeholder), style = text(14, color = JbColors.dim), maxLines = 1)
                        inner()
                    }
                    if (state.text.isNotEmpty()) {
                        LucideIcon(JbIcons.x, JbColors.dim, 16.dp, stringResource(R.string.search_clear), Modifier.clickable(role = Role.Button) { state.clearText() })
                    }
                }
            },
        )
        Text(stringResource(R.string.cancel), style = text(14, FontWeight.Medium), modifier = Modifier.clickable(role = Role.Button, onClick = onBack))
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.results(r: SearchDto, open: (String) -> Unit, onReview: (String) -> Unit) {
    val notes = r.reviews.total.toInt() + r.tags.size
    if (r.trades.total == 0L && notes == 0) {
        item { EmptyNote(stringResource(R.string.search_none)) }
        return
    }
    if (r.trades.items.isNotEmpty()) {
        item { SectionLabel(stringResource(R.string.search_trades_label, r.trades.total.toInt())) }
        item {
            ListPanel {
                r.trades.items.forEachIndexed { i, t -> TradeResult(t, first = i == 0) { open(t.id) } }
            }
        }
    }
    if (r.reviews.items.isNotEmpty() || r.tags.isNotEmpty()) {
        item { SectionLabel(stringResource(R.string.search_notes_label, notes)) }
        item {
            ListPanel {
                r.reviews.items.forEachIndexed { i, v -> ReviewResult(v, first = i == 0) { onReview(v.date) } }
                r.tags.forEachIndexed { i, t -> TagResult(t, first = i == 0 && r.reviews.items.isEmpty()) }
            }
        }
    }
}

/** `Result GBPJPY Short`: symbol and direction 14/500, the day and the matching notes 12 sub, R on the right. */
@Composable
private fun TradeResult(t: SearchTradeDto, first: Boolean, onClick: () -> Unit) {
    if (!first) Divider()
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(vertical = 11.dp).testTag("search-trade-${t.id}"),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val direction = stringResource(if (t.direction == SearchTradeDto.Direction.short) R.string.direction_short else R.string.direction_long)
            Text("${t.symbol} $direction", style = text(14, FontWeight.Medium))
            val detail = t.snippet?.let { stringResource(R.string.search_quote, it) } ?: listOfNotNull(t.setupName, t.variantKey).joinToString(" · ").ifEmpty { null }
            Text(listOfNotNull(Format.monthDay(t.day), detail).joinToString(" · "), style = text(12, color = JbColors.sub), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (t.status == SearchTradeDto.Status.open) Text(stringResource(R.string.trade_open), style = text(14, FontWeight.Medium, JbColors.sub))
        else Text(Format.r(t.amounts.r), style = text(14, FontWeight.Medium, resultColor(t.sign())))
    }
}

private fun SearchTradeDto.sign(): Int? = when (result) {
    SearchTradeDto.Result.win -> 1
    SearchTradeDto.Result.loss -> -1
    SearchTradeDto.Result.breakeven -> 0
    else -> null
}

/** `Note Daily review · Dec 9`: notebook icon, the day, the matching words. Opens that day's review. */
@Composable
private fun ReviewResult(v: SearchReviewDto, first: Boolean, onClick: () -> Unit) {
    NoteRow(JbIcons.notebookPen, stringResource(R.string.search_review, Format.monthDay(v.date)), stringResource(R.string.search_quote, v.snippet), first, Modifier.clickable(role = Role.Button, onClick = onClick).testTag("search-review-${v.date}"))
}

/** `Note Mistake tag · Moved stop`: tag icon, the tag, its trades and net R. */
@Composable
private fun TagResult(t: SearchTagDto, first: Boolean) {
    val title = stringResource(if (t.kind == SearchTagDto.Kind.mistake) R.string.search_mistake_tag else R.string.search_mood_tag, t.name)
    val n = t.trades.toInt()
    NoteRow(JbIcons.tag, title, "${pluralStringResource(R.plurals.trades_count, n, n)} · ${Format.r(t.netR)}", first, Modifier.testTag("search-tag-${t.id}"))
}

@Composable
private fun NoteRow(icon: Int, title: String, sub: String, first: Boolean, modifier: Modifier) {
    if (!first) Divider()
    Row(Modifier.fillMaxWidth().then(modifier).padding(vertical = 11.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        LucideIcon(icon, JbColors.text, 17.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = text(14, FontWeight.Medium))
            Text(sub, style = text(12, color = JbColors.sub), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
