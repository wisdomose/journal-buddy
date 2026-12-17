package com.wisdomose.journalbuddy.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.wisdomose.journalbuddy.api.models.AccountDto
import com.wisdomose.journalbuddy.api.models.DailyReviewDto
import com.wisdomose.journalbuddy.api.models.FolderDto
import com.wisdomose.journalbuddy.api.models.InstrumentDto
import com.wisdomose.journalbuddy.api.models.SettingsDto
import com.wisdomose.journalbuddy.api.models.SetupDto
import com.wisdomose.journalbuddy.api.models.TagDto
import com.wisdomose.journalbuddy.api.models.TradeDto
import com.wisdomose.journalbuddy.api.models.TransactionDto

/*
 * The phone's copy of the journal (PLAN.md §9). Each row keeps the server's object whole in `body`, in
 * the shape its endpoint and GET /sync send it (a trade with its exits, checklist, tags, breaks and
 * events; a setup with its rules, variants, effective rules and limits), plus the columns the app
 * sorts, filters and joins on. The server's copy is final: a sync page replaces `body` as it comes.
 *
 * What only the phone knows sits beside it: whether a row has changes waiting in the outbox
 * ([SyncState]), whether it was made on the phone and has never reached the server ([TradeEntity.localOnly]),
 * and a screenshot's file on the phone and upload progress.
 */

/** Where a row stands against the server. */
enum class SyncState {
    /** As the server last sent it. */
    Synced,
    /** Changed on the phone; the outbox has a write for it. */
    Pending,
    /** The server refused the write for good (a 4xx other than a conflict); kept, marked not synced. */
    Failed,
}

@Entity(
    tableName = "trades",
    indices = [Index("accountId"), Index("openedAtMillis"), Index("tradingDay"), Index("setupId")],
)
data class TradeEntity(
    @PrimaryKey val id: String,
    val accountId: String,
    val instrumentId: String,
    val setupId: String?,
    val variantId: String?,
    val openedAtMillis: Long,
    val tradingDay: String,
    val status: String,
    val result: String?,
    val session: String?,
    val ruleBroken: Boolean,
    val version: Long,
    val body: TradeDto,
    val sync: SyncState,
    /** Made on the phone and not yet accepted by the server: the only kind editable offline (§9). */
    val localOnly: Boolean,
)

/**
 * Upload progress of a screenshot picked on the phone: copied ([Local]), its bytes sent ([Uploaded]),
 * confirmed by the server ([Ready]; every screenshot from the server is). [Failed] when the server
 * refused it for good (too many, over the quota, not a real image); the file stays on the phone.
 */
enum class UploadState { Local, Uploaded, Ready, Failed }

@Entity(tableName = "screenshots", indices = [Index("tradeId")])
data class ScreenshotEntity(
    @PrimaryKey val id: String,
    val tradeId: String,
    val position: Int,
    val timeframeLabel: String?,
    val contentType: String,
    val bytes: Long,
    val width: Long?,
    val height: Long?,
    /** The copy in the app's own storage, for screenshots added on this phone. */
    val localPath: String?,
    /** A short-lived read URL from the server; Coil caches the image under the screenshot's id. */
    val remoteUrl: String?,
    val upload: UploadState,
    val version: Long,
    /** Removed on the phone; the outbox deletes it on the server. */
    val removed: Boolean = false,
    /** The label or position changed on the phone after it was uploaded. */
    val dirty: Boolean = false,
)

@Entity(tableName = "accounts")
data class AccountEntity(
    @PrimaryKey val id: String,
    val name: String,
    val archived: Boolean,
    val createdAt: String,
    val body: AccountDto,
)

@Entity(tableName = "transactions", indices = [Index("accountId")])
data class TransactionEntity(
    @PrimaryKey val id: String,
    val accountId: String,
    val at: String,
    val body: TransactionDto,
)

@Entity(tableName = "instruments", indices = [Index("symbol")])
data class InstrumentEntity(
    @PrimaryKey val id: String,
    val symbol: String,
    val body: InstrumentDto,
)

/** Rows from GET /fx-rates, for the offline preview's rate selection (calc/FxRates.kt). */
@Entity(tableName = "fx_rates", primaryKeys = ["date", "base", "quote"])
data class FxRateEntity(val date: String, val base: String, val quote: String, val rate: String)

@Entity(tableName = "setups")
data class SetupEntity(
    @PrimaryKey val id: String,
    val name: String,
    val archived: Boolean,
    val body: SetupDto,
)

@Entity(tableName = "tags")
data class TagEntity(
    @PrimaryKey val id: String,
    val kind: String,
    val position: Long,
    val body: TagDto,
)

@Entity(tableName = "folders")
data class FolderEntity(
    @PrimaryKey val id: String,
    val position: Long,
    val body: FolderDto,
)

@Entity(tableName = "settings")
data class SettingsEntity(
    @PrimaryKey val id: Int = 1,
    val body: SettingsDto,
)

@Entity(tableName = "reviews")
data class ReviewEntity(
    @PrimaryKey val date: String,
    val body: DailyReviewDto,
    val sync: SyncState,
    val localOnly: Boolean,
)

/** Small named values: the sync cursor, the signed-in user's id, cached screen data. */
@Entity(tableName = "meta")
data class MetaEntity(@PrimaryKey val key: String, val value: String)

/** What a queued write does. Stored by name, so names never change. */
enum class WriteKind { TradePut, TradeDelete, ScreenshotRemove, ReviewPut }

/** pending → sent (on its way) → removed once confirmed; failed when the server refused it for good. */
enum class WriteState { Pending, Sent, Failed }

/**
 * The outbox (PLAN.md §9): every change made on the phone, in order. A trade's write carries the whole
 * trade as PUT /trades/{id} takes it, the version it was made against ([baseVersion], sent as
 * If-Match; null for a trade the server has never had) and its replay key (clientUpdatedAt, in the
 * payload). A newer change to the same trade replaces a write that hasn't been sent.
 */
@Entity(tableName = "outbox", indices = [Index("entityId")])
data class OutboxEntity(
    @PrimaryKey(autoGenerate = true) val seq: Long = 0,
    val kind: WriteKind,
    val entityId: String,
    /** The trade or screenshot it belongs to, for screenshot writes. */
    val parentId: String? = null,
    val payload: String,
    val baseVersion: Long?,
    val state: WriteState = WriteState.Pending,
    val attempts: Int = 0,
    val lastError: String? = null,
    val createdAtMillis: Long,
)

/**
 * The phone's version of a trade the server had changed meanwhile (§9: the server's copy wins, the
 * offline version is kept as a dismissible note). [local] is the PUT body that was refused.
 */
@Entity(tableName = "conflict_notes", indices = [Index("tradeId")])
data class ConflictNoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val tradeId: String,
    val createdAtMillis: Long,
    val local: String,
)

/**
 * The same for a day's review (§9): the server's review won a 409 or refused the phone's, and the
 * phone's version is kept here. [local] is the PUT /reviews/{date} body.
 */
@Entity(tableName = "review_notes", indices = [Index("date")])
data class ReviewNoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val date: String,
    val createdAtMillis: Long,
    val local: String,
)
