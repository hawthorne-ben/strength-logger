package com.strengthlogger.app.data

import com.strengthlogger.app.watch.WatchProtocol
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

data class PastSession(
    val session: Session, val sets: List<SessionSet>, val bodyLb: Double? = null,
    /** The best estimated max of each exercise, in this workout and the six weeks before it. [Stats] fills it in. */
    val bests: Map<String, Double> = emptyMap(),
    /** The same for climbing: the rank of the highest send of each discipline, going back [SEND_DAYS]. */
    val bestSends: Map<String, Int> = emptyMap(),
) {
    val volumeLb = sets.volumeLb()
    val workingSets = sets.count { it.done && !it.warmup }
    val hardSets = sets.hardSets(bodyLb)
    private val lastDoneAt = sets.mapNotNull { it.completedAt }.maxOrNull()

    /** A workout left running for hours ends soon after its last set. */
    val endedAt = minOf(session.finishedAt ?: session.startedAt, (lastDoneAt ?: session.startedAt) + MAX_REST_SEC)
    /** Yoga that was only ticked off took longer than the clock knows. */
    val minutes = maxOf(((endedAt - session.startedAt) / 60).toInt(), sets.yoga().filter { it.done }.sumOf { it.reps })

    /** From the start to the first set. Null if that set was only ticked off. */
    val warmupSec: Long? = sets.filter { it.done }.minByOrNull { it.completedAt!! }?.startedAt
        ?.let { it - session.startedAt }?.takeIf { it in 0..MAX_WARMUP_SEC }
    val cooldownSec: Long? = lastDoneAt?.let { endedAt - it }?.takeIf { it >= 0 }
}

/** The middle one of the warm-ups of a minute or more, to the nearest half minute. Null if there are only a few. */
fun List<PastSession>.usualWarmupSec(): Int? {
    val known = mapNotNull { it.warmupSec }.filter { it >= 60 }.sorted()
    return if (known.size < 3) null else (known[known.size / 2] / 30.0).roundToInt() * 30
}

/**
 * The weight lifted and the minutes from starting the first set to finishing the last, like
 * "12,480 lb, 52m". That leaves out the warm-up and the cooldown, so that workouts compare fairly.
 */
fun summary(sets: List<SessionSet>): String {
    if (sets.all { it.isYoga || !it.done }) sets.yogaText()?.let { return it }
    val volume = sets.volumeLb()
    val lifted = if (volume > 0) WatchProtocol.formatVolume(volume) else if (sets.any { it.isClimb && it.done }) sets.climbText() else "${sets.count { it.done }} sets"
    val done = sets.filter { it.done }.sortedBy { it.completedAt }
    val sec = if (done.isEmpty()) 0 else done.last().completedAt!! - (done.first().startedAt ?: done.first().completedAt!!)
    return "$lifted, ${minutesText((sec / 60).toInt())}"
}

/** The same for the last workout from this template, like "last 11,860 lb, 49m". */
fun ActiveWorkout.lastSummary(): String? = last?.let { past -> "last " + summary(past.sets) }

fun minutesText(minutes: Int) = if (minutes >= 60) "${minutes / 60}h ${minutes % 60}m" else "${minutes}m"

/** The workouts of the seven days from [start]. */
data class Week(val start: LocalDate, val sessions: List<PastSession>, /** Of everything, if that was added up. */ val load: Double = 0.0) {
    val volumeLb = sessions.sumOf { it.volumeLb }
    val hardSets = sessions.sumOf { it.hardSets.size }
    val minutes = sessions.sumOf { it.minutes }
}

data class ExerciseDay(val session: Session, val sets: List<SessionSet>, val bodyLb: Double? = null) {
    /** The set with the highest estimated max, or the most reps if unweighted. */
    val best: SessionSet? = sets.working().maxWithOrNull(compareBy({ it.oneRepMax(bodyLb) }, { it.reps }))
}

data class PersonalRecord(val exercise: String, val set: SessionSet)

/** The sets that say something about lifting. Everything about weight and reps goes by these, which keeps climbs out of it. */
fun List<SessionSet>.working() = lifting().filter { it.done && !it.warmup && it.reps > 0 }

fun List<SessionSet>.volumeLb() = working().sumOf { it.totalReps * it.weightLb }

/**
 * What was really lifted, with your body weight for exercises like pull-ups. Without [bodyLb] it is
 * just the weight added, and 0 for an assisted one.
 */
fun SessionSet.load(bodyLb: Double?): Double {
    val assisted = ExerciseLibrary.isAssisted(exercise)
    if (bodyLb == null) return if (assisted) 0.0 else weightLb
    val body = ExerciseLibrary.bodyShare(exercise) * bodyLb
    return if (assisted) maxOf(0.0, body - weightLb) else body + weightLb
}

/** Epley estimate. Beyond 12 reps it stops being meaningful, so reps are capped there. */
fun SessionSet.oneRepMax(bodyLb: Double? = null): Double =
    load(bodyLb) * if (reps <= 1) reps.toDouble() else 1 + minOf(reps, 12) / 30.0

/**
 * The same estimate, but counting the reps that were left. Only for looking ahead: records are
 * for reps actually done. "3+" counts as 3, as it was at least that.
 */
fun SessionSet.estimatedMax(bodyLb: Double? = null): Double =
    if (reps > 0 && repsLeft != null) copy(reps = reps + minOf(repsLeft, MAX_REPS_LEFT)).oneRepMax(bodyLb) else oneRepMax(bodyLb)

/** The most reps done with at least [load]. */
fun List<SessionSet>.mostReps(load: Double, bodyLb: Double?): Int = filter { it.load(bodyLb) >= load - 0.01 }.maxOfOrNull { it.reps } ?: 0

/** Past the 12 reps where the estimate stops, more reps than ever with that weight also count. */
fun SessionSet.beats(before: List<SessionSet>, bodyLb: Double?): Boolean {
    val max = oneRepMax(bodyLb)
    val toBeat = before.maxOf { it.oneRepMax(bodyLb) }
    if (max > toBeat + 0.01) return true
    return max >= toBeat - 0.01 && reps > before.mostReps(load(bodyLb), bodyLb)
}

/** Everything worked out from finished workouts, newest first. */
class Stats(sessions: List<PastSession> = emptyList(), val body: BodyweightLog = BodyweightLog()) {
    val sessions: List<PastSession> = sessions.withBests()

    private val byExercise: Map<String, List<ExerciseDay>> = buildMap<String, MutableList<ExerciseDay>> {
        for (past in this@Stats.sessions) {
            past.sets.filter { it.done }.groupBy { it.exercise }.forEach { (name, sets) ->
                getOrPut(name) { mutableListOf() } += ExerciseDay(past.session, sets, past.bodyLb)
            }
        }
    }

    val exercises: Set<String> get() = byExercise.keys

    fun days(exercise: String): List<ExerciseDay> = byExercise[exercise].orEmpty()

    /** What was done the last time, for filling in and comparing. */
    fun last(exercise: String): List<SessionSet> = days(exercise).firstOrNull()?.sets.orEmpty()

    /** The set from last time that lines up with [set]: first with first, and so on. */
    fun previous(set: SessionSet, group: List<SessionSet>): SessionSet? {
        val index = group.filter { it.warmup == set.warmup }.indexOfFirst { it.id == set.id }
        return last(set.exercise).filter { it.warmup == set.warmup }.getOrNull(index)
    }

    /**
     * Exercises whose best set beat every earlier workout. First-timers don't count. Earlier sets
     * are judged at the body weight of this workout, so gaining weight isn't a record.
     */
    fun records(sessionId: String): List<PersonalRecord> = byExercise.mapNotNull { (name, days) ->
        val at = days.indexOfFirst { it.session.id == sessionId }
        val best = days.getOrNull(at)?.best ?: return@mapNotNull null
        val before = days.drop(at + 1).flatMap { it.sets.working() }
        if (before.isEmpty()) return@mapNotNull null
        if (best.beats(before, days[at].bodyLb)) PersonalRecord(name, best) else null
    }

    /** The last [count] times seven days, up to and including today, also those without a workout. */
    fun weeks(count: Int, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): List<Week> {
        val byAge = sessions.groupBy {
            ChronoUnit.DAYS.between(Instant.ofEpochSecond(it.session.startedAt).atZone(zone).toLocalDate(), today) / 7
        }
        return (count - 1L downTo 0).map { age -> Week(today.minusDays(age * 7 + 6), byAge[age].orEmpty()) }
    }

    fun lastUsed(templateId: String): Long? =
        sessions.firstOrNull { it.session.templateId == templateId }?.session?.startedAt
}
