package com.strengthlogger.app.data

import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Past this, it isn't a rest any more. Must match MAX_REST in watch/src/c/workout.h. */
const val MAX_REST_SEC = 1800L

/** Bodyweight sets have no weight to go by, so each rep counts as this much. */
private const val BODYWEIGHT_REP_LB = 100.0

/**
 * A rule of thumb for how long to rest after a set. It grows with the weight moved, but ever more
 * slowly: about 1:45 after 12 x 30 lb, 2:30 after 8 x 165, 2:45 after 5 x 315. Only a suggestion,
 * since what gets logged is the rest actually taken.
 */
fun restTargetSec(set: SessionSet): Int {
    val volume = set.reps * if (set.weightLb > 0) set.weightLb else BODYWEIGHT_REP_LB
    val full = 60 + 2.5 * sqrt(volume)
    return if (set.warmup) roundTo15(full / 2).coerceIn(30, 120) else roundTo15(full).coerceIn(60, 240)
}

private fun roundTo15(seconds: Double) = (seconds / 15).roundToInt() * 15

/** What is going on in a workout right now. */
sealed interface Phase {
    data class Ready(val next: SessionSet) : Phase
    data class Lifting(val set: SessionSet, val since: Long) : Phase

    /** Runs until the next set is started, however far past [targetSec] that is. */
    data class Resting(val next: SessionSet, val since: Long, val targetSec: Int) : Phase {
        val targetAt get() = since + targetSec
    }

    /** Nothing left to do, or nothing planned yet. */
    data object Idle : Phase
}

/** The set under way, or else the next one to do. */
fun List<SessionSet>.current(): SessionSet? = firstOrNull { it.startedAt != null && !it.done } ?: firstOrNull { !it.done }

fun ActiveWorkout.lastDone(): SessionSet? = sets.filter { it.done }.maxByOrNull { it.completedAt!! }

fun ActiveWorkout.phase(now: Long): Phase {
    val set = sets.current() ?: return Phase.Idle
    if (set.startedAt != null) return Phase.Lifting(set, set.startedAt)
    val last = lastDone() ?: return Phase.Ready(set)
    if (now - last.completedAt!! > MAX_REST_SEC) return Phase.Ready(set)
    return Phase.Resting(set, last.completedAt, restTargetSec(last))
}

/** How long a set took and the rest before it. Null where it wasn't recorded. */
data class Timing(val liftSec: Long?, val restSec: Long?)

/** By set id, for the sets that are done. */
fun List<SessionSet>.timings(): Map<String, Timing> {
    val done = filter { it.done }.sortedBy { it.completedAt }
    return done.mapIndexed { i, set ->
        val rest = set.startedAt?.let { start -> done.getOrNull(i - 1)?.let { start - it.completedAt!! } }
        set.id to Timing(
            liftSec = set.startedAt?.let { set.completedAt!! - it }?.takeIf { it in 0..MAX_REST_SEC },
            restSec = rest?.takeIf { it in 0..MAX_REST_SEC },
        )
    }.toMap()
}
