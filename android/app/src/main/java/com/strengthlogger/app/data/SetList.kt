package com.strengthlogger.app.data

/** Edits to an ordered list of sets, shared by live workouts and templates. */

fun List<SessionSet>.groups(): List<List<SessionSet>> = groupBy { it.groupId }.values.toList()

/** A new exercise that repeats [last], the sets from last time, or three empty sets. Of climbs just one, as the next is added once it is done. */
fun newExercise(name: String, last: List<SessionSet>, eachSide: Boolean = false): List<SessionSet> {
    val group = newId()
    if (name in Climbing.exercises) {
        return listOf(SessionSet(groupId = group, exercise = name, reps = 1, weightLb = 0.0, grade = last.filter { it.done }.middleGrade() ?: Climbing.firstGrade(name)))
    }
    if (name == Yoga.NAME) return listOf(Yoga.set(last.lastOrNull { it.done }?.reps ?: Yoga.MINUTES, group))
    val plan = last.ifEmpty {
        List(3) {
            SessionSet(groupId = group, exercise = name, reps = 10, weightLb = 0.0)
        }
    }
    return plan.map { it.copy(id = newId(), groupId = group, exercise = name, startedAt = null, completedAt = null, removed = false, repsLeft = null, eachSide = eachSide) }
}

fun List<SessionSet>.withSetAdded(groupId: String): List<SessionSet> {
    val last = indexOfLast { it.groupId == groupId }
    if (last < 0) return this
    val copy = this[last].copy(id = newId(), startedAt = null, completedAt = null, repsLeft = null, climbEffort = null, climbProgressPct = null, effort = null)
    return toMutableList().apply { add(last + 1, copy) }
}

fun List<SessionSet>.withoutSet(setId: String) = filter { it.id != setId }

/** Drops what is left of an exercise. Sets already done are kept. */
fun List<SessionSet>.withoutExercise(groupId: String) = filter { it.groupId != groupId || it.done }

/** Changes one set only. In a pyramid, one set's numbers say nothing about the next. */
fun List<SessionSet>.withNumbers(setId: String, weightLb: Double? = null, reps: Int? = null) =
    map { if (it.id == setId) it.copy(weightLb = weightLb ?: it.weightLb, reps = reps ?: it.reps) else it }

fun List<SessionSet>.withWarmup(setId: String, warmup: Boolean) =
    map { if (it.id == setId) it.copy(warmup = warmup, repsLeft = it.repsLeft.takeIf { !warmup }) else it }

/** Null takes the answer back. */
fun List<SessionSet>.withRepsLeft(setId: String, repsLeft: Int?) =
    map { if (it.id == setId) it.copy(repsLeft = repsLeft) else it }

/** Swaps the exercise for the sets still to do. Sets already done keep their name. */
fun List<SessionSet>.withExerciseSwapped(groupId: String, replacement: List<SessionSet>): List<SessionSet> {
    val at = indexOfFirst { it.groupId == groupId && !it.done }
    if (at < 0) return this
    val before = take(at)
    val after = drop(at).filter { it.groupId != groupId || it.done }
    return before + replacement + after
}

/** Moves an exercise one place earlier (-1) or later (+1). */
fun List<SessionSet>.withExerciseMoved(groupId: String, direction: Int): List<SessionSet> {
    val groups = groups().toMutableList()
    val from = groups.indexOfFirst { it.first().groupId == groupId }
    val to = from + direction
    if (from < 0 || to !in groups.indices) return this
    groups.add(to, groups.removeAt(from))
    return groups.flatten()
}

/** "W" for warm-ups, otherwise the number among the working sets. */
fun List<SessionSet>.setLabel(set: SessionSet): String =
    if (set.warmup) "W" else "${filter { !it.warmup }.indexOfFirst { it.id == set.id } + 1}"
