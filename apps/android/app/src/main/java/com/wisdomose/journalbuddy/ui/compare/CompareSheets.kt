package com.wisdomose.journalbuddy.ui.compare

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.api.models.ComparisonDto
import com.wisdomose.journalbuddy.api.models.SetupDto
import com.wisdomose.journalbuddy.ui.components.Banner
import com.wisdomose.journalbuddy.ui.components.BannerKind
import com.wisdomose.journalbuddy.ui.components.Divider
import com.wisdomose.journalbuddy.ui.components.EmptyNote
import com.wisdomose.journalbuddy.ui.components.InputField
import com.wisdomose.journalbuddy.ui.components.JbIcons
import com.wisdomose.journalbuddy.ui.components.JbSheet
import com.wisdomose.journalbuddy.ui.components.LucideIcon
import com.wisdomose.journalbuddy.ui.components.PrimaryButton
import com.wisdomose.journalbuddy.ui.components.SectionLabel
import com.wisdomose.journalbuddy.ui.components.text
import com.wisdomose.journalbuddy.ui.theme.JbColors

/**
 * `Sheet — Add to compare`: "Clear", "Pick 2 to 4", a group per setup with variants ("All variants", then
 * "A · Base"…), the rest under "Other setups", and "Compare N". A picked line shows its colour.
 */
@Composable
fun AddToCompareSheet(setups: List<SetupDto>, current: List<ComparePick>, first: String?, onApply: (List<ComparePick>) -> Unit, onDismiss: () -> Unit) {
    var draft by remember { mutableStateOf(current) }
    val (groups, single) = remember(setups, first) { pickGroups(setups, first) }
    JbSheet(
        stringResource(R.string.compare_title), onDismiss,
        headerAction = {
            Text(
                stringResource(R.string.compare_clear), style = text(14, FontWeight.Medium, JbColors.sub),
                modifier = Modifier.clickable(role = Role.Button) { draft = emptyList() }.testTag("compare-clear"),
            )
        },
    ) {
        Text(stringResource(R.string.compare_pick_hint), style = text(13, color = JbColors.sub))
        if (groups.isEmpty() && single.isEmpty()) EmptyNote(stringResource(R.string.setup_none_yet))
        val row = @Composable { pick: ComparePick, label: String, tag: String, firstRow: Boolean ->
            PickRow(label, draft.indexOf(pick), enabled = pick in draft || draft.size < MAX_PICKS, first = firstRow, tag = tag) { draft = toggle(draft, pick) }
        }
        groups.forEach { g ->
            SectionLabel(g.setup.name, indent = 0.dp)
            Column(Modifier.fillMaxWidth()) {
                row(ComparePick(g.setup.id), stringResource(R.string.compare_all_variants), "pick-${g.setup.name}", true)
                g.variants.forEach { v -> row(ComparePick(g.setup.id, v.id), "${v.key} · ${v.name}", "pick-${g.setup.name}-${v.key}", false) }
            }
        }
        if (single.isNotEmpty()) {
            SectionLabel(stringResource(if (groups.isEmpty()) R.string.compare_setups_label else R.string.compare_other_setups), indent = 0.dp)
            Column(Modifier.fillMaxWidth()) {
                single.forEachIndexed { i, s -> row(ComparePick(s.id), s.name, "pick-${s.name}", i == 0) }
            }
        }
        PrimaryButton(
            stringResource(R.string.compare_go, draft.size), onClick = { onApply(draft) },
            enabled = draft.size in MIN_PICKS..MAX_PICKS, modifier = Modifier.testTag("compare-go"),
        )
    }
}

/** A line of the sheet (p=[10,4]): a 22 box, black with a check when picked; the name; the line's colour once picked. */
@Composable
private fun PickRow(label: String, index: Int, enabled: Boolean, first: Boolean, tag: String, onClick: () -> Unit) {
    val on = index >= 0
    if (!first) Divider()
    Row(
        Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.4f).clickable(enabled = enabled, role = Role.Checkbox, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 10.dp).testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val shape = RoundedCornerShape(6.dp)
        Box(
            Modifier.size(22.dp).background(if (on) JbColors.black else JbColors.app, shape).border(1.5.dp, if (on) JbColors.black else JbColors.border, shape),
            contentAlignment = Alignment.Center,
        ) { if (on) LucideIcon(JbIcons.check, JbColors.onBlack, 14.dp) }
        Text(label, style = text(14, if (on) FontWeight.Medium else FontWeight.Normal), modifier = Modifier.weight(1f))
        if (on) Swatch(index, 14.dp)
    }
}

/** Saved views: saving the picks under a name (online), and the saved ones to open or delete. */
@Composable
fun SavedSheet(vm: CompareViewModel, period: String, onOpen: (ComparisonDto) -> Unit, onDismiss: () -> Unit) {
    val online by vm.online.collectAsStateWithLifecycle()
    var name by remember { mutableStateOf("") }
    JbSheet(stringResource(R.string.compare_saved), onDismiss) {
        vm.problem?.let { Banner(BannerKind.Error, JbIcons.circleAlert, stringResource(it)) }
        if (vm.picks.size >= MIN_PICKS) {
            InputField(name, { name = it }, label = stringResource(R.string.compare_save_name), placeholder = period, tag = "compare-save-name")
            PrimaryButton(
                stringResource(R.string.compare_save), onClick = { vm.save(name) { name = "" } },
                enabled = online && name.isNotBlank(), busy = vm.busy, modifier = Modifier.testTag("compare-save"),
            )
        }
        val saved = vm.saved
        if (saved.isNullOrEmpty()) {
            Text(stringResource(R.string.compare_none_saved), style = text(13, color = JbColors.dim))
            return@JbSheet
        }
        val today = vm.today()
        Column(Modifier.fillMaxWidth()) {
            saved.forEachIndexed { i, view ->
                if (i > 0) Divider()
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button) { onOpen(view) }.padding(horizontal = 4.dp, vertical = 11.dp).testTag("saved-${view.name}"),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(view.name, style = text(14))
                        Text(savedSub(view, today), style = text(12, color = JbColors.dim))
                    }
                    LucideIcon(
                        JbIcons.trash2, JbColors.sub, 18.dp, stringResource(R.string.compare_delete_saved),
                        Modifier.alpha(if (online && !vm.busy) 1f else 0.4f).clickable(enabled = online && !vm.busy, role = Role.Button) { vm.delete(view) },
                    )
                }
            }
        }
    }
}

/** "Last 90 days · 3": the view's period and how many items. */
@Composable
private fun savedSub(view: ComparisonDto, today: java.time.LocalDate): String =
    stringResource(R.string.dot_join, periodLabel(savedRange(view, today)), view.items.size.toString())
