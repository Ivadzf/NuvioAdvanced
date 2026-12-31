package com.nuvio.app.features.watchprogress

import androidx.compose.runtime.Composable
import com.nuvio.app.core.format.formatShortReleaseDate
import com.nuvio.app.core.time.daysUntilEpisodeRelease
import com.nuvio.app.core.time.isoEpochDay
import com.nuvio.app.core.time.parseEpisodeReleaseEpochMs
import com.nuvio.app.core.time.releaseCountdown
import com.nuvio.app.core.time.releaseHasExactTime
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

@Composable
fun computeAirDateBadgeText(
    releasedIso: String?,
    todayIsoDate: String,
    short: Boolean = false,
): String? {
    if (releasedIso.isNullOrBlank() || todayIsoDate.isBlank()) {
        return null
    }

    val releaseEpoch = parseEpisodeReleaseEpochMs(releasedIso)
    if (releaseEpoch != null && WatchProgressClock.nowEpochMs() >= releaseEpoch) {
        return null
    }

    val daysUntil = daysUntilEpisodeRelease(
        todayIsoDate = todayIsoDate,
        releasedDate = releasedIso,
    ) ?: return null

    // Countdown de verdade quando o lancamento traz hora exata e falta
    // ate 7 dias: "em 2d 5h" / "em 5h 12min" / "em 12min" no lugar do
    // rotulo so-dia. Data so-dia segue hoje/amanha/em N dias — a hora
    // dela e meia-noite UTC do parser, nao um horario real.
    if (releaseEpoch != null && releaseHasExactTime(releasedIso)) {
        val todayEpochDay = isoEpochDay(todayIsoDate)
        val countdown = releaseCountdown(
            releasedAt = releaseEpoch,
            hasExactTime = true,
            nowMs = WatchProgressClock.nowEpochMs(),
            todayEpochDay = todayEpochDay,
            releaseEpochDay = todayEpochDay + daysUntil,
        )
        if (countdown != null && countdown.days <= 7L) {
            return when {
                countdown.days > 0L -> stringResource(
                    if (short) Res.string.cw_airs_in_days_hours_short else Res.string.cw_airs_in_days_hours,
                    countdown.days.toInt(),
                    countdown.hours.toInt(),
                )
                countdown.hours > 0L -> stringResource(
                    if (short) Res.string.cw_airs_in_hours_minutes_short else Res.string.cw_airs_in_hours_minutes,
                    countdown.hours.toInt(),
                    countdown.minutes.toInt(),
                )
                else -> stringResource(
                    if (short) Res.string.cw_airs_in_minutes_short else Res.string.cw_airs_in_minutes,
                    countdown.minutes.toInt().coerceAtLeast(1),
                )
            }
        }
    }

    return when {
        daysUntil < 0 -> null
        daysUntil == 0 -> stringResource(if (short) Res.string.cw_airs_today_short else Res.string.cw_airs_today)
        daysUntil == 1 -> stringResource(if (short) Res.string.cw_airs_tomorrow_short else Res.string.cw_airs_tomorrow)
        daysUntil in 2..7 -> pluralStringResource(
            if (short) Res.plurals.cw_airs_in_days_short else Res.plurals.cw_airs_in_days,
            daysUntil,
            daysUntil,
        )
        else -> {
            val formattedDate = formatShortReleaseDate(releasedIso, todayIsoDate)
            stringResource(if (short) Res.string.cw_airs_date_short else Res.string.cw_airs_date, formattedDate)
        }
    }
}

@Composable
fun computePremiereBadgeText(
    releasedIso: String?,
    todayIsoDate: String,
): String? {
    if (releasedIso.isNullOrBlank() || todayIsoDate.isBlank()) {
        return null
    }

    val releaseEpoch = parseEpisodeReleaseEpochMs(releasedIso)
    if (releaseEpoch != null && WatchProgressClock.nowEpochMs() >= releaseEpoch) {
        return stringResource(Res.string.cw_premiere)
    }

    val daysUntil = daysUntilEpisodeRelease(
        todayIsoDate = todayIsoDate,
        releasedDate = releasedIso,
    ) ?: return null

    return when {
        daysUntil < 0 -> stringResource(Res.string.cw_premiere)
        daysUntil == 0 -> stringResource(Res.string.cw_premiere_today)
        daysUntil == 1 -> stringResource(Res.string.cw_premiere_tomorrow)
        daysUntil in 2..7 -> pluralStringResource(Res.plurals.cw_premiere_in_days, daysUntil, daysUntil)
        else -> {
            val formattedDate = formatShortReleaseDate(releasedIso, todayIsoDate)
            stringResource(Res.string.cw_premiere_date, formattedDate)
        }
    }
}

fun parseReleaseDateToEpochMs(raw: String?): Long? {
    return parseEpisodeReleaseEpochMs(raw)
}

class ReleaseAlertState(
    val isReleaseAlert: Boolean,
    val isNewSeasonRelease: Boolean,
)

fun calculateReleaseAlertState(
    seedLastUpdatedEpochMs: Long,
    seedSeasonNumber: Int?,
    nextSeasonNumber: Int?,
    releasedIso: String?,
    releaseEpochMs: Long? = parseReleaseDateToEpochMs(releasedIso),
    nowEpochMs: Long = WatchProgressClock.nowEpochMs(),
): ReleaseAlertState {
    val releaseEpoch = releaseEpochMs
    val nowMs = nowEpochMs

    if (releaseEpoch == null) {
        return ReleaseAlertState(false, false)
    }

    val hasAired = nowMs >= releaseEpoch
    val sixtyDaysMs = 60L * 24 * 60 * 60 * 1000
    val isReleaseAlert = hasAired &&
        releaseEpoch > seedLastUpdatedEpochMs &&
        (nowMs - releaseEpoch) < sixtyDaysMs

    val isNewSeasonRelease = isReleaseAlert &&
        seedSeasonNumber != null &&
        nextSeasonNumber != null &&
        nextSeasonNumber != seedSeasonNumber

    return ReleaseAlertState(
        isReleaseAlert = isReleaseAlert,
        isNewSeasonRelease = isNewSeasonRelease
    )
}
