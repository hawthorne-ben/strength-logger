package com.strengthlogger.app

import com.strengthlogger.app.data.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class NextTest {
    private val today = LocalDate.of(2026, 12, 15)

    private fun sets(vararg names: String) = names.flatMap { name ->
        List(3) { SessionSet(groupId = name, exercise = name, reps = 8, weightLb = 100.0) }
    }
    private fun template(id: String, vararg names: String) =
        TemplateWithSets(Template(id, id), sets(*names).mapIndexed { i, set -> set.toTemplateSet(id, i) })
    private fun workout(id: String, daysAgo: Int, vararg names: String): PastSession {
        val at = today.minusDays(daysAgo.toLong()).atTime(18, 0).toEpochSecond(ZoneOffset.UTC)
        return PastSession(Session("$id$daysAgo", id, at, at + 3600, id), sets(*names).mapIndexed { i, set -> set.copy(completedAt = at + i, repsLeft = 1) })
    }
    private val upper = template("Upper", "Bench Press", "Barbell Row")
    private val legs = template("Legs", "Leg Press", "Lying Leg Curl")
    private val squats = template("Squats", "Back Squat", "Leg Extension")
    private val back = template("Back", "Lat Pulldown", "Crunch")
    private fun order(stats: Stats, vararg templates: TemplateWithSets, goals: Map<String, Goal> = emptyMap()) =
        stats.nextUp(templates.toList(), ExerciseLibrary.builtIn, goals, today, ZoneOffset.UTC).map { it.template.template.id }

    @Test fun goesByWhatIsLackingNotByAge() {
        val stats = Stats(listOf(workout("Upper", 3, "Bench Press", "Barbell Row"), workout("Legs", 8, "Leg Press", "Lying Leg Curl"), workout("Upper", 40, "Bench Press")))
        val goals = mapOf("Chest" to Goal.Size, "Lats" to Goal.Maintain, "Upper back" to Goal.Maintain, "Quads" to Goal.Maintain, "Hamstrings" to Goal.Maintain)
        assertEquals("Upper is more recent, and legs have nothing", "Legs", order(stats, upper, legs, goals = goals).first())
        val legsDone = Stats(listOf(workout("Legs", 2, "Leg Press", "Lying Leg Curl"), workout("Upper", 3, "Bench Press", "Barbell Row")))
        assertEquals("chest is furthest from its goal", "Upper", order(legsDone, legs, upper, goals = goals).first())
        assertEquals("until it has no goal to speak of", "Legs",
            order(legsDone, legs, upper, goals = mapOf("Quads" to Goal.Size, "Hamstrings" to Goal.Size, "Glutes" to Goal.Size)).first())
    }

    @Test fun variationsTakeTurns() {
        val a = template("Legs A", "Leg Press", "Lying Leg Curl")
        val b = template("Legs B", "Back Squat", "Seated Leg Curl")
        fun first(lastA: Int, lastB: Int) = order(
            Stats(listOf(workout("Legs A", lastA, "Leg Press"), workout("Legs B", lastB, "Back Squat")).sortedByDescending { it.session.startedAt }), a, b).first()
        assertEquals("Legs B", first(8, 15))
        assertEquals("Legs A", first(15, 8))
    }

    @Test fun skipsWhatWasJustTrained() {
        val stats = Stats(listOf(workout("Legs", 1, "Leg Press", "Lying Leg Curl"), workout("Upper", 3, "Bench Press", "Barbell Row")))
        val order = order(stats, upper, legs, squats, back)
        assertEquals("Back", order.first())
        assertEquals("both leg days come last, also the one never done", setOf("Legs", "Squats"), order.takeLast(2).toSet())
        assertEquals("with nothing else, one of them has to do", "Squats", order(stats, legs, squats).first())
    }

    @Test fun rampUpSetsDoNothingForAMuscle() {
        // Three sets planned, but only the last is hard.
        val light = template("Ramp", "Bench Press").let { t -> t.copy(rows = t.rows.mapIndexed { i, row -> row.copy(weightLb = listOf(45.0, 95.0, 225.0)[i]) }) }
        val full = template("Full", "Bench Press")
        fun need(t: TemplateWithSets) = Stats().nextUp(listOf(t), ExerciseLibrary.builtIn, emptyMap(), today).single().need
        assertEquals(need(full) / 3, need(light), 0.001)
    }

    @Test fun theOthersGoMostlyByAge() {
        val stats = Stats(listOf(workout("Upper", 3, "Bench Press"), workout("Legs", 6, "Leg Press"), workout("Squats", 20, "Back Squat")))
        val order = order(stats, upper, legs, squats, back)
        assertEquals("Back", order.first())
        assertEquals("Squats", order[1])
        assertEquals("Upper", order.last())
    }

    @Test fun legsCountForMoreAfterTenDaysWithout() {
        fun missed(daysAgo: Int, done: String, t: TemplateWithSets) =
            Stats(listOf(workout("x", daysAgo, done))).nextUp(listOf(t), ExerciseLibrary.builtIn, emptyMap(), today, ZoneOffset.UTC).single().missed
        assertNull(missed(10, "Back Squat", squats))
        assertEquals(Missed("squats", 11), missed(11, "Back Squat", squats))
        assertEquals("another kind of squat", Missed("squats", 12), missed(12, "Split Squat", legs))
        assertEquals(Missed("hinges", 12), missed(12, "Deadlift", template("H", "Romanian Deadlift")))
        assertNull("never done", missed(12, "Bench Press", squats))
        assertNull("not in it", missed(12, "Back Squat", upper))
        // Two that do as much for what is lacking, where the other one is older.
        val goals = mapOf("Quads" to Goal.Maintain, "Glutes" to Goal.Maintain, "Chest" to Goal.Size)
        fun first(squat: Int) = order(Stats(listOf(workout("Squats", squat, "Back Squat"), workout("Upper", 14, "Bench Press")).sortedByDescending { it.session.startedAt }), upper, squats, goals = goals).first()
        assertEquals("Upper", first(9))
        assertEquals("Squats", first(13))
    }

    @Test fun saysWhatItIsFor() {
        val stats = Stats(listOf(workout("x", 3, "Leg Press")))
        val next = stats.nextUp(listOf(squats), ExerciseLibrary.builtIn, mapOf("Quads" to Goal.Size), today, ZoneOffset.UTC).single()
        assertEquals(Gap("Quads", 3.0, 10), next.gaps.first())
        val plain = stats.nextUp(listOf(upper), ExerciseLibrary.builtIn, mapOf("Quads" to Goal.Size), today, ZoneOffset.UTC).single()
        assertEquals("these have no goal", listOf(Gap("Chest", 0.0, null), Gap("Upper back", 0.0, null)).toSet(), plain.gaps.toSet())
    }

    @Test fun copesWithAlmostNothing() {
        assertEquals(emptyList<NextUp>(), Stats().nextUp(emptyList(), ExerciseLibrary.builtIn, emptyMap(), today))
        val odd = Stats().nextUp(listOf(template("Odd", "Juggling")), ExerciseLibrary.builtIn, emptyMap(), today).single()
        assertEquals(emptyList<Gap>(), odd.gaps)
        assertFalse(odd.tired)
    }

    /** Doing what it says every other day for three months, with two variations of each workout. */
    @Test fun followingItTrainsEverythingAndUsesEveryTemplate() {
        val plans = listOf(
            "Push A" to arrayOf("Bench Press", "Overhead Press", "Triceps Pushdown"), "Push B" to arrayOf("Incline Bench Press", "Dumbbell Shoulder Press", "Skull Crusher", "Lateral Raise"),
            "Pull A" to arrayOf("Lat Pulldown", "Barbell Row", "Barbell Curl"), "Pull B" to arrayOf("Pull-Up", "Seated Cable Row", "Hammer Curl"),
            "Legs A" to arrayOf("Back Squat", "Lying Leg Curl", "Leg Extension"), "Legs B" to arrayOf("Leg Press", "Romanian Deadlift", "Hip Thrust"),
        ).toMap()
        val templates = plans.map { (name, exercises) -> template(name, *exercises) }
        for (goals in listOf(emptyMap(), mapOf("Chest" to Goal.Maintain, "Lats" to Goal.Size, "Upper back" to Goal.Size, "Quads" to Goal.Maintain, "Hamstrings" to Goal.Maintain))) {
            var past = emptyList<PastSession>()
            val done = mutableListOf<String>()
            for (n in 0 until 90 step 2) {
                val date = today.plusDays(n.toLong())
                val next = Stats(past).nextUp(templates, ExerciseLibrary.builtIn, goals, date, ZoneOffset.UTC).first().template.template
                past = listOf(workout(next.id, -n, *plans.getValue(next.id))) + past
                done += next.id
            }
            val counts = done.groupingBy { it }.eachCount()
            assertEquals("$goals: $counts", plans.keys, counts.keys)
            assertTrue("$goals: $counts", counts.values.min() >= 4)
            assertTrue("never the same twice running: $done", done.zipWithNext().none { (a, b) -> a == b })
            for (muscle in listOf("Chest", "Lats", "Upper back", "Quads", "Hamstrings")) {
                val days = past.filter { muscle in listOf(it).credits(ExerciseLibrary.builtIn) }.map { it.session.startedAt / 86_400 }.sorted()
                assertTrue("$goals: $muscle waited ${days.zipWithNext { a, b -> b - a }.max()} days", days.zipWithNext { a, b -> b - a }.max() <= 8)
            }
            println("SIM next $counts")
        }
    }
}
