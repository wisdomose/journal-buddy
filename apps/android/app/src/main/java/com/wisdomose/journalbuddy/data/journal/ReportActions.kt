package com.wisdomose.journalbuddy.data.journal

import com.wisdomose.journalbuddy.api.models.CreateReportDto
import com.wisdomose.journalbuddy.api.models.ReportDetailDto
import com.wisdomose.journalbuddy.api.models.ReportDto
import com.wisdomose.journalbuddy.api.models.ReportIncludeDto
import com.wisdomose.journalbuddy.data.api.Http
import com.wisdomose.journalbuddy.data.api.JbJson
import com.wisdomose.journalbuddy.data.db.JournalDao
import com.wisdomose.journalbuddy.data.db.Meta
import com.wisdomose.journalbuddy.data.db.MetaEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import java.io.File

/**
 * Reports (PLAN.md §7): online only, like Compare (§9). The list and each report opened are kept in the
 * `meta` table, so what was last seen still shows, and prints, offline. The CSV is the server's, read now.
 */
class ReportActions(private val http: Http, private val dao: JournalDao, private val exportDir: File) {
    private companion object {
        const val LIST = "${Meta.REPORTS}.list"
        /** More pages than anyone's reports fill: twelve monthly ones a year. */
        const val MAX_PAGES = 10
        const val PAGE = 100L
    }

    private val api get() = http.reports
    private fun key(id: String) = "${Meta.REPORTS}.$id"

    /** Every saved report, latest period first. */
    suspend fun list(): ActionResult<List<ReportDto>> {
        val all = mutableListOf<ReportDto>()
        var cursor: String? = null
        repeat(MAX_PAGES) {
            val page = when (val r = apiCall { api.reportsList(limit = PAGE, cursor = cursor) }) {
                is ActionResult.Ok -> r.value
                ActionResult.Offline -> return ActionResult.Offline
                is ActionResult.Failed -> return r
            }
            all += page.items
            cursor = page.nextCursor ?: return done(all)
        }
        return done(all)
    }

    private suspend fun done(all: List<ReportDto>): ActionResult<List<ReportDto>> {
        dao.putMeta(MetaEntity(LIST, JbJson.encodeToString(ListSerializer(ReportDto.serializer()), all)))
        return ActionResult.Ok(all)
    }

    suspend fun cachedList(): List<ReportDto>? =
        dao.meta(LIST)?.let { runCatching { JbJson.decodeFromString(ListSerializer(ReportDto.serializer()), it) }.getOrNull() }

    suspend fun get(id: String): ActionResult<ReportDetailDto> {
        val r = apiCall { api.reportsGet(id) }
        when {
            r is ActionResult.Ok -> keep(r.value)
            r is ActionResult.Failed && r.status == 404 -> forget(id)
        }
        return r
    }

    suspend fun cached(id: String): ReportDetailDto? =
        dao.meta(key(id))?.let { runCatching { JbJson.decodeFromString(ReportDetailDto.serializer(), it) }.getOrNull() }

    suspend fun create(name: String, periodStart: String, periodEnd: String, accountIds: List<String>, include: ReportIncludeDto): ActionResult<ReportDetailDto> =
        apiCall {
            api.reportsCreate(CreateReportDto(name = name.trim(), periodStart = periodStart, periodEnd = periodEnd, accountIds = accountIds, include = include))
        }.also { if (it is ActionResult.Ok) keep(it.value) }

    suspend fun delete(id: String): ActionResult<Unit> {
        val r = apiCall { api.reportsDelete(id) }
        // Gone on the server already is as good as deleted.
        val done = if (r is ActionResult.Failed && r.status == 404) ActionResult.Ok(Unit) else r
        if (done is ActionResult.Ok) forget(id)
        return done.then { }
    }

    /** `GET /reports/{id}/export.csv` into a file under the export folder, named [fileName]. */
    suspend fun csv(id: String, fileName: String): ActionResult<File> = when (val r = apiCall { api.reportsCsv(id) }) {
        is ActionResult.Ok -> withContext(Dispatchers.IO) {
            exportDir.mkdirs()
            val file = File(exportDir, fileName)
            r.value.use { body -> file.outputStream().use { out -> body.byteStream().copyTo(out) } }
            ActionResult.Ok(file)
        }
        ActionResult.Offline -> ActionResult.Offline
        is ActionResult.Failed -> r
    }

    private suspend fun keep(report: ReportDetailDto) {
        dao.putMeta(MetaEntity(key(report.id), JbJson.encodeToString(ReportDetailDto.serializer(), report)))
    }

    private suspend fun forget(id: String) {
        dao.deleteMeta(key(id))
        cachedList()?.let { list -> dao.putMeta(MetaEntity(LIST, JbJson.encodeToString(ListSerializer(ReportDto.serializer()), list.filter { it.id != id }))) }
    }
}
