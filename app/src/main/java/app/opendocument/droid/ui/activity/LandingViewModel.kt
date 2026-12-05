package app.opendocument.droid.ui.activity

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import app.opendocument.core.Odr
import app.opendocument.droid.background.DocumentThumbnails
import app.opendocument.droid.background.PersistedUriPermissions
import app.opendocument.droid.background.RecentDocumentList
import app.opendocument.droid.background.RecentDocumentsUtil
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Loads recent documents and checks provider access on [executor], publishing lifecycle-aware
 * [LiveData].
 */
class LandingViewModel(application: Application) : AndroidViewModel(application) {

    /** The recent documents, newest first, and the path of each one's picture by uri. */
    class State(val documents: List<RecentDocumentList.Entry>, val pictures: Map<String, String>)

    private val executor: ExecutorService = Executors.newSingleThreadExecutor()

    private val mutableState = MutableLiveData<State>()
    val state: LiveData<State> = mutableState

    /** Publishes what is on disk. What the screen's own doing - a star - needs. */
    fun refresh() {
        publish(dropUnreachable = false)
    }

    /**
     * Publishes stored entries immediately, then checks provider access. Call when returning to the
     * landing screen.
     */
    fun reload() {
        publish(dropUnreachable = true)
    }

    private fun publish(dropUnreachable: Boolean) {
        executor.execute { publishSync(dropUnreachable) }
    }

    private fun publishSync(dropUnreachable: Boolean) {
        val context = getApplication<Application>()

        val stored = RecentDocumentsUtil.getRecentDocuments(context)
        // Icon classification uses core's metadata. Load JNI on this worker, before publishing
        // entries whose icons will be bound on the UI thread.
        if (stored.isNotEmpty()) Odr.identify()

        mutableState.postValue(stateOf(context, stored))

        if (!dropUnreachable) {
            return
        }

        val alive = stored.filter { isReadable(context, Uri.parse(it.uri)) }
        if (alive.size == stored.size) {
            return
        }

        for (entry in stored - alive.toSet()) {
            RecentDocumentsUtil.removeRecentDocument(context, Uri.parse(entry.uri))
        }
        PersistedUriPermissions.prune(context)

        mutableState.postValue(stateOf(context, alive))
    }

    private fun stateOf(context: Context, documents: List<RecentDocumentList.Entry>): State {
        val pictures = HashMap<String, String>()
        for (entry in documents) {
            // the time it was taken tells a new picture from the one the screen holds
            DocumentThumbnails.fileFor(context, Uri.parse(entry.uri))?.let {
                pictures[entry.uri] = it.path + "?" + it.lastModified()
            }
        }

        return State(documents, pictures)
    }

    fun setFavorite(uri: Uri, favorite: Boolean) {
        executor.execute {
            RecentDocumentsUtil.setFavorite(getApplication(), uri, favorite)

            publishSync(dropUnreachable = false)
        }
    }

    /**
     * Puts a removed document back where it was.
     *
     * The grant it needs is still held: [prune] only runs after a removal that the user has had the
     * chance to undo, so nothing has been handed back yet.
     */
    fun restoreRecentDocument(entry: RecentDocumentList.Entry, index: Int) {
        executor.execute {
            val context = getApplication<Application>()

            // putting one back can push another off the end, if a document was opened while the
            // undo was still on offer - that one is holding a grant nothing points at any more
            if (RecentDocumentsUtil.restoreRecentDocument(context, entry, index).isNotEmpty()) {
                PersistedUriPermissions.prune(context)
            }

            publishSync(dropUnreachable = false)
        }
    }

    /**
     * Removes a recent entry while retaining its grant for undo. Unused grants are pruned on the
     * next launch.
     */
    fun removeRecentDocument(uri: Uri) {
        executor.execute {
            RecentDocumentsUtil.removeRecentDocument(getApplication(), uri)

            publishSync(dropUnreachable = false)
        }
    }

    override fun onCleared() {
        super.onCleared()

        executor.shutdown()
    }

    /**
     * Whether the document behind [uri] can still be reached. A grant revoked while the app was
     * away, a removed sd card and a deleted file all end up here.
     */
    private fun isReadable(context: Context, uri: Uri): Boolean {
        return try {
            context.contentResolver
                .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                .use { cursor -> cursor != null && cursor.moveToFirst() }
        } catch (e: Exception) {
            false
        }
    }
}
