package app.opendocument.droid.ui.document

import android.content.Context
import android.text.format.DateUtils

object CheckpointTime {

    /** The hour, with the day in front where it was not today. */
    fun format(context: Context, time: Long): String =
        DateUtils.formatDateTime(
            context,
            time,
            if (DateUtils.isToday(time)) DateUtils.FORMAT_SHOW_TIME
            else DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_DATE,
        )
}
