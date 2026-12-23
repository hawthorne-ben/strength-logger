package com.strengthlogger.app.data

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

private const val DAY = 86_400L

/** How far back still says something about now. */
internal const val RECENT_DAYS = 42

/** Longer, as it takes many workouts to tell standing still from slow progress. */
private const val PLATEAU_DAYS = 56

/**
 * What a set says about your strength, for comparing the same exercise over time. Like
 * [estimatedMax], but it goes on past 12 reps, so getting better at long sets shows. Just the reps
 * if there is no weight to go by.
 */
fun SessionSet.strength(bodyLb: Double?, countLeft: Boolean = true): Double {
    val total = reps + if (countLeft) minOf(repsLeft ?: 0, MAX_REPS_LEFT) else 0
    val load = load(bodyLb)
    return if (load > 0) load * (1 + total / 30.0) else total.toDouble()
}

/**
 * Leaves out sets with 3+ left if another was at least as heavy and rated closer to failure. 8 reps with 3+ left would
 * otherwise beat 10 to failure at the same weight, which says more.
 */
fun List<SessionSet>.telling(bodyLb: Double?): List<SessionSet> {
    val sets = working()
    val rated = sets.filter { it.repsLeft != null && it.repsLeft <= MAX_REPS_LEFT }
    return sets.filter { one -> (one.repsLeft ?: 0) <= MAX_REPS_LEFT || rated.none { it.load(bodyLb) >= one.load(bodyLb) } }
}

/** The set that says the most about a workout. In a pyramid, the others are there to lead up to it. */
fun List<SessionSet>.top(bodyLb: Double?, countLeft: Boolean = true): SessionSet? =
    (if (countLeft) telling(bodyLb) else working()).maxByOrNull { it.strength(bodyLb, countLeft) }

private fun step(lb: Double, set: SessionSet) = (if (lb < 50) 2.5 else 5.0) * if (ExerciseLibrary.isPair(set.exercise, set.eachSide)) 2 else 1

private fun rounded(lb: Double, set: SessionSet) = step(lb, set).let { (lb / it).roundToInt() * it }

/** About 2.5% more, in steps you can load. */
private fun heavier(lb: Double, set: SessionSet) = step(lb, set).let { lb + maxOf(it, (lb * 0.025 / it).roundToInt() * it) }

// ---- Ready for more ----

/** What to do next time for the top set. [setId] is the one in the template, if the workout came from one. [maxedOut] is when only reps can go up. */
data class Ready(val weightLb: Double, val reps: Int, val template: Template? = null, val setId: String? = null, val maxedOut: Boolean = false)

/**
 * Whether the top set of the last workout went well enough to add weight: the planned reps with two
 * or more left, or with one left two workouts in a row. Says nothing if reps left wasn't answered,
 * or if the template already asks for more.
 */
fun Stats.ready(exercise: String, templates: List<TemplateWithSets>, now: Long = System.currentTimeMillis() / 1000): Ready? {
    val days = days(exercise)
    val last = days.firstOrNull()?.takeIf { now - it.session.startedAt <= RECENT_DAYS * DAY } ?: return null
    val bodyLb = body.latest?.weightLb
    val top = last.sets.top(bodyLb) ?: return null
    val template = templates.find { it.template.id == last.session.templateId }
    val planned = template?.sets?.filter { it.exercise == exercise }?.maxByOrNull { it.strength(bodyLb, countLeft = false) }
    val bar = planned ?: top
    fun SessionSet.left(atLeast: Int) =
        repsLeft != null && repsLeft >= atLeast && load(bodyLb) >= bar.load(bodyLb) && reps >= bar.reps
    val again = days.getOrNull(1)?.sets?.top(bodyLb)?.let { it.left(1) && it.load(bodyLb) >= top.load(bodyLb) } ?: false
    if (!top.left(2) && !(top.left(1) && again)) return null
    val lb = top.weightLb
    return when {
        ExerciseLibrary.isAssisted(exercise) && lb > 0 -> Ready(maxOf(0.0, lb - step(lb, top)), bar.reps, template?.template, planned?.id)
        lb == 0.0 -> Ready(0.0, top.reps + 1, template?.template, planned?.id)
        else -> {
            val next = most(exercise).let { most -> if (most == null) heavier(lb, top) else minOf(heavier(lb, top), most) }
            if (next > lb) Ready(next, bar.reps, template?.template, planned?.id)
            else Ready(lb, maxOf(bar.reps, top.reps) + 1, template?.template, planned?.id, maxedOut = true)
        }
    }
}

/** The set still to do in this workout that [ready] is about. Null if it already asks for that much. */
fun List<SessionSet>.setFor(ready: Ready, bodyLb: Double?): SessionSet? {
    val top = maxByOrNull { it.strength(bodyLb, countLeft = false) } ?: return null
    val goal = top.copy(weightLb = ready.weightLb, reps = ready.reps)
    return top.takeIf { !it.done && it.startedAt == null && it.strength(bodyLb, false) < goal.strength(bodyLb, false) }
}

// ---- The next set ----

data class Suggestion(val setId: String, val weightLb: Double, val reps: Int, val lighter: Boolean)

/**
 * A change to the next set, if the last one went very differently than planned. Lighter if there
 * was nothing left and a heavier set is still to come, to finish it with none or one left. Heavier
 * if there were at least two more left than last time, for the same weight and reps.
 */
fun Stats.suggestion(group: List<SessionSet>): Suggestion? {
    val last = group.working().maxByOrNull { it.completedAt!! } ?: return null
    val next = group.firstOrNull { !it.done }?.takeIf { it.startedAt == null && it.reps > 0 } ?: return null
    if (last.repsLeft == null || ExerciseLibrary.isAssisted(next.exercise)) return null
    val bodyLb = body.latest?.weightLb
    if (last.repsLeft == 0 && next.weightLb > last.weightLb) {
        val load = last.strength(bodyLb) / (1 + (next.reps + 0.5) / 30)
        val lb = maxOf(0.0, rounded(load - (next.load(bodyLb) - next.weightLb), next))
        return if (lb < next.weightLb) Suggestion(next.id, lb, next.reps, lighter = true) else null
    }
    val before = days(next.exercise).firstOrNull()?.takeIf { it.session.condition == null } ?: return null
    val same = before.sets.working().find { it.weightLb == last.weightLb && it.reps == last.reps && it.repsLeft != null } ?: return null
    val then = previous(next, group) ?: return null
    if (last.repsLeft - same.repsLeft!! < 2 || next.weightLb < last.weightLb || next.weightLb <= 0 || next.weightLb > then.weightLb) return null
    val lb = most(next.exercise).let { most -> if (most == null) heavier(next.weightLb, next) else minOf(heavier(next.weightLb, next), most) }
    return if (lb > next.weightLb) Suggestion(next.id, lb, next.reps, lighter = false) else null
}

// ---- Standing still ----

/** [easy] means there is usually room to push harder, so that comes first. */
data class Plateau(val weeks: Int, val easy: Boolean)

/**
 * Whether the top set has gained 1% or less in the last eight weeks, going by at least five
 * workouts over five weeks. Good and bad days differ by more than most people gain in three weeks,
 * so anything shorter cries wolf: LongTermTest has the numbers. Only normal workouts count, and
 * only those that say how many reps were left.
 */
fun Stats.plateau(exercise: String, now: Long = System.currentTimeMillis() / 1000): Plateau? {
    val bodyLb = body.latest?.weightLb
    val tops = days(exercise).filter { it.session.condition == null && now - it.session.startedAt <= PLATEAU_DAYS * DAY }
        .mapNotNull { day -> day.sets.top(bodyLb)?.takeIf { it.repsLeft != null }?.let { day.session.startedAt to it } }
    if (tops.size < 5 || now - tops.first().first > 14 * DAY) return null
    if (tops.map { it.second.load(bodyLb) > 0 }.distinct().size > 1) return null  // pounds and reps don't compare
    val span = (tops.first().first - tops.last().first) / DAY.toDouble()
    if (span < 34.5) return null  // five weeks, give or take the time of day
    val days = tops.map { (at, _) -> (at - tops.last().first) / DAY.toDouble() }
    val values = tops.map { it.second.strength(bodyLb) }
    val (x, y) = days.average() to values.average()
    val slope = days.indices.sumOf { (days[it] - x) * (values[it] - y) } / days.sumOf { (it - x) * (it - x) }
    if (slope * span > 0.01 * y) return null
    return Plateau((span / 7).roundToInt(), easy = tops.map { it.second.repsLeft!! }.average() >= 2)
}

/** Up to three exercises that could take its place, and that you haven't done lately. The last is one that fewer people know, if there is one. */
fun Stats.alternatives(exercise: String, all: List<Exercise>, now: Long = System.currentTimeMillis() / 1000): List<Exercise> {
    val known = all.find { it.name == exercise } ?: return emptyList()
    val (lesserKnown, common) = ExerciseLibrary.similar(known, all)
        .filter { other -> days(other.name).none { now - it.session.startedAt <= RECENT_DAYS * DAY } }
        .partition { ExerciseLibrary.about(it.name) != null }
    val one = lesserKnown.take(1)
    return common.take(3 - one.size) + one + lesserKnown.drop(1).take(maxOf(0, 3 - one.size - common.size))
}

// ---- Compared with usual ----

/** How much stronger than usual, where 0.03 is 3%. [overall] is null with fewer than two exercises to judge. */
data class Form(val overall: Double?, val byExercise: Map<String, Double>)

/**
 * Compares the top sets of a workout with those of the six weeks before it, where recent ones weigh
 * more. An exercise needs three normal workouts in that time.
 */
fun Stats.form(past: PastSession): Form {
    val at = past.session.startedAt
    val changes = past.sets.filter { it.done }.groupBy { it.exercise }.mapNotNull { (exercise, sets) ->
        val before = days(exercise).filter {
            it.session.condition == null && it.session.startedAt < at && at - it.session.startedAt <= RECENT_DAYS * DAY
        }
        fun change(countLeft: Boolean): Double? {
            val today = sets.top(past.bodyLb, countLeft)?.takeIf { !countLeft || it.repsLeft != null } ?: return null
            val earlier = before.mapNotNull { day -> day.sets.top(past.bodyLb, countLeft)?.let { day.session.startedAt to it } }
                .filter { (_, top) -> (!countLeft || top.repsLeft != null) && (top.load(past.bodyLb) > 0) == (today.load(past.bodyLb) > 0) }
            if (earlier.size < 3) return null
            val weights = earlier.map { (then, _) -> 0.5.pow((at - then) / (14.0 * DAY)) }
            val usual = earlier.indices.sumOf { weights[it] * earlier[it].second.strength(past.bodyLb, countLeft) } / weights.sum()
            return today.strength(past.bodyLb, countLeft) / usual - 1
        }
        // Reps left only compare with workouts that have them too.
        (change(true) ?: change(false))?.let { exercise to it }
    }.toMap()
    val hard = past.hardSets.groupingBy { it.exercise }.eachCount()
    val weights = changes.keys.associateWith { maxOf(1, hard[it] ?: 0) }
    val overall = if (changes.size < 2) null else changes.entries.sumOf { it.value * weights.getValue(it.key) } / weights.values.sum()
    return Form(overall, changes)
}

/** Like "3% stronger than usual". */
fun Form.text(): String? = overall?.let {
    val percent = abs(it * 100).roundToInt()
    // A percent either way is within what the estimate is off by.
    if (percent <= 1) "As strong as usual" else "$percent% ${if (it > 0) "stronger" else "weaker"} than usual"
}

// ---- Rest ----

/** The middle one of the rests between sets of [exercise] in the last 30 days, and in the 60 before that. Null with fewer than five. */
fun Stats.usualRest(exercise: String, now: Long = System.currentTimeMillis() / 1000): Pair<Int, Int?>? {
    fun median(ages: LongRange): Int? {
        val rests = sessions.filter { now - it.session.startedAt in ages }.flatMap { past ->
            val timings = past.sets.timings()
            past.sets.filter { it.done }.sortedBy { it.completedAt }.zipWithNext()
                .mapNotNull { (a, b) -> if (a.exercise == exercise && b.exercise == exercise) timings[b.id]?.restSec else null }
        }.sorted()
        return if (rests.size < 5) null else (rests[rests.size / 2] / 5.0).roundToInt() * 5
    }
    return median(0..30 * DAY)?.let { it to median(30 * DAY + 1..90 * DAY) }
}

// ---- Over time ----

/** What progress on an exercise is measured by. [LongSets] are over 12 reps, where a one-rep max says little. */
enum class Gauge { OneRepMax, LongSets, Reps }

data class Course(val gauge: Gauge, val points: List<Point>) {
    data class Point(val at: Long, val set: SessionSet, val value: Double)
}

/** The best set of every workout with it, oldest first. All charts go by this, so that they agree. Null if it was never done. */
fun Stats.course(exercise: String): Course? {
    val tops = days(exercise).mapNotNull { day -> day.sets.top(day.bodyLb)?.let { day to it } }
    fun weighted(top: Pair<ExerciseDay, SessionSet>) = top.second.load(top.first.bodyLb) > 0
    val same = tops.filter { weighted(it) == weighted(tops.first()) }.ifEmpty { return null }  // pounds and reps don't compare
    val gauge = when {
        !weighted(same.first()) -> Gauge.Reps
        same.count { it.second.reps > 12 } * 2 >= same.size -> Gauge.LongSets
        else -> Gauge.OneRepMax
    }
    return Course(gauge, same.map { (day, top) ->
        val lb = day.bodyLb
        val set = when (gauge) {
            Gauge.OneRepMax -> day.sets.telling(lb).maxBy { it.estimatedMax(lb) }
            Gauge.LongSets -> top
            Gauge.Reps -> day.sets.working().maxBy { it.reps }
        }
        val value = when (gauge) {
            Gauge.OneRepMax -> set.estimatedMax(lb)
            Gauge.LongSets -> set.strength(lb)
            Gauge.Reps -> set.reps.toDouble()
        }
        Course.Point(day.session.startedAt, set, value)
    }.reversed())
}
