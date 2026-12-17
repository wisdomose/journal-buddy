package com.wisdomose.journalbuddy.ui.review

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.wisdomose.journalbuddy.AppContainer
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.api.models.PutDailyReviewDto
import com.wisdomose.journalbuddy.data.api.JbJson
import com.wisdomose.journalbuddy.data.db.ReviewEntity
import com.wisdomose.journalbuddy.data.db.ReviewNoteEntity
import com.wisdomose.journalbuddy.data.db.SyncState
import com.wisdomose.journalbuddy.data.journal.ActionResult
import com.wisdomose.journalbuddy.data.journal.OfflineRules
import com.wisdomose.journalbuddy.data.journal.SaveRefused
import com.wisdomose.journalbuddy.ui.Format
import com.wisdomose.journalbuddy.ui.components.AppScreen
import com.wisdomose.journalbuddy.ui.components.Divider
import com.wisdomose.journalbuddy.ui.components.EmptyNote
import com.wisdomose.journalbuddy.ui.components.JbIcons
import com.wisdomose.journalbuddy.ui.components.ListPanel
import com.wisdomose.journalbuddy.ui.components.LoadingNote
import com.wisdomose.journalbuddy.ui.components.LucideIcon
import com.wisdomose.journalbuddy.ui.components.NotSyncedMarker
import com.wisdomose.journalbuddy.ui.components.OfflineNote
import com.wisdomose.journalbuddy.ui.components.Panel
import com.wisdomose.journalbuddy.ui.components.PrimaryButton
import com.wisdomose.journalbuddy.ui.components.Segmented
import com.wisdomose.journalbuddy.ui.components.SmallButton
import com.wisdomose.journalbuddy.ui.components.rememberSyncedTextFieldState
import com.wisdomose.journalbuddy.ui.components.resultColor
import com.wisdomose.journalbuddy.ui.components.text
import com.wisdomose.journalbuddy.ui.containerViewModel
import com.wisdomose.journalbuddy.ui.main.JournalViewModel
import com.wisdomose.journalbuddy.ui.main.LocalShell
import com.wisdomose.journalbuddy.ui.main.TradeRow
import com.wisdomose.journalbuddy.ui.theme.JbColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * `Mobile — Daily review`: one trading day's review, written on the phone and sent through the outbox
 * (PLAN.md §9). The form follows the stored review until the user types; each change is saved a moment
 * after typing stops, and on leaving. Offline, only a day with no review, or one written offline and
 * not yet synced, can be written.
 */
class DailyReviewViewModel(c: AppContainer, val date: LocalDate) : JournalViewModel(c) {
    private val day = date.toString()
    val trades = dao.tradesOn(day).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val notes = dao.reviewNotes(day).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** The stored review, null when the day has none on this phone. */
    var stored by mutableStateOf<ReviewEntity?>(null); private set
    var loaded by mutableStateOf(false); private set
    var form by mutableStateOf(ReviewForm()); private set

    /** The wait before saving, then the save. */
    private var pending: Job? = null

    /** A change typed and not yet handed to the journal. */
    @Volatile private var unsaved = false

    init {
        viewModelScope.launch {
            dao.review(day).collect { r ->
                stored = r
                loaded = true
                // The stored review wins whenever nothing typed is waiting: a sync, a confirmed write or a 409.
                if (!unsaved && pending?.isActive != true) ReviewForm.of(r?.body).let { if (!it.sameAs(form)) form = it }
            }
        }
        load()
    }

    /** The server's copy, so an edit goes up against its version; a day with a change waiting keeps it. */
    fun load() {
        viewModelScope.launch {
            val r = c.online.review(day)
            if (r is ActionResult.Ok) c.journal.keepServerReview(r.value)
        }
    }

    override fun refresh() {
        super.refresh()
        load()
    }

    fun canEdit(online: Boolean) = OfflineRules.canWriteReview(stored, online)

    fun edit(change: (ReviewForm) -> ReviewForm) {
        if (!canEdit(online.value)) return
        form = change(form)
        unsaved = true
        pending?.cancel()
        pending = viewModelScope.launch {
            delay(SAVE_AFTER_MILLIS)
            save(form)
        }
    }

    fun markReviewed() {
        if (!canEdit(online.value)) return
        pending?.cancel()
        form = form.copy(reviewedAt = Instant.now().truncatedTo(ChronoUnit.MILLIS).toString())
        val f = form
        unsaved = true
        pending = viewModelScope.launch { save(f) }
    }

    private suspend fun save(f: ReviewForm) {
        // Nothing written for a day without a review: no empty review is made.
        unsaved = false
        if (stored == null && f.isEmpty) return
        try {
            // Once started, a save finishes even if the screen goes away meanwhile.
            withContext(NonCancellable) { c.journal.saveReview(date, f.toPut(c.journal.stamp()), online.value) }
        } catch (_: SaveRefused) {
            // Went offline on a synced review meanwhile: the screen turns read-only and the stored copy shows.
        }
    }

    fun dismiss(note: ReviewNoteEntity) = viewModelScope.launch { c.journal.dismissReviewNote(note) }

    override fun onCleared() {
        // Leaving with a change still waiting (the screen's scope is already cancelled): it is saved all the
        // same, outside it.
        if (unsaved) {
            unsaved = false
            val f = form
            val wasStored = stored != null
            val online = online.value
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                if (!wasStored && f.isEmpty) return@launch
                runCatching { c.journal.saveReview(date, f.toPut(c.journal.stamp()), online) }
            }
        }
    }

    companion object {
        const val SAVE_AFTER_MILLIS = 700L
    }
}

private enum class ReviewTab { Before, After, Trades }

@Composable
fun DailyReviewScreen(date: LocalDate, onBack: () -> Unit) {
    val vm = containerViewModel(key = "review-$date") { DailyReviewViewModel(it, date) }
    val shell = LocalShell.current
    val online by vm.online.collectAsStateWithLifecycle()
    val sync by vm.sync.collectAsStateWithLifecycle()
    val trades by vm.trades.collectAsStateWithLifecycle()
    val notes by vm.notes.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(ReviewTab.After.ordinal) }
    val canEdit = vm.canEdit(online)
    val form = vm.form
    val totals = remember(trades) { DayTotals.of(trades.map { it.body }) }

    Column(Modifier.fillMaxSize().background(JbColors.rail).imePadding()) {
        Box(Modifier.weight(1f)) {
            AppScreen(
                refreshing = sync.running && sync.firstSyncReceived == null,
                onRefresh = vm::refresh,
                header = {
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.clickable(role = Role.Button, onClick = onBack), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                            LucideIcon(JbIcons.chevronLeft, JbColors.text, 20.dp)
                            Text(stringResource(R.string.tab_calendar), style = text(15))
                        }
                        if (totals.trades > 0) {
                            val count = pluralStringResource(R.plurals.trades_count, totals.trades, totals.trades)
                            val line = if (totals.closed > 0) "${Format.r(totals.netR)} · $count" else count
                            val color = if (totals.closed > 0) resultColor(totals.netR.signum()) else JbColors.sub
                            Text(line, style = text(13, FontWeight.Medium, color), modifier = Modifier.testTag("review-status"))
                        }
                    }
                    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(Format.weekdayDate(date), style = text(26, FontWeight.Medium))
                        vm.stored?.let { if (it.sync != SyncState.Synced) NotSyncedMarker(failed = it.sync == SyncState.Failed) }
                    }
                },
            ) {
                if (!online && !canEdit) item { OfflineNote(readOnly = true) }
                notes.forEach { note -> item(key = "note-${note.id}") { ReviewNote(note, ReviewForm.of(vm.stored?.body)) { vm.dismiss(note) } } }
                item {
                    Segmented(
                        listOf(
                            ReviewTab.Before.ordinal to stringResource(R.string.review_before),
                            ReviewTab.After.ordinal to stringResource(R.string.review_after),
                            ReviewTab.Trades.ordinal to stringResource(R.string.review_trades),
                        ),
                        tab, { tab = it }, size = 14,
                    )
                }
                if (!vm.loaded) {
                    item { LoadingNote() }
                    return@AppScreen
                }
                when (ReviewTab.entries[tab]) {
                    ReviewTab.Before -> {
                        answer(ReviewText.Bias, R.string.review_bias, "review-bias", form, canEdit, vm::edit)
                        answer(ReviewText.News, R.string.review_news, "review-news", form, canEdit, vm::edit)
                        answer(ReviewText.Limits, R.string.review_limits, "review-limits", form, canEdit, vm::edit)
                    }
                    ReviewTab.After -> {
                        answer(ReviewText.WentWell, R.string.review_went_well, "review-well", form, canEdit, vm::edit)
                        answer(ReviewText.WentWrong, R.string.review_went_wrong, "review-wrong", form, canEdit, vm::edit)
                        answer(ReviewText.DoDifferently, R.string.review_do_differently, "review-differently", form, canEdit, vm::edit)
                        item { Felt(form, canEdit, vm::edit) }
                    }
                    ReviewTab.Trades -> item {
                        if (trades.isEmpty()) EmptyNote(stringResource(R.string.review_no_trades))
                        else ListPanel { trades.forEachIndexed { i, t -> TradeRow(t, first = i == 0) { shell.openTrade(t.id) } } }
                    }
                }
            }
        }
        // Foot p=[12,16,30,16]: Mark reviewed, black, radius 12.
        Column(Modifier.fillMaxWidth().background(JbColors.app)) {
            Divider()
            val reviewed = form.reviewedAt != null
            PrimaryButton(
                stringResource(if (reviewed) R.string.review_done else R.string.review_mark),
                onClick = vm::markReviewed,
                modifier = Modifier.navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp).testTag("review-mark"),
                icon = JbIcons.check,
                enabled = canEdit && !reviewed,
                textSize = 16,
            )
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.answer(
    field: ReviewText,
    label: Int,
    tag: String,
    form: ReviewForm,
    enabled: Boolean,
    onEdit: ((ReviewForm) -> ReviewForm) -> Unit,
) = item(key = field.name) {
    AnswerCard(stringResource(label), form.text(field), { v -> onEdit { it.withText(field, v) } }, enabled, tag)
}

/** A question card (`What went well?`): label 13/500 sub, the answer 15, black 1.5 border while writing. */
@Composable
private fun AnswerCard(label: String, value: String, onChange: (String) -> Unit, enabled: Boolean, tag: String) {
    val state = rememberSyncedTextFieldState(value, onChange)
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    BasicTextField(
        state = state,
        enabled = enabled,
        lineLimits = TextFieldLineLimits.MultiLine(),
        textStyle = text(15),
        cursorBrush = SolidColor(JbColors.text),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.testTag(tag),
        decorator = TextFieldDecorator { inner ->
            Column(
                Modifier.fillMaxWidth().background(JbColors.app, shape)
                    .border(if (focused) 1.5.dp else 1.dp, if (focused) JbColors.black else JbColors.border, shape)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(label, style = text(13, FontWeight.Medium, JbColors.sub))
                Box(Modifier.fillMaxWidth()) {
                    if (state.text.isEmpty()) Text(stringResource(R.string.review_placeholder), style = text(15, color = JbColors.dim))
                    inner()
                }
            }
        },
    )
}

/** `How you felt`: a 1–5 row of pips (8 high, radius 4, gap 4) per score. */
@Composable
private fun Felt(form: ReviewForm, enabled: Boolean, onEdit: ((ReviewForm) -> ReviewForm) -> Unit) {
    Panel(spacing = 10.dp) {
        Text(stringResource(R.string.review_felt), style = text(13, FontWeight.Medium, JbColors.sub))
        ReviewScore.entries.forEach { score ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(scoreLabel(score)), style = text(14), modifier = Modifier.width(72.dp))
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    val value = form.score(score) ?: 0
                    for (n in 1..5) {
                        Box(
                            Modifier.weight(1f).height(24.dp)
                                .clickable(enabled = enabled, role = Role.Button) { onEdit { it.withScore(score, n) } }
                                .testTag("score-${score.name.lowercase()}-$n"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(Modifier.fillMaxWidth().height(8.dp).background(if (n <= value) JbColors.black else JbColors.tint2, RoundedCornerShape(4.dp)))
                        }
                    }
                }
            }
        }
    }
}

private fun scoreLabel(score: ReviewScore) = when (score) {
    ReviewScore.Sleep -> R.string.review_sleep
    ReviewScore.Focus -> R.string.review_focus
    ReviewScore.Patience -> R.string.review_patience
}

private fun textLabel(field: ReviewText) = when (field) {
    ReviewText.Bias -> R.string.review_bias
    ReviewText.News -> R.string.review_news
    ReviewText.Limits -> R.string.review_limits
    ReviewText.WentWell -> R.string.review_went_well
    ReviewText.WentWrong -> R.string.review_went_wrong
    ReviewText.DoDifferently -> R.string.review_do_differently
}

/** The phone's review kept after the server's won a 409 (PLAN.md §9), as trade detail shows a trade's. */
@Composable
private fun ReviewNote(note: ReviewNoteEntity, current: ReviewForm, onDismiss: () -> Unit) {
    val mine = runCatching { ReviewForm.of(JbJson.decodeFromString(PutDailyReviewDto.serializer(), note.local)) }.getOrNull()
    Column(
        Modifier.fillMaxWidth().background(JbColors.warnBg, RoundedCornerShape(12.dp)).border(1.dp, JbColors.border, RoundedCornerShape(12.dp)).padding(12.dp).testTag("review-note"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LucideIcon(JbIcons.circleAlert, JbColors.warnInk, 18.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(stringResource(R.string.conflict_title), style = text(14, FontWeight.Medium, JbColors.warnInk))
                Text(stringResource(R.string.conflict_body), style = text(13))
                if (mine != null) {
                    val diff = ReviewForm.differences(mine, current)
                    diff.text.forEach { (field, value) ->
                        Text(stringResource(R.string.review_note_line, stringResource(textLabel(field)), value.ifBlank { "—" }), style = text(12, color = JbColors.sub))
                    }
                    diff.scores.forEach { (score, value) ->
                        Text(stringResource(R.string.review_note_line, stringResource(scoreLabel(score)), value?.toString() ?: "—"), style = text(12, color = JbColors.sub))
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { SmallButton(stringResource(R.string.dismiss), onDismiss) }
    }
}
