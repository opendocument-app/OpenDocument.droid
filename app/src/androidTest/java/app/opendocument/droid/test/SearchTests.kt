package app.opendocument.droid.test

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.SystemClock
import android.widget.EditText
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.action.ViewActions.closeSoftKeyboard
import androidx.test.espresso.action.ViewActions.typeText
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isCompletelyDisplayed
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.isEnabled
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import app.opendocument.droid.R
import app.opendocument.droid.ui.widget.DocumentAction
import org.hamcrest.Matchers.not
import org.junit.Assert
import org.junit.Test
import org.junit.runner.RunWith

/** Search in a document. */
@LargeTest
@RunWith(AndroidJUnit4::class)
class SearchTests : DocumentTests() {

    @Test
    fun searchNavigationStaysAccessibleAcrossRotation() {
        val activity = mainActivityActivityTestRule.activity
        val originalOrientation = activity.requestedOrientation
        val instrumentation = InstrumentationRegistry.getInstrumentation()

        fun rotateTo(requested: Int, expected: Int) {
            instrumentation.runOnMainSync { activity.requestedOrientation = requested }
            Assert.assertTrue(
                "activity did not rotate",
                waitFor(10000) { activity.resources.configuration.orientation == expected },
            )
            // the window is laid out anew some time after
            val isLandscape = expected == Configuration.ORIENTATION_LANDSCAPE
            Assert.assertTrue(
                "the window did not turn",
                waitFor(10000) {
                    var isTurned = false
                    onMain {
                        val window = activity.window.decorView
                        isTurned =
                            !window.isLayoutRequested &&
                                (window.width > window.height) == isLandscape
                    }
                    isTurned
                },
            )
            instrumentation.waitForIdleSync()
        }

        /** A touch has to reach it, so it has to be there first. */
        fun tap(id: Int, done: () -> Boolean) {
            waitFor(10000) { holds { onView(withId(id)).check(matches(isCompletelyDisplayed())) } }
            onView(withId(id)).tapUntil(done)
        }

        fun showsMatch(expected: String) = holds {
            onView(withId(R.id.search_count)).check(matches(withText(expected)))
        }

        fun awaitMatchCount(expected: String) {
            Assert.assertTrue(
                "search did not select match $expected",
                waitFor(10000) { showsMatch(expected) },
            )
        }

        try {
            rotateTo(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, Configuration.ORIENTATION_PORTRAIT)
            respondToOpenDocumentWith(requireTestFile("test.odt"))
            openDocumentThroughPicker()
            waitForDocumentActions()
            onView(withContentDescription(R.string.menu_edit)).check(matches(isDisplayed()))
            onView(withContentDescription(R.string.menu_search)).tapUntil {
                holds { onView(withId(R.id.search_field)).check(matches(isDisplayed())) }
            }
            onView(withId(R.id.search_field)).perform(typeText("simple"), closeSoftKeyboard())

            // The fixture has seven occurrences. Actual taps must reach both controls while
            // floating edit/actions stay hidden, including after rotating an active search.
            fun checkNavigation() {
                onView(withId(R.id.document_actions)).check(matches(not(isDisplayed())))
                awaitMatchCount("1 of 7")
                tap(R.id.search_next) { showsMatch("2 of 7") }
                tap(R.id.search_previous) { showsMatch("1 of 7") }
            }

            checkNavigation()
            rotateTo(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, Configuration.ORIENTATION_LANDSCAPE)
            checkNavigation()
            rotateTo(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, Configuration.ORIENTATION_PORTRAIT)
            checkNavigation()

            tap(R.id.search_close) {
                holds { onView(withId(R.id.search_bar)).check(matches(not(isDisplayed()))) }
            }
            onView(withContentDescription(R.string.menu_edit)).check(matches(isDisplayed()))
            waitForDocumentActions()
        } finally {
            instrumentation.runOnMainSync { activity.requestedOrientation = originalOrientation }
        }
    }

    /** The bar says when nothing matches, and Back ends the search as its × does. */
    @Test
    fun searchSaysNoMatchAndBackEndsIt() {
        respondToOpenDocumentWith(requireTestFile("test.odt"))
        openDocumentThroughPicker()
        waitForDocumentActions()

        onView(withContentDescription(R.string.menu_search)).tapUntil {
            holds { onView(withId(R.id.search_field)).check(matches(isDisplayed())) }
        }
        onView(withId(R.id.search_field)).perform(typeText("qqxqq"), closeSoftKeyboard())
        Assert.assertTrue(
            "the bar should say there is no match",
            waitFor(10000) {
                holds {
                    onView(withId(R.id.search_count))
                        .check(matches(withText(R.string.search_no_match)))
                }
            },
        )
        onView(withId(R.id.search_next)).check(matches(not(isEnabled())))

        pressBack()
        Assert.assertTrue(
            "back should end the search",
            waitFor(10000) {
                holds { onView(withId(R.id.search_bar)).check(matches(not(isDisplayed()))) }
            },
        )
        waitForDocumentActions()
    }

    /** The page has no scripts yet to hear of it. */
    @Test
    fun aSearchBeforeThePageHasLoadedIsAnswered() {
        val activity = mainActivityActivityTestRule.activity
        val uri = uriOf(requireTestFile("test.odt"))
        onMain { activity.loadUri(uri) }
        var isTyped = false
        val end = SystemClock.elapsedRealtime() + EDIT_MODE_TIMEOUT_MS
        while (!isTyped && SystemClock.elapsedRealtime() < end) {
            onMain {
                if (activity.halves.focused?.isShowingDocument() == true) {
                    activity.onDocumentAction(DocumentAction.SEARCH)
                    activity.findViewById<EditText>(R.id.search_field).setText("qqxqq")
                    isTyped = true
                }
            }
        }
        Assert.assertTrue("the document should open", isTyped)

        assertShows(R.string.search_no_match)
    }

    @Test
    fun aReplacedPageEndsItsSearch() {
        respondToOpenDocumentWith(requireTestFile("test.odt"))
        openDocumentThroughPicker()
        waitForDocumentActions()

        onView(withContentDescription(R.string.menu_search)).tapUntil {
            holds { onView(withId(R.id.search_field)).check(matches(isDisplayed())) }
        }
        onView(withId(R.id.search_field)).perform(typeText("a"), closeSoftKeyboard())

        // what another sheet's tab does: the page goes, and the count with it
        val fragment = waitForDocumentFragment(mainActivityActivityTestRule.activity, 10000)!!
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val page = fragment.pageView!!
            page.loadUrl(page.url!!)
        }

        Assert.assertTrue(
            "a new page should end the search",
            waitFor(10000) {
                holds { onView(withId(R.id.search_bar)).check(matches(not(isDisplayed()))) }
            },
        )
        waitForDocumentActions()
    }
}
