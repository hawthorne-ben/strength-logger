package com.strengthlogger.app.data

import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

/** What you set up and typed in about other sports. */
data class Sports(
    val goals: Map<Kind, SportGoal> = emptyMap(),
    /** Newest first. */
    val cardio: List<Cardio> = emptyList(),
    /** By Strava's id. */
    val commutes: Map<Long, Boolean> = emptyMap(),
    val ftp: Int? = null,
)

/** The sports you can set a goal for, and what that is called. */
val SPORTS = mapOf(Kind.Ride to "Riding", Kind.Climb to "Climbing", Kind.Run to "Running", Kind.Hike to "Hiking", Kind.Yoga to "Yoga")

/** Counted in times, where the others are in hours. */
val Kind.byTimes get() = this == Kind.Climb || this == Kind.Yoga

/** What to start from when you set a goal. */
fun usualGoal(sport: Kind) = when (sport) {
    Kind.Ride -> SportGoal(sport, 4.0, 4)
    Kind.Climb, Kind.Yoga -> SportGoal(sport, 1.0, 7)
    else -> SportGoal(sport, 2.0, 7)
}

val Cardio.label get() = if (indoor && kind == Kind.Ride) "Indoor ride" else kind.name

internal fun Cardio.activity() = Activity(activityId ?: 0, kind.name, "", startedAt, minutes * 60, 0.0, 0.0, indoor = indoor, logged = this)

/**
 * Puts what you typed in between what is on Strava, and leaves out what would be there twice. What
 * went there from here keeps your own version, as that says how hard it was. If something else
 * recorded the same ride after all, that one knows more. Each can only be one of those you typed in.
 */
fun List<Activity>.withOwn(sports: Sports, zone: ZoneId = ZoneId.systemDefault()): List<Activity> {
    val sent = sports.cardio.mapNotNullTo(HashSet()) { it.activityId }
    val others = filter { it.id !in sent }.map { one -> sports.commutes[one.id]?.let { one.copy(ownCommute = it) } ?: one }
    val recorded = others.toMutableList()
    val typed = sports.cardio.map { it.activity() }.filter { mine ->
        val same = recorded.filter { it.isSameAs(mine, zone) }.minByOrNull { abs(it.startedAt - mine.startedAt) }
        if (same != null) recorded -= same
        same == null
    }
    return (others + typed).sortedByDescending { it.startedAt }
}

/**
 * About as long at the same time, or just as long on the same day, since you type it in afterwards. A ride that went
 * somewhere is never one you did indoors, whenever that was: a commute can be left running through it.
 */
private fun Activity.isSameAs(typed: Activity, zone: ZoneId): Boolean {
    if (kind != typed.kind || typed.indoor && !indoor && meters > 0) return false
    val together = startedAt < typed.startedAt + typed.movingSec + SLACK_SEC && typed.startedAt < startedAt + movingSec + SLACK_SEC
    return together && movingSec in typed.movingSec / 2..typed.movingSec * 2 || date(zone) == typed.date(zone) && abs(movingSec - typed.movingSec) <= 0.1 * typed.movingSec
}

private const val SLACK_SEC = 900

/**
 * A short ride to get somewhere. It counts for what you did in a week, but not as a training ride.
 * Without you or Strava saying so, that is under 10 miles, 45 minutes, 1,000 ft and 400 kJ.
 */
val Activity.isCommute: Boolean get() = canBeCommute &&
    (ownCommute ?: (commute || meters < 16_093 && movingSec < 2700 && climbMeters < 300 && (kilojoules ?: 0.0) < 400))

val Activity.canBeCommute get() = !indoor && sport in setOf("Ride", "GravelRide", "EBikeRide")

/** Whether it counts as having done that sport. */
val Activity.isTraining get() = !isCommute && kind != Kind.Walk

/** Whether [effort] knows how hard it was, and not only how big. */
fun Activity.knowsEffort(ftp: Int?) = logged != null || ftp != null && watts != null

private const val BIG_RIDE = 60.0
private const val SMALL_RIDE = 35.0

/** How hard a ride was, if you said so or there are watts to go by. Otherwise by how big it was, from its work or its time and climbing. */
fun Activity.effort(ftp: Int?): Effort? = logged?.effort ?: if (kind != Kind.Ride) null else if (ftp == null || watts == null) load(ftp).let {
    if (it >= BIG_RIDE) Effort.Hard else if (it >= SMALL_RIDE) Effort.Moderate else Effort.Easy
} else when (watts / ftp.toDouble()) {
    in 0.0..<0.75 -> Effort.Easy
    in 0.75..<0.85 -> Effort.Moderate
    else -> Effort.Hard
}

private val LEGS = setOf("Quads", "Glutes", "Calves")
private val LEGS_DOWNHILL = LEGS + "Tibialis"
private val RUNNING = setOf("Quads", "Calves", "Tibialis")

/**
 * The muscles it leaves too tired to lift with, and for how many days counting its own. Only what is
 * hard on the legs: long and flat isn't, and neither are commutes.
 */
private val Activity.strain: Pair<Set<String>, Int> get() {
    val none = emptySet<String>() to 0
    val kj = kilojoules ?: 0.0
    val min = movingSec / 60
    return when (kind) {
        Kind.Ride -> when {
            isCommute -> none
            kj > 1400 || climbMeters > 900 -> LEGS to 2
            kj > 800 || climbMeters > 450 -> LEGS to 1
            logged?.effort == Effort.Hard || logged?.effort == Effort.Moderate && min >= 75 -> LEGS to 1
            else -> none
        }
        Kind.Run -> if (min >= 45) RUNNING to 1 else none
        Kind.Hike -> if (climbMeters > 900) LEGS_DOWNHILL to 2 else if (climbMeters >= 450 || min >= 120) LEGS_DOWNHILL to 1 else none
        else -> none
    }
}

/** The muscles that are still tired on [day]. */
fun Activity.strainOn(day: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Set<String> =
    strain.let { (muscles, days) -> if (day.toEpochDay() - date(zone).toEpochDay() in 0 until days) muscles else emptySet() }

/** How much of [sport] there was from [from] to [to]: hours, or times if it is counted that way. */
fun amountOf(sport: Kind, sessions: List<PastSession>, activities: List<Activity>, from: LocalDate, to: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Double {
    val done = activities.filter { it.kind == sport && it.date(zone) in from..to }
    if (!sport.byTimes) return done.sumOf { it.movingSec } / 3600.0
    return done.size.toDouble() + sessions.count { it.session.day(zone) in from..to && it.had(sport) }
}

val PastSession.isClimbing get() = sets.any { it.isClimb && it.done }

/** Whether that was part of this workout. */
fun PastSession.had(sport: Kind) = when (sport) { Kind.Climb -> isClimbing; Kind.Yoga -> isYoga; else -> false }
