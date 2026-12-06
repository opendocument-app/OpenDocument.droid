package app.opendocument.droid.test

import android.app.Application
import androidx.test.runner.AndroidJUnitRunner
import app.opendocument.droid.background.BillingPreferences
import app.opendocument.droid.nonfree.Features
import app.opendocument.droid.nonfree.ProTrial

/**
 * Before the app starts: records the free app's trial as answered, so Lite's tests see Lite, and
 * turns the ads off, so no banner or consent form covers what a test looks at.
 */
class TestRunner : AndroidJUnitRunner() {

    override fun callApplicationOnCreate(app: Application) {
        BillingPreferences(app)
            .setTrial(ProTrial.Stored(startedAt = null, settled = true, introShown = true))
        Features.adsOff = true
        super.callApplicationOnCreate(app)
    }
}
