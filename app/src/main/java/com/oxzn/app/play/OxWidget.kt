package com.oxzn.app.play

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.widget.RemoteViews
import com.oxzn.app.MainActivity
import com.oxzn.app.R

/** Home-screen widget. The player service paints it with the same live strip as the notification. */
class OxWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        // no music running: a still frame that opens the player
        val v = views(context, null, Now.title ?: "OXZN", Now.artist ?: "tap to open the wall", false)
        ids.forEach { mgr.updateAppWidget(it, v) }
    }

    companion object {
        fun ids(ctx: Context): IntArray = runCatching {
            AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, OxWidget::class.java))
        }.getOrDefault(IntArray(0))

        fun views(ctx: Context, bmp: Bitmap?, title: String, artist: String, playing: Boolean): RemoteViews {
            fun svc(action: String, code: Int) = PendingIntent.getService(
                ctx, 100 + code, Intent(ctx, PlayerService::class.java).setAction(action),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val open = PendingIntent.getActivity(
                ctx, 120, Intent(ctx, MainActivity::class.java).setAction("com.oxzn.app.PLAYER").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            return RemoteViews(ctx.packageName, R.layout.widget).apply {
                if (bmp != null) setImageViewBitmap(R.id.strip_art, bmp)
                setTextViewText(R.id.strip_title, title.uppercase())
                setTextViewText(R.id.strip_artist, artist)
                setImageViewResource(R.id.strip_play, if (playing) R.drawable.ic_n_pause else R.drawable.ic_n_play)
                setOnClickPendingIntent(R.id.strip_play, svc(PlayerService.A_TOGGLE, 1))
                setOnClickPendingIntent(R.id.strip_next, svc(PlayerService.A_NEXT, 2))
                setOnClickPendingIntent(R.id.strip_prev, svc(PlayerService.A_PREV, 3))
                setOnClickPendingIntent(R.id.strip_art, open)
            }
        }

        fun push(ctx: Context, ids: IntArray, bmp: Bitmap, title: String, artist: String, playing: Boolean) {
            if (ids.isEmpty()) return
            runCatching { AppWidgetManager.getInstance(ctx).updateAppWidget(ids, views(ctx, bmp, title, artist, playing)) }
        }
    }
}

/** What's playing, readable from anywhere in the app process (widget, wallpaper) without a controller. */
object Now {
    @Volatile var track: Track? = null
    @Volatile var playing = false
    @Volatile var posMs = 0L
    @Volatile var durMs = 0L
    val title get() = track?.title
    val artist get() = track?.artist
}
