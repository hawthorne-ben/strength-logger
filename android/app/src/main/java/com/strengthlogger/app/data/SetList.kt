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

/**
 * The next weight up or down, as on the watch: 5 lb from 100 up, 2.5 lb from 25, and 1 lb below that. A set that was
 * [planned] in half pounds goes by 2.5 throughout. Going down from a boundary uses the smaller step, so that up and
 * down always undo each other.
 */
fun weightStepped(lb: Double, up: Boolean, planned: Double = lb): Double {
    val from = if (up) lb else lb - 0.01
    val step = if (planned % 1 == 0.5 || lb % 1 == 0.5) 2.5 else if (from >= 100) 5.0 else if (from >= 25) 2.5 else 1.0
    return (if (up) lb + step else lb - step).coerceIn(0.0, 9999.0)
}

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

/**
 * Does this set next, for when a machine is taken: it goes first of what is left of its exercise, and that before any
 * other exercise with sets left. So what was skipped comes after it. A set under way is still finished first.
 */
fun List<SessionSet>.withNext(setId: String): List<SessionSet> {
    val next = find { it.id == setId && !it.done } ?: return this
    val (own, others) = groups().partition { it.first().groupId == next.groupId }
    val group = own.single().filter { it.id != setId }.toMutableList().apply { add(own.single().indexOfFirst { !it.done }, next) }
    val skipped = others.indexOfFirst { sets -> sets.any { !it.done } }
    val at = minOf(groups().indexOf(own.single()), if (skipped < 0) Int.MAX_VALUE else skipped)
    return (others.take(at) + listOf(group) + others.drop(at)).flatten()
}

/** The number of the set in its exercise. */
fun List<SessionSet>.setLabel(set: SessionSet) = "${indexOfFirst { it.id == set.id } + 1}"
