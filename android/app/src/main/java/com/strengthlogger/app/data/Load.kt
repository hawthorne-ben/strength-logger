package com.strengthlogger.app.data

import java.time.LocalDate
import java.time.ZoneId

/*
 * How much everything together took out of you, in one unit: 100 is about the most you would do in a
 * day, like three hours in the hills. The numbers are estimates, to compare your days with each other.
 */

private val LOWER = setOf("Quads", "Hamstrings", "Glutes", "Adductors", "Lower back")

/** For one hard set: most for what works the legs and back together, least for a single muscle. */
private fun Exercise.loadPerSet(weightLb: Double): Double = when {
    ExerciseLibrary.bodyShare(name) == 1.0 && weightLb > 0 && !ExerciseLibrary.isAssisted(name) -> 5.5
    shares.values.sum() < 1.75 -> 1.5
    shares.filterKeys { it in LOWER }.values.sum() >= 1 -> 5.5
    else -> 3.0
}

private fun SessionSet.climbLoad(): Double {
    val (hard, easy) = when (exercise) {
        Climbing.BOULDERING -> 4.0 to 1.0
        Climbing.TOP_ROPE -> 6.5 to 2.0
        else -> 7.5 to 2.0
    }
    return if (climbCredit > 0) climbCredit * hard else easy
}

fun PastSession.load(exercises: Map<String, Exercise>): Double =
    hardSets.lifting().sumOf { exercises[it.exercise.lowercase()]?.loadPerSet(it.weightLb) ?: 1.5 } + sets.climbing().filter { it.done }.sumOf { it.climbLoad() }

/** By power if it was measured, else by how hard you said it was, else by time and climbing. */
fun Activity.load(ftp: Int? = null): Double {
    val min = movingSec / 60.0
    val up = 3 * climbMeters / 100
    fun by(easy: Double, moderate: Double, hard: Double) = when (logged?.effort) { Effort.Easy -> easy; Effort.Hard -> hard; else -> moderate } * min
    return when (kind) {
        Kind.Ride -> when {
            // Training stress: an hour at the most you can keep up is 100.
            ftp != null && watts != null -> 0.65 * 100 * movingSec / 3600 * (watts / ftp.toDouble()).let { it * it }
            kilojoules != null -> kilojoules / 18
            logged != null -> by(0.5, 0.7, 0.95)
            else -> 0.45 * min + up
        }
        Kind.Run -> by(0.9, 1.1, 1.3) + up
        Kind.Hike, Kind.Walk -> if (logged != null) by(0.25, 0.4, 0.6) else 0.25 * min + up
        Kind.Lift -> 0.65 * min
        Kind.Climb -> 0.4 * min
        Kind.Other -> 0.3 * min
    }
}

enum class LoadState { Light, Usual, Heavy }

private const val DAYS = 3L
private const val LIGHT = 0.7
private const val HEAVY = 1.3

data class Load(
    /** Of the last three days. */
    val recent: Double, val from: LocalDate, val to: LocalDate,
    /** Three days of an average one in the four weeks before that. Null with less than two weeks to go by. */
    val average: Double?, val state: LoadState?,
) {
    val usual get() = average?.let { LIGHT * it..HEAVY * it }
}

fun Stats.loadByDay(activities: List<Activity>, exercises: List<Exercise>, ftp: Int? = null, zone: ZoneId = ZoneId.systemDefault()): Map<LocalDate, Double> {
    val known = exercises.associateBy { it.name.lowercase() }
    return (sessions.map { it.session.day(zone) to it.load(known) } + activities.map { it.date(zone) to it.load(ftp) })
        .groupBy({ it.first }, { it.second }).mapValues { it.value.sum() }
}

/**
 * The last three days next to what is usual. Today only counts once you have done something, so
 * that a morning isn't a rest day. Rides go back further than lifting here does at first, and would
 * make the lifting look like a lot, so what is usual starts where the lifting does.
 */
fun Stats.load(
    activities: List<Activity>, exercises: List<Exercise>, ftp: Int? = null, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault(),
): Load {
    val byDay = loadByDay(activities, exercises, ftp, zone)
    fun on(day: LocalDate) = byDay[day] ?: 0.0
    val to = if (on(today) > 0) today else today.minusDays(1)
    val from = to.minusDays(DAYS - 1)
    val recent = (0 until DAYS).sumOf { on(to.minusDays(it)) }
    val first = sessions.minOfOrNull { it.session.day(zone) } ?: activities.minOfOrNull { it.date(zone) }
    val start = first?.let { maxOf(it, from.minusDays(28)) }
    val average = if (start == null || start > to.minusDays(13)) null else {
        val days = from.toEpochDay() - start.toEpochDay()
        (1..days).sumOf { on(from.minusDays(it)) } / days * DAYS
    }?.takeIf { it > 0 }
    val state = when {
        (0L..1L).any { on(to.minusDays(it)) >= 120 } || on(to) >= 80 && on(to.minusDays(1)) >= 80 -> LoadState.Heavy
        average == null -> null
        recent < LIGHT * average -> LoadState.Light
        recent > HEAVY * average -> LoadState.Heavy
        else -> LoadState.Usual
    }
    return Load(recent, from, to, average, state)
}
