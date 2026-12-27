package com.nuvio.app.features.party.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.nuvio.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

private const val PARTY_VOICE_TAG = "NuvioPartyVoice"
private const val PARTY_VOICE_CHANNEL_ID = "nuvio_party_voice"
private const val PARTY_VOICE_NOTIFICATION_ID = 0x5650
private const val ACTION_START = "com.nuvio.app.partyvoice.START"
private const val ACTION_TOGGLE_MUTE = "com.nuvio.app.partyvoice.TOGGLE_MUTE"
private const val ACTION_LEAVE = "com.nuvio.app.partyvoice.LEAVE"
private const val EXTRA_LISTEN_ONLY = "com.nuvio.app.partyvoice.LISTEN_ONLY"

/**
 * Foreground service da voz enquanto ela está ligada: tipo
 * mediaPlayback|microphone (só mediaPlayback no só-ouvir, sem
 * RECORD_AUDIO), para minimizar o app não matar o microfone.
 * Separado do PlayerNowPlayingService porque aquele só existe com a
 * notificação do player publicada; a voz precisa do serviço mesmo com
 * o filme pausado. Notificação com mutar/sair da voz.
 */
class PartyVoiceService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var listenOnly: Boolean = false
    private var observing: Boolean = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE_MUTE -> {
                val state = PartyVoiceController.state.value
                if (state.joined && !state.listenOnly && !state.pushToTalkMode) {
                    PartyVoiceController.setMuted(!state.muted)
                }
                notifyCurrent()
                return START_NOT_STICKY
            }
            ACTION_LEAVE -> {
                PartyVoiceController.leave()
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                listenOnly = intent?.getBooleanExtra(EXTRA_LISTEN_ONLY, false) ?: false
            }
        }
        createChannel()
        val started = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val type = if (listenOnly) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                } else {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                }
                startForeground(PARTY_VOICE_NOTIFICATION_ID, buildNotification(), type)
            } else {
                startForeground(PARTY_VOICE_NOTIFICATION_ID, buildNotification())
            }
        }.onFailure { error ->
            Log.w(PARTY_VOICE_TAG, "Unable to promote party voice service", error)
        }.isSuccess
        if (!started) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        observeState()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        super.onDestroy()
    }

    private fun observeState() {
        if (observing) return
        observing = true
        scope.launch {
            PartyVoiceController.state.collect { state ->
                if (!state.joined && !state.joining) {
                    stopSelf()
                } else {
                    notifyCurrent()
                }
            }
        }
    }

    private fun notifyCurrent() {
        runCatching {
            getSystemService(NotificationManager::class.java)
                ?.notify(PARTY_VOICE_NOTIFICATION_ID, buildNotification())
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(PARTY_VOICE_CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                PARTY_VOICE_CHANNEL_ID,
                getString(R.string.party_voice_notification_channel),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
    }

    private fun buildNotification(): Notification {
        val state = PartyVoiceController.state.value
        val textRes = when {
            state.listenOnly || listenOnly -> R.string.party_voice_notification_listen_only
            state.muted && !state.pushToTalkHeld -> R.string.party_voice_notification_muted
            else -> R.string.party_voice_notification_live
        }
        val builder = NotificationCompat.Builder(this, PARTY_VOICE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_small)
            .setContentTitle(getString(R.string.party_voice_notification_title))
            .setContentText(getString(textRes))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_CALL)
        if (!state.listenOnly && !listenOnly) {
            builder.addAction(
                0,
                getString(
                    if (state.muted) {
                        R.string.party_voice_notification_unmute
                    } else {
                        R.string.party_voice_notification_mute
                    },
                ),
                servicePendingIntent(ACTION_TOGGLE_MUTE, requestCode = 1),
            )
        }
        builder.addAction(
            0,
            getString(R.string.party_voice_notification_leave),
            servicePendingIntent(ACTION_LEAVE, requestCode = 2),
        )
        return builder.build()
    }

    private fun servicePendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, PartyVoiceService::class.java).setAction(action)
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        internal fun start(context: Context, listenOnly: Boolean) {
            val intent = Intent(context, PartyVoiceService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_LISTEN_ONLY, listenOnly)
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.onFailure { error ->
                Log.w(PARTY_VOICE_TAG, "Unable to start party voice service", error)
            }
        }

        internal fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, PartyVoiceService::class.java))
            }
        }
    }
}
