package com.nuvio.app.features.livetv

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.app.PendingIntent
import com.nuvio.app.features.addons.AddonHttpClientProvider
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.AddonStorage
import com.nuvio.app.features.downloads.DownloadNetworkGuard
import com.nuvio.app.features.downloads.DownloadsPlatformDownloader
import com.nuvio.app.features.downloads.DownloadsSettingsStorage
import com.nuvio.app.features.downloads.DownloadsStorage
import com.nuvio.app.features.downloads.DownloadsStoragePlatform
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.profiles.ProfileStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

// Regras de gravacao no Android: alarme exato p/ o proximo disparo
// (mesmo padrao dos lembretes de programa) + receiver de boot. O
// alarme acorda o processo e o receiver inicializa o minimo p/
// carregar canais/grade do perfil ativo e disparar pelo mesmo
// caminho do player. E melhor esforco: fabricante, Doze e falta de
// permissao de alarme exato podem atrasar/barrar — nesse caso a
// regra perdida vira aviso na lista de regras ao abrir o app, nunca
// some em silencio. O proximo disparo fica guardado em prefs
// proprias (so o horario, sem credencial) p/ reagendar no boot sem
// depender do perfil carregado.
internal actual object LiveTvRecordingRulePlatform {
    private const val alarmRequestCode = 4613
    private const val preferencesName = "nuvio_live_tv_recording_rules"
    private const val nextTriggerKey = "next_trigger_millis"
    internal const val alarmAction = "com.nuvio.app.action.LIVE_TV_RECORDING_RULE_ALARM"

    @Volatile
    private var appContext: Context? = null

    fun initialize(context: Context) {
        appContext = context.applicationContext
    }

    actual fun scheduleNext(triggerMillis: Long?): Boolean {
        val context = appContext ?: return false
        // Alarme/prefs que falham viram "nao agendado" (o vigia de
        // 30s com o app aberto continua), nunca crash de quem chama.
        return runCatching {
            val preferences = context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
            if (triggerMillis == null) {
                preferences.edit().remove(nextTriggerKey).apply()
                alarmManager(context)?.cancel(alarmPendingIntent(context))
                true
            } else {
                preferences.edit().putLong(nextTriggerKey, triggerMillis).apply()
                scheduleAlarm(context, triggerMillis)
            }
        }.getOrDefault(false)
    }

    internal fun rescheduleStored(context: Context) {
        runCatching {
            initialize(context)
            // Tipo corrompido na pref (ClassCast) le como 0: sem
            // alarme ate o proximo tick reagendar, receiver nao cai.
            val triggerMillis = runCatching {
                context
                    .getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
                    .getLong(nextTriggerKey, 0L)
            }.getOrDefault(0L)
            if (triggerMillis > System.currentTimeMillis()) {
                scheduleAlarm(context, triggerMillis)
            }
        }
    }

    private fun alarmManager(context: Context): AlarmManager? =
        context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager

    private fun scheduleAlarm(context: Context, triggerMillis: Long): Boolean {
        val alarmManager = alarmManager(context) ?: return false
        val pendingIntent = alarmPendingIntent(context)
        val canUseExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            alarmManager.canScheduleExactAlarms()
        return try {
            if (canUseExact) {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerMillis,
                    pendingIntent,
                )
            } else {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerMillis,
                    pendingIntent,
                )
            }
            true
        } catch (error: Throwable) {
            runCatching {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerMillis,
                    pendingIntent,
                )
            }.isSuccess
        }
    }

    private fun alarmPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, LiveTvRecordingRuleReceiver::class.java).apply {
            action = alarmAction
        }
        return PendingIntent.getBroadcast(
            context,
            alarmRequestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /**
     * Processo acordado pelo alarme/boot: inicializa os storages que
     * canais, grade, addons e downloads leem, resolve o perfil ativo
     * do cache local e acorda o vigia das regras. Cada passo e
     * isolado: falha de um nao derruba o receiver.
     */
    internal suspend fun wakeFromBackground(context: Context) {
        val appContext = context.applicationContext
        initialize(appContext)
        runCatching { ProfileStorage.initialize(appContext) }
        runCatching { LiveTvStorage.initialize(appContext) }
        runCatching { AddonStorage.initialize(appContext) }
        runCatching { AddonHttpClientProvider.initialize(appContext) }
        runCatching { DownloadsStorage.initialize(appContext) }
        runCatching { LiveTvPlaylistFilePlatform.initialize(appContext) }
        runCatching { DownloadsStoragePlatform.initialize(appContext) }
        runCatching { DownloadsPlatformDownloader.initialize(appContext) }
        runCatching { DownloadsSettingsStorage.initialize(appContext) }
        runCatching { DownloadNetworkGuard.initialize(appContext) }
        runCatching { ProfileRepository.loadCachedProfiles() }
        runCatching { AddonRepository.initialize() }
        runCatching { LiveTvRepository.ensureChannelsLoaded() }
        runCatching { LiveTvRecordingRulesRepository.wake() }
        // Espera canais/grade chegarem p/ o disparo nao morrer com o
        // receiver; o vigia de 30s continua enquanto o processo viver.
        withTimeoutOrNull(25_000L) {
            while (true) {
                val live = LiveTvRepository.uiState.value
                if (live.channels.isNotEmpty() && live.epgPrograms.isNotEmpty()) break
                delay(500L)
            }
        }
        runCatching { LiveTvRecordingRulesRepository.wake() }
        delay(1_000L)
    }
}

class LiveTvRecordingRuleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val appContext = context.applicationContext
        when (intent?.action) {
            LiveTvRecordingRulePlatform.alarmAction -> Unit
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            "android.intent.action.QUICKBOOT_POWERON",
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED",
            -> {
                LiveTvRecordingRulePlatform.rescheduleStored(appContext)
            }
            else -> return
        }
        val pendingResult = goAsync()
        receiverScope.launch {
            try {
                withTimeoutOrNull(30_000L) {
                    LiveTvRecordingRulePlatform.wakeFromBackground(appContext)
                }
            } catch (error: Throwable) {
                // Regra perdida vira aviso na lista; receiver nao cai.
            } finally {
                pendingResult.finish()
            }
        }
    }

    private companion object {
        val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
