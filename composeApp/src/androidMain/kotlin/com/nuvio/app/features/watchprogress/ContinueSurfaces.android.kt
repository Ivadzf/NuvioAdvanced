package com.nuvio.app.features.watchprogress

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.net.Uri
import android.os.Build
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import com.nuvio.app.LinkActivity
import com.nuvio.app.R
import com.nuvio.app.core.deeplink.buildMetaDeepLinkUrl

/**
 * Superficies do sistema p/ "continuar assistindo":
 *
 * - Widget da tela inicial (RemoteViews classico, sem dependencia nova):
 *   ate 4 itens em andamento; tocar abre a ficha do titulo no app.
 * - Watch Next do Android TV (TvContract, framework): os mesmos itens
 *   viram recomendacao do sistema onde o provedor existe (TV e alguns
 *   launchers). No celular sem provedor, tudo vira no-op silencioso.
 *
 * Quem alimenta e o [ContinueSurfacesSync], chamado quando o progresso
 * muda com o app aberto. O widget le um snapshot em SharedPreferences,
 * entao funciona com o app fechado. So entram filme/serie com id de
 * catalogo: magnet, TV ao vivo e nuvem ficam fora (sem ficha p/ abrir).
 */
internal object ContinueSurfacesSync {
    private const val PREFS_NAME = "continue_widget_snapshot"
    private const val KEY_COUNT = "count"
    private const val MAX_ITEMS = 4
    private const val MAX_WATCH_NEXT = 10

    fun sync(context: Context, entries: List<WatchProgressEntry>) {
        val appContext = context.applicationContext
        val continueEntries = entries
            .filter { entry -> entry.isCatalogContinueEntry() }
            .sortedByDescending { entry -> entry.lastUpdatedEpochMs }
        runCatching { writeWidgetSnapshot(appContext, continueEntries.take(MAX_ITEMS)) }
            .onFailure { error -> Log.w(TAG, "Widget snapshot failed", error) }
        runCatching { refreshWidgets(appContext) }
            .onFailure { error -> Log.w(TAG, "Widget refresh failed", error) }
        runCatching { syncWatchNext(appContext, continueEntries.take(MAX_WATCH_NEXT)) }
            .onFailure { error -> Log.w(TAG, "Watch Next sync failed", error) }
    }

    private fun WatchProgressEntry.isCatalogContinueEntry(): Boolean {
        val type = parentMetaType.lowercase()
        return (type == "movie" || type == "series") &&
            parentMetaId.isNotBlank() &&
            title.isNotBlank() &&
            isResumable
    }

    private fun writeWidgetSnapshot(context: Context, entries: List<WatchProgressEntry>) {
        val editor = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
        editor.clear()
        editor.putInt(KEY_COUNT, entries.size)
        entries.forEachIndexed { index, entry ->
            editor.putString("title_$index", entry.title)
            editor.putString("subtitle_$index", entry.continueSubtitle(context))
            editor.putInt("progress_$index", entry.progressPercentInt())
            editor.putString(
                "link_$index",
                buildMetaDeepLinkUrl(entry.parentMetaType.lowercase(), entry.parentMetaId),
            )
        }
        editor.apply()
    }

    private fun refreshWidgets(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(
            ComponentName(context, ContinueWatchingWidgetProvider::class.java),
        )
        if (ids.isEmpty()) return
        val intent = Intent(context, ContinueWatchingWidgetProvider::class.java).apply {
            action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
        }
        context.sendBroadcast(intent)
    }

    /**
     * Watch Next (API 26+): insere/atualiza os itens atuais e apaga os
     * nossos que sairam da lista. Sem provedor de TV no aparelho a query
     * devolve null ou lanca — os dois viram no-op pelo runCatching de
     * quem chama.
     */
    private fun syncWatchNext(context: Context, entries: List<WatchProgressEntry>) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val resolver = context.contentResolver
        val uri = TvContract.WatchNextPrograms.CONTENT_URI
        val existingIds = mutableMapOf<String, Long>()
        resolver.query(
            uri,
            arrayOf(
                TvContract.WatchNextPrograms._ID,
                TvContract.WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID,
            ),
            null,
            null,
            null,
        )?.use { cursor ->
            val idIndex = cursor.getColumnIndex(TvContract.WatchNextPrograms._ID)
            val providerIdIndex = cursor.getColumnIndex(
                TvContract.WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID,
            )
            if (idIndex < 0 || providerIdIndex < 0) return
            while (cursor.moveToNext()) {
                val providerId = cursor.getString(providerIdIndex) ?: continue
                existingIds[providerId] = cursor.getLong(idIndex)
            }
        } ?: return

        val wantedIds = mutableSetOf<String>()
        for (entry in entries) {
            val providerId = entry.watchNextProviderId()
            wantedIds.add(providerId)
            val values = entry.toWatchNextValues()
            val existingId = existingIds[providerId]
            if (existingId == null) {
                resolver.insert(uri, values)
            } else {
                resolver.update(
                    TvContract.buildWatchNextProgramUri(existingId),
                    values,
                    null,
                    null,
                )
            }
        }
        for ((providerId, rowId) in existingIds) {
            if (providerId !in wantedIds) {
                resolver.delete(TvContract.buildWatchNextProgramUri(rowId), null, null)
            }
        }
    }

    private fun WatchProgressEntry.watchNextProviderId(): String =
        "nuvio:${parentMetaType.lowercase()}:$parentMetaId:$videoId"

    private fun WatchProgressEntry.toWatchNextValues(): ContentValues {
        val isEpisode = seasonNumber != null && episodeNumber != null
        return ContentValues().apply {
            put(
                TvContract.WatchNextPrograms.COLUMN_TYPE,
                if (isEpisode) {
                    TvContract.WatchNextPrograms.TYPE_TV_EPISODE
                } else {
                    TvContract.WatchNextPrograms.TYPE_MOVIE
                },
            )
            put(
                TvContract.WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE,
                TvContract.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE,
            )
            put(TvContract.WatchNextPrograms.COLUMN_TITLE, title)
            episodeTitle?.takeIf(String::isNotBlank)?.let { episode ->
                put(TvContract.WatchNextPrograms.COLUMN_EPISODE_TITLE, episode)
            }
            seasonNumber?.let { season ->
                put(
                    TvContract.WatchNextPrograms.COLUMN_SEASON_DISPLAY_NUMBER,
                    season.toString(),
                )
            }
            episodeNumber?.let { episode ->
                put(
                    TvContract.WatchNextPrograms.COLUMN_EPISODE_DISPLAY_NUMBER,
                    episode.toString(),
                )
            }
            pauseDescription?.takeIf(String::isNotBlank)?.let { description ->
                put(TvContract.WatchNextPrograms.COLUMN_SHORT_DESCRIPTION, description)
            }
            (background ?: poster ?: episodeThumbnail)
                ?.takeIf { it.startsWith("http") }
                ?.let { art ->
                    put(TvContract.WatchNextPrograms.COLUMN_POSTER_ART_URI, art)
                }
            put(
                TvContract.WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID,
                watchNextProviderId(),
            )
            put(
                TvContract.WatchNextPrograms.COLUMN_INTENT_URI,
                buildMetaDeepLinkUrl(parentMetaType.lowercase(), parentMetaId),
            )
            put(
                TvContract.WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS,
                lastPositionMs.coerceAtLeast(0L),
            )
            if (durationMs > 0L) {
                put(TvContract.WatchNextPrograms.COLUMN_DURATION_MILLIS, durationMs)
            }
            put(
                TvContract.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS,
                lastUpdatedEpochMs,
            )
            put(TvContract.WatchNextPrograms.COLUMN_BROWSABLE, 1)
        }
    }

    private fun WatchProgressEntry.progressPercentInt(): Int =
        (progressFraction * 100f).toInt().coerceIn(0, 100)

    private fun WatchProgressEntry.continueSubtitle(context: Context): String {
        val episodeCode = if (seasonNumber != null && episodeNumber != null) {
            "T$seasonNumber" + "E$episodeNumber"
        } else {
            null
        }
        val watched = context.getString(
            R.string.widget_continue_watched_percent,
            progressPercentInt(),
        )
        return listOfNotNull(episodeCode, episodeTitle?.takeIf(String::isNotBlank), watched)
            .joinToString(" · ")
    }

    private const val TAG = "ContinueSurfaces"
}

class ContinueWatchingWidgetProvider : AppWidgetProvider() {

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
        val views = RemoteViews(context.packageName, R.layout.widget_continue)
        val prefs = context.getSharedPreferences(
            "continue_widget_snapshot",
            Context.MODE_PRIVATE,
        )
        val count = prefs.getInt("count", 0).coerceIn(0, ROW_IDS.size)
        views.setViewVisibility(
            R.id.widget_continue_empty,
            if (count == 0) View.VISIBLE else View.GONE,
        )
        views.setOnClickPendingIntent(
            R.id.widget_continue_root,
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
                views.setTextViewText(
                    SUBTITLE_IDS[index],
                    prefs.getString("subtitle_$index", "").orEmpty(),
                )
                views.setProgressBar(
                    PROGRESS_IDS[index],
                    100,
                    prefs.getInt("progress_$index", 0).coerceIn(0, 100),
                    false,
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
            R.id.widget_continue_row_0,
            R.id.widget_continue_row_1,
            R.id.widget_continue_row_2,
            R.id.widget_continue_row_3,
        )
        val TITLE_IDS = intArrayOf(
            R.id.widget_continue_title_0,
            R.id.widget_continue_title_1,
            R.id.widget_continue_title_2,
            R.id.widget_continue_title_3,
        )
        val SUBTITLE_IDS = intArrayOf(
            R.id.widget_continue_subtitle_0,
            R.id.widget_continue_subtitle_1,
            R.id.widget_continue_subtitle_2,
            R.id.widget_continue_subtitle_3,
        )
        val PROGRESS_IDS = intArrayOf(
            R.id.widget_continue_progress_0,
            R.id.widget_continue_progress_1,
            R.id.widget_continue_progress_2,
            R.id.widget_continue_progress_3,
        )
    }
}
