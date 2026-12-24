package com.nuvio.app.features.livetv

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.nuvio.app.features.settings.AppIconPlatform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.live_tv_reminder_channel_description
import nuvio.composeapp.generated.resources.live_tv_reminder_channel_name
import org.jetbrains.compose.resources.getString
import kotlin.coroutines.resume

// Lembrete de programa no Android: mesmo desenho do aviso de episodio
// (AlarmManager p/ o proximo + receiver de boot), com canal e pedidos
// proprios. Sem permissao de alarme exato, cai p/ alarme comum
// (pode atrasar alguns minutos em Doze) em vez de abrir tela de ajuste.
internal actual object LiveTvReminderPlatform {
    private const val permissionRequestCode = 4611
    private const val alarmRequestCode = 4612
    private const val preferencesName = "nuvio_live_tv_reminders"
    private const val requestsKey = "scheduled_reminder_requests"
    private const val channelId = "live_tv_program_reminders"
    internal const val alarmAction = "com.nuvio.app.action.LIVE_TV_REMINDER_ALARM"

    /** Ate quanto tempo depois do disparo ainda vale avisar (programa ja comecou). */
    private const val deliveryGraceMillis = 35L * 60L * 1000L

    @Volatile
    private var appContext: Context? = null
    private var currentActivity: ComponentActivity? = null
    private var pendingPermissionContinuation: kotlin.coroutines.Continuation<Boolean>? = null

    fun initialize(context: Context) {
        appContext = context.applicationContext
        ensureNotificationChannel()
    }

    fun bindActivity(activity: ComponentActivity) {
        currentActivity = activity
    }

    fun unbindActivity(activity: ComponentActivity) {
        if (currentActivity === activity) currentActivity = null
    }

    fun handlePermissionRequestResult(requestCode: Int, grantResults: IntArray): Boolean {
        if (requestCode != permissionRequestCode) return false
        val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
        pendingPermissionContinuation?.resume(granted)
        pendingPermissionContinuation = null
        return true
    }

    actual suspend fun notificationsAuthorized(): Boolean {
        val context = appContext ?: return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val permissionState = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            )
            if (permissionState != PackageManager.PERMISSION_GRANTED) return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    actual suspend fun requestAuthorization(): Boolean {
        val context = appContext ?: return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            ensureNotificationChannel()
            return NotificationManagerCompat.from(context).areNotificationsEnabled()
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            ensureNotificationChannel()
            return true
        }
        val activity = currentActivity ?: return false
        return suspendCancellableCoroutine { continuation ->
            pendingPermissionContinuation = continuation
            ActivityCompat.requestPermissions(
                activity,
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                permissionRequestCode,
            )
        }
    }

    actual suspend fun scheduleReminders(requests: List<LiveTvReminderNotificationRequest>) {
        val context = appContext ?: return
        ensureNotificationChannel()
        storeRequests(context, requests)
        deliverDueAndScheduleNext(context)
    }

    internal fun deliverDueAndScheduleNext(context: Context) {
        initialize(context)
        val appContext = context.applicationContext
        val nowMillis = System.currentTimeMillis()
        val stored = loadRequests(appContext)
        val due = stored.filter {
            it.triggerMillis <= nowMillis && nowMillis <= it.triggerMillis + deliveryGraceMillis
        }
        val remaining = stored.filter { it.triggerMillis > nowMillis }
        storeRequests(appContext, remaining)
        scheduleNextAlarm(appContext, remaining.minOfOrNull { it.triggerMillis })
        if (due.isEmpty()) return
        // Sem permissao o aviso nao aparece, mas o pedido sai da fila do
        // mesmo jeito: lembrete vencido nao fica tentando pra sempre.
        val authorized = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (!authorized || !NotificationManagerCompat.from(appContext).areNotificationsEnabled()) return
        due.forEach { request ->
            runCatching {
                NotificationManagerCompat.from(appContext)
                    .notify(kotlin.math.abs(request.reminderId.hashCode()), buildNotification(appContext, request))
            }
        }
    }

    private fun buildNotification(
        context: Context,
        request: LiveTvReminderNotificationRequest,
    ): android.app.Notification {
        val launchIntent = Intent().apply {
            component = AppIconPlatform.currentLauncherComponent(context)
            action = Intent.ACTION_VIEW
            data = android.net.Uri.parse(request.deepLinkUrl)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            kotlin.math.abs(request.reminderId.hashCode()),
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(context, channelId)
            .setSmallIcon(com.nuvio.app.R.drawable.ic_notification_small)
            .setContentTitle(request.title)
            .setContentText(request.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(request.body))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(pendingIntent)
            .build()
    }

    private fun scheduleNextAlarm(context: Context, triggerMillis: Long?) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pendingIntent = alarmPendingIntent(context)
        if (triggerMillis == null) {
            alarmManager.cancel(pendingIntent)
            return
        }
        val canUseExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            alarmManager.canScheduleExactAlarms()
        try {
            if (canUseExact) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, pendingIntent)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, pendingIntent)
            }
        } catch (error: SecurityException) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, pendingIntent)
        }
    }

    private fun alarmPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, LiveTvReminderReceiver::class.java).apply {
            action = alarmAction
        }
        return PendingIntent.getBroadcast(
            context,
            alarmRequestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun storeRequests(context: Context, requests: List<LiveTvReminderNotificationRequest>) {
        val blob = requests.joinToString("\n") { request ->
            listOf(
                request.reminderId,
                request.title,
                request.body,
                request.triggerMillis.toString(),
                request.deepLinkUrl,
            ).joinToString("\u001F") { field ->
                Base64.encodeToString(field.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            }
        }
        context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
            .edit()
            .putString(requestsKey, blob)
            .commit()
    }

    private fun loadRequests(context: Context): List<LiveTvReminderNotificationRequest> {
        val blob = context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
            .getString(requestsKey, null)
            ?.takeIf { it.isNotBlank() }
            ?: return emptyList()
        return blob.lineSequence().mapNotNull { line ->
            val fields = line.split('\u001F').map { field ->
                runCatching {
                    String(Base64.decode(field, Base64.NO_WRAP), Charsets.UTF_8)
                }.getOrNull()
            }
            val reminderId = fields.getOrNull(0) ?: return@mapNotNull null
            val title = fields.getOrNull(1) ?: return@mapNotNull null
            val body = fields.getOrNull(2) ?: return@mapNotNull null
            val triggerMillis = fields.getOrNull(3)?.toLongOrNull() ?: return@mapNotNull null
            val deepLinkUrl = fields.getOrNull(4) ?: return@mapNotNull null
            LiveTvReminderNotificationRequest(reminderId, title, body, triggerMillis, deepLinkUrl)
        }.toList()
    }

    private fun ensureNotificationChannel() {
        val context = appContext ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE)
            as? NotificationManager ?: return
        if (notificationManager.getNotificationChannel(channelId) != null) return
        val channel = NotificationChannel(
            channelId,
            runBlocking { getString(Res.string.live_tv_reminder_channel_name) },
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = runBlocking { getString(Res.string.live_tv_reminder_channel_description) }
        }
        notificationManager.createNotificationChannel(channel)
    }
}

class LiveTvReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            LiveTvReminderPlatform.alarmAction,
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            "android.intent.action.QUICKBOOT_POWERON",
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED",
            -> Unit
            else -> return
        }
        val appContext = context.applicationContext
        val pendingResult = goAsync()
        receiverScope.launch {
            try {
                withTimeoutOrNull(25_000L) {
                    LiveTvReminderPlatform.deliverDueAndScheduleNext(appContext)
                }
            } catch (error: Throwable) {
                // Aviso perdido nao pode derrubar o processo do receiver.
            } finally {
                pendingResult.finish()
            }
        }
    }

    private companion object {
        val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
