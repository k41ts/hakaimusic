package com.hakai.music.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.widget.RemoteViews
import com.hakai.music.R

/**
 * The square home-screen player, two cells by two: the cover as a banner with the song over it,
 * play/pause and next. It shows what [PlayerWidget] shows and is drawn by the same
 * [PlayerWidget.render], so the playback service keeps both up to date with one call.
 */
class PlayerSquareWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        manager.updateAppWidget(ids, views(context, PlayerWidget.lastSnapshot))
    }

    companion object {
        internal fun views(context: Context, snapshot: WidgetSnapshot?): RemoteViews =
            RemoteViews(context.packageName, R.layout.widget_player_square).apply {
                setTextViewText(
                    R.id.widget_square_title,
                    snapshot?.title ?: context.getString(R.string.widget_nothing_playing),
                )
                setTextViewText(
                    R.id.widget_square_artist,
                    if (snapshot == null) context.getString(R.string.widget_tap_to_open) else snapshot.artist.orEmpty(),
                )
                if (snapshot?.cover != null) {
                    setImageViewBitmap(R.id.widget_square_cover, snapshot.cover)
                } else {
                    // Transparent, so the view's own gradient stands in for a cover.
                    setImageViewResource(R.id.widget_square_cover, android.R.color.transparent)
                }
                val playing = snapshot?.playing == true
                setImageViewResource(
                    R.id.widget_square_play_pause,
                    if (playing) R.drawable.ic_widget_pause else R.drawable.ic_widget_play,
                )
                setContentDescription(
                    R.id.widget_square_play_pause,
                    context.getString(if (playing) R.string.cd_pause else R.string.cd_play),
                )
                setOnClickPendingIntent(android.R.id.background, PlayerWidget.openApp(context))
                // Nothing to play yet: play opens the app, where a song can be picked.
                setOnClickPendingIntent(
                    R.id.widget_square_play_pause,
                    if (snapshot == null) {
                        PlayerWidget.openApp(context)
                    } else {
                        PlayerWidget.action(context, WidgetActionReceiver.TOGGLE)
                    },
                )
                setOnClickPendingIntent(R.id.widget_square_next, PlayerWidget.action(context, WidgetActionReceiver.NEXT))
            }
    }
}
