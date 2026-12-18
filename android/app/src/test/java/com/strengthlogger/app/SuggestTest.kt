package com.strengthlogger.app

import com.strengthlogger.app.data.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class SuggestTest {
    private val today = LocalDate.of(2026, 12, 18)
    private val all = ExerciseLibrary.builtIn
    private val known = all.associateBy { it.name }

    private fun sets(name: String, left: Int?, vararg numbers: Pair<Double, Int>) =
        numbers.map { (lb, reps) -> SessionSet(groupId = name, exercise = name, reps = reps, weightLb = lb, repsLeft = left) }
    private fun workout(daysAgo: Long, vararg groups: List<SessionSet>): PastSession {
        val at = today.minusDays(daysAgo).atTime(18, 0).toEpochSecond(ZoneOffset.UTC)
        return PastSession(Session("w$daysAgo", "w", at, at + 3600), groups.toList().flatten().mapIndexed { i, set -> set.copy(completedAt = at + i) })
    }
    private fun Stats.suggest(goals: Map<String, Goal>, templates: List<TemplateWithSets> = emptyList(), strained: Set<String> = emptySet()) =
        suggestWorkout(templates, all, goals, today, ZoneOffset.UTC, strained)
    private val SuggestedWorkout.names get() = sets.map { it.exercise }.distinct()
    private val threes = arrayOf(100.0 to 8, 100.0 to 8, 100.0 to 8)

    @Test fun fillsInWhatYouDidWithMoreWhereYouAreReady() {
        val stats = Stats(listOf(workout(8, sets("Lying Leg Curl", 2, 100.0 to 10, 130.0 to 10), sets("Dumbbell Curl", 1, 60.0 to 10, 60.0 to 9))))
        val one = stats.suggest(mapOf("Hamstrings" to Goal.Maintain, "Biceps" to Goal.Maintain))
        fun numbers(name: String) = one.sets.filter { it.exercise == name }.map { it.weightLb to it.reps }
        assertEquals("the top set goes up", listOf(100.0 to 10, 135.0 to 10), numbers("Lying Leg Curl"))
        assertEquals(listOf(60.0 to 10, 60.0 to 9), numbers("Dumbbell Curl"))
        assertTrue("it is still to do", one.sets.none { it.done || it.repsLeft != null || it.startedAt != null })
        assertEquals(one.names.size, one.sets.map { it.groupId }.distinct().size)
    }

    @Test fun moreWeightMayBeForFewerReps() {
        val stats = Stats(listOf(workout(3, sets("Tibialis Raise", 2, 20.0 to 10, 40.0 to 13))))
        val template = TemplateWithSets(Template("t", "t"), sets("Tibialis Raise", null, 20.0 to 10, 40.0 to 10).mapIndexed { i, set -> set.toTemplateSet("t", i) })
        val from = Stats(stats.sessions.map { it.copy(session = it.session.copy(templateId = "t")) })
        assertEquals(listOf(20.0 to 10, 42.5 to 10), from.suggest(mapOf("Tibialis" to Goal.Size), listOf(template)).sets.map { it.weightLb to it.reps })
    }

    @Test fun whatYouNeverDidComesFromATemplateOrHasFourSets() {
        val template = TemplateWithSets(Template("t", "t"), sets("Leg Extension", null, 90.0 to 12, 90.0 to 12).mapIndexed { i, set -> set.toTemplateSet("t", i) })
        val one = Stats().suggest(mapOf("Quads" to Goal.Maintain), listOf(template))
        assertEquals(listOf(90.0 to 12, 90.0 to 12), one.sets.filter { it.exercise == "Leg Extension" }.map { it.weightLb to it.reps })
        val new = Stats().suggest(mapOf("Chest" to Goal.Maintain))
        assertEquals("the most typical one", listOf("Bench Press"), new.names)
        assertEquals(List(4) { 0.0 to 10 }, new.sets.map { it.weightLb to it.reps })
        assertEquals("Chest", new.name)
    }

    @Test fun leavesTiredMusclesAlone() {
        val goals = mapOf("Chest" to Goal.Size, "Lats" to Goal.Size, "Quads" to Goal.Size, "Calves" to Goal.Size)
        val stats = Stats(listOf(workout(1, sets("Bench Press", 1, *threes))))
        val one = stats.suggest(goals, strained = setOf("Quads"))
        val worked = one.names.flatMap { name -> known.getValue(name).shares.filterValues { it >= 0.5 }.keys }.toSet()
        assertTrue("$worked", worked.none { it in setOf("Chest", "Triceps", "Front delts", "Quads") })
        assertTrue(worked.containsAll(setOf("Lats", "Calves")))
    }

    @Test fun oneOfAKindAndNotTooLong() {
        val one = Stats().suggest(emptyMap())
        assertTrue("${one.sets.size}", one.sets.size in 18..22)
        assertTrue(one.names.size <= 7)
        for (a in one.names) for (b in one.names) if (a != b) assertFalse("$a, $b", ExerciseLibrary.interchangeable(known.getValue(a), known.getValue(b)))
    }

    @Test fun staysWithOneHalfUnlessTheOtherIsShortOfMore() {
        val goals = mapOf("Chest" to Goal.Size, "Side delts" to Goal.Size, "Hamstrings" to Goal.Size)
        fun after(curls: Int) = Stats(listOf(workout(3, sets("Lying Leg Curl", 1, *Array(curls) { 100.0 to 8 }), sets("Lateral Raise", 1, 40.0 to 8)), workout(9, sets("Bench Press", 1, *threes))))
            .suggest(goals).names.map { known.getValue(it).muscle }
        val order = after(0)
        assertEquals("Chest", order.first())
        assertTrue("nothing for the hamstrings yet, so they get in, after all of the rest: $order", "Hamstrings" in order && order.dropWhile { it != "Hamstrings" }.all { it == "Hamstrings" })
    }

    @Test fun theLastOneIsFromTheSameHalf() {
        // With room for five: after the others the biceps miss 8 of 10, and the hamstrings 9.
        val names = listOf("Lat Pulldown", "Bench Press", "Lateral Raise", "Rear Delt Fly", "Dumbbell Curl")
        val fours = Array(4) { 100.0 to 8 }
        val goals = listOf("Lats", "Chest", "Side delts", "Rear delts", "Biceps", "Hamstrings").associateWith { Goal.Size }
        val stats = Stats(listOf(workout(3, sets("Lying Leg Curl", 1, 100.0 to 8)), workout(9, *names.map { sets(it, 1, *fours) }.toTypedArray())))
        assertEquals(names.toSet(), stats.suggest(goals).names.toSet())
    }

    @Test fun nothingWhenNothingIsShort() {
        val stats = Stats(listOf(workout(3, sets("Bench Press", 1, *threes, *threes))))
        assertEquals(SuggestedWorkout("", emptyList()), stats.suggest(mapOf("Chest" to Goal.Maintain)))
    }
}
