package com.wisdomose.journalbuddy.ui.playbook

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import com.wisdomose.journalbuddy.AppContainer
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.api.models.DeleteOutcomeDto
import com.wisdomose.journalbuddy.api.models.RuleDto
import com.wisdomose.journalbuddy.api.models.SetupDto
import com.wisdomose.journalbuddy.api.models.UpdateVariantDto
import com.wisdomose.journalbuddy.api.models.VariantDto
import com.wisdomose.journalbuddy.ui.accounts.OnlineFormViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** `Mobile — Playbook`: every setup Room holds (synced down like the rest of the journal), and new ones. */
class PlaybookViewModel(c: AppContainer) : OnlineFormViewModel(c) {
    val setups: StateFlow<List<SetupDto>?> = dao.setups().map { rows -> rows.map { it.body } }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun create(name: String, kind: RiskKind, value: String, onDone: (String) -> Unit) = run({ c.playbook.createSetup(name, kind.api, value) }, onDone)
}

/** The setup looked up in Room: [setup] null once it is gone (deleted here or elsewhere). */
data class Found(val setup: SetupDto?)

/**
 * A setup, its rules, variants and limits (the Setup and Variant screens). Reads come from Room, so they
 * show offline; every change needs a connection and is read back into Room when the server answers.
 */
class SetupViewModel(c: AppContainer, private val setupId: String) : OnlineFormViewModel(c) {
    val setup: StateFlow<Found?> = dao.setups().map { rows -> Found(rows.firstOrNull { it.id == setupId }?.body) }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** The currency fixed amounts are shown in, when every account shares one. */
    val currency: StateFlow<String?> = dao.accounts().map { rows -> Limits.sharedCurrency(rows.map { it.body }) }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** A short note after a change that came out differently from what was asked (archived, retired). */
    var notice by mutableStateOf<Int?>(null)

    private fun act(action: suspend () -> com.wisdomose.journalbuddy.data.journal.ActionResult<*>, onDone: () -> Unit = {}) {
        notice = null
        run(action) { onDone() }
    }

    fun rename(setup: SetupDto, name: String, onDone: () -> Unit) = act({ c.playbook.renameSetup(setup, name) }, onDone)

    fun restore(setup: SetupDto) = act({ c.playbook.restoreSetup(setup) })

    /** Deleted: it leaves Room, and the screen closes. Trades use it, so it was archived: a note, and the screen stays. */
    fun delete(setup: SetupDto, onDone: () -> Unit) {
        notice = null
        run({ c.playbook.deleteSetup(setup) }) { outcome ->
            onDone()
            if (outcome == DeleteOutcomeDto.Outcome.archived) notice = R.string.setup_archived_note
        }
    }

    fun setLimit(setup: SetupDto, variant: VariantDto?, field: LimitField, value: LimitValue?, onDone: () -> Unit) {
        val body = Limits.body(field, value)
        act({ if (variant == null) c.playbook.setSetupLimit(setup, body) else c.playbook.setVariantLimit(setup.id, variant.id, variant.version, body) }, onDone)
    }

    fun addRule(skip: Boolean, text: String, onDone: () -> Unit) = act({ c.playbook.addRule(setupId, skip, text) }, onDone)

    fun editRule(rule: RuleDto, text: String, onDone: () -> Unit) = act({ c.playbook.editRule(setupId, rule.id, rule.version, text) }, onDone)

    fun removeRule(rule: RuleDto, onDone: () -> Unit) {
        notice = null
        run({ c.playbook.removeRule(setupId, rule.id) }) { outcome ->
            onDone()
            if (outcome == DeleteOutcomeDto.Outcome.archived) notice = R.string.rule_archived_note
        }
    }

    fun move(setup: SetupDto, rule: RuleDto, up: Boolean) {
        val ids = moveRule(setup.rules, rule.id, up) ?: return
        act({ c.playbook.reorderRules(setupId, ids) })
    }

    fun createVariant(name: String, parentId: String, decideAfter: Long, onDone: (String) -> Unit) {
        notice = null
        run({ c.playbook.createVariant(setupId, name, parentId, decideAfter) }, onDone)
    }

    fun editVariant(v: VariantDto, name: String, decideAfter: Long, onDone: () -> Unit) =
        act({ c.playbook.updateVariant(setupId, v.id, v.version, UpdateVariantDto(name = name.trim(), decideAfterTrades = decideAfter)) }, onDone)

    fun setRetired(v: VariantDto, retired: Boolean) =
        act({ c.playbook.updateVariant(setupId, v.id, v.version, UpdateVariantDto(status = if (retired) UpdateVariantDto.Status.retired else UpdateVariantDto.Status.testing)) })

    fun promote(v: VariantDto) = act({ c.playbook.promote(setupId, v.id) })

    /** Deleted: it leaves the setup, and the screen closes. Trades use it, so it was retired: a note. */
    fun deleteVariant(v: VariantDto, onDone: () -> Unit) {
        notice = null
        run({ c.playbook.deleteVariant(setupId, v.id) }) { outcome ->
            onDone()
            if (outcome == DeleteOutcomeDto.Outcome.archived) notice = R.string.variant_retired_note
        }
    }

    fun setChanges(v: VariantDto, drafts: List<ChangeDraft>, onDone: () -> Unit) =
        act({ c.playbook.setRuleChanges(setupId, v.id, v.version, RuleChanges.inputs(drafts)) }, onDone)
}
