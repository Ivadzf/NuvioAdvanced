package com.nuvio.app.features.livetv

import com.nuvio.app.core.storage.ProfileScopedKey
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSDate
import platform.Foundation.NSUserDefaults
import platform.Foundation.timeIntervalSince1970
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionBadge
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNAuthorizationStatusAuthorized
import platform.UserNotifications.UNAuthorizationStatusProvisional
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNTimeIntervalNotificationTrigger
import platform.UserNotifications.UNUserNotificationCenter
import kotlin.coroutines.resume

// Lembrete de programa no iOS: mesmo desenho do aviso de episodio
// (UNUserNotificationCenter, userInfo "deeplink"). O toque segue o
// delegate que o app ja usa p/ notificacao; sem ele, o aviso so abre o app.
internal actual object LiveTvReminderPlatform {
    private const val scheduledIdsKey = "live_tv_reminder_scheduled_ids"
    private const val identifierPrefix = "live_tv_reminder:"
    private const val maxPendingNotifications = 60

    actual suspend fun notificationsAuthorized(): Boolean = suspendCancellableCoroutine { continuation ->
        UNUserNotificationCenter.currentNotificationCenter().getNotificationSettingsWithCompletionHandler { settings ->
            val status = settings?.authorizationStatus
            continuation.resume(
                status == UNAuthorizationStatusAuthorized || status == UNAuthorizationStatusProvisional,
            )
        }
    }

    actual suspend fun requestAuthorization(): Boolean = suspendCancellableCoroutine { continuation ->
        UNUserNotificationCenter.currentNotificationCenter().requestAuthorizationWithOptions(
            options = UNAuthorizationOptionAlert or UNAuthorizationOptionSound or UNAuthorizationOptionBadge,
        ) { granted, _ ->
            continuation.resume(granted)
        }
    }

    actual suspend fun scheduleReminders(requests: List<LiveTvReminderNotificationRequest>) {
        val center = UNUserNotificationCenter.currentNotificationCenter()
        val nowSeconds = NSDate().timeIntervalSince1970
        val upcoming = requests
            .filter { it.triggerMillis / 1000.0 > nowSeconds }
            .sortedBy { it.triggerMillis }
            .take(maxPendingNotifications)
        val upcomingIds = upcoming.mapTo(hashSetOf()) { identifierPrefix + it.reminderId }
        val staleIds = trackedScheduledIds().filter { it !in upcomingIds }
        if (staleIds.isNotEmpty()) {
            center.removePendingNotificationRequestsWithIdentifiers(staleIds)
        }
        val scheduledIds = mutableListOf<String>()
        for (request in upcoming) {
            val identifier = identifierPrefix + request.reminderId
            val content = UNMutableNotificationContent().apply {
                setTitle(request.title)
                setBody(request.body)
                setUserInfo(mapOf("deeplink" to request.deepLinkUrl))
            }
            val trigger = UNTimeIntervalNotificationTrigger.triggerWithTimeInterval(
                timeInterval = (request.triggerMillis / 1000.0 - nowSeconds).coerceAtLeast(1.0),
                repeats = false,
            )
            val notificationRequest = UNNotificationRequest.requestWithIdentifier(
                identifier = identifier,
                content = content,
                trigger = trigger,
            )
            if (addRequest(notificationRequest)) {
                scheduledIds += identifier
            }
        }
        NSUserDefaults.standardUserDefaults.setObject(
            scheduledIds.joinToString(separator = "|"),
            forKey = ProfileScopedKey.of(scheduledIdsKey),
        )
    }

    private suspend fun addRequest(request: UNNotificationRequest): Boolean =
        suspendCancellableCoroutine { continuation ->
            UNUserNotificationCenter.currentNotificationCenter().addNotificationRequest(request) { error ->
                continuation.resume(error == null)
            }
        }

    private fun trackedScheduledIds(): List<String> =
        NSUserDefaults.standardUserDefaults
            .stringForKey(ProfileScopedKey.of(scheduledIdsKey))
            ?.split('|')
            ?.filter { it.isNotBlank() }
            .orEmpty()
}
