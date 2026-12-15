package com.strengthlogger.app.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** After this many days it's time to weigh yourself again. */
private const val STALE_DAYS = 30

/** What you weighed over time, oldest first. */
class BodyweightLog(val entries: List<Bodyweight> = emptyList()) {
    val latest get() = entries.lastOrNull()

    /** The last one up to that day. Workouts from before the first one go by that. Null if there are none. */
    fun at(epochSec: Long, zone: ZoneId = ZoneId.systemDefault()): Double? {
        val day = "${Instant.ofEpochSecond(epochSec).atZone(zone).toLocalDate()}"
        return (entries.lastOrNull { it.day <= day } ?: entries.firstOrNull())?.weightLb
    }

    fun isStale(today: LocalDate = LocalDate.now()) =
        latest?.let { ChronoUnit.DAYS.between(LocalDate.parse(it.day), today) > STALE_DAYS } ?: false
}
