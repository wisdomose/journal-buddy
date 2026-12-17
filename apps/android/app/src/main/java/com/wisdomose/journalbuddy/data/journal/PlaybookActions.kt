package com.wisdomose.journalbuddy.data.journal

import com.wisdomose.journalbuddy.api.models.CreateRuleDto
import com.wisdomose.journalbuddy.api.models.CreateSetupDto
import com.wisdomose.journalbuddy.api.models.CreateVariantDto
import com.wisdomose.journalbuddy.api.models.DeleteOutcomeDto
import com.wisdomose.journalbuddy.api.models.ReorderRulesDto
import com.wisdomose.journalbuddy.api.models.RuleChangeInput
import com.wisdomose.journalbuddy.api.models.SetupDto
import com.wisdomose.journalbuddy.api.models.UpdateRuleDto
import com.wisdomose.journalbuddy.api.models.UpdateVariantDto
import com.wisdomose.journalbuddy.data.api.Http
import com.wisdomose.journalbuddy.data.db.JournalDao
import com.wisdomose.journalbuddy.data.db.SetupEntity
import com.wisdomose.journalbuddy.data.sync.Syncer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Setups, their rules, variants and limits: online only (PLAN.md §9). The Playbook reads the setups Room
 * holds (the same rows Log trade picks from), so after each change the setup is read back into Room at once,
 * then a sync brings what else it moved (trades re-judged against new limits, their breaks).
 */
class PlaybookActions(private val http: Http, private val dao: JournalDao, private val syncer: Syncer) {
    private val api get() = http.playbook
    private val patches get() = http.playbookPatches

    suspend fun createSetup(name: String, riskMode: String, riskValue: String): ActionResult<String> =
        apiCall {
            api.setupsCreate(
                CreateSetupDto(name = name.trim(), riskMode = CreateSetupDto.RiskMode.entries.first { it.value == riskMode }, riskValue = riskValue),
            )
        }.stored { it }.then { it.id }

    suspend fun renameSetup(setup: SetupDto, name: String): ActionResult<Unit> =
        apiCall { patches.updateSetup(setup.id, JsonObject(mapOf("name" to JsonPrimitive(name.trim()))), setup.version.toString()) }.stored { it }.then { }

    suspend fun restoreSetup(setup: SetupDto): ActionResult<Unit> =
        apiCall { patches.updateSetup(setup.id, JsonObject(mapOf("archived" to JsonPrimitive(false))), setup.version.toString()) }.stored { it }.then { }

    /** A setup's limit; [body] from `Limits.body`, so a null clears an optional one. */
    suspend fun setSetupLimit(setup: SetupDto, body: JsonObject): ActionResult<Unit> =
        apiCall { patches.updateSetup(setup.id, body, setup.version.toString()) }.stored { it }.then { }

    /** Deleted, or archived when trades refer to it (`DELETE /setups/{id}`). */
    suspend fun deleteSetup(setup: SetupDto): ActionResult<DeleteOutcomeDto.Outcome> {
        val r = apiCall { api.setupsDelete(setup.id, setup.version.toString()) }
        if (r is ActionResult.Ok) {
            if (r.value.outcome == DeleteOutcomeDto.Outcome.deleted) dao.deleteSetups(listOf(setup.id)) else reread(setup.id)
            syncer.syncNow()
        }
        return r.then { it.outcome }
    }

    suspend fun addRule(setupId: String, skip: Boolean, text: String): ActionResult<Unit> =
        apiCall { api.setupsAddRule(setupId, CreateRuleDto(kind = if (skip) CreateRuleDto.Kind.skip else CreateRuleDto.Kind.entry, text = text.trim())) }
            .refreshed(setupId).then { }

    suspend fun editRule(setupId: String, ruleId: String, version: Long, text: String): ActionResult<Unit> =
        apiCall { api.setupsUpdateRule(setupId, ruleId, UpdateRuleDto(text = text.trim()), version.toString()) }.refreshed(setupId).then { }

    /** Deleted, or archived when trades were checked against it. */
    suspend fun removeRule(setupId: String, ruleId: String): ActionResult<DeleteOutcomeDto.Outcome> =
        apiCall { api.setupsDeleteRule(setupId, ruleId) }.refreshed(setupId).let { r -> r.then { it.outcome } }

    suspend fun reorderRules(setupId: String, ruleIds: List<String>): ActionResult<Unit> =
        apiCall { api.setupsReorderRules(setupId, ReorderRulesDto(ruleIds)) }.refreshed(setupId).then { }

    /** A testing variant started from [parentId]'s changes and limits; answers its id. */
    suspend fun createVariant(setupId: String, name: String, parentId: String, decideAfter: Long): ActionResult<String> =
        apiCall { api.setupVariantsCreate(setupId, CreateVariantDto(name = name.trim(), parentVariantId = parentId, decideAfterTrades = decideAfter)) }
            .refreshed(setupId).then { it.id }

    suspend fun updateVariant(setupId: String, variantId: String, version: Long, body: UpdateVariantDto): ActionResult<Unit> =
        apiCall { api.variantsUpdate(variantId, body, version.toString()) }.refreshed(setupId).then { }

    suspend fun setRuleChanges(setupId: String, variantId: String, version: Long, changes: List<RuleChangeInput>): ActionResult<Unit> =
        updateVariant(setupId, variantId, version, UpdateVariantDto(ruleChanges = changes))

    /** A variant's own limit; [body] from `Limits.body`, a null handing it back to the setup's. */
    suspend fun setVariantLimit(setupId: String, variantId: String, version: Long, body: JsonObject): ActionResult<Unit> =
        apiCall { patches.updateVariant(variantId, body, version.toString()) }.refreshed(setupId).then { }

    suspend fun promote(setupId: String, variantId: String): ActionResult<Unit> =
        apiCall { api.variantsPromote(variantId) }.refreshed(setupId).then { }

    /** Deleted, or retired when trades refer to it. */
    suspend fun deleteVariant(setupId: String, variantId: String): ActionResult<DeleteOutcomeDto.Outcome> =
        apiCall { api.variantsDelete(variantId) }.refreshed(setupId).let { r -> r.then { it.outcome } }

    private suspend fun store(setup: SetupDto) = dao.upsertSetups(listOf(SetupEntity(setup.id, setup.name, setup.archived, setup)))

    private suspend fun reread(setupId: String) {
        val r = apiCall { api.setupsGet(setupId) }
        if (r is ActionResult.Ok) store(r.value)
    }

    /** The answer is the setup itself: into Room, then a sync. */
    private suspend fun <T> ActionResult<T>.stored(setup: (T) -> SetupDto): ActionResult<T> = also {
        if (it is ActionResult.Ok) {
            store(setup(it.value))
            syncer.syncNow()
        }
    }

    /** The answer is part of the setup (a rule, a variant): the setup is read again, then a sync. */
    private suspend fun <T> ActionResult<T>.refreshed(setupId: String): ActionResult<T> = also {
        if (it is ActionResult.Ok) {
            reread(setupId)
            syncer.syncNow()
        }
    }
}
