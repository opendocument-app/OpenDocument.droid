package app.opendocument.droid.ui.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.doOnLayout
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import app.opendocument.droid.R
import java.util.concurrent.Executors

/** The home screen: New document and the recent documents as tiles, and rows as wide as them. */
class LandingAdapter(private val listener: Listener) :
    ListAdapter<LandingItem, LandingAdapter.ViewHolder>(DIFF) {

    interface Listener {

        fun onNewClicked()

        fun onDocumentClicked(document: LandingItem.Document)

        fun onDocumentHeld(document: LandingItem.Document, anchor: View)

        fun onDocumentClosed(document: LandingItem.Document) = Unit

        fun onActionClicked(action: Int)

        fun onOpenClicked()
    }

    /** The columns of a phone, and more of them where there is room. */
    fun newGrid(context: Context, maxColumns: Int = Int.MAX_VALUE): GridLayoutManager {
        val fitting = context.resources.configuration.screenWidthDp / COLUMN_DP
        val columns = fitting.coerceIn(MIN_COLUMNS, maxColumns)

        return GridLayoutManager(context, columns).apply {
            spanSizeLookup =
                object : GridLayoutManager.SpanSizeLookup() {
                    override fun getSpanSize(position: Int): Int =
                        if (isFullWidth(position)) columns else 1
                }
        }
    }

    private fun isFullWidth(position: Int): Boolean =
        position !in 0 until itemCount || getItem(position).fullWidth

    override fun getItemViewType(position: Int): Int =
        when (getItem(position)) {
            is LandingItem.New,
            is LandingItem.Document -> TYPE_TILE
            LandingItem.RowEnd -> TYPE_ROW_END
            is LandingItem.Action -> TYPE_ACTION
            LandingItem.Intro -> TYPE_INTRO
            LandingItem.NoMatch -> TYPE_NO_MATCH
        }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        if (viewType == TYPE_ROW_END) {
            return ViewHolder(
                View(parent.context).apply { layoutParams = ViewGroup.LayoutParams(0, 0) }
            )
        }

        val layout =
            when (viewType) {
                TYPE_TILE -> R.layout.item_landing_tile
                TYPE_INTRO -> R.layout.item_landing_intro
                TYPE_NO_MATCH -> R.layout.item_landing_no_match
                else -> R.layout.item_landing_row
            }

        return ViewHolder(LayoutInflater.from(parent.context).inflate(layout, parent, false))
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        when (val item = getItem(position)) {
            is LandingItem.New -> bindNew(holder, item)
            is LandingItem.Document -> bindDocument(holder, item)
            is LandingItem.Action -> {
                holder.icon.setImageResource(item.icon)
                holder.title.setText(item.label)
                holder.subtitle.text = item.trailing
                holder.subtitle.visibility = if (item.trailing == null) View.GONE else View.VISIBLE
                holder.itemView.setOnClickListener { listener.onActionClicked(item.action) }
            }
            LandingItem.Intro,
            LandingItem.NoMatch ->
                holder.itemView.findViewById<View>(R.id.landing_open)?.setOnClickListener {
                    listener.onOpenClicked()
                }
            LandingItem.RowEnd -> Unit
        }
    }

    private fun bindNew(holder: ViewHolder, item: LandingItem.New) {
        val context = holder.itemView.context

        holder.showIcon(R.drawable.ic_add, R.drawable.bg_landing_tile_new)
        holder.picture.alpha = if (item.locked) LOCKED_ALPHA else 1f
        holder.proDot.visibility = if (item.proDot) View.VISIBLE else View.GONE
        holder.star.visibility = View.GONE
        holder.unsaved.visibility = View.GONE
        holder.close.visibility = View.GONE
        holder.name.setText(R.string.landing_new_document)
        holder.time.visibility = View.GONE
        // the dot is spoken as the tools' are, "New document, Pro"; without it the name is the
        // label, and a recycled tile may still carry a document's
        holder.itemView.contentDescription =
            if (item.proDot) {
                context.getString(
                    R.string.tool_pro_label,
                    context.getString(R.string.landing_new_document),
                )
            } else {
                null
            }
        holder.itemView.setOnClickListener { listener.onNewClicked() }
        holder.itemView.setOnLongClickListener(null)
    }

    private fun bindDocument(holder: ViewHolder, item: LandingItem.Document) {
        holder.picture.alpha = 1f
        holder.proDot.visibility = View.GONE
        holder.star.visibility = if (item.favorite && !item.closable) View.VISIBLE else View.GONE
        holder.unsaved.visibility = if (item.unsaved) View.VISIBLE else View.GONE
        holder.close.visibility = if (item.closable) View.VISIBLE else View.GONE
        holder.close.contentDescription =
            holder.itemView.context.getString(R.string.close_document) + ", " + item.filename
        holder.close.setOnClickListener { listener.onDocumentClosed(item) }
        holder.showName(item.filename)
        holder.time.text = item.time
        holder.time.visibility = if (item.time == null) View.GONE else View.VISIBLE
        // the name is cut on screen, but not in what is read out
        holder.itemView.contentDescription =
            listOfNotNull(
                    item.filename,
                    holder.itemView.context.getString(R.string.landing_favorite_state).takeIf {
                        item.favorite
                    },
                    item.time,
                    holder.itemView.context.getString(R.string.alert_unsaved_changes).takeIf {
                        item.unsaved
                    },
                )
                .joinToString(", ")
        holder.itemView.setOnClickListener { listener.onDocumentClicked(item) }
        holder.itemView.setOnLongClickListener {
            listener.onDocumentHeld(item, holder.picture)
            true
        }

        val icon = DocumentIcon.forDocument(item.filename, item.fileType)
        val picture = item.picture
        if (picture == null) {
            holder.showIcon(icon, R.drawable.bg_landing_tile_picture)
            return
        }

        val cached = pictures.get(picture)
        if (cached != null) {
            holder.showPicture(cached)
            return
        }

        holder.showIcon(icon, R.drawable.bg_landing_tile_picture)
        holder.picture.tag = picture
        decoder.execute {
            val bitmap = BitmapFactory.decodeFile(picture.substringBefore('?')) ?: return@execute
            main.post {
                pictures.put(picture, bitmap)
                // the holder may show another document by now
                if (holder.picture.tag == picture) {
                    holder.showPicture(bitmap)
                }
            }
        }
    }

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView by lazy { view.findViewById(R.id.landing_row_icon) }
        val title: TextView by lazy { view.findViewById(R.id.landing_row_title) }
        val subtitle: TextView by lazy { view.findViewById(R.id.landing_row_subtitle) }
        val picture: ImageView by lazy {
            view.findViewById<ImageView>(R.id.landing_tile_picture).apply { clipToOutline = true }
        }
        val star: View by lazy { view.findViewById(R.id.landing_tile_star) }
        val unsaved: View by lazy { view.findViewById(R.id.landing_tile_unsaved) }
        val close: View by lazy { view.findViewById(R.id.landing_tile_close) }
        val proDot: View by lazy { view.findViewById(R.id.landing_tile_pro_dot) }
        val name: TextView by lazy { view.findViewById(R.id.landing_tile_name) }
        val time: TextView by lazy { view.findViewById(R.id.landing_tile_time) }

        /** A type icon on a page as large as the tile allows. */
        fun showIcon(icon: Int, background: Int) {
            picture.tag = null
            picture.layoutParams = pictureParams(FrameLayout.LayoutParams.MATCH_PARENT)
            picture.adjustViewBounds = false
            picture.scaleType = ImageView.ScaleType.CENTER
            picture.setBackgroundResource(background)
            picture.setImageResource(icon)
        }

        /** The document's own picture, with the page's edge drawn round it whatever its shape. */
        fun showPicture(bitmap: Bitmap) {
            picture.tag = null
            picture.layoutParams = pictureParams(FrameLayout.LayoutParams.WRAP_CONTENT)
            picture.adjustViewBounds = true
            picture.scaleType = ImageView.ScaleType.FIT_CENTER
            picture.setBackgroundResource(R.drawable.bg_landing_tile_picture)
            picture.setImageBitmap(bitmap)
        }

        private fun pictureParams(size: Int) =
            FrameLayout.LayoutParams(size, size).apply {
                gravity = android.view.Gravity.CENTER
                val margin = (PICTURE_INSET_DP * picture.resources.displayMetrics.density).toInt()
                setMargins(margin, margin, margin, margin)
            }

        /** Up to two lines that end in the file's extension, cut before it where it is long. */
        fun showName(filename: String) {
            name.text = filename
            name.doOnLayout {
                val layout = name.layout ?: return@doOnLayout
                if (layout.lineCount <= MAX_NAME_LINES || name.text.toString() != filename) {
                    return@doOnLayout
                }

                val dot = filename.lastIndexOf('.')
                val ending =
                    if (dot > 0 && filename.length - dot <= 6) filename.substring(dot) else ""
                val width = name.width - name.paddingLeft - name.paddingRight
                // two lines, less what breaking words between them wastes
                val room = width * MAX_NAME_LINES * 0.85f - name.paint.measureText(ending)
                name.text =
                    TextUtils.ellipsize(
                            filename.removeSuffix(ending),
                            name.paint,
                            room,
                            TextUtils.TruncateAt.END,
                        )
                        .toString() + ending
            }
        }
    }

    private companion object {
        const val MIN_COLUMNS = 3
        const val COLUMN_DP = 120

        const val TYPE_TILE = 0
        const val TYPE_ROW_END = 1
        const val TYPE_ACTION = 2
        const val TYPE_INTRO = 3
        const val TYPE_NO_MATCH = 4

        const val MAX_NAME_LINES = 2
        const val PICTURE_INSET_DP = 6
        const val PICTURES_CACHED_BYTES = 8 * 1024 * 1024

        /** Decoded pictures by path and the time they were taken, shared by every home screen. */
        val pictures =
            object : LruCache<String, Bitmap>(PICTURES_CACHED_BYTES) {
                override fun sizeOf(key: String, value: Bitmap) = value.byteCount
            }
        val decoder = Executors.newSingleThreadExecutor()
        val main = Handler(Looper.getMainLooper())

        val DIFF =
            object : DiffUtil.ItemCallback<LandingItem>() {
                override fun areItemsTheSame(oldItem: LandingItem, newItem: LandingItem): Boolean =
                    oldItem.id == newItem.id

                override fun areContentsTheSame(
                    oldItem: LandingItem,
                    newItem: LandingItem,
                ): Boolean = oldItem == newItem
            }
    }
}
