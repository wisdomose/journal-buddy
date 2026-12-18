package com.wisdomose.journalbuddy.data.journal

import com.wisdomose.journalbuddy.api.models.CreateFolderDto
import com.wisdomose.journalbuddy.api.models.FolderDto
import com.wisdomose.journalbuddy.api.models.ReorderFoldersDto
import com.wisdomose.journalbuddy.api.models.SearchDto
import com.wisdomose.journalbuddy.api.models.TradeFilterDto
import com.wisdomose.journalbuddy.api.models.UpdateFolderDto
import com.wisdomose.journalbuddy.data.api.Http
import com.wisdomose.journalbuddy.data.api.JbJson
import com.wisdomose.journalbuddy.data.db.FolderEntity
import com.wisdomose.journalbuddy.data.db.JournalDao
import com.wisdomose.journalbuddy.data.db.Meta
import com.wisdomose.journalbuddy.data.db.MetaEntity
import com.wisdomose.journalbuddy.data.sync.Syncer

/**
 * Folders and Search: online only (PLAN.md §9). Folders are synced down like the rest of the journal, so each
 * answer goes into Room at once and More and the folder screen show it; a sync follows. The last search answer
 * is kept so it still shows offline.
 */
class FolderActions(private val http: Http, private val dao: JournalDao, private val syncer: Syncer) {
    private val api get() = http.folders

    /** Answers the new folder's id. */
    suspend fun create(name: String, filter: TradeFilterDto): ActionResult<String> =
        apiCall { api.foldersCreate(CreateFolderDto(name = name.trim(), filter = filter)) }.stored().then { it.id }

    /** The whole filter is replaced: a field left out is cleared. */
    suspend fun update(folder: FolderDto, name: String, filter: TradeFilterDto): ActionResult<Unit> =
        apiCall { api.foldersUpdate(folder.id, UpdateFolderDto(name = name.trim(), filter = filter), folder.version.toString()) }.stored().then { }

    suspend fun delete(id: String): ActionResult<Unit> {
        val r = apiCall { api.foldersDelete(id) }
        // Gone on the server already is as good as deleted.
        val done = if (r is ActionResult.Failed && r.status == 404) ActionResult.Ok(Unit) else r
        if (done is ActionResult.Ok) {
            dao.deleteFolders(listOf(id))
            syncer.syncNow()
        }
        return done
    }

    /** [ids] is every folder, in the new order. */
    suspend fun reorder(ids: List<String>): ActionResult<Unit> {
        val r = apiCall { api.foldersReorder(ReorderFoldersDto(ids)) }
        if (r is ActionResult.Ok) {
            dao.upsertFolders(r.value.map { FolderEntity(it.id, it.position, it) })
            syncer.syncNow()
        }
        return r.then { }
    }

    /** `GET /search`; the answer is kept as the last search. */
    suspend fun search(q: String): ActionResult<SearchDto> =
        apiCall { http.search.searchSearch(q = q, limit = 20L) }
            .also { if (it is ActionResult.Ok) dao.putMeta(MetaEntity(Meta.SEARCH, JbJson.encodeToString(SearchDto.serializer(), it.value))) }

    suspend fun lastSearch(): SearchDto? =
        dao.meta(Meta.SEARCH)?.let { runCatching { JbJson.decodeFromString(SearchDto.serializer(), it) }.getOrNull() }

    private suspend fun ActionResult<FolderDto>.stored(): ActionResult<FolderDto> = also {
        if (it is ActionResult.Ok) {
            dao.upsertFolders(listOf(FolderEntity(it.value.id, it.value.position, it.value)))
            syncer.syncNow()
        }
    }
}
