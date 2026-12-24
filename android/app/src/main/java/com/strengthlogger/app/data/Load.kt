package com.strengthlogger.app.data

import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.pow

/*
 * How much everything together took out of you, in one unit: 100 is about the most you would do in a
 * day, like three hours in the hills. The numbers are estimates, to compare your days with each other.
 */

/** Roughly how big each muscle is on one side, in 100 cm³. */
private val SIZES = mapOf(
    "Quads" to 19.0, "Adductors" to 10.0, "Glutes" to 8.5, "Hamstrings" to 8.5, "Calves" to 8.5, "Abductors" to 4.0, "Tibialis" to 1.5,
    "Lower back" to 5.0, "Upper back" to 5.0, "Core" to 5.0, "Triceps" to 4.0, "Chest" to 3.0, "Lats" to 3.0, "Biceps" to 3.0, "Forearms" to 3.0,
    "Front delts" to 1.3, "Side delts" to 1.3, "Rear delts" to 1.3, "Full body" to 30.0,
)

/** Of an exercise that isn't known. */
private const val SMALL = 2.0

/**
 * For one hard set: 7 for a leg press, 3.1 for a bench press, 2 for a triceps pushdown, 1.4 for a tibialis raise. More
 * muscle takes more out of you, but twice as much not twice as much. On top of that comes how many muscles share the
 * work, as those lifts are also the ones with the most weight, and the most to hold steady.
 */
internal fun Exercise?.loadPerSet(): Double {
    val shares = this?.shares.orEmpty().filterValues { it > 0 }.ifEmpty { mapOf((this?.muscle ?: "Other") to 1.0) }
    val size = shares.entries.sumOf { (muscle, share) -> share * (SIZES[muscle] ?: SMALL) }
    val muscles = shares.entries.sumOf { (muscle, share) -> if (muscle == "Full body") 3 * share else share }.coerceAtLeast(1.0)
    return 1.25 * size.pow(0.35) * (1 + 0.35 * (muscles - 1))
}

/**
 * What every set comes to in hard sets. Closer to failure takes more out of you. One that was too easy to count for a
 * muscle still counts up to a half here, by its weight next to the heaviest of that exercise in the workout.
 */
private fun PastSession.liftLoad(exercises: Map<String, Exercise>): Double {
    val hard = hardSets.mapTo(HashSet()) { it.id }
    return sets.working().groupBy { it.exercise }.entries.sumOf { (name, sets) ->
        val heaviest = sets.maxOf { it.load(bodyLb) }
        exercises[name.lowercase()].loadPerSet() * sets.sumOf { set ->
            if (set.id !in hard) 0.5 * if (heaviest > 0) set.load(bodyLb) / heaviest else 1.0
            else when (set.repsLeft) { 0, 1 -> 1.1; 3 -> 0.9; else -> 1.0 }
        }
    }
}

private fun SessionSet.climbLoad(): Double {
    val (easy, moderate, hard) = when (exercise) {
        Climbing.BOULDERING -> Triple(1.5, 3.0, 5.0)
        Climbing.TOP_ROPE -> Triple(3.0, 6.0, 10.0)
        else -> Triple(3.5, 7.0, 11.5)
    }
    return climbed * when (climbEffort) { Effort.Easy -> easy; Effort.Moderate -> moderate; else -> hard }
}

fun PastSession.load(exercises: Map<String, Exercise>): Double = loadByKind(exercises).values.sum()

/** Without what there was none of. */
fun PastSession.loadByKind(exercises: Map<String, Exercise>): Map<Kind, Double> = mapOf(
    Kind.Lift to liftLoad(exercises),
    Kind.Climb to sets.climbing().filter { it.done }.sumOf { it.climbLoad() },
    Kind.Yoga to sets.yoga().filter { it.done }.sumOf { it.reps * yogaLoad(it.effort) },
).filterValues { it > 0 }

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
        Kind.Climb -> 0.25 * min  // most of it is rest
        Kind.Yoga -> yogaLoad(logged?.effort) * min
        Kind.Other -> 0.3 * min
    }
}

/** As it is called on screen, where load is "strain": next to weights and volume, "load" reads as what is on the bar. */
enum class LoadState { Low, Usual, High }

/** What makes a day, or two in a row, heavy whatever is usual. The first is also where every bar of strain a day ends. */
const val HUGE_DAY = 120.0
private const val BIG_DAY = 80.0

private const val DAYS = 3L
private const val LIGHT = 0.7
private const val HEAVY = 1.3

data class Load(
    /** Of the last three days. */
    val recent: Double, val from: LocalDate, val to: LocalDate,
    /** Three days of an average one in the four weeks before that. Null with less than two weeks to go by. */
    val average: Double?, val state: LoadState?,
    /** The most in one of the last two days, if that alone makes it [LoadState.High]. */
    val huge: Double? = null,
    /** From when [average] is known for sure. Null if there is nothing yet. */
    val knownFrom: LocalDate? = null,
    /** A day on average over the last seven, and over the last three. Those off count too, here and in [usually]. */
    val week: Double = 0.0,
    /** The last two days, the first one first. */
    val lastTwo: Pair<Double, Double> = 0.0 to 0.0,
) {
    val recentADay get() = recent / DAYS

    /** A day on average in the four weeks before the last three days. */
    val usually get() = average?.let { it / DAYS }

    /** Whether the last three days together are what makes it [LoadState.High]. */
    val overUsual get() = average != null && recent > HEAVY * average
}

fun Stats.loadByDay(activities: List<Activity>, exercises: List<Exercise>, ftp: Int? = null, zone: ZoneId = ZoneId.systemDefault()): Map<LocalDate, Double> {
    val known = exercises.associateBy { it.name.lowercase() }
    return (sessions.map { it.session.day(zone) to it.load(known) } + activities.map { it.date(zone) to it.load(ftp) })
        .groupBy({ it.first }, { it.second }).mapValues { it.value.sum() }
}

/**
 * The last three days next to what is usual. Today only counts once you have done something, so
 * that a morning isn't a rest day. Rides go back further than lifting here does at first, and would
 * make the lifting look like a lot, so what is usual starts where the lifting does. [over] if [today] is a day in
 * the past, which counts whatever was done.
 */
fun Stats.load(
    activities: List<Activity>, exercises: List<Exercise>, ftp: Int? = null, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault(), over: Boolean = false,
): Load {
    val byDay = loadByDay(activities, exercises, ftp, zone)
    fun on(day: LocalDate) = byDay[day] ?: 0.0
    val to = if (over || on(today) > 0) today else today.minusDays(1)
    val from = to.minusDays(DAYS - 1)
    val recent = (0 until DAYS).sumOf { on(to.minusDays(it)) }
    val first = sessions.minOfOrNull { it.session.day(zone) } ?: activities.minOfOrNull { it.date(zone) }
    val start = first?.let { maxOf(it, from.minusDays(28)) }
    val average = if (start == null || start > to.minusDays(13)) null else {
        val days = from.toEpochDay() - start.toEpochDay()
        (1..days).sumOf { on(from.minusDays(it)) } / days * DAYS
    }?.takeIf { it > 0 }
    val huge = (0L..1L).maxOf { on(to.minusDays(it)) }.takeIf { it >= HUGE_DAY }
    val state = when {
        huge != null || on(to) >= BIG_DAY && on(to.minusDays(1)) >= BIG_DAY -> LoadState.High
        average == null -> null
        recent < LIGHT * average -> LoadState.Low
        recent > HEAVY * average -> LoadState.High
        else -> LoadState.Usual
    }
    return Load(recent, from, to, average, state, huge, first?.plusDays(14), (0L..6L).sumOf { on(to.minusDays(it)) } / 7, on(to.minusDays(1)) to on(to))
}

/** Also with what is done so far of the workout under way. */
fun Stats.with(active: ActiveWorkout?): Stats =
    if (active == null || active.sets.none { it.done }) this else Stats(listOf(PastSession(active.session, active.sets, active.bodyLb)) + sessions, body)

/** Whether [day] alone took a lot. */
fun Stats.isBigDay(day: LocalDate, activities: List<Activity>, exercises: List<Exercise>, ftp: Int? = null, zone: ZoneId = ZoneId.systemDefault()) =
    (loadByDay(activities, exercises, ftp, zone)[day] ?: 0.0) >= BIG_DAY

/** One day's load, and the average of the seven days up to it. Null for the first six there are. */
data class LoadDay(val date: LocalDate, val amount: Double, val average: Double?)

/** Up to [days] days, the oldest first, ending today or yesterday as [Stats.load] does. */
fun loadDays(byDay: Map<LocalDate, Double>, today: LocalDate, days: Int = 84, over: Boolean = false): List<LoadDay> {
    val first = byDay.filterValues { it > 0 }.keys.minOrNull() ?: return emptyList()
    val to = if (over || (byDay[today] ?: 0.0) > 0) today else today.minusDays(1)
    return (days - 1L downTo 0).map { to.minusDays(it) }.filter { it >= first }.map { day ->
        LoadDay(day, byDay[day] ?: 0.0, if (day.minusDays(6) < first) null else (0L..6L).sumOf { byDay[day.minusDays(it)] ?: 0.0 } / 7)
    }
}
