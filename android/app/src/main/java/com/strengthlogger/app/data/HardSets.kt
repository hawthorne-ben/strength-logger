package com.strengthlogger.app.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Below this share of the day's best estimated max, a set leading up to it is a ramp-up set. */
private const val RAMP_UP = 0.7

private const val HEAVY_REPS = 6
private const val HEAVY_LOAD = 0.8

/**
 * The sets that were hard enough to count: those with up to 3 reps left. Where that wasn't
 * answered, all but the ramp-up sets: done before the best set of that exercise, and much lighter.
 * Lighter sets after it count, as you are tired by then.
 */
fun List<SessionSet>.hardSets(bodyLb: Double? = null): List<SessionSet> =
    working().groupBy { it.exercise }.values.flatMap { sets ->
        val inOrder = sets.sortedBy { it.completedAt }
        val best = inOrder.maxOf { it.oneRepMax(bodyLb) }
        val bestAt = inOrder.indexOfFirst { it.oneRepMax(bodyLb) == best }
        inOrder.filterIndexed { i, set ->
            if (set.repsLeft != null) set.repsLeft <= MAX_REPS_LEFT
            else i >= bestAt || set.oneRepMax(bodyLb) >= RAMP_UP * best
        }
    }

/** Sets credited to a muscle: 1 each if it is what the exercise is for, and half if it helps. */
data class Credit(val hard: Double = 0.0, val heavy: Double = 0.0) {
    operator fun plus(other: Credit) = Credit(hard + other.hard, heavy + other.heavy)
}

/** What each exercise did for each muscle, over these workouts. */
fun List<PastSession>.credits(exercises: List<Exercise>): Map<String, Map<String, Credit>> {
    val known = exercises.associateBy { it.name.lowercase() }
    val credits = HashMap<String, HashMap<String, Credit>>()
    for (past in this) {
        val bests = past.sets.working().groupBy { it.exercise }.mapValues { (_, sets) -> sets.maxOf { it.oneRepMax(past.bodyLb) } }
        for (set in past.hardSets) {
            val exercise = known[set.exercise.lowercase()] ?: continue
            // Few reps near the most you could do: what builds strength rather than size.
            val load = set.load(past.bodyLb)
            val heavy = load > 0 && set.reps <= HEAVY_REPS && load >= HEAVY_LOAD * bests.getValue(set.exercise)
            fun credit(muscle: String, share: Double) {
                credits.getOrPut(muscle) { HashMap() }.merge(exercise.name, Credit(share, if (heavy) share else 0.0), Credit::plus)
            }
            credit(exercise.muscle, 1.0)
            exercise.helpers.forEach { credit(it, 0.5) }
        }
    }
    return credits
}

/**
 * Divides what each exercise took, like time or pounds, over the muscles it works, and says for
 * each muscle which exercise it came from. A muscle that helps gets half of what the main one
 * gets, and together they get all of it, so it adds up.
 */
fun Map<String, Double>.byMuscle(exercises: List<Exercise>): Map<String, Map<String, Double>> {
    val known = exercises.associateBy { it.name.lowercase() }
    val shares = HashMap<String, HashMap<String, Double>>()
    for ((name, amount) in filterValues { it > 0 }) {
        val exercise = known[name.lowercase()]
        val parts = exercise?.helpers.orEmpty().associateWith { 0.5 }.toMutableMap()
        // "Full body" says less than the muscles themselves, if those are known.
        val main = exercise?.muscle ?: "Other"
        if (parts.isEmpty() || main in ExerciseLibrary.countedMuscles) parts[main] = 1.0
        for ((muscle, part) in parts) {
            shares.getOrPut(muscle) { HashMap() }.merge(exercise?.name ?: name, amount * part / parts.values.sum(), Double::plus)
        }
    }
    return shares
}

fun List<PastSession>.volumeByExercise(): Map<String, Double> =
    flatMap { it.sets.working() }.groupBy { it.exercise }.mapValues { (_, sets) -> sets.volumeLb() }

/** Seconds of lifting and of the rest after it. Leaves out the warm-up and the cooldown. */
fun List<PastSession>.timeByExercise(): Map<String, Double> {
    val totals = HashMap<String, Double>()
    for (past in this) {
        val done = past.sets.filter { it.done }.sortedBy { it.completedAt }
        val timings = done.timings()
        done.forEachIndexed { i, set ->
            val sec = (timings[set.id]?.liftSec ?: 0) + (done.getOrNull(i + 1)?.let { timings[it.id]?.restSec } ?: 0)
            totals.merge(set.exercise, sec.toDouble(), Double::plus)
        }
    }
    return totals
}

fun Map<String, Credit>?.total() = this?.values?.fold(Credit(), Credit::plus) ?: Credit()

/** Sets to aim for in seven days. Stored by name. */
enum class Goal(val label: String, val hard: IntRange, val heavy: IntRange? = null) {
    Maintain("Maintain", 4..6),
    Size("Size", 10..16),
    Strength("Strength", 6..16, 4..8),
    Both("Size and strength", 10..16, 4..8);

    fun reached(credit: Credit) = credit.hard >= hard.first && (heavy == null || credit.heavy >= heavy.first)
}

/** Muscles that missed their goal in the last seven days and the seven before. Says nothing until there are two weeks to judge. */
fun Stats.neglected(
    goals: Map<String, Goal>, exercises: List<Exercise>, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault(),
): Set<String> {
    val first = sessions.minOfOrNull { it.session.startedAt } ?: return emptySet()
    if (Instant.ofEpochSecond(first).atZone(zone).toLocalDate() > today.minusDays(13)) return emptySet()
    val weeks = weeks(2, today, zone).map { it.sessions.credits(exercises) }
    return goals.filter { (muscle, goal) -> weeks.none { goal.reached(it[muscle].total()) } }.keys
}
