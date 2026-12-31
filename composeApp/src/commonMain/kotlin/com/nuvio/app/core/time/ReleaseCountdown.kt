package com.nuvio.app.core.time

/**
 * Countdown ate o lancamento de um episodio. [hasExactTime] separa
 * timestamp com hora (countdown em horas/minutos e honesto) de data
 * so-dia, que o parser resolve p/ meia-noite UTC — nesse caso so o
 * dia conta, nunca uma hora inventada.
 */
data class ReleaseCountdown(
    val days: Long,
    val hours: Long,
    val minutes: Long,
    val hasExactTime: Boolean,
)

private val ExactReleaseTimeRegex = Regex("""^\d{4}-\d{2}-\d{2}[T ]\d{2}:\d{2}""")

fun releaseHasExactTime(released: String?): Boolean =
    released?.trim()?.let { ExactReleaseTimeRegex.containsMatchIn(it) } == true

/**
 * Countdown decomposto; null se ja saiu. Com hora exata,
 * dias/horas/minutos sao do instante real (minutos arredondam p/
 * cima, p/ nunca mostrar "0min" antes de sair). Sem hora (data
 * so-dia), [ReleaseCountdown.days] e quantos dias de calendario
 * faltam a partir de [todayEpochDay] e horas/minutos ficam zerados —
 * quem formata usa so o dia.
 */
fun releaseCountdown(
    releasedAt: Long,
    hasExactTime: Boolean,
    nowMs: Long,
    todayEpochDay: Long,
    releaseEpochDay: Long,
): ReleaseCountdown? {
    if (releasedAt <= nowMs) return null
    if (!hasExactTime) {
        val days = releaseEpochDay - todayEpochDay
        if (days < 0L) return null
        return ReleaseCountdown(days = days, hours = 0L, minutes = 0L, hasExactTime = false)
    }
    val totalMinutes = (releasedAt - nowMs + 59_999L) / 60_000L
    return ReleaseCountdown(
        days = totalMinutes / (24L * 60L),
        hours = (totalMinutes / 60L) % 24L,
        minutes = totalMinutes % 60L,
        hasExactTime = true,
    )
}
