package com.hakai.music.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.widget.RemoteViews
import com.hakai.music.MainActivity
import com.hakai.music.R

/**
 * What the widgets show: the song, whether it plays, and its cover once loaded — [cover] at the
 * square widget's size, [thumb] at the strip's. Each travels to the launcher in a binder call
 * capped near 1 MB, so neither is bigger than its widget needs.
 */
data class WidgetSnapshot(
    val title: String,
    val artist: String?,
    val playing: Boolean,
    val cover: Bitmap?,
    val thumb: Bitmap?,
)

/**
 * The home-screen player. The playback service pushes every change here through [render]; the
 * launcher's own update (placing the widget, a reboot) redraws the last thing it was told.
 */
class PlayerWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        manager.updateAppWidget(ids, views(context, last))
    }

    companion object {
        /** The last song shown, so a widget placed mid-song shows it at once. */
        @Volatile private var last: WidgetSnapshot? = null

        /** Redraws every placed widget, the strip and the square alike. */
        fun render(context: Context, snapshot: WidgetSnapshot?) {
            last = snapshot
            val manager = AppWidgetManager.getInstance(context)
            val strips = manager.getAppWidgetIds(ComponentName(context, PlayerWidget::class.java))
            if (strips.isNotEmpty()) manager.updateAppWidget(strips, views(context, snapshot))
            val squares = manager.getAppWidgetIds(ComponentName(context, PlayerSquareWidget::class.java))
            if (squares.isNotEmpty()) manager.updateAppWidget(squares, PlayerSquareWidget.views(context, snapshot))
        }

        internal val lastSnapshot: WidgetSnapshot? get() = last

        private fun views(context: Context, snapshot: WidgetSnapshot?): RemoteViews =
            RemoteViews(context.packageName, R.layout.widget_player).apply {
                setTextViewText(R.id.widget_title, snapshot?.title ?: context.getString(R.string.widget_nothing_playing))
                setTextViewText(
                    R.id.widget_artist,
                    if (snapshot == null) context.getString(R.string.widget_tap_to_open) else snapshot.artist.orEmpty(),
                )
                if (snapshot?.thumb != null) {
                    setImageViewBitmap(R.id.widget_cover, snapshot.thumb)
                } else {
                    setImageViewResource(R.id.widget_cover, android.R.color.transparent)
                }
                setImageViewResource(
                    R.id.widget_play_pause,
                    if (snapshot?.playing == true) R.drawable.ic_widget_pause else R.drawable.ic_widget_play,
                )
                setContentDescription(
                    R.id.widget_play_pause,
                    context.getString(if (snapshot?.playing == true) R.string.cd_pause else R.string.cd_play),
                )
                setOnClickPendingIntent(R.id.widget_root, openApp(context))
                // Nothing to play yet: play opens the app, where a song can be picked.
                setOnClickPendingIntent(
                    R.id.widget_play_pause,
                    if (snapshot == null) openApp(context) else action(context, WidgetActionReceiver.TOGGLE),
                )
                setOnClickPendingIntent(R.id.widget_next, action(context, WidgetActionReceiver.NEXT))
                setOnClickPendingIntent(R.id.widget_previous, action(context, WidgetActionReceiver.PREVIOUS))
            }

        internal fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        internal fun action(context: Context, name: String): PendingIntent = PendingIntent.getBroadcast(
            context,
            name.hashCode(),
            Intent(context, WidgetActionReceiver::class.java).setAction(name),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
