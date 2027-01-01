package com.example.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.example.R
import com.example.service.BackgroundRecordService
import com.example.service.RecordingStateHolder
import kotlin.math.roundToInt

/**
 * Widget 3 — Flashlight + Recorder (1x1).
 * Directly toggles background recording + flashlight using the per-appWidgetId configuration.
 */
class FlashlightRecorderWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (appWidgetId in appWidgetIds) {
            updateWidget(context, appWidgetManager, appWidgetId)
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        for (id in appWidgetIds) {
            WidgetConfigStore.deleteConfig(context, id)
        }
    }

    companion object {
        fun updateAllWidgets(context: Context) {
            try {
                val manager = AppWidgetManager.getInstance(context)
                val ids = manager.getAppWidgetIds(
                    ComponentName(context, FlashlightRecorderWidgetProvider::class.java)
                )
                for (id in ids) {
                    updateWidget(context, manager, id)
                }
            } catch (_: Exception) {
            }
        }

        fun updateWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val config = WidgetConfigStore.getConfig(
                context,
                appWidgetId,
                WidgetMode.FLASHLIGHT_RECORDER
            )
            val status = RecordingStateHolder.status.value
            val isRecording = status.isRecording
            val isThisWidgetRecording = isRecording && status.activeWidgetId == appWidgetId

            val views = RemoteViews(context.packageName, R.layout.widget_quick_record)
            views.setImageViewResource(R.id.widget_icon, R.drawable.ic_notif_flashlight)
            views.setInt(
                R.id.widget_icon,
                "setColorFilter",
                ContextCompat.getColor(
                    context,
                    when {
                        isThisWidgetRecording -> R.color.recording_red
                        isRecording -> R.color.cyan_accent
                        else -> R.color.text_primary
                    }
                )
            )
            views.setTextViewText(
                R.id.widget_label,
                if (isRecording) "Stop" else "Flash Rec"
            )
            views.setTextViewText(
                R.id.widget_sublabel,
                if (isThisWidgetRecording) {
                    "REC • ${config.resolution}"
                } else {
                    "${config.resolution} • ${config.fps}"
                }
            )

            val opacity = config.backgroundOpacity.coerceIn(0, 100)
            if (opacity <= 0) {
                views.setViewVisibility(R.id.widget_bg_image, View.INVISIBLE)
                views.setInt(R.id.widget_bg_image, "setImageAlpha", 0)
            } else {
                views.setViewVisibility(R.id.widget_bg_image, View.VISIBLE)
                val alpha255 = ((opacity / 100f) * 255f).roundToInt().coerceIn(1, 255)
                views.setInt(R.id.widget_bg_image, "setImageAlpha", alpha255)
            }
            val tagVisibility = if (config.showTag) View.VISIBLE else View.GONE
            views.setViewVisibility(R.id.widget_label, tagVisibility)
            views.setViewVisibility(R.id.widget_sublabel, tagVisibility)

            // Direct ForegroundService PendingIntent bound uniquely by mode + appWidgetId
            val serviceIntent = Intent(context, BackgroundRecordService::class.java).apply {
                action = BackgroundRecordService.ACTION_TOGGLE_RECORDING
                data = Uri.parse("antiflash://widget/${WidgetMode.FLASHLIGHT_RECORDER.name}/$appWidgetId")
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                putExtra(BackgroundRecordService.EXTRA_WIDGET_MODE, WidgetMode.FLASHLIGHT_RECORDER.name)
                putExtra(BackgroundRecordService.EXTRA_FLASHLIGHT_ENABLED, config.flashlightEnabled)
                putExtra(BackgroundRecordService.EXTRA_RECORD_AUDIO, config.recordAudio)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val pendingIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                PendingIntent.getForegroundService(
                    context,
                    appWidgetId + 50_000,
                    serviceIntent,
                    flags
                )
            } else {
                PendingIntent.getService(context, appWidgetId + 50_000, serviceIntent, flags)
            }
            views.setOnClickPendingIntent(R.id.widget_root, pendingIntent)
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}
