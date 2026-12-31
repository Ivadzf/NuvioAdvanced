package com.nuvio.app.features.calendar

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import com.nuvio.app.LinkActivity
import com.nuvio.app.R
import com.nuvio.app.core.deeplink.buildMetaDeepLinkUrl
import com.nuvio.app.core.time.releaseCountdown
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/**
 * Widget Upcoming da tela inicial (RemoteViews classico, mesmo desenho
 * do widget Continuar): ate 4 proximos episodios das series
 * acompanhadas, com countdown. Quem alimenta e o [UpcomingWidgetSync],
 * chamado quando o snapshot do calendario muda com o app aberto — sem
 * rede nova. O widget le o snapshot em SharedPreferences e recalcula
 * o countdown a cada update do sistema (30min), entao funciona com o
 * app fechado. Tocar numa linha abre a ficha da serie.
 */
internal object UpcomingWidgetSync {
    private const val PREFS_NAME = "upcoming_widget_snapshot"
    private const val KEY_COUNT = "count"
    private const val MAX_ITEMS = 4
    private const val TAG = "UpcomingWidget"

    fun sync(context: Context, upcoming: List<UpcomingEpisode>) {
        val appContext = context.applicationContext
        runCatching { writeWidgetSnapshot(appContext, upcoming.take(MAX_ITEMS)) }
            .onFailure { error -> Log.w(TAG, "Widget snapshot failed", error) }
        runCatching { refreshWidgets(appContext) }
            .onFailure { error -> Log.w(TAG, "Widget refresh failed", error) }
    }

    private fun writeWidgetSnapshot(context: Context, upcoming: List<UpcomingEpisode>) {
        val editor = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
        editor.clear()
        editor.putInt(KEY_COUNT, upcoming.size)
        upcoming.forEachIndexed { index, entry ->
            editor.putString("title_$index", entry.name)
            editor.putString("subtitle_$index", entry.upcomingSubtitle())
            editor.putLong("released_at_$index", entry.releasedAt)
            editor.putBoolean("exact_$index", entry.hasExactTime)
            editor.putString(
                "link_$index",
                buildMetaDeepLinkUrl(entry.contentType.lowercase(), entry.contentId),
            )
        }
        editor.apply()
    }

    private fun UpcomingEpisode.upcomingSubtitle(): String =
        listOfNotNull(
            "T$season" + "E$episode",
            episodeTitle?.takeIf(String::isNotBlank),
        ).joinToString(" · ")

    private fun refreshWidgets(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(
            ComponentName(context, UpcomingWidgetProvider::class.java),
        )
        if (ids.isEmpty()) return
        val intent = Intent(context, UpcomingWidgetProvider::class.java).apply {
            action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
        }
        context.sendBroadcast(intent)
    }
}

class UpcomingWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        for (appWidgetId in appWidgetIds) {
            appWidgetManager.updateAppWidget(
                appWidgetId,
                buildRemoteViews(context, appWidgetId),
            )
        }
    }

    private fun buildRemoteViews(context: Context, appWidgetId: Int): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_upcoming)
        val prefs = context.getSharedPreferences(
            "upcoming_widget_snapshot",
            Context.MODE_PRIVATE,
        )
        val count = prefs.getInt("count", 0).coerceIn(0, ROW_IDS.size)
        views.setViewVisibility(
            R.id.widget_upcoming_empty,
            if (count == 0) View.VISIBLE else View.GONE,
        )
        views.setOnClickPendingIntent(
            R.id.widget_upcoming_root,
            openAppPendingIntent(context, appWidgetId, link = null),
        )
        ROW_IDS.forEachIndexed { index, rowId ->
            if (index >= count) {
                views.setViewVisibility(rowId, View.GONE)
            } else {
                views.setViewVisibility(rowId, View.VISIBLE)
                views.setTextViewText(
                    TITLE_IDS[index],
                    prefs.getString("title_$index", "").orEmpty(),
                )
                val base = prefs.getString("subtitle_$index", "").orEmpty()
                val countdown = countdownText(
                    context = context,
                    releasedAt = prefs.getLong("released_at_$index", 0L),
                    hasExactTime = prefs.getBoolean("exact_$index", false),
                )
                views.setTextViewText(
                    SUBTITLE_IDS[index],
                    listOf(base, countdown).filter { it.isNotBlank() }.joinToString(" · "),
                )
                views.setOnClickPendingIntent(
                    rowId,
                    openAppPendingIntent(
                        context,
                        appWidgetId * 10 + index + 1,
                        link = prefs.getString("link_$index", null),
                    ),
                )
            }
        }
        return views
    }

    private fun countdownText(context: Context, releasedAt: Long, hasExactTime: Boolean): String {
        val nowMs = System.currentTimeMillis()
        if (releasedAt <= nowMs) return context.getString(R.string.widget_upcoming_aired)
        val today = LocalDate.now()
        val releaseDay = if (hasExactTime) {
            today
        } else {
            // Data so-dia vira meia-noite UTC no parser: a data UTC do
            // instante e a data de lancamento declarada.
            LocalDate.ofInstant(Instant.ofEpochMilli(releasedAt), ZoneOffset.UTC)
        }
        val countdown = releaseCountdown(
            releasedAt = releasedAt,
            hasExactTime = hasExactTime,
            nowMs = nowMs,
            todayEpochDay = today.toEpochDay(),
            releaseEpochDay = releaseDay.toEpochDay(),
        ) ?: return context.getString(R.string.widget_upcoming_aired)
        return when {
            countdown.hasExactTime && countdown.days > 0L -> context.getString(
                R.string.widget_upcoming_in_days_hours,
                countdown.days.toInt(),
                countdown.hours.toInt(),
            )
            countdown.hasExactTime && countdown.hours > 0L -> context.getString(
                R.string.widget_upcoming_in_hours_minutes,
                countdown.hours.toInt(),
                countdown.minutes.toInt(),
            )
            countdown.hasExactTime -> context.getString(
                R.string.widget_upcoming_in_minutes,
                countdown.minutes.toInt().coerceAtLeast(1),
            )
            countdown.days == 0L -> context.getString(R.string.widget_upcoming_today)
            countdown.days == 1L -> context.getString(R.string.widget_upcoming_tomorrow)
            else -> context.getString(
                R.string.widget_upcoming_in_days,
                ChronoUnit.DAYS.between(today, releaseDay).toInt(),
            )
        }
    }

    private fun openAppPendingIntent(
        context: Context,
        requestCode: Int,
        link: String?,
    ): PendingIntent {
        val intent = Intent(context, LinkActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            if (link != null) {
                data = Uri.parse(link)
            }
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private companion object {
        val ROW_IDS = intArrayOf(
            R.id.widget_upcoming_row_0,
            R.id.widget_upcoming_row_1,
            R.id.widget_upcoming_row_2,
            R.id.widget_upcoming_row_3,
        )
        val TITLE_IDS = intArrayOf(
            R.id.widget_upcoming_title_0,
            R.id.widget_upcoming_title_1,
            R.id.widget_upcoming_title_2,
            R.id.widget_upcoming_title_3,
        )
        val SUBTITLE_IDS = intArrayOf(
            R.id.widget_upcoming_subtitle_0,
            R.id.widget_upcoming_subtitle_1,
            R.id.widget_upcoming_subtitle_2,
            R.id.widget_upcoming_subtitle_3,
        )
    }
}
