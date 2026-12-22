package com.strengthlogger.app.data

private const val DAY = 86_400L

/** How far back a send still says what your limit is. */
const val SEND_DAYS = 90

/** A boulder within this many grades of your highest send is heavy, as it builds strength. */
private const val NEAR = 1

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

    /** How far you got before the first fall or hang, in percent, from null for a send. The order is that of Far in watch/src/c/workout.h. */
    val far = listOf(null, 90, 75, 50, 25)

    /** What the watch sends: how far, and how hard. Must match workout_set_answer in watch/src/c/workout.c. */
    val answers = far.flatMap { pct -> Effort.entries.map { it to pct } }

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
val SessionSet.sent get() = isClimb && done && climbProgressPct == null

/**
 * The share of a hard set it counts as. That goes by how hard it was, as it is being close to failure that counts. How
 * far up only matters if it was over too soon to be a set: a quarter of a rope takes as long as a boulder, but a quarter
 * of a boulder is two or three moves.
 */
val SessionSet.climbCredit: Double get() = if (!isClimb || !done) 0.0 else enough * when (climbEffort) {
    Effort.Easy -> 0.0
    Effort.Moderate -> 0.5
    else -> 1.0
}

private val SessionSet.enough: Double get() = (climbProgressPct ?: 100).let { pct ->
    if (pct >= if (exercise == Climbing.BOULDERING) 50 else 25) 1.0 else 0.5
}

/** How much of it was climbed, for what it took out of you. On a rope that is how far up it was. */
internal val SessionSet.climbed: Double get() = if (exercise == Climbing.BOULDERING) enough else (climbProgressPct ?: 100) / 100.0

/**
 * Whether it was near [best], the rank of the highest send lately, also if you fell. Only on a boulder: a rope is minutes
 * of climbing, which builds endurance rather than strength.
 */
internal fun SessionSet.isNearLimit(best: Int) =
    done && exercise == Climbing.BOULDERING && climbEffort != Effort.Easy && gradeRank >= best - NEAR

/** What to guess from how hard a climb was, see shared/guess_effort.c: one more than the rank of the hardest hard send in [SEND_DAYS] days, or 0. */
fun List<SessionSet>.limit(exercise: String, now: Long = System.currentTimeMillis() / 1000): Int =
    filter { it.exercise == exercise && it.sent && it.climbEffort == Effort.Hard && now - it.completedAt!! <= SEND_DAYS * DAY }.maxOfOrNull { it.gradeRank + 1 } ?: 0

/** How hard it probably was, as the watch would guess. */
fun SessionSet.guessEffort(limit: Int): Effort = RepsLeft.effort(exercise == Climbing.BOULDERING, gradeRank, limit)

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

/** "moderate", or "hard to 50%" */
fun SessionSet.effortText(): String? = if (!isClimb || !done) null else
    (climbEffort ?: Effort.Hard).name.lowercase() + (climbProgressPct?.let { " to $it%" } ?: "")

fun List<SessionSet>.withGrade(setId: String, grade: String) = map { if (it.id == setId) it.copy(grade = grade) else it }

/** [pct] is how far up it was, or null for a send. */
fun List<SessionSet>.withFar(setId: String, pct: Int?) = map { if (it.id == setId) it.copy(climbProgressPct = pct) else it }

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
        past.session.id to past.sets.filter { it.isClimb && it.done }.map { it.exercise }.distinct().mapNotNull { name ->
            sends[name].orEmpty().filter { (then, _) -> then <= at && at - then <= SEND_DAYS * DAY }.maxOfOrNull { it.second.gradeRank }?.let { name to it }
        }.toMap()
    }
}
