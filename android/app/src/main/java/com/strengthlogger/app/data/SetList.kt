package com.strengthlogger.app.data

/** Edits to an ordered list of sets, shared by live workouts and templates. */

fun List<SessionSet>.groups(): List<List<SessionSet>> = groupBy { it.groupId }.values.toList()

/** A new exercise that repeats [last], the sets from last time, or three empty sets. */
fun newExercise(name: String, last: List<SessionSet>): List<SessionSet> {
    val group = newId()
    val plan = last.ifEmpty {
        List(3) {
            SessionSet(groupId = group, exercise = name, reps = 10, weightLb = 0.0)
        }
    }
    return plan.map { it.copy(id = newId(), groupId = group, exercise = name, startedAt = null, completedAt = null, removed = false) }
}

fun List<SessionSet>.withSetAdded(groupId: String): List<SessionSet> {
    val last = indexOfLast { it.groupId == groupId }
    if (last < 0) return this
    val copy = this[last].copy(id = newId(), startedAt = null, completedAt = null)
    return toMutableList().apply { add(last + 1, copy) }
}

fun List<SessionSet>.withoutSet(setId: String) = filter { it.id != setId }

/** Drops what is left of an exercise. Sets already done are kept. */
fun List<SessionSet>.withoutExercise(groupId: String) = filter { it.groupId != groupId || it.done }

/**
 * Changes a set. Sets after it in the same exercise that had the same numbers
 * and are still to do follow along, so a new weight is typed once.
 */
fun List<SessionSet>.withNumbers(setId: String, weightLb: Double? = null, reps: Int? = null): List<SessionSet> {
    val at = indexOfFirst { it.id == setId }
    if (at < 0) return this
    val old = this[at]
    return mapIndexed { i, s ->
        val follows = !old.done && i > at && s.groupId == old.groupId && s.warmup == old.warmup && !s.done
        var out = s
        if (weightLb != null && (i == at || follows && s.weightLb == old.weightLb)) out = out.copy(weightLb = weightLb)
        if (reps != null && (i == at || follows && s.reps == old.reps)) out = out.copy(reps = reps)
        out
    }
}

fun List<SessionSet>.withWarmup(setId: String, warmup: Boolean) =
    map { if (it.id == setId) it.copy(warmup = warmup) else it }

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
