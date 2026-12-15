package com.strengthlogger.app.data

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt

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
    val bestReps = before.filter { it.weightLb == 0.0 }.maxOfOrNull { it.reps } ?: 0
    val today = ExerciseDay(Session(name = "", startedAt = 0), group, bodyLb).best
    val planned = group.firstOrNull { !it.done && !it.warmup }

    if (today != null && today.beats(before, bodyLb)) return RecordTarget(today.weightLb, today.reps, true)
    if (planned == null || planned.reps < 1 || ExerciseLibrary.isAssisted(exercise)) return null
    val load = planned.load(bodyLb)
    val toBeat = bestMax + 0.01
    if (bestMax == 0.0) return if (load <= 0) RecordTarget(0.0, bestReps + 1, false) else null
    if (load <= 0) return null
    val most = minOf(planned.reps + 2, 12)
    (1..most).firstOrNull { load * perRepMax(it) > toBeat }?.let { return RecordTarget(planned.weightLb, it, false) }
    // Past 12 reps without weight, only the count can still go up.
    if (planned.weightLb == 0.0 && bestReps >= 12 && load * perRepMax(12) >= bestMax - 0.01) return RecordTarget(0.0, bestReps + 1, false)
    val reps = minOf(planned.reps, 12)
    val lb = toBeat / perRepMax(reps) - (load - planned.weightLb)
    return RecordTarget((floor(lb / step(lb)) + 1) * step(lb), reps, false)
}

/**
 * What to judge [set] against when guessing how many reps were left in it: the estimated max, or
 * the most reps if unweighted. Null if there is nothing to go by.
 *
 * The last set today that was rated says the most, as it knows how tired you are. Before that it
 * is the best of [history].
 *
 * The watch only knows the weight added, so for a weighted pull-up the max is scaled down to that.
 */
fun bestFor(set: SessionSet, today: List<SessionSet>, history: List<SessionSet>, bodyLb: Double? = null): Double? {
    if (set.warmup) return null
    val weighted = set.weightLb > 0
    fun List<SessionSet>.alike() = working().filter { it.exercise == set.exercise && (it.weightLb > 0) == weighted }
    fun SessionSet.most() = reps + (repsLeft?.takeIf { it <= MAX_REPS_LEFT } ?: 0)
    fun SessionSet.worth() = if (weighted) estimatedMax(bodyLb) else most().toDouble()

    val done = today.alike()
    val rated = done.filter { it.repsLeft != null && it.repsLeft <= MAX_REPS_LEFT && (!weighted || it.most() <= 12) }
    val best = rated.maxByOrNull { it.completedAt!! }?.worth() ?: (done + history.alike()).maxOfOrNull { it.worth() }
    if (best == null || !weighted) return best
    val load = set.load(bodyLb)
    return if (load > 0) best * set.weightLb / load else null
}

/** How many reps are lost from one set to the next, after shorter and longer rests. */
sealed interface RestEffect {
    data class NotEnough(val setsToGo: Int) : RestEffect
    data class TooAlike(val typicalSec: Int) : RestEffect

    /** [clear] is false when the difference is small enough to be chance. */
    data class Found(val splitSec: Int, val shortLoss: Double, val longLoss: Double, val clear: Boolean) : RestEffect
}

private const val ENOUGH = 8  // sets on each side

/** Compares back-to-back sets at the same weight, where both the rest and the reps are known. Null if there are none. */
fun Stats.restEffect(exercise: String): RestEffect? {
    val pairs = sessions.flatMap { past ->
        val timings = past.sets.timings()
        past.sets.filter { it.done }.sortedBy { it.completedAt }.zipWithNext().mapNotNull { (a, b) ->
            val rest = timings[b.id]?.restSec?.toInt()
            val comparable = a.exercise == exercise && b.exercise == exercise && !a.warmup && !b.warmup &&
                a.weightLb == b.weightLb && a.reps > 0
            // Stopping early isn't losing reps, so count what was left if both sets say.
            val counted = listOf(a, b).all { it.repsLeft != null && it.repsLeft <= MAX_REPS_LEFT }
            val lost = if (counted) a.reps + a.repsLeft!! - b.reps - b.repsLeft!! else a.reps - b.reps
            if (comparable && rest != null) rest to lost.toDouble() else null
        }
    }
    if (pairs.isEmpty()) return null
    if (pairs.size < 2 * ENOUGH) return RestEffect.NotEnough(2 * ENOUGH - pairs.size)

    // Rests tend to bunch up at a few lengths, so split wherever divides the sets most evenly,
    // in the middle of the gap if several places do.
    val splits = (15..MAX_REST_SEC.toInt() step 15).groupBy { s -> minOf(pairs.count { it.first < s }, pairs.count { it.first >= s }) }
    val split = splits.maxBy { it.key }.value.let { it[it.size / 2] }
    val (short, long) = pairs.partition { it.first < split }
    if (short.size < ENOUGH || long.size < ENOUGH ||
        long.map { it.first }.average() - short.map { it.first }.average() < 30
    ) return RestEffect.TooAlike((pairs.map { it.first }.average() / 15).roundToInt() * 15)

    val a = short.map { it.second }
    val b = long.map { it.second }
    val difference = abs(a.average() - b.average())
    val error = sqrt(a.variance() / a.size + b.variance() / b.size)
    return RestEffect.Found(split, a.average(), b.average(), clear = difference >= 0.5 && difference >= 2 * error)
}

private fun List<Double>.variance(): Double = average().let { mean -> sumOf { (it - mean) * (it - mean) } / (size - 1) }
