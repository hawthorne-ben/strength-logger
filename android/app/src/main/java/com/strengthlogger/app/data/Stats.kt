package com.strengthlogger.app.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

data class PastSession(val session: Session, val sets: List<SessionSet>) {
    val volumeLb = sets.volumeLb()
    val workingSets = sets.count { it.done && !it.warmup }
    val minutes = (((session.finishedAt ?: session.startedAt) - session.startedAt) / 60).toInt()
}

/** The workouts of the seven days from [start]. */
data class Week(val start: LocalDate, val sessions: List<PastSession>) {
    val volumeLb = sessions.sumOf { it.volumeLb }
    val workingSets = sessions.sumOf { it.workingSets }
    val minutes = sessions.sumOf { it.minutes }
}

data class ExerciseDay(val session: Session, val sets: List<SessionSet>) {
    /** The set with the highest estimated max, or the most reps if unweighted. */
    val best: SessionSet? = sets.working().maxWithOrNull(compareBy({ it.oneRepMax() }, { it.reps }))
}

data class PersonalRecord(val exercise: String, val set: SessionSet)

fun List<SessionSet>.working() = filter { it.done && !it.warmup && it.reps > 0 }

fun List<SessionSet>.volumeLb() = working().sumOf { it.reps * it.weightLb }

/** Epley estimate. Beyond 12 reps it stops being meaningful, so reps are capped there. */
fun SessionSet.oneRepMax(): Double =
    if (reps <= 1) weightLb * reps else weightLb * (1 + minOf(reps, 12) / 30.0)

/**
 * The same estimate, but counting the reps that were left. Only for looking ahead: records are
 * for reps actually done. "3+" is too vague to count.
 */
fun SessionSet.estimatedMax(): Double =
    if (reps > 0 && repsLeft != null && repsLeft <= MAX_REPS_LEFT) copy(reps = reps + repsLeft).oneRepMax() else oneRepMax()

/** Everything worked out from finished workouts, newest first. */
class Stats(val sessions: List<PastSession> = emptyList()) {
    private val byExercise: Map<String, List<ExerciseDay>> = buildMap<String, MutableList<ExerciseDay>> {
        for (past in sessions) {
            past.sets.filter { it.done }.groupBy { it.exercise }.forEach { (name, sets) ->
                getOrPut(name) { mutableListOf() } += ExerciseDay(past.session, sets)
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

    /** Exercises whose best set beat every earlier workout. First-timers don't count. */
    fun records(sessionId: String): List<PersonalRecord> = byExercise.mapNotNull { (name, days) ->
        val at = days.indexOfFirst { it.session.id == sessionId }
        val best = days.getOrNull(at)?.best ?: return@mapNotNull null
        val before = days.drop(at + 1).mapNotNull { it.best }
        if (before.isEmpty()) return@mapNotNull null
        val beaten = if (best.weightLb > 0) best.oneRepMax() > before.maxOf { it.oneRepMax() } + 0.01
        else before.all { it.weightLb == 0.0 } && best.reps > before.maxOf { it.reps }
        if (beaten) PersonalRecord(name, best) else null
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
