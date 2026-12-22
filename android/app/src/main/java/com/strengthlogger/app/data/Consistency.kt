package com.strengthlogger.app.data

import java.time.LocalDate
import java.time.ZoneId

/** How much of a goal was reached in each week, oldest first and at most 1. Null before there was anything to know it from. */
data class Kept(val weeks: List<Double?>) {
    val known = weeks.count { it != null }

    /** So 9.5 of 10 sets or 3.9 of 4 hours is nearly all of it, rather than a week missed. */
    val average = weeks.filterNotNull().ifEmpty { null }?.average()
}

/** Hours a week of one kind, and in as many weeks before that if those are known. */
data class TimeSpent(val kind: Kind, val hours: Double, val before: Double?)

/** Whether you keep to your goals, over some weeks of seven days up to today. */
class Consistency(
    /** All muscles together, as in [progress]. Null without goals. */
    val lifting: Kept?,
    /** The furthest from their goal first. */
    val muscles: List<Pair<String, Kept>>,
    val sports: Map<Kind, Kept>,
    /** Most first. */
    val times: List<TimeSpent>,
    /** The day on which every one of the weeks is known for lifting. Null without a workout. */
    val allFrom: LocalDate?,
)

/** What a workout here was, for how long it took. */
private val PastSession.kind get() = when {
    sets.any { it.isLift && it.done } -> Kind.Lift
    isClimbing -> Kind.Climb
    isYoga -> Kind.Yoga
    else -> Kind.Lift
}

/**
 * The goals of now, held against the last [count] weeks. A week counts once all seven days of it are after the first
 * workout, or for rides, runs and hikes after the first activity, as what came before may just not be known.
 */
fun Stats.consistency(
    count: Int, exercises: List<Exercise>, goals: Map<String, Goal>, sports: Sports, activities: List<Activity>,
    today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault(),
): Consistency {
    val began = sessions.minOfOrNull { it.session.day(zone) }?.takeIf { it <= today }
    val recorded = activities.minOfOrNull { it.date(zone) }
    fun since(kind: Kind) = when (kind) {
        Kind.Lift -> began
        // Logged here, but it can come from Strava as well.
        Kind.Climb, Kind.Yoga -> listOfNotNull(began, activities.filter { it.kind == kind }.minOfOrNull { it.date(zone) }).minOrNull()
        else -> recorded
    }
    val weeks = weeks(count, today, zone)
    fun kept(kind: Kind, share: (Week) -> Double) = since(kind).let { first -> Kept(weeks.map { week -> if (first == null || week.start < first) null else share(week).coerceIn(0.0, 1.0) }) }

    val credits = weeks.associate { it.start to it.sessions.credits(exercises) }
    val muscles = goals.map { (muscle, goal) -> muscle to kept(Kind.Lift) { credits.getValue(it.start)[muscle].total().hard / goal.hard.first } }

    /** Hours in the weeks from [from] on, for each kind. */
    fun hours(from: LocalDate, to: LocalDate) =
        (sessions.filter { it.session.day(zone) in from..to }.map { it.kind to it.minutes / 60.0 } + activities.filter { it.date(zone) in from..to }.map { it.kind to it.movingSec / 3600.0 })
            .groupBy({ it.first }, { it.second }).mapValues { it.value.sum() }
    val start = weeks.first().start
    val earlier = start.minusDays(count * 7L)
    val before = hours(earlier, start.minusDays(1))
    val times = Kind.entries.mapNotNull { kind ->
        val first = since(kind) ?: return@mapNotNull null
        val from = weeks.firstOrNull { it.start >= first }?.start ?: return@mapNotNull null
        val now = hours(from, today)[kind] ?: 0.0
        val was = if (first <= earlier) before[kind] ?: 0.0 else null
        TimeSpent(kind, now / weeks.count { it.start >= from }, was?.div(count)).takeIf { now > 0 || (was ?: 0.0) > 0 }
    }
    return Consistency(
        if (goals.isEmpty()) null else kept(Kind.Lift) { goals.progress(credits.getValue(it.start))!!.let { (done, all) -> done / all } },
        muscles.sortedWith(compareBy<Pair<String, Kept>> { it.second.average ?: 0.0 }.thenByDescending { goals.getValue(it.first).hard.first }),
        SPORTS.keys.filter { it in sports.goals }.associateWith { sport ->
            kept(sport) { amountOf(sport, it.sessions, activities, it.start, it.start.plusDays(6), zone) / sports.goals.getValue(sport).amount }
        },
        times.sortedByDescending { it.hours }, began?.plusDays(count * 7L - 1),
    )
}
