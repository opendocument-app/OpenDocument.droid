package app.opendocument.droid.ui.widget

import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import androidx.annotation.Keep
import org.json.JSONException
import org.json.JSONObject

/**
 * What a page can call: it hands over every `odr.on*` callback as `{type, detail}`, see
 * `HtmlConfig.hostMessageHandler` in `CoreLoader`. [onMessage] hears them on the main thread.
 */
class PageBridge(private val onMessage: (type: String, message: JSONObject) -> Unit) {

    private val handler = Handler(Looper.getMainLooper())

    /** Called on the javabridge thread. */
    @JavascriptInterface
    @Keep
    fun postMessage(json: String) {
        val message =
            try {
                JSONObject(json)
            } catch (e: JSONException) {
                // not from our page
                return
            }

        handler.post { onMessage(message.optString("type"), message) }
    }

    companion object {
        /** What the page finds it as, on `window`. `page.js` calls it too. */
        const val NAME = "odrHost"

        const val HOST_MESSAGE_HANDLER = "$NAME.postMessage"
    }
}
