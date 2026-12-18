package com.wisdomose.journalbuddy

import android.content.Context
import android.net.Uri
import androidx.annotation.VisibleForTesting
import com.wisdomose.journalbuddy.data.api.Http
import com.wisdomose.journalbuddy.data.auth.AuthRepository
import com.wisdomose.journalbuddy.data.db.JournalDatabase
import com.wisdomose.journalbuddy.data.db.RoomStore
import com.wisdomose.journalbuddy.data.journal.Journal
import com.wisdomose.journalbuddy.data.journal.OnlineActions
import com.wisdomose.journalbuddy.data.journal.FolderActions
import com.wisdomose.journalbuddy.data.journal.PlaybookActions
import com.wisdomose.journalbuddy.data.journal.ReportActions
import com.wisdomose.journalbuddy.data.journal.ScreenshotFiles
import com.wisdomose.journalbuddy.data.session.KeystoreKey
import com.wisdomose.journalbuddy.data.session.SessionStore
import com.wisdomose.journalbuddy.data.session.TokenSealer
import com.wisdomose.journalbuddy.data.sync.RetrofitGateway
import com.wisdomose.journalbuddy.data.journal.TradeEdits
import com.wisdomose.journalbuddy.data.sync.Syncer
import com.wisdomose.journalbuddy.passkey.PasskeyManager

/** The app's single set of long-lived objects, built once by [JournalBuddyApp]. */
class AppContainer(private val context: Context) {
    val session = SessionStore(context, TokenSealer(KeystoreKey::get))
    private val http = Http(BuildConfig.BASE_URL, session)
    val auth = AuthRepository(http.betterAuth, http.me, http.emailLinks, session)
    val passkeys = PasskeyManager(auth)
    val network = NetworkMonitor(context)

    val database: JournalDatabase = JournalDatabase.open(context)
    val store = RoomStore(database)
    val gateway = RetrofitGateway(http.trades, http.screenshots, http.reviews, http.sync, http.fxRates, http.me, http.storage)
    val syncer = Syncer(context, database.dao(), gateway, store)
    val journal = Journal(database, kick = syncer::kick, edits = TradeEdits(gateway, store) { syncer.syncNow() })
    val screenshotFiles = ScreenshotFiles(context)
    val online = OnlineActions(http, database.dao(), syncer)
    val playbook = PlaybookActions(http, database.dao(), syncer)
    val folders = FolderActions(http, database.dao(), syncer)
    /** Exported CSVs wait here to be saved or shared (res/xml/file_paths.xml shares this folder). */
    val exportDir = java.io.File(context.cacheDir, "exports")
    val reports = ReportActions(http, database.dao(), exportDir)

    /** Everything of the signed-in user's on this phone: the journal, its files and queued work. */
    suspend fun wipeJournal() {
        syncer.cancel()
        journal.wipe(screenshotFiles.dir)
        exportDir.deleteRecursively()
    }

    /**
     * Stands in for the system photo picker in instrumented tests, which can't drive it: returns the images
     * "picked". Null in the app.
     */
    @VisibleForTesting
    @Volatile
    var pickImagesForTest: (() -> List<Uri>)? = null
}
