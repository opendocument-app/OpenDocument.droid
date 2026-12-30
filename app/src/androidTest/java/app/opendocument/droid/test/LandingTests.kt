// ActivityTestRule instead of ActivityScenario, matching MainActivityTests - see the note there.
@file:Suppress("DEPRECATION")

package app.opendocument.droid.test

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.core.content.FileProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.closeSoftKeyboard
import androidx.test.espresso.action.ViewActions.longClick
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.action.ViewActions.typeText
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.espresso.matcher.RootMatchers.isPlatformPopup
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ActivityTestRule
import app.opendocument.droid.R
import app.opendocument.droid.background.OpenDocuments
import app.opendocument.droid.background.RecentDocumentsUtil
import app.opendocument.droid.ui.activity.DocumentFragment
import app.opendocument.droid.ui.activity.LandingFragment
import app.opendocument.droid.ui.activity.MainActivity
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import org.hamcrest.Matchers.allOf
import org.hamcrest.Matchers.not
import org.junit.After
import org.junit.Assert
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The home screen: New, the recently opened documents as a grid, search and the settings. */
@LargeTest
@RunWith(AndroidJUnit4::class)
class LandingTests {

    // launched by hand in each test, so that the recently opened list can be seeded first -
    // the landing screen reads it while it is coming up
    @get:Rule val activityRule = ActivityTestRule(MainActivity::class.java, false, false)

    @Before
    fun setUp() {
        clearLandingState()

        Intents.init()
    }

    @After
    fun tearDown() {
        Intents.release()

        clearLandingState()

        if (activityRule.activity != null) {
            activityRule.finishActivity()

            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        }
    }

    /** Before the first document: New, where to find a file, and what the app does. */
    @Test
    fun theIntroShowsWhenNothingWasOpenedYet() {
        launch()

        onView(withText(R.string.landing_new_document)).check(matches(isDisplayed()))
        onView(withId(R.id.landing_intro)).check(matches(isDisplayed()))
        onView(withId(R.id.landing_search)).check(matches(not(isDisplayed())))
    }

    @Test
    fun aRecentDocumentIsListed() {
        seedRecentDocument()

        launch()

        onView(withText(TEST_DOCUMENT)).check(matches(isDisplayed()))
        onView(withId(R.id.landing_intro)).check(doesNotExist())
    }

    @Test
    fun aRecentDocumentOpensWhenTapped() {
        seedRecentDocument()

        val activity = launch()

        onView(withText(TEST_DOCUMENT)).perform(closeSoftKeyboard(), click())

        Assert.assertTrue(
            "the document did not load after tapping its tile",
            waitForDocumentFragment(activity),
        )
    }

    @Test
    fun theFabOpensTheSystemPicker() {
        // deliberately not seeded: the fab is there whatever the grid holds, empty state included
        stubOpenDocumentCancelled()

        launch()

        onView(withId(R.id.landing_open_fab)).perform(closeSoftKeyboard(), click())

        Intents.intended(hasAction(Intent.ACTION_OPEN_DOCUMENT))
    }

    /** A long press offers to take the tile away, and the bar says so with an undo. */
    @Test
    fun aRecentDocumentCanBeRemoved() {
        seedRecentDocument()

        launch()

        hold(TEST_DOCUMENT, R.string.landing_remove)

        onView(withText(R.string.landing_recent_removed)).check(matches(isDisplayed()))
        onView(withText(TEST_DOCUMENT)).check(doesNotExist())
    }

    @Test
    fun anEmptyListClearsTheSearchAndBringsBackNew() {
        seedRecentDocument()
        val activity = launch()
        onView(withId(R.id.landing_search)).perform(replaceText("test"), closeSoftKeyboard())

        RecentDocumentsUtil.removeRecentDocument(context(), uriOf(requireTestFile()))
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val landing =
                activity.supportFragmentManager.findFragmentByTag(LandingFragment.FRAGMENT_TAG)
            (landing as LandingFragment).refresh()
        }
        settle()

        onView(withId(R.id.landing_search)).check(matches(not(isDisplayed())))
        onView(withText(R.string.landing_new_document)).check(matches(isDisplayed()))
        onView(withId(R.id.landing_intro)).check(matches(isDisplayed()))
    }

    @Test
    fun removingARecentDocumentCanBeUndone() {
        seedRecentDocument()

        launch()

        hold(TEST_DOCUMENT, R.string.landing_remove)
        onView(withText(R.string.landing_undo)).perform(click())

        settle()

        onView(withText(TEST_DOCUMENT)).check(matches(isDisplayed()))
    }

    /** The star is set from the long press, and the next one offers to take it away. */
    @Test
    fun aRecentDocumentCanBeAFavorite() {
        seedRecentDocument()

        launch()

        hold(TEST_DOCUMENT, R.string.landing_favorite)
        settle()

        onView(allOf(withId(R.id.landing_tile_star), isDisplayed())).check(matches(isDisplayed()))
        onView(withText(TEST_DOCUMENT)).perform(longClick())
        onView(withText(R.string.landing_unfavorite))
            .inRoot(isPlatformPopup())
            .check(matches(isDisplayed()))
    }

    /** Search filters the tiles by name, and says so when nothing matches. */
    @Test
    fun searchFiltersTheDocumentsByName() {
        seedRecentDocument()

        launch()

        onView(withId(R.id.landing_search))
            .perform(typeText("nothing like it"), closeSoftKeyboard())
        onView(withText(R.string.landing_no_match)).check(matches(isDisplayed()))
        onView(withText(TEST_DOCUMENT)).check(doesNotExist())

        onView(withId(R.id.landing_search)).perform(replaceText("TEST"), closeSoftKeyboard())
        onView(withText(TEST_DOCUMENT)).check(matches(isDisplayed()))
    }

    /** The settings are a screen behind the gear, and back returns to the documents. */
    @Test
    fun theSettingsAreBehindTheGear() {
        seedRecentDocument()

        launch()

        onView(withId(R.id.landing_settings)).perform(closeSoftKeyboard(), click())
        onView(withText(R.string.landing_catch_all_title)).check(matches(isDisplayed()))
        onView(withText(R.string.landing_pagination_title)).check(matches(isDisplayed()))

        pressBack()

        onView(withText(TEST_DOCUMENT)).check(matches(isDisplayed()))
    }

    /**
     * A document that cannot be opened puts the user back on the grid rather than on a blank page,
     * with the bar saying why still up.
     */
    @Test
    fun aDocumentThatFailsToOpenComesBackToTheList() {
        seedBrokenDocument()

        launch()

        onView(withText(BROKEN_DOCUMENT)).perform(closeSoftKeyboard(), click())

        // espresso waits out the load itself: OpenFileIdling is busy until a loader callback runs
        onView(withText(R.string.toast_error_illegal_file_reopen)).check(matches(isDisplayed()))
        onView(withId(R.id.landing_list)).check(matches(isDisplayed()))
    }

    /** Long-presses the tile named [filename] and picks [item] from its menu. */
    private fun hold(filename: String, item: Int) {
        onView(withText(filename)).perform(closeSoftKeyboard(), longClick())
        onView(withText(item)).inRoot(isPlatformPopup()).perform(click())
    }

    /** The grid is filled from a background executor. */
    private fun settle() {
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        SystemClock.sleep(500)
    }

    private fun launch(): MainActivity {
        val activity = activityRule.launchActivity(null)

        activity.sendBroadcast(Intent(Intent.ACTION_CLOSE_SYSTEM_DIALOGS))

        // the list is filled from a background executor, so give it a moment to arrive
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        SystemClock.sleep(1000)
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()

        return activity
    }

    /**
     * The picker is stubbed as cancelled: these tests are about what the landing screen asks for,
     * not about loading a document.
     */
    private fun stubOpenDocumentCancelled() {
        Intents.intending(hasAction(Intent.ACTION_OPEN_DOCUMENT))
            .respondWith(Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null))
    }

    private fun seedRecentDocument() {
        RecentDocumentsUtil.addRecentDocument(context(), TEST_DOCUMENT, uriOf(requireTestFile()))
    }

    /**
     * A recent document that is not a document at all: bytes the core can make nothing of, so the
     * load fails the way a truncated download or a renamed file does.
     *
     * The extension is part of the fixture. `Odr.mimetype` cannot identify these bytes, so
     * `FileIdentifier` falls back to what the provider makes of the filename - and that type is
     * what decides which failure the user gets. `.bin` gives `application/octet-stream`, which the
     * core does not claim, so the file is reported as an unsupported format. Name it `.odt` and the
     * core claims the format and fails on the bytes, which is the broken-file dialog instead.
     */
    private fun seedBrokenDocument() {
        val broken = File(requireTestFile().parentFile, BROKEN_DOCUMENT)
        FileOutputStream(broken).use { output -> output.write(ByteArray(4096) { it.toByte() }) }

        RecentDocumentsUtil.addRecentDocument(context(), BROKEN_DOCUMENT, uriOf(broken))
    }

    /** A document left behind by an earlier run would hide the intro. */
    private fun clearLandingState() {
        context().deleteFile("recent_documents.json")
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            OpenDocuments.clear(context())
        }
    }

    private fun waitForDocumentFragment(activity: MainActivity): Boolean {
        val deadline = SystemClock.uptimeMillis() + LOAD_TIMEOUT_MS

        while (SystemClock.uptimeMillis() < deadline) {
            val fragment =
                activity.supportFragmentManager.findFragmentByTag("document_fragment")
                    as DocumentFragment?
            if (fragment != null) {
                return true
            }

            SystemClock.sleep(200)
        }

        return false
    }

    private fun context(): Context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun uriOf(file: File): Uri =
        FileProvider.getUriForFile(context(), context().packageName + ".provider", file)

    private fun requireTestFile(): File = checkNotNull(testFile) { "test file was not extracted" }

    companion object {
        private const val TEST_DOCUMENT = "test.odt"
        private const val BROKEN_DOCUMENT = "broken.bin"
        private const val LOAD_TIMEOUT_MS = 20000L

        private var testFile: File? = null

        // @JvmStatic because junit requires @BeforeClass to be static
        @JvmStatic
        @BeforeClass
        fun extractTestFile() {
            val instrumentation = InstrumentationRegistry.getInstrumentation()

            val directory = File(instrumentation.targetContext.cacheDir, "test-documents")
            directory.mkdirs()

            val target = File(directory, TEST_DOCUMENT)
            copy(instrumentation.context.assets.open(TEST_DOCUMENT), target)

            testFile = target
        }

        private fun copy(source: InputStream, target: File) {
            source.use { input -> FileOutputStream(target).use { output -> input.copyTo(output) } }
        }
    }
}
