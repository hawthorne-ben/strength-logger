package com.strengthlogger.app.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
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

/** The most that bad sleep takes off what the heaviest workout does for you. */
private const val SLEEP_WEIGHT = 0.6

/** After this many days without squats or hinges the legs get sorer from them, so what has them counts for more. */
private const val LEGS_WAIT = 10L
private const val LEGS_WEIGHT = 1.25

/** How long ago stops mattering. */
private const val LONG_AGO = 21.0

/** Hard sets [muscle] got in the last 7 days, and its goal if it has one. */
data class Gap(val muscle: String, val done: Double, val goal: Int?)

/** "squats" or "hinges", and how many days it has been. */
data class Missed(val move: String, val days: Long)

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
    /** It is [tired] only because of something other than lifting or climbing here. */
    val strained: Boolean = false,
    /** Something for the legs in it that hasn't been done for too long. */
    val missed: Missed? = null,
)

val TemplateWithSets.isClimbing get() = rows.isNotEmpty() && rows.all { it.grade != null }
val TemplateWithSets.isLifting get() = !isClimbing && !isYoga

/**
 * Your templates, the one to do next first. That is the one that does the most for the muscles
 * furthest from their goals, or the oldest of those that do about as much, so that variations of
 * the same workout take turns. The others go mostly by how long ago you did them.
 *
 * Each exercise counts for the muscles it does the most for, with the planned sets that would count as hard, and no
 * more of them than are still missing. Muscles trained today or yesterday are left to rest, and workouts that are mostly for
 * those come last. [strained] are muscles that something else has tired, like a ride. Templates with only
 * climbs or yoga come after those with lifts, as they do nothing for muscle goals as planned. After sleeping
 * badly, the heavier a workout is the less it counts. One with squats or hinges counts for more once you
 * have gone without those for over [LEGS_WAIT] days.
 */
fun Stats.nextUp(
    templates: List<TemplateWithSets>, exercises: List<Exercise>, goals: Map<String, Goal>,
    today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault(),
    strained: Set<String> = emptySet(),
    /** How badly you slept, from 0 to 1. */
    tiredness: Double = 0.0,
    /** Muscles that something tomorrow needs rested. Workouts that would tire them come after the others. */
    spare: Set<String> = emptySet(),
): List<NextUp> {
    fun date(at: Long) = Instant.ofEpochSecond(at).atZone(zone).toLocalDate()
    val week = sessions.filter { date(it.session.startedAt) > today.minusDays(7) }
    val done = week.credits(exercises).mapValues { it.value.total().hard }
    val trained = justTrained(exercises, today, zone)
    val resting = trained + strained
    fun aim(muscle: String) = goals[muscle]?.hard?.first ?: if (goals.isEmpty()) AIM_WITHOUT_ANY else AIM_WITHOUT

    val known = exercises.associateBy { it.name.lowercase() }
    fun moves(sets: List<SessionSet>, typical: Set<String>) = sets.any { known[it.exercise.lowercase()]?.similarTo in typical }
    // Those never done aren't missed.
    val missed = ExerciseLibrary.legMoves.mapNotNull { (move, typical) ->
        val last = sessions.filter { moves(it.sets.working(), typical) }.maxOfOrNull { date(it.session.startedAt) } ?: return@mapNotNull null
        Missed(move, ChronoUnit.DAYS.between(last, today)).takeIf { it.days > LEGS_WAIT }
    }.sortedByDescending { it.days }
    val all = templates.map { t ->
        val plan = t.hardSetsByMuscle(known, body.latest?.weightLb)
        // The sets it adds to what is missing, where those for a muscle with nothing yet count most.
        val fills = plan.filterKeys { it !in resting }.mapValues { (muscle, sets) ->
            val missing = maxOf(0.0, aim(muscle) - (done[muscle] ?: 0.0))
            minOf(sets, missing) * missing / aim(muscle)
        }.filterValues { it > 0 }
        fun mostly(muscles: Set<String>) = plan.filterKeys { it in muscles }.values.sum() > plan.values.sum() / 2
        val tired = if (t.isClimbing) CLIMBING_MUSCLES.any { it in trained } else mostly(resting)
        NextUp(
            t, lastUsed(t.template.id), tired, strained = tired && t.isLifting && !mostly(trained),
            gaps = fills.entries.sortedByDescending { it.value }.take(3).map { (muscle, _) -> Gap(muscle, done[muscle] ?: 0.0, goals[muscle]?.hard?.first) },
            need = fills.values.sum(), missed = missed.find { moves(t.sets, ExerciseLibrary.legMoves.getValue(it.move)) },
        )
    }
    val tiring = if (spare.isEmpty()) emptySet() else all.filter { it.template.isLifting && it.template.tires(spare, exercises, body.latest?.weightLb) }.toSet()
    val lifts = all.filter { !it.tired && it.template.isLifting }
    // One that does nothing for what is lacking isn't worth it for that.
    val pool = lifts.filter { it !in tiring && it.need > 0 }.ifEmpty { lifts }.ifEmpty { all.filter { !it.tired } }.ifEmpty { all }
    val loads = if (tiredness > 0) all.associate { it.template.template.id to it.template.plannedLoad(known, body.latest?.weightLb) } else emptyMap()
    val heaviest = loads.values.maxOrNull()?.takeIf { it > 0 }
    fun worth(one: NextUp) = one.need * (if (one.missed != null) LEGS_WEIGHT else 1.0) * if (heaviest == null) 1.0 else 1 - SLEEP_WEIGHT * tiredness * loads.getValue(one.template.template.id) / heaviest
    val most = pool.maxOfOrNull(::worth) ?: return emptyList()
    val best = pool.maxBy(::worth)
    fun plan(one: NextUp) = one.template.hardSetsByMuscle(known, body.latest?.weightLb)
    val first = pool.filter { worth(it) >= AS_GOOD * most || worth(it) >= VARIATION * most && alike(plan(it), plan(best)) >= ALIKE }
        .minWith(compareBy({ it.lastUsed ?: 0L }, { -worth(it) }))
    fun age(one: NextUp) = minOf(one.lastUsed?.let { ChronoUnit.DAYS.between(date(it), today) / LONG_AGO } ?: 1.0, 1.0)
    return listOf(first) + (all - first).sortedWith(compareBy({ it.tired }, { !it.template.isLifting }, { it in tiring }, { -(0.65 * age(it) + 0.35 * if (most > 0) worth(it) / most else 0.0) }))
}

/** What climbing needs rested. */
internal val CLIMBING_MUSCLES = setOf("Forearms", "Lats")

/** Muscles that got enough hard sets today or yesterday to leave them alone. */
internal fun Stats.justTrained(exercises: List<Exercise>, today: LocalDate, zone: ZoneId): Set<String> =
    sessions.filter { it.session.day(zone) in today.minusDays(1)..today }.credits(exercises).filterValues { it.total().hard >= JUST_TRAINED }.keys

internal fun Session.day(zone: ZoneId): LocalDate = Instant.ofEpochSecond(startedAt).atZone(zone).toLocalDate()

/** The planned sets that would count as hard, for the muscles each exercise does the most for. */
private fun TemplateWithSets.hardSetsByMuscle(exercises: Map<String, Exercise>, bodyLb: Double?): Map<String, Double> {
    val plan = HashMap<String, Double>()
    // As if it had been done as planned.
    for (set in sets.lifting().mapIndexed { i, set -> set.copy(completedAt = i + 1L) }.hardSets(bodyLb)) {
        val exercise = exercises[set.exercise.lowercase()] ?: continue
        val most = exercise.shares.values.maxOrNull()
        exercise.shares.filterValues { it == most }.forEach { (muscle, share) -> plan.merge(muscle, share, Double::plus) }
    }
    return plan
}

/** Whether doing it as planned would leave any of [muscles] to rest, as in [justTrained]. */
private fun TemplateWithSets.tires(muscles: Set<String>, exercises: List<Exercise>, bodyLb: Double?): Boolean =
    listOf(PastSession(Session(name = "", startedAt = 0), sets.mapIndexed { i, set -> set.copy(completedAt = i + 1L) }, bodyLb))
        .credits(exercises).any { (muscle, credits) -> muscle in muscles && credits.total().hard >= JUST_TRAINED }

/** What it would take out of you if done as planned, as in [PastSession.load]. */
private fun TemplateWithSets.plannedLoad(exercises: Map<String, Exercise>, bodyLb: Double?): Double =
    PastSession(Session(name = "", startedAt = 0), sets.mapIndexed { i, set -> set.copy(completedAt = i + 1L) }, bodyLb).load(exercises)

/** From 0 for nothing in common to 1 for the same muscles in the same proportions. */
private fun alike(a: Map<String, Double>, b: Map<String, Double>): Double {
    fun size(plan: Map<String, Double>) = sqrt(plan.values.sumOf { it * it })
    val sizes = size(a) * size(b)
    return if (sizes == 0.0) 0.0 else a.entries.sumOf { (muscle, sets) -> sets * (b[muscle] ?: 0.0) } / sizes
}
