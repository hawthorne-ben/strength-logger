package com.strengthlogger.app.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt

/** What something on Strava is, as far as it matters here. */
enum class Kind { Lift, Ride, Run, Hike, Walk, Climb, Yoga, Other }

/** Something done outside this app, as Strava has it. Only kept for a while: see [com.strengthlogger.app.sync.Activities]. */
data class Activity(
    val id: Long,
    /** Strava's name for the sport, like "GravelRide". */
    val sport: String,
    val name: String,
    val startedAt: Long,
    val movingSec: Int,
    val meters: Double,
    val climbMeters: Double,
    /** Null unless a power meter measured it, as Strava also estimates it for rides without one. */
    val kilojoules: Double? = null,
    /** What the app that sent it calls it. */
    val externalId: String? = null,
    /** Averaged so that hard parts count for more. Null unless measured, like [kilojoules]. */
    val watts: Int? = null,
    val indoor: Boolean = false,
    /** Marked as a commute on Strava. */
    val commute: Boolean = false,
    /** What you said yourself, which wins. */
    val ownCommute: Boolean? = null,
    /** What you typed in, if that is where it is from: it has no distance then. */
    val logged: Cardio? = null,
) {
    val key get() = logged?.id ?: "strava-$id"

    val kind get() = when {
        sport.endsWith("Ride") -> Kind.Ride
        sport.endsWith("Run") -> Kind.Run
        sport == "Hike" -> Kind.Hike
        sport == "Walk" -> Kind.Walk
        sport == "RockClimbing" -> Kind.Climb
        sport == "Yoga" -> Kind.Yoga
        sport == "WeightTraining" -> Kind.Lift
        else -> Kind.Other
    }

    /** "Gravel ride" */
    val label get() = if (indoor && sport == "Ride") "Indoor ride" else sport.replace(Regex("^E(?=[A-Z])"), "E-").replace(Regex("(?<=[a-z])(?=[A-Z])"), " ").lowercase().replaceFirstChar { it.uppercase() }

    /** What you called it, unless that is Strava's "Afternoon Ride" or no more than the sport. */
    val title get() = name.trim().takeUnless { it.isEmpty() || it.equals(label, ignoreCase = true) || it.matches(automatic) }

    fun date(zone: ZoneId = ZoneId.systemDefault()): LocalDate = Instant.ofEpochSecond(startedAt).atZone(zone).toLocalDate()

    /** Like "38.2 mi", "2,450 ft", "2h 31m" and "1,120 kJ", without what there is none of. */
    fun figures(): List<String> = listOfNotNull(
        (meters / 1609.344).takeIf { it >= 0.05 }?.let { "%.1f mi".format(it) },
        (climbMeters / 0.3048).roundToInt().takeIf { it > 0 && meters > 0 }?.let { "%,d ft".format(it) },
        minutesText(movingSec / 60),
        kilojoules?.roundToInt()?.takeIf { it > 0 }?.let { "%,d kJ".format(it) },
        logged?.effort?.name?.lowercase(),
    )

    /** How far and how long, for where there is little space. */
    fun shortFigures(): List<String> = listOfNotNull(
        (meters / 1609.344).takeIf { it >= 0.05 }?.let { "%.1f mi".format(it) }, minutesText(movingSec / 60), logged?.effort?.name?.lowercase(),
    )
}

private val automatic = Regex("(Early Morning|Morning|Lunch|Afternoon|Evening|Night) (.* )?(Ride|Run|Hike|Walk|Rock Climb|Activity|Workout|Weight Training)")
private val ours = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}(\\.json)?")

/** Leaves out the workouts this app sent there, and the same ones recorded by something else, like a watch. */
fun List<Activity>.besides(sessions: List<PastSession>, uploads: Collection<StravaUpload>): List<Activity> {
    val sent = uploads.mapNotNullTo(HashSet()) { it.activityId }
    return filter { one ->
        val here = one.kind == Kind.Lift || one.kind == Kind.Climb || one.kind == Kind.Yoga
        one.id !in sent && !(one.kind == Kind.Lift && one.externalId?.matches(ours) == true) &&
            !(here && sessions.any { abs(it.session.startedAt - one.startedAt) <= 600 })
    }
}
