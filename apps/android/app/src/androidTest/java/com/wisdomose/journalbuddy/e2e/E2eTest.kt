package com.wisdomose.journalbuddy.e2e

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.wisdomose.journalbuddy.AppContainer
import com.wisdomose.journalbuddy.JournalBuddyApp
import com.wisdomose.journalbuddy.MainActivity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import java.io.File

/**
 * Shared steps for the end-to-end tests. They run against the API the end-to-end workflow starts from
 * source (.github/workflows/android-e2e.yml), on the `e2e` build. The orchestrator clears the app's data
 * before each test, so each starts signed out with an empty database.
 */
abstract class E2eTest {
    @get:Rule val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null
    protected val context: Context get() = ApplicationProvider.getApplicationContext()
    protected val container: AppContainer get() = (context as JournalBuddyApp).container

    @After fun tearDown() {
        network(on = true)
        scenario?.close()
    }

    protected fun launch() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    /** Opens the app already signed in as [token], as after a sign-in on this phone. */
    protected fun launchSignedIn(token: String) {
        runBlocking { container.session.save(token) }
        launch()
        waitTag("tab-log-trade")
    }

    /** What a rotation does: the activity is destroyed and made again, with its saved state. */
    protected fun recreate() {
        scenario!!.recreate()
    }

    protected fun s(@StringRes id: Int, vararg args: Any): String = context.getString(id, *args)

    protected fun waitFor(matcher: SemanticsMatcher, timeout: Long = 20_000) {
        try {
            compose.waitUntil(timeout) { compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        } catch (e: ComposeTimeoutException) {
            throw AssertionError("Nothing matched ${matcher.description} within ${timeout}ms", e)
        }
    }

    protected fun waitGone(matcher: SemanticsMatcher, timeout: Long = 30_000) {
        compose.waitUntil(timeout) { compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isEmpty() }
    }

    protected fun waitTag(tag: String, timeout: Long = 20_000) = waitFor(hasTestTag(tag), timeout)
    protected fun waitText(text: String, timeout: Long = 20_000) = waitFor(hasText(text, substring = true), timeout)

    protected fun tag(tag: String) = compose.onAllNodesWithTagUnmerged(tag).onFirst()
    private fun androidx.compose.ui.test.junit4.ComposeTestRule.onAllNodesWithTagUnmerged(tag: String) =
        onAllNodes(hasTestTag(tag), useUnmergedTree = true)

    protected fun click(tag: String) {
        find(tag)
        tag(tag).performScrollToIfPossible().performClick()
    }

    /**
     * Waits for [tag], and if it hasn't appeared, scrolls each list on screen to it: a lazy list only composes
     * what is near the viewport, so an item further down doesn't exist until scrolled to.
     */
    protected fun find(tag: String) {
        try {
            waitTag(tag, timeout = 5_000)
            return
        } catch (_: AssertionError) {
        }
        val lists = compose.onAllNodes(hasScrollToNodeAction(), useUnmergedTree = true)
        for (i in 0 until lists.fetchSemanticsNodes().size) {
            try {
                lists[i].performScrollToNode(hasTestTag(tag))
                break
            } catch (_: AssertionError) {
            }
        }
        waitTag(tag)
    }

    protected fun clickText(text: String) {
        waitText(text)
        compose.onAllNodes(hasText(text), useUnmergedTree = false).onFirst().performClick()
    }

    protected fun type(tag: String, text: String) {
        find(tag)
        tag(tag).performScrollToIfPossible().performTextReplacement(text)
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.performScrollToIfPossible() =
        apply { try { performScrollTo() } catch (_: AssertionError) { } }

    /**
     * Polls something outside the UI (the API, the database) until it holds. It waits through the Compose test
     * clock, not Thread.sleep: the app's effects (the sync on open among them) resume on this thread, and sleeping
     * here starved them, so a sync whose request had already finished never completed.
     */
    protected fun eventually(timeout: Long = 60_000, what: String, check: () -> Boolean) {
        var nextCheck = 0L
        var held = false
        try {
            compose.waitUntil(timeout) {
                val now = System.currentTimeMillis()
                if (now >= nextCheck) {
                    held = runCatching(check).getOrDefault(false)
                    nextCheck = now + 500
                }
                held
            }
        } catch (e: ComposeTimeoutException) {
            throw AssertionError("Timed out waiting for $what", e)
        }
    }

    /** Wi-Fi and mobile data together: off is what "offline" means to the app's NetworkMonitor. */
    protected fun network(on: Boolean) {
        val verb = if (on) "enable" else "disable"
        shell("svc wifi $verb")
        shell("svc data $verb")
    }

    /** Runs [command] as the shell user and waits for it to finish (its output closes when it does). */
    private fun shell(command: String) {
        val fd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        android.os.ParcelFileDescriptor.AutoCloseInputStream(fd).use { it.readBytes() }
    }

    /** A real PNG the "photo picker" hands the app, since the system picker can't be driven from a test. */
    protected fun fakePickedImage(): Uri {
        val file = File(context.cacheDir, "picked-${System.nanoTime()}.png")
        val bitmap = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(21, 128, 61)) }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return Uri.fromFile(file)
    }
}
