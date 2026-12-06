package app.opendocument.droid.test

import android.app.Application
import androidx.test.runner.AndroidJUnitRunner
import app.opendocument.droid.background.BillingPreferences
import app.opendocument.droid.nonfree.ProTrial

/** Records the free app's trial as answered before the app starts, so Lite's tests see Lite. */
class TestRunner : AndroidJUnitRunner() {

    override fun callApplicationOnCreate(app: Application) {
        BillingPreferences(app)
            .setTrial(ProTrial.Stored(startedAt = null, settled = true, introShown = true))
        super.callApplicationOnCreate(app)
    }
}
