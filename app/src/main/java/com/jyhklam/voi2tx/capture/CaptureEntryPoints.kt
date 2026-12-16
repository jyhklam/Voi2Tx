package com.jyhklam.voi2tx.capture

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.ui.MainActivity

/**
 * Ways to start a capture without hunting for it (PRD R01): home-screen widget, Quick Settings
 * tile and launcher shortcuts. All of them open the app in the foreground first, because Android
 * does not allow starting the microphone from the background.
 */
object CaptureIntents {
    const val ACTION_RECORD = "com.jyhklam.voi2tx.action.RECORD"
    const val ACTION_TYPE = "com.jyhklam.voi2tx.action.TYPE"

    fun intent(context: Context, action: String): Intent =
        Intent(context, MainActivity::class.java)
            .setAction(action)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    fun pending(context: Context, action: String, requestCode: Int): PendingIntent =
        PendingIntent.getActivity(
            context,
            requestCode,
            intent(context, action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    /** Long-press shortcuts on the launcher icon. Dynamic, so they follow the build's app ID. */
    fun publishShortcuts(context: Context) {
        val shortcuts = listOf(
            ShortcutInfoCompat.Builder(context, "record")
                .setShortLabel(context.getString(R.string.shortcut_record))
                .setIcon(IconCompat.createWithResource(context, R.drawable.ic_shortcut_mic))
                .setIntent(intent(context, ACTION_RECORD))
                .build(),
            ShortcutInfoCompat.Builder(context, "type")
                .setShortLabel(context.getString(R.string.shortcut_type))
                .setIcon(IconCompat.createWithResource(context, R.drawable.ic_shortcut_keyboard))
                .setIntent(intent(context, ACTION_TYPE))
                .build(),
        )
        runCatching { ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts) }
    }
}

/** One-tap record widget. */
class RecordWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        val views = RemoteViews(context.packageName, R.layout.widget_record).apply {
            setOnClickPendingIntent(R.id.widget_record, CaptureIntents.pending(context, CaptureIntents.ACTION_RECORD, 1))
            setOnClickPendingIntent(R.id.widget_type, CaptureIntents.pending(context, CaptureIntents.ACTION_TYPE, 2))
        }
        appWidgetIds.forEach { manager.updateAppWidget(it, views) }
    }
}

/** Quick Settings tile: pull down the shade, tap, talk. */
class RecordTileService : TileService() {
    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(CaptureIntents.pending(this, CaptureIntents.ACTION_RECORD, 3))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(CaptureIntents.intent(this, CaptureIntents.ACTION_RECORD))
        }
    }
}
