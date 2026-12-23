package com.strengthlogger.app.data

import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** The smallest jump worth suggesting: 5 lb, or 2.5 lb for light weights. */
private fun step(lb: Double) = if (lb < 50) 2.5 else 5.0

private fun perRepMax(reps: Int) = SessionSet(groupId = "", exercise = "", reps = reps, weightLb = 1.0).oneRepMax()

data class RepMax(val reps: Int, val weightLb: Double)

/** What a one-rep max suggests for more reps, rounded to weights you can load. */
fun repMaxes(oneRepMax: Double): List<RepMax> = listOf(3, 5, 8, 10).map { reps ->
    val lb = oneRepMax / perRepMax(reps)
    RepMax(reps, (lb / step(lb)).roundToLong() * step(lb))
}

/** [reached] means a set in this workout already is the best one. */
data class RecordTarget(val weightLb: Double, val reps: Int, val reached: Boolean)

/**
 * The nearest set that would be a record, judged the same way as [Stats.records].
 * Stays at the planned weight if a rep or two more would do it, and otherwise adds weight.
 */
fun Stats.target(group: List<SessionSet>): RecordTarget? {
    val exercise = group.first().exercise
    val bodyLb = body.latest?.weightLb
    val before = days(exercise).flatMap { it.sets.working() }
    if (before.isEmpty()) return null
    val bestMax = before.maxOf { it.oneRepMax(bodyLb) }
    val today = ExerciseDay(Session(name = "", startedAt = 0), group, bodyLb).best
    val planned = group.firstOrNull { !it.done }

    if (today != null && today.beats(before, bodyLb)) return RecordTarget(today.weightLb, today.reps, true)
    if (planned == null || planned.reps < 1 || ExerciseLibrary.isAssisted(exercise)) return null
    val load = planned.load(bodyLb)
    val bestReps = before.mostReps(load, bodyLb)
    val toBeat = bestMax + 0.01
    if (bestMax == 0.0) return if (load <= 0) RecordTarget(0.0, bestReps + 1, false) else null
    if (load <= 0) return null
    val most = minOf(planned.reps + 2, 12)
    (1..most).firstOrNull { load * perRepMax(it) > toBeat }?.let { return RecordTarget(planned.weightLb, it, false) }
    // Past 12 reps, only the count can still go up.
    if ((planned.weightLb == 0.0 || planned.reps >= 12) && bestReps >= 12 && load * perRepMax(12) >= bestMax - 0.01) {
        return RecordTarget(planned.weightLb, bestReps + 1, false)
    }
    val reps = minOf(planned.reps, 12)
    val lb = toBeat / perRepMax(reps) - (load - planned.weightLb)
    val heavier = (floor(lb / step(lb)) + 1) * step(lb)
    if (heavier <= (most(exercise) ?: heavier)) return RecordTarget(heavier, reps, false)
    // It doesn't go that heavy, so only reps are left.
    return (1..12).firstOrNull { load * perRepMax(it) > toBeat }?.let { RecordTarget(planned.weightLb, it, false) }
}

/** Fitted to a week and a half of rated sets, where repeating a weight mostly gave one to three reps less. */
private const val TIRED = 1.5
private const val LIGHTER = 0.25

/**
 * What to judge [set] against when guessing how many reps were left in it: the estimated max, or
 * the most reps if unweighted. Null if there is nothing to go by.
 *
 * The last set today that was rated says the most, as it knows how tired you are, and the next is a little more tired
 * than that: [TIRED] reps. Going lighter after it gives far fewer reps than the estimate promises, so only [LIGHTER]
 * of those count. Before that it is the best of [history].
 *
 * The watch only knows the weight added, so for a weighted pull-up the max is scaled down to that.
 */
fun bestFor(set: SessionSet, today: List<SessionSet>, history: List<SessionSet>, bodyLb: Double? = null): Double? {
    val weighted = set.weightLb > 0
    fun List<SessionSet>.alike() = working().filter { it.exercise == set.exercise && (it.weightLb > 0) == weighted }
    fun SessionSet.most() = reps + minOf(repsLeft ?: 0, MAX_REPS_LEFT)
    fun SessionSet.worth() = if (weighted) estimatedMax(bodyLb) else most().toDouble()

    val done = today.alike()
    val rated = done.filter { it.repsLeft != null && it.repsLeft <= MAX_REPS_LEFT && (!weighted || it.most() <= 12) }
    val last = rated.maxByOrNull { it.completedAt!! }
    if (last != null && !weighted) return maxOf(1.0, last.most() - TIRED)
    val load = set.load(bodyLb)
    val best = if (last != null && load > 0 && load <= last.load(bodyLb)) {
        val possible = 30 * (last.worth() / load - 1)
        load * (1 + (last.most() + LIGHTER * (possible - last.most()) - TIRED) / 30)
    } else last?.worth() ?: (done + history.alike()).maxOfOrNull { it.worth() }
    if (best == null || !weighted) return best
    return if (load > 0) best * set.weightLb / load else null
}

/** [bestFor] the way both apps guess from it, see the folder shared. 0 if there is nothing to go by. */
fun guessFrom(set: SessionSet, today: List<SessionSet>, history: List<SessionSet>, bodyLb: Double?, now: Long = System.currentTimeMillis() / 1000): Int {
    if (set.isClimb) return (today + history).limit(set.exercise, now)
    val best = bestFor(set, today, history, bodyLb) ?: return 0
    return if (set.weightLb > 0) best.toHundredths() else -best.toInt()
}

fun Double.toHundredths() = (this * 100).roundToInt()

/** How many reps were probably left in [set], as the watch would guess. [group] are the sets of the exercise today. Null if there is nothing to go by. */
fun Stats.guessLeft(set: SessionSet, group: List<SessionSet>): Int? {
    val before = group.filter { it.id != set.id && (set.completedAt == null || (it.completedAt ?: Long.MAX_VALUE) <= set.completedAt) }
    val from = guessFrom(set, before, days(set.exercise).flatMap { it.sets }, body.latest?.weightLb)
    return RepsLeft.guess(set.weightLb.toHundredths(), from, set.reps).takeIf { it != RepsLeft.LEFT_UNKNOWN }
}
