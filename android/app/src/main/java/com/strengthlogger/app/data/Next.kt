package com.strengthlogger.app.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.ceil
import kotlin.math.sqrt

/** Hard sets that make a muscle count as just trained. */
private const val JUST_TRAINED = 2.0

/** What to aim for with a muscle that has no goal: the least there is, or the usual if none has one. */
private const val AIM_WITHOUT = 4
private const val AIM_WITHOUT_ANY = 10

/** Workouts that fill this much of what the best one does are as good, so then the oldest one wins. */
private const val AS_GOOD = 0.85

/** A variation of the best one may do less, as long as it is for the same muscles. */
private const val VARIATION = 0.5
private const val ALIKE = 0.7

/** How long ago stops mattering. */
private const val LONG_AGO = 21.0

/** Hard sets [muscle] got in the last 7 days, and its goal if it has one. */
data class Gap(val muscle: String, val done: Double, val goal: Int?)

/** A template as a candidate for today. */
data class NextUp(
    val template: TemplateWithSets,
    val lastUsed: Long?,
    /** Most of it was already trained today or yesterday. */
    val tired: Boolean,
    /** The muscles it does the most for, out of those that are short of sets. */
    val gaps: List<Gap>,
    /** How much it does for what is lacking. */
    val need: Double,
)

/**
 * Your templates, the one to do next first. That is the one that does the most for the muscles
 * furthest from their goals, or the oldest of those that do about as much, so that variations of
 * the same workout take turns. The others go mostly by how long ago you did them.
 *
 * Each exercise counts for its main muscle, with the planned sets that would count as hard, and no
 * more of them than are still missing. Muscles trained today or yesterday are left to rest, and workouts that are mostly for
 * those come last.
 */
fun Stats.nextUp(
    templates: List<TemplateWithSets>, exercises: List<Exercise>, goals: Map<String, Goal>,
    today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault(),
): List<NextUp> {
    fun date(at: Long) = Instant.ofEpochSecond(at).atZone(zone).toLocalDate()
    val week = sessions.filter { date(it.session.startedAt) > today.minusDays(7) }
    val done = week.credits(exercises).mapValues { it.value.total().hard }
    val resting = week.filter { date(it.session.startedAt) >= today.minusDays(1) }.credits(exercises).filterValues { it.total().hard >= JUST_TRAINED }.keys
    fun aim(muscle: String) = goals[muscle]?.hard?.first ?: if (goals.isEmpty()) AIM_WITHOUT_ANY else AIM_WITHOUT

    val known = exercises.associateBy { it.name.lowercase() }
    val all = templates.map { t ->
        val plan = t.hardSetsByMuscle(known, body.latest?.weightLb)
        // The sets it adds to what is missing, where those for a muscle with nothing yet count most.
        val fills = plan.filterKeys { it !in resting }.mapValues { (muscle, sets) ->
            val missing = maxOf(0.0, aim(muscle) - (done[muscle] ?: 0.0))
            minOf(sets, missing) * missing / aim(muscle)
        }.filterValues { it > 0 }
        NextUp(
            t, lastUsed(t.template.id), tired = plan.filterKeys { it in resting }.values.sum() > plan.values.sum() / 2,
            gaps = fills.entries.sortedByDescending { it.value }.take(3).map { (muscle, _) -> Gap(muscle, done[muscle] ?: 0.0, goals[muscle]?.hard?.first) },
            need = fills.values.sum(),
        )
    }
    val pool = all.filter { !it.tired }.ifEmpty { all }
    val most = pool.maxOfOrNull { it.need } ?: return emptyList()
    val best = pool.maxBy { it.need }
    fun plan(one: NextUp) = one.template.hardSetsByMuscle(known, body.latest?.weightLb)
    val first = pool.filter { it.need >= AS_GOOD * most || it.need >= VARIATION * most && alike(plan(it), plan(best)) >= ALIKE }
        .minWith(compareBy({ it.lastUsed ?: 0L }, { -it.need }))
    fun age(one: NextUp) = minOf(one.lastUsed?.let { ChronoUnit.DAYS.between(date(it), today) / LONG_AGO } ?: 1.0, 1.0)
    return listOf(first) + (all - first).sortedWith(compareBy({ it.tired }, { -(0.65 * age(it) + 0.35 * if (most > 0) it.need / most else 0.0) }))
}

/** The planned sets that would count as hard, for the main muscle of each exercise. */
private fun TemplateWithSets.hardSetsByMuscle(exercises: Map<String, Exercise>, bodyLb: Double?): Map<String, Double> {
    val plan = HashMap<String, Double>()
    // As if it had been done as planned.
    for (set in sets.mapIndexed { i, set -> set.copy(completedAt = i + 1L) }.hardSets(bodyLb)) {
        val exercise = exercises[set.exercise.lowercase()] ?: continue
        if (exercise.muscle in ExerciseLibrary.countedMuscles) plan.merge(exercise.muscle, 1.0, Double::plus)
        else exercise.helpers.forEach { plan.merge(it, 0.5, Double::plus) }
    }
    return plan
}

/** From 0 for nothing in common to 1 for the same muscles in the same proportions. */
private fun alike(a: Map<String, Double>, b: Map<String, Double>): Double {
    fun size(plan: Map<String, Double>) = sqrt(plan.values.sumOf { it * it })
    val sizes = size(a) * size(b)
    return if (sizes == 0.0) 0.0 else a.entries.sumOf { (muscle, sets) -> sets * (b[muscle] ?: 0.0) } / sizes
}

/** Sets still to do to reach a goal. If [heavy], any hard ones are done but some of them have to be heavy. */
data class Missing(val muscle: String, val sets: Int, val heavy: Boolean)

/** What [credits] fall short of the goals, the most first. */
fun Map<String, Goal>.missing(credits: Map<String, Map<String, Credit>>): List<Missing> = mapNotNull { (muscle, goal) ->
    val done = credits[muscle].total()
    fun short(aim: Int, got: Double) = ceil(aim - got).toInt()
    val hard = short(goal.hard.first, done.hard)
    val heavy = goal.heavy?.let { short(it.first, done.heavy) } ?: 0
    when {
        hard > 0 && hard >= heavy -> Missing(muscle, hard, heavy = false)
        heavy > 0 -> Missing(muscle, heavy, heavy = true)
        else -> null
    }
}.sortedByDescending { it.sets }

/** The estimated strength of the top set of each of the last [count] workouts with it, oldest first, for a small chart. */
fun Stats.trend(exercise: String, count: Int = 12): List<Double> {
    val bodyLb = body.latest?.weightLb
    val tops = days(exercise).take(count).mapNotNull { it.sets.top(bodyLb) }
    val weighted = tops.firstOrNull()?.let { it.load(bodyLb) > 0 } ?: return emptyList()
    return tops.filter { (it.load(bodyLb) > 0) == weighted }.map { it.strength(bodyLb) }.reversed()
}
