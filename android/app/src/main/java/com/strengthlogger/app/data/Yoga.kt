package com.strengthlogger.app.data

/**
 * A practice is one set of an exercise by this name: its reps are minutes, and it has an
 * [SessionSet.effort] once it is done.
 */
object Yoga {
    const val NAME = "Yoga"
    const val MINUTES = 45
    const val MOST_MINUTES = 240

    /** What the watch sends, in the order it offers them. Must match Effort in watch/src/c/workout.h. */
    val answers = Effort.entries
    val usual = Effort.Moderate

    fun set(minutes: Int = MINUTES, groupId: String = newId()) = SessionSet(groupId = groupId, exercise = NAME, reps = minutes, weightLb = 0.0)
}

val SessionSet.isYoga get() = exercise == Yoga.NAME && !isClimb
fun List<SessionSet>.yoga() = filter { it.isYoga }

/** Timed if there was a clock, unless that was left running. Otherwise as long as was planned. */
internal fun SessionSet.practiced(start: Long?, at: Long): Int =
    start?.let { ((at - it + 30) / 60).toInt() }?.takeIf { it <= Yoga.MOST_MINUTES }?.coerceAtLeast(1) ?: reps

/** Of a practice or a climb. */
fun List<SessionSet>.withEffort(setId: String, effort: Effort) = map { if (it.id != setId) it else if (it.isClimb) it.copy(climbEffort = effort) else it.copy(effort = effort) }

/** "45 min" */
val SessionSet.minutesLabel get() = "$reps min"

/** "45 min, moderate", or null if there was none. */
fun List<SessionSet>.yogaText(): String? {
    val done = yoga().filter { it.done }.ifEmpty { return null }
    return (listOf("${done.sumOf { it.reps }} min") + done.mapNotNull { it.effort?.name?.lowercase() }.distinct()).joinToString(", ")
}

/** For each minute, next to the other sports in [load]. */
internal fun yogaLoad(effort: Effort?) = when (effort) { Effort.Easy -> 0.2; Effort.Hard -> 0.6; else -> 0.4 }

val PastSession.isYoga get() = sets.any { it.isYoga && it.done }
val TemplateWithSets.isYoga get() = rows.isNotEmpty() && rows.all { it.exercise == Yoga.NAME }

/** The template for it with nothing else in it, if you have one. */
fun List<TemplateWithSets>.forYoga(): TemplateWithSets? = firstOrNull { it.isYoga }
