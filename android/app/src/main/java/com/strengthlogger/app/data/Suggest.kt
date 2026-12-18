package com.strengthlogger.app.data

import java.time.LocalDate
import java.time.ZoneId

/** About as long as a usual workout: no more exercises once there are this many sets, and none that goes past the most. */
private const val ENOUGH_SETS = 18
private const val MOST_SETS = 22
private const val MOST_EXERCISES = 7

/** What one you haven't done gets, without weight. */
private const val NEW_SETS = 4

/** What an exercise is worth if you haven't done it: planned in a template, a common one, and one that fewer people know. */
private const val PLANNED = 0.9
private const val COMMON = 0.6
private const val LESSER_KNOWN = 0.4

/** What the other half of the body is worth, so that it only gets in if it is short of a good deal more. */
private const val OTHER_HALF = 0.8

/** Below this a set does too little to add an exercise for. */
private const val LEAST_WORTH = 0.1

/** Go with anything: they are small, and tire nothing else. */
private val SMALL_MUSCLES = setOf("Calves", "Tibialis", "Core", "Forearms", "Abductors", "Adductors")
private val LEGS = setOf("Quads", "Hamstrings", "Glutes", "Lower back")

private enum class Half { Upper, Lower, Either }

private val Exercise.half get() = if (muscle in SMALL_MUSCLES) Half.Either else if (muscle in LEGS) Half.Lower else Half.Upper

/** A workout to edit, with what it is mostly for, like "Hamstrings and biceps". Without [sets] if there is nothing to suggest. */
data class SuggestedWorkout(val name: String, val sets: List<SessionSet>)

/**
 * A workout for the muscles furthest from their goals, put together from single exercises. Each time it takes the one whose
 * hard sets do the most for what is still missing, as in [nextUp], and only one of those that could stand in for each
 * other. What you have done before goes first, and so does what goes with the rest of it: the upper or the lower
 * body. Nothing for muscles trained today or yesterday, or [strained] by something else.
 *
 * An exercise gets the sets of last time, with the top set heavier if you are [ready] for that, or else those of a template.
 */
fun Stats.suggestWorkout(
    templates: List<TemplateWithSets>, exercises: List<Exercise>, goals: Map<String, Goal>,
    today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault(), strained: Set<String> = emptySet(),
): SuggestedWorkout {
    val done = sessions.filter { it.session.day(zone) > today.minusDays(7) }.credits(exercises).mapValues { it.value.total().hard }
    val resting = justTrained(exercises, today, zone) + strained
    val aims = if (goals.isEmpty()) ExerciseLibrary.countedMuscles.associateWith { Goal.Size.hard.first } else goals.mapValues { it.value.hard.first }
    val missing = aims.filterKeys { it !in resting }.mapValues { (muscle, aim) -> maxOf(0.0, aim - (done[muscle] ?: 0.0)) }.toMutableMap()
    val bodyLb = body.latest?.weightLb
    val now = today.atTime(23, 59).atZone(zone).toEpochSecond()
    val planned = templates.flatMap { it.sets.groups() }.associateBy { it.first().exercise }

    class Candidate(val exercise: Exercise, val sets: List<SessionSet>, val familiar: Double) {
        // As if done as planned, as ramp-up sets do nothing.
        val hard = sets.mapIndexed { i, set -> set.copy(completedAt = i + 1L) }.hardSets(bodyLb).size
        fun gains() = exercise.shares.mapValues { (muscle, share) -> minOf(share * hard, missing[muscle] ?: 0.0) }
        /** For each hard set, where those for a muscle with nothing yet count most. */
        fun worth() = gains().entries.sumOf { (muscle, sets) -> sets * (missing[muscle] ?: 0.0) / (aims[muscle] ?: 1) } / hard * familiar
    }
    val candidates = exercises.filter { one ->
        one.muscle in ExerciseLibrary.countedMuscles && one.name !in Climbing.exercises && one.shares.none { (muscle, share) -> share >= 0.5 && muscle in resting }
    }.map { one ->
        val last = last(one.name).working()
        val plan = planned[one.name]
        Candidate(
            one, newExercise(one.name, last.ifEmpty { plan ?: List(NEW_SETS) { SessionSet(groupId = "", exercise = one.name, reps = 10, weightLb = 0.0) } }, one.eachSide),
            if (last.isNotEmpty()) 1.0 else if (plan != null) PLANNED else if (ExerciseLibrary.about(one.name) == null) COMMON else LESSER_KNOWN,
        )
    }.filter { it.hard > 0 }.sortedBy { ExerciseLibrary.typical(it.exercise) }  // the first of equals wins

    val picked = ArrayList<Candidate>()
    val filled = HashMap<String, Double>()
    while (picked.size < MOST_EXERCISES && picked.sumOf { it.sets.size } < ENOUGH_SETS) {
        val half = picked.firstOrNull { it.exercise.half != Half.Either }?.exercise?.half
        fun worth(one: Candidate) = one.worth() * if (half == null || one.exercise.half == Half.Either || one.exercise.half == half) 1.0 else OTHER_HALF
        val room = MOST_SETS - picked.sumOf { it.sets.size }
        val best = candidates.filter { one ->
            one.sets.size <= room && (missing[one.exercise.muscle] ?: 0.0) >= 1 && picked.none { ExerciseLibrary.interchangeable(it.exercise, one.exercise) }
        }.maxByOrNull(::worth)?.takeIf { worth(it) >= LEAST_WORTH } ?: break
        best.gains().forEach { (muscle, sets) ->
            filled.merge(muscle, sets, Double::plus)
            missing.computeIfPresent(muscle) { _, left -> left - sets }
        }
        picked += best
    }
    // The half with the most sets first, the big ones first in each, and what they need fresh last.
    val main = picked.filter { it.exercise.half != Half.Either }.groupBy { it.exercise.half }.maxByOrNull { (_, them) -> them.sumOf { it.sets.size } }?.key
    val order = picked.sortedWith(compareBy(
        { if (it.exercise.muscle == "Core") 3 else if (it.exercise.half == Half.Either) 2 else if (it.exercise.half == main) 0 else 1 }, { -it.exercise.loadPerSet() },
    ))
    val sets = order.flatMap { one ->
        val ready = if (one.familiar == 1.0) ready(one.exercise.name, templates, now) else null
        // Also if it is fewer reps with more weight, as these are the sets it was worked out from.
        val top = one.sets.maxBy { it.strength(bodyLb, countLeft = false) }
        if (ready == null) one.sets else one.sets.withNumbers(top.id, ready.weightLb, ready.reps)
    }
    val most = filled.entries.filter { (muscle, sets) -> sets > 0 && picked.any { it.exercise.muscle == muscle } }.sortedByDescending { it.value }.take(2).map { it.key }
    return SuggestedWorkout(most.mapIndexed { i, muscle -> if (i == 0) muscle else muscle.lowercase() }.joinToString(" and "), sets)
}
