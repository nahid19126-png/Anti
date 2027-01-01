package com.example.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.SettingsRepository
import com.example.hardware.FlashlightController
import com.example.hardware.QuickFlashMode
import com.example.service.RecordingStateHolder
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.math.roundToInt

/**
 * Widget 2 — Flashlight Only (1x1).
 * Strictly toggles ONLY the device torch ON/OFF.
 * Never starts background video recording or accesses the microphone.
 */
class FlashlightOnlyWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (appWidgetId in appWidgetIds) {
            updateWidget(context, appWidgetManager, appWidgetId)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_TOGGLE_FLASHLIGHT_ONLY) {
            val controller = FlashlightController.getInstance(context)
            if (!controller.hasFlashUnit()) {
                Toast.makeText(context, "No flashlight hardware available.", Toast.LENGTH_SHORT).show()
                updateAllWidgets(context)
                return
            }
            if (RecordingStateHolder.status.value.isRecording) {
                Toast.makeText(
                    context,
                    "Camera is busy recording; stop recording to toggle standalone flashlight.",
                    Toast.LENGTH_SHORT
                ).show()
                updateAllWidgets(context)
                return
            }
            val brightness = try {
                runBlocking {
                    SettingsRepository(context.applicationContext).settingsFlow.first().flashlightBrightness
                }
            } catch (_: Exception) {
                0.80f
            }
            controller.toggleFlashlight(brightness = brightness, mode = QuickFlashMode.TORCH)
            updateAllWidgets(context)
        }
    }

    companion object {
        const val ACTION_TOGGLE_FLASHLIGHT_ONLY = "com.example.ACTION_WIDGET_TOGGLE_FLASHLIGHT_ONLY"

        fun updateAllWidgets(context: Context) {
            try {
                val manager = AppWidgetManager.getInstance(context)
                val ids = manager.getAppWidgetIds(
                    ComponentName(context, FlashlightOnlyWidgetProvider::class.java)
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
            val controller = FlashlightController.getInstance(context)
            val isOn = controller.isFlashlightOn.value
            val views = RemoteViews(context.packageName, R.layout.widget_quick_record)
            views.setImageViewResource(R.id.widget_icon, R.drawable.ic_notif_flashlight)
            views.setInt(
                R.id.widget_icon,
                "setColorFilter",
                ContextCompat.getColor(
                    context,
                    if (isOn) R.color.cyan_accent else R.color.text_primary
                )
            )
            val config = WidgetConfigStore.getConfig(
                context,
                appWidgetId,
                WidgetMode.FLASHLIGHT_ONLY
            )
            views.setTextViewText(R.id.widget_label, "Flashlight")
            views.setTextViewText(R.id.widget_sublabel, if (isOn) "Torch ON" else "Torch OFF")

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

            val toggleIntent = Intent(context, FlashlightOnlyWidgetProvider::class.java).apply {
                action = ACTION_TOGGLE_FLASHLIGHT_ONLY
                data = Uri.parse("antiflash://widget/${WidgetMode.FLASHLIGHT_ONLY.name}/$appWidgetId")
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                appWidgetId + 100_000,
                toggleIntent,
                flags
            )
            views.setOnClickPendingIntent(R.id.widget_root, pendingIntent)
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}
