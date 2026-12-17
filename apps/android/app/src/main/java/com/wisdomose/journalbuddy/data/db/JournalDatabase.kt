package com.wisdomose.journalbuddy.data.db

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Upsert
import com.wisdomose.journalbuddy.api.models.AccountDto
import com.wisdomose.journalbuddy.api.models.DailyReviewDto
import com.wisdomose.journalbuddy.api.models.FolderDto
import com.wisdomose.journalbuddy.api.models.InstrumentDto
import com.wisdomose.journalbuddy.api.models.SettingsDto
import com.wisdomose.journalbuddy.api.models.SetupDto
import com.wisdomose.journalbuddy.api.models.TagDto
import com.wisdomose.journalbuddy.api.models.TradeDto
import com.wisdomose.journalbuddy.api.models.TransactionDto
import com.wisdomose.journalbuddy.data.api.JbJson
import kotlinx.coroutines.flow.Flow

/** The server objects are stored as the JSON their endpoints send, through the generated serializers. */
class Converters {
    @TypeConverter fun tradeTo(v: TradeDto): String = JbJson.encodeToString(TradeDto.serializer(), v)
    @TypeConverter fun tradeFrom(v: String): TradeDto = JbJson.decodeFromString(TradeDto.serializer(), v)
    @TypeConverter fun accountTo(v: AccountDto): String = JbJson.encodeToString(AccountDto.serializer(), v)
    @TypeConverter fun accountFrom(v: String): AccountDto = JbJson.decodeFromString(AccountDto.serializer(), v)
    @TypeConverter fun transactionTo(v: TransactionDto): String = JbJson.encodeToString(TransactionDto.serializer(), v)
    @TypeConverter fun transactionFrom(v: String): TransactionDto = JbJson.decodeFromString(TransactionDto.serializer(), v)
    @TypeConverter fun instrumentTo(v: InstrumentDto): String = JbJson.encodeToString(InstrumentDto.serializer(), v)
    @TypeConverter fun instrumentFrom(v: String): InstrumentDto = JbJson.decodeFromString(InstrumentDto.serializer(), v)
    @TypeConverter fun setupTo(v: SetupDto): String = JbJson.encodeToString(SetupDto.serializer(), v)
    @TypeConverter fun setupFrom(v: String): SetupDto = JbJson.decodeFromString(SetupDto.serializer(), v)
    @TypeConverter fun tagTo(v: TagDto): String = JbJson.encodeToString(TagDto.serializer(), v)
    @TypeConverter fun tagFrom(v: String): TagDto = JbJson.decodeFromString(TagDto.serializer(), v)
    @TypeConverter fun folderTo(v: FolderDto): String = JbJson.encodeToString(FolderDto.serializer(), v)
    @TypeConverter fun folderFrom(v: String): FolderDto = JbJson.decodeFromString(FolderDto.serializer(), v)
    @TypeConverter fun settingsTo(v: SettingsDto): String = JbJson.encodeToString(SettingsDto.serializer(), v)
    @TypeConverter fun settingsFrom(v: String): SettingsDto = JbJson.decodeFromString(SettingsDto.serializer(), v)
    @TypeConverter fun reviewTo(v: DailyReviewDto): String = JbJson.encodeToString(DailyReviewDto.serializer(), v)
    @TypeConverter fun reviewFrom(v: String): DailyReviewDto = JbJson.decodeFromString(DailyReviewDto.serializer(), v)
}

@Dao
interface JournalDao {
    // ---- Trades ----
    @Query("SELECT * FROM trades ORDER BY openedAtMillis DESC")
    fun trades(): Flow<List<TradeEntity>>

    @Query("SELECT * FROM trades WHERE id = :id")
    fun trade(id: String): Flow<TradeEntity?>

    @Query("SELECT * FROM trades WHERE id = :id")
    suspend fun tradeNow(id: String): TradeEntity?

    @Query("SELECT * FROM trades WHERE id IN (:ids)")
    suspend fun tradesNow(ids: List<String>): List<TradeEntity>

    /** A trading day's trades (the user's clock), in the order they were opened. */
    @Query("SELECT * FROM trades WHERE tradingDay = :day ORDER BY openedAtMillis")
    fun tradesOn(day: String): Flow<List<TradeEntity>>

    @Upsert suspend fun upsertTrades(rows: List<TradeEntity>)
    @Query("DELETE FROM trades WHERE id IN (:ids)") suspend fun deleteTrades(ids: List<String>)

    @Query("SELECT COUNT(*) FROM trades WHERE sync != 'Synced'")
    fun unsyncedTradeCount(): Flow<Int>

    @Query("SELECT * FROM trades WHERE sync != 'Synced' ORDER BY openedAtMillis")
    suspend fun unsyncedTradesNow(): List<TradeEntity>

    /** When the earliest open or not yet synced trade opened: the FX rates kept go back to it. */
    @Query("SELECT MIN(openedAtMillis) FROM trades WHERE status = 'open' OR sync != 'Synced'")
    suspend fun earliestOpenOrUnsyncedMillis(): Long?

    // ---- Screenshots ----
    @Query("SELECT * FROM screenshots WHERE tradeId = :tradeId AND removed = 0 ORDER BY position")
    fun screenshots(tradeId: String): Flow<List<ScreenshotEntity>>

    @Query("SELECT * FROM screenshots WHERE tradeId = :tradeId")
    suspend fun screenshotsNow(tradeId: String): List<ScreenshotEntity>

    @Query("SELECT * FROM screenshots WHERE id = :id")
    suspend fun screenshotNow(id: String): ScreenshotEntity?

    /** Screenshots waiting to be uploaded or re-labelled, oldest first. */
    @Query("SELECT * FROM screenshots WHERE removed = 0 AND upload != 'Failed' AND (upload != 'Ready' OR dirty = 1) ORDER BY id")
    suspend fun screenshotsToSend(): List<ScreenshotEntity>

    @Query("SELECT COUNT(*) FROM screenshots WHERE removed = 0 AND upload IN ('Local', 'Uploaded')")
    fun screenshotsToSendCount(): Flow<Int>

    @Upsert suspend fun upsertScreenshots(rows: List<ScreenshotEntity>)
    @Query("DELETE FROM screenshots WHERE id IN (:ids)") suspend fun deleteScreenshots(ids: List<String>)
    @Query("DELETE FROM screenshots WHERE tradeId IN (:tradeIds)") suspend fun deleteScreenshotsOf(tradeIds: List<String>)

    // ---- Accounts and transactions ----
    @Query("SELECT * FROM accounts ORDER BY archived, createdAt")
    fun accounts(): Flow<List<AccountEntity>>
    @Query("SELECT * FROM accounts WHERE id = :id") fun account(id: String): Flow<AccountEntity?>
    @Query("SELECT * FROM accounts WHERE id = :id") suspend fun accountNow(id: String): AccountEntity?
    @Upsert suspend fun upsertAccounts(rows: List<AccountEntity>)
    @Query("DELETE FROM accounts WHERE id IN (:ids)") suspend fun deleteAccounts(ids: List<String>)

    @Query("SELECT * FROM transactions WHERE accountId = :accountId ORDER BY at DESC")
    fun transactions(accountId: String): Flow<List<TransactionEntity>>
    @Upsert suspend fun upsertTransactions(rows: List<TransactionEntity>)
    @Query("DELETE FROM transactions WHERE id IN (:ids)") suspend fun deleteTransactions(ids: List<String>)

    // ---- Reference data ----
    @Query("SELECT * FROM instruments ORDER BY symbol") fun instruments(): Flow<List<InstrumentEntity>>
    @Query("SELECT * FROM instruments WHERE id = :id") suspend fun instrumentNow(id: String): InstrumentEntity?
    @Upsert suspend fun upsertInstruments(rows: List<InstrumentEntity>)
    @Query("DELETE FROM instruments WHERE id IN (:ids)") suspend fun deleteInstruments(ids: List<String>)

    @Query("SELECT * FROM fx_rates WHERE date <= :on AND date >= :from")
    suspend fun fxRates(from: String, on: String): List<FxRateEntity>
    @Upsert suspend fun upsertFxRates(rows: List<FxRateEntity>)

    @Query("SELECT * FROM setups ORDER BY archived, name") fun setups(): Flow<List<SetupEntity>>
    @Query("SELECT * FROM setups WHERE id = :id") suspend fun setupNow(id: String): SetupEntity?
    @Upsert suspend fun upsertSetups(rows: List<SetupEntity>)
    @Query("DELETE FROM setups WHERE id IN (:ids)") suspend fun deleteSetups(ids: List<String>)

    @Query("SELECT * FROM tags ORDER BY kind, position") fun tags(): Flow<List<TagEntity>>
    @Upsert suspend fun upsertTags(rows: List<TagEntity>)
    @Query("DELETE FROM tags WHERE id IN (:ids)") suspend fun deleteTags(ids: List<String>)

    @Query("SELECT * FROM folders ORDER BY position") fun folders(): Flow<List<FolderEntity>>
    @Query("SELECT * FROM folders WHERE id = :id") fun folder(id: String): Flow<FolderEntity?>
    @Upsert suspend fun upsertFolders(rows: List<FolderEntity>)
    @Query("DELETE FROM folders WHERE id IN (:ids)") suspend fun deleteFolders(ids: List<String>)

    @Query("SELECT * FROM settings WHERE id = 1") fun settings(): Flow<SettingsEntity?>
    @Query("SELECT * FROM settings WHERE id = 1") suspend fun settingsNow(): SettingsEntity?
    @Upsert suspend fun upsertSettings(row: SettingsEntity)

    // ---- Reviews ----
    @Query("SELECT * FROM reviews WHERE date = :date") suspend fun reviewNow(date: String): ReviewEntity?
    @Query("SELECT * FROM reviews WHERE date = :date") fun review(date: String): Flow<ReviewEntity?>
    @Upsert suspend fun upsertReviews(rows: List<ReviewEntity>)
    @Query("DELETE FROM reviews WHERE date IN (:dates)") suspend fun deleteReviews(dates: List<String>)

    // ---- Meta ----
    @Query("SELECT value FROM meta WHERE `key` = :key") suspend fun meta(key: String): String?
    @Query("SELECT value FROM meta WHERE `key` = :key") fun metaFlow(key: String): Flow<String?>
    @Upsert suspend fun putMeta(row: MetaEntity)
    @Query("DELETE FROM meta WHERE `key` = :key") suspend fun deleteMeta(key: String)

    // ---- Outbox ----
    @Query("SELECT * FROM outbox WHERE state != 'Failed' ORDER BY seq") suspend fun outboxNow(): List<OutboxEntity>
    /** The write a new change merges into: one not yet sent, or one the server refused (the change is its retry). */
    @Query("SELECT * FROM outbox WHERE entityId = :entityId AND kind = :kind AND state IN ('Pending', 'Failed') ORDER BY seq DESC LIMIT 1")
    suspend fun unsentWrite(entityId: String, kind: WriteKind): OutboxEntity?
    @Query("SELECT * FROM outbox WHERE state = 'Failed' ORDER BY seq") suspend fun failedWrites(): List<OutboxEntity>
    @Query("UPDATE outbox SET state = 'Pending', lastError = NULL WHERE entityId = :entityId AND state = 'Failed'") suspend fun retryWritesFor(entityId: String): Int
    @Query("SELECT * FROM outbox WHERE entityId = :entityId ORDER BY seq") suspend fun writesFor(entityId: String): List<OutboxEntity>
    @Upsert suspend fun upsertWrite(row: OutboxEntity): Long
    /** A send starts: the one place an attempt is counted. Only a pending write, or one a killed run left sent. */
    @Query("UPDATE outbox SET state = 'Sent', attempts = attempts + 1 WHERE seq = :seq AND state IN ('Pending', 'Sent')") suspend fun claimWrite(seq: Long): Int
    @Query("SELECT * FROM outbox WHERE seq = :seq") suspend fun writeNow(seq: Long): OutboxEntity?
    @Query("UPDATE outbox SET state = 'Pending', lastError = :error WHERE seq = :seq") suspend fun writeBackToPending(seq: Long, error: String): Int
    @Query("UPDATE outbox SET state = 'Failed', lastError = :error WHERE seq = :seq") suspend fun markWriteFailed(seq: Long, error: String): Int
    @Delete suspend fun deleteWrite(row: OutboxEntity)
    @Query("DELETE FROM outbox WHERE entityId IN (:ids)") suspend fun deleteWritesFor(ids: List<String>)
    /** Every write of these items except one already on its way (the server may be applying it now). */
    @Query("DELETE FROM outbox WHERE entityId IN (:ids) AND state != 'Sent'") suspend fun deleteUnsentWritesFor(ids: List<String>)
    @Query("SELECT COUNT(*) FROM outbox") fun outboxCount(): Flow<Int>

    // ---- Conflict notes ----
    @Query("SELECT * FROM conflict_notes WHERE tradeId = :tradeId ORDER BY id DESC")
    fun conflictNotes(tradeId: String): Flow<List<ConflictNoteEntity>>
    @Upsert suspend fun upsertConflictNote(row: ConflictNoteEntity)
    @Query("DELETE FROM conflict_notes WHERE id = :id") suspend fun deleteConflictNote(id: Long)

    // ---- Review notes ----
    @Query("SELECT * FROM review_notes WHERE date = :date ORDER BY id DESC")
    fun reviewNotes(date: String): Flow<List<ReviewNoteEntity>>
    @Upsert suspend fun upsertReviewNote(row: ReviewNoteEntity)
    @Query("DELETE FROM review_notes WHERE id = :id") suspend fun deleteReviewNote(id: Long)
}

@Database(
    entities = [
        TradeEntity::class, ScreenshotEntity::class, AccountEntity::class, TransactionEntity::class,
        InstrumentEntity::class, FxRateEntity::class, SetupEntity::class, TagEntity::class, FolderEntity::class,
        SettingsEntity::class, ReviewEntity::class, MetaEntity::class, OutboxEntity::class, ConflictNoteEntity::class,
        ReviewNoteEntity::class,
    ],
    version = 2,
    exportSchema = true,
    // 2: review_notes (a review's phone version kept after a 409 or a refusal). Only a new table.
    autoMigrations = [AutoMigration(from = 1, to = 2)],
)
@TypeConverters(Converters::class)
abstract class JournalDatabase : RoomDatabase() {
    abstract fun dao(): JournalDao

    companion object {
        fun open(context: Context): JournalDatabase =
            Room.databaseBuilder(context, JournalDatabase::class.java, "journal.db").build()
    }
}
