package com.strengthlogger.app.data

private const val DAY = 86_400L

/** How far back a send still says what your limit is. */
const val SEND_DAYS = 90

/** A climb within this many grades of your highest send is heavy, as it builds strength. */
private const val BOULDER_NEAR = 1
private const val ROPE_NEAR = 2

/** How a climb went. [Easy] and [Hard] are sends. Stored by name. */
enum class ClimbEffort { Easy, Hard, Fell }

/** The grades of a discipline in order, so that a step is one grade wherever it is: 5.10d to 5.11a is as far as 5.10a to 5.10b. */
enum class GradeScale(val grades: List<String>) {
    V(listOf("VB") + (0..12).map { "V$it" }),
    Yosemite((5..9).map { "5.$it" } + (10..14).flatMap { n -> "abcd".map { "5.$n$it" } });

    fun rank(grade: String?): Int = grades.indexOf(grade)
    fun grade(rank: Int): String = grades[rank.coerceIn(grades.indices)]
}

object Climbing {
    const val BOULDERING = "Bouldering"
    const val TOP_ROPE = "Top Rope"
    const val LEAD = "Lead Climbing"
    val exercises = listOf(BOULDERING, TOP_ROPE, LEAD)

    fun scale(exercise: String) = if (exercise == BOULDERING) GradeScale.V else GradeScale.Yosemite
    fun firstGrade(exercise: String) = if (exercise == BOULDERING) "V2" else "5.9"

    /** Where most falls are: anywhere on a boulder, near the top of a rope. */
    fun usualFall(exercise: String) = if (exercise == BOULDERING) 50 else 75

    /** What the watch sends, in the order it offers them. Must match Effort in watch/src/c/workout.h. */
    val answers = listOf(ClimbEffort.Easy to null, ClimbEffort.Hard to null, ClimbEffort.Fell to 85, ClimbEffort.Fell to 50)

    /**
     * The id of the climb after [id]. The watch works out the same one, so that it can go on to the
     * next climb without the phone. Must match next_id in watch/src/c/workout.c.
     */
    fun nextId(id: String): String = id.dropLast(12) + "%012x".format((id.takeLast(12).toLong(16) + 1) and 0xffff_ffff_ffffL)
}

val SessionSet.isClimb get() = grade != null
val SessionSet.isLift get() = !isClimb && !isYoga
fun List<SessionSet>.lifting() = filter { it.isLift }
fun List<SessionSet>.climbing() = filter { it.isClimb }

/** Without the climb that is always waiting after the last one. */
fun List<SessionSet>.planned() = filter { it.done || !it.isClimb }

val SessionSet.gradeRank get() = Climbing.scale(exercise).rank(grade)
val SessionSet.sent get() = isClimb && done && climbEffort != ClimbEffort.Fell

/** The share of a hard set it counts as. A fall counts by how far up it was. */
val SessionSet.climbCredit: Double get() = when {
    !isClimb || !done || climbEffort == ClimbEffort.Easy -> 0.0
    climbEffort != ClimbEffort.Fell -> 1.0
    (climbProgressPct ?: 0) >= 70 -> 1.0
    (climbProgressPct ?: 0) >= 30 -> 0.5
    else -> 0.0
}

/** Whether a hard send was near [best], the rank of the highest one lately. */
internal fun SessionSet.isNearLimit(best: Int) =
    sent && climbEffort != ClimbEffort.Easy && gradeRank >= best - if (exercise == Climbing.BOULDERING) BOULDER_NEAR else ROPE_NEAR

/** The highest grade sent, or null. Only for climbs of one discipline. */
fun List<SessionSet>.topSend(): SessionSet? = filter { it.sent }.maxByOrNull { it.gradeRank }

/** The grade in the middle of these, which is what to start the next one at. */
fun List<SessionSet>.middleGrade(): String? = climbing().sortedBy { it.gradeRank }.let { it.getOrNull(it.size / 2) }?.grade

/** "8 climbs, top V5", with the top of each discipline. */
fun List<SessionSet>.climbText(): String? {
    val climbs = climbing().filter { it.done }.ifEmpty { return null }
    val tops = climbs.groupBy { it.exercise }.values.mapNotNull { it.topSend()?.grade }
    return (if (climbs.size == 1) "1 climb" else "${climbs.size} climbs") + if (tops.isEmpty()) "" else ", top ${tops.joinToString(" and ")}"
}

/** "easy", nothing for a hard send, or "fell at 50%". */
fun SessionSet.effortText(): String? = when (climbEffort) {
    ClimbEffort.Easy -> "easy"
    ClimbEffort.Fell -> "fell at $climbProgressPct%"
    else -> null
}

fun List<SessionSet>.withGrade(setId: String, grade: String) = map { if (it.id == setId) it.copy(grade = grade) else it }

fun List<SessionSet>.withEffort(setId: String, effort: ClimbEffort, progress: Int? = null) =
    map { if (it.id == setId) it.copy(climbEffort = effort, climbProgressPct = if (effort == ClimbEffort.Fell) progress ?: Climbing.usualFall(it.exercise) else null) else it }

/**
 * What to keep of a workout as a plan. Grades depend on what the gym has set that day, so climbs already planned in [before]
 * stay as they are.
 */
fun List<SessionSet>.forTemplate(before: List<SessionSet> = emptyList()): List<SessionSet> = groups().inOrderOf(before).flatMap { group ->
    val planned = before.filter { it.isClimb && it.exercise == group.first().exercise }
    if (planned.isEmpty()) group.map { it.copy(climbEffort = null, climbProgressPct = null, effort = null) } else planned.map { it.copy(id = newId(), groupId = group.first().groupId) }
}

/** The order of the template [before] stays, and what is new in it goes after what it was done after. */
private fun List<List<SessionSet>>.inOrderOf(before: List<SessionSet>): List<List<SessionSet>> {
    var at = -1
    return map { group -> before.indexOfFirst { it.exercise == group.first().exercise }.let { if (it >= 0) at = it }; at to group }.sortedBy { it.first }.map { it.second }
}

/** The sends of each grade in the last [SEND_DAYS] days, the highest first. */
fun Stats.sends(exercise: String, now: Long = System.currentTimeMillis() / 1000): List<Pair<String, Int>> =
    days(exercise).filter { now - it.session.startedAt <= SEND_DAYS * DAY }.flatMap { it.sets }.filter { it.sent }
        .groupingBy { it.gradeRank }.eachCount().toList().sortedByDescending { it.first }.map { (rank, count) -> Climbing.scale(exercise).grade(rank) to count }

/** The highest send of every workout that had one, oldest first. */
fun Stats.topSends(exercise: String): List<Pair<Long, SessionSet>> =
    days(exercise).mapNotNull { day -> day.sets.topSend()?.let { day.session.startedAt to it } }.reversed()

/** The discipline of the last climb, if there ever was one. */
fun Stats.lastClimbing(): String? = sessions.firstNotNullOfOrNull { past -> past.sets.lastOrNull { it.isClimb && it.done }?.exercise }

/** The rank of the highest send in this workout and the [SEND_DAYS] days before it, for each workout by id and discipline. */
internal fun List<PastSession>.bestSends(): Map<String, Map<String, Int>> {
    val sends = flatMap { past -> past.sets.filter { it.sent }.map { past.session.startedAt to it } }.groupBy { it.second.exercise }
    return associate { past ->
        val at = past.session.startedAt
        past.session.id to past.sets.filter { it.sent }.map { it.exercise }.distinct().associateWith { name ->
            sends.getValue(name).filter { (then, _) -> then <= at && at - then <= SEND_DAYS * DAY }.maxOf { it.second.gradeRank }
        }
    }
}
