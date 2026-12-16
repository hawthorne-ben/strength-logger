package com.strengthlogger.app.data

import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Past this, it isn't a rest any more. Must match MAX_REST in watch/src/c/workout.h. */
const val MAX_REST_SEC = 1800L

/** Nor is this a warm-up. Must match MAX_WARMUP in the same place. */
const val MAX_WARMUP_SEC = 3600L

/** For sets without any weight to go by, each rep counts as this much. */
private const val BODYWEIGHT_REP_LB = 100.0

/** From this share of the estimated max, a set is heavy, and rests are at least [HEAVY_REST_SEC]. */
private const val HEAVY = 0.85
private const val HEAVY_REST_SEC = 180

/**
 * A rule of thumb for how long to rest after a set. It grows with the weight moved, but ever more
 * slowly: about 1:45 after 12 x 30 lb, 2:30 after 8 x 165, 3:15 after 10 x 315. Few reps move little
 * weight, so heavy sets have a minimum. Only a suggestion, since what gets logged is the rest
 * actually taken. [others] are sets to judge what is heavy by, of any exercise.
 */
fun restTargetSec(set: SessionSet, others: List<SessionSet> = emptyList(), bodyLb: Double? = null): Int {
    if (set.isClimb) {  // a route takes minutes, and a partner wants a turn
        val full = if (set.exercise == Climbing.BOULDERING) 180 else 300
        return if (set.climbEffort == ClimbEffort.Easy) full / 2 else full
    }
    if (set.isYoga) return 60
    val load = set.load(bodyLb)
    val volume = set.totalReps * if (load > 0) load else BODYWEIGHT_REP_LB
    val full = 60 + 2.5 * sqrt(volume)
    if (set.warmup) return roundTo15(full / 2).coerceIn(30, 120)
    val max = (others.working().filter { it.exercise == set.exercise } + set).maxOf { it.estimatedMax(bodyLb) }
    val heavy = max > 0 && load >= HEAVY * max
    return roundTo15(full).coerceIn(if (heavy) HEAVY_REST_SEC else 60, 240)
}

private fun roundTo15(seconds: Double) = (seconds / 15).roundToInt() * 15

/** What is going on in a workout right now. */
sealed interface Phase {
    /** From starting the workout to starting the first set. [usualSec] is null if there is nothing to go by. */
    data class WarmingUp(val next: SessionSet, val since: Long, val usualSec: Int?) : Phase
    data class Ready(val next: SessionSet) : Phase
    data class Lifting(val set: SessionSet, val since: Long) : Phase

    /** Runs until the next set is started, however far past [targetSec] that is. */
    data class Resting(val next: SessionSet, val since: Long, val targetSec: Int) : Phase {
        val targetAt get() = since + targetSec
    }

    /** From finishing the last set to finishing the workout. Adding a set turns it into a rest. */
    data class CoolingDown(val since: Long) : Phase

    /** Nothing planned yet, or long since done. */
    data object Idle : Phase
}

/** The set under way, or else the next one to do. */
fun List<SessionSet>.current(): SessionSet? = firstOrNull { it.startedAt != null && !it.done } ?: firstOrNull { !it.done }

fun ActiveWorkout.lastDone(): SessionSet? = sets.filter { it.done }.maxByOrNull { it.completedAt!! }

/** How long to rest after [set]. */
fun ActiveWorkout.restTargetSec(set: SessionSet) = restTargetSec(set, sets + history, bodyLb)

fun ActiveWorkout.phase(now: Long): Phase {
    val last = lastDone()
    val set = sets.current()
        ?: return if (last != null && now - last.completedAt!! <= MAX_REST_SEC) Phase.CoolingDown(last.completedAt) else Phase.Idle
    if (set.startedAt != null) return Phase.Lifting(set, set.startedAt)
    if (last == null) {
        return if (now - session.startedAt <= MAX_WARMUP_SEC) Phase.WarmingUp(set, session.startedAt, usualWarmupSec) else Phase.Ready(set)
    }
    if (now - last.completedAt!! > MAX_REST_SEC) return Phase.Ready(set)
    return Phase.Resting(set, last.completedAt, this.restTargetSec(last))
}

/** How long a set took and the rest before it. Null where it wasn't recorded. */
data class Timing(val liftSec: Long?, val restSec: Long?)

/** By set id, for the sets that are done. */
fun List<SessionSet>.timings(): Map<String, Timing> {
    val done = filter { it.done }.sortedBy { it.completedAt }
    return done.mapIndexed { i, set ->
        val rest = set.startedAt?.let { start -> done.getOrNull(i - 1)?.let { start - it.completedAt!! } }
        set.id to Timing(
            liftSec = set.startedAt?.let { set.completedAt!! - it }?.takeIf { it in 0..if (set.isYoga) Yoga.MOST_MINUTES * 60L else MAX_REST_SEC },
            restSec = rest?.takeIf { it in 0..MAX_REST_SEC },
        )
    }.toMap()
}
