package com.strengthlogger.app

import com.strengthlogger.app.data.*
import org.junit.Assert.*
import org.junit.Test

class ProgressTest {
    private val day = 86_400L
    private val now = 1_800_000_000L
    private val bench = "Bench Press"

    /** Sets in order, as weight, reps and how many were left. */
    private fun did(name: String, vararg sets: List<Number?>) = sets.mapIndexed { i, s ->
        SessionSet(
            groupId = name, exercise = name, weightLb = s[0]!!.toDouble(), reps = s[1]!!.toInt(),
            repsLeft = s.getOrNull(2)?.toInt(), completedAt = 100L + i,
        )
    }
    private fun s(vararg n: Number?) = n.toList()
    private fun plan(name: String, vararg sets: List<Number?>) = did(name, *sets).map { it.copy(completedAt = null, repsLeft = null) }
    private fun workout(daysAgo: Int, sets: List<SessionSet>, condition: Condition? = null, template: String? = null, bodyLb: Double? = null) = PastSession(
        Session("$daysAgo", "W", now - daysAgo * day, now - daysAgo * day + 3600, template, condition), sets, bodyLb,
    )
    private fun stats(vararg workouts: PastSession) = Stats(workouts.sortedByDescending { it.session.startedAt })
    private fun template(sets: List<SessionSet>) = TemplateWithSets(Template("t", "Push"), sets.mapIndexed { i, set -> set.toTemplateSet("t", i).copy(id = set.id) })

    // ---- Ready for more ----

    @Test fun readyWithTwoLeft() {
        fun ready(vararg sets: List<Number?>) = stats(workout(1, did(bench, *sets))).ready(bench, emptyList(), now)
        assertEquals(Ready(190.0, 8), ready(s(135, 10, 4), s(185, 8, 2)))
        assertNull("one left has to happen twice", ready(s(185, 8, 1)))
        assertNull("not answered", ready(s(185, 8)))
        assertNull("only a lighter set was easy", ready(s(135, 8, 4), s(185, 8, 0)))
        assertEquals("2.5% of 405 is two steps", Ready(415.0, 5), ready(s(405, 5, 2)))
        assertNull("long ago", stats(workout(50, did(bench, s(185, 8, 2)))).ready(bench, emptyList(), now))
    }

    @Test fun readyWithOneLeftTwice() {
        fun ready(last: List<Number?>, before: List<Number?>) =
            stats(workout(1, did(bench, last)), workout(8, did(bench, before))).ready(bench, emptyList(), now)
        assertEquals(Ready(190.0, 8), ready(s(185, 8, 1), s(185, 8, 1)))
        assertNull(ready(s(185, 8, 1), s(185, 8, 0)))
        assertNull("that was lighter", ready(s(185, 8, 1), s(175, 8, 1)))
    }

    @Test fun readyGoesByTheTemplate() {
        fun ready(planned: List<SessionSet>, vararg sets: List<Number?>) =
            stats(workout(1, did(bench, *sets), template = "t")).ready(bench, listOf(template(planned)), now)
        val planned = plan(bench, s(135, 8), s(185, 8))
        val ready = ready(planned, s(135, 8, 4), s(185, 8, 2))!!
        assertEquals(Triple(190.0, 8, planned[1].id), Triple(ready.weightLb, ready.reps, ready.setId))
        assertNull("fewer reps than planned", ready(planned, s(185, 6, 3)))
        assertNull("the template already asks for more", ready(plan(bench, s(190, 8)), s(185, 8, 2)))
    }

    @Test fun stepsFitTheEquipment() {
        fun next(name: String, lb: Number, reps: Int) = stats(workout(1, did(name, s(lb, reps, 2)))).ready(name, emptyList(), now)
        assertEquals("two dumbbells", Ready(130.0, 8), next("Dumbbell Bench Press", 120, 8))
        assertEquals("one dumbbell", Ready(65.0, 8), next("Dumbbell Row", 60, 8))
        assertEquals(Ready(32.5, 8), next("Barbell Curl", 30, 8))
        assertEquals("less help", Ready(45.0, 8), next("Assisted Pull-Up", 50, 8) ?: next("Assisted Pull-Up", 50, 8))
        assertEquals(Ready(0.0, 11), next("Pull-Up", 0, 10))
    }

    @Test fun anEasySetDoesNotHideAHarderOne() {
        assertEquals("the same weight to failure", 12, did(bench, s(45, 10, 4), s(45, 12, 0), s(45, 9, 0)).top(null)!!.reps)
        assertNull(stats(workout(1, did(bench, s(45, 9, 4), s(45, 9, 0), s(45, 9, 0)))).ready(bench, emptyList(), now))
        assertEquals("really easy", Ready(190.0, 8), stats(workout(1, did(bench, s(185, 8, 4), s(135, 8, 0)))).ready(bench, emptyList(), now))
        assertEquals("not rated", 10, did(bench, s(45, 10, 4), s(45, 11)).top(null)!!.reps)
    }

    @Test fun aMachineOnlyGoesSoHeavy() {
        val name = "Back Extension"
        fun next(most: Double?, vararg sets: List<Number?>, planned: List<SessionSet> = emptyList()) =
            Stats(listOf(workout(1, did(name, *sets), template = "t")), most = listOfNotNull(most?.let { name to it }).toMap()).ready(name, if (planned.isEmpty()) emptyList() else listOf(template(planned)), now)
        assertEquals(Ready(410.0, 10), next(null, s(400, 10, 2)))
        assertEquals("more reps", Ready(400.0, 11, maxedOut = true), next(400.0, s(400, 10, 2)))
        assertEquals("not quite there", Ready(403.0, 10), next(403.0, s(400, 10, 2)))
        assertEquals("it did go heavier", Ready(420.0, 11, maxedOut = true), next(400.0, s(420, 10, 2)))
        assertEquals("one more than was done", 13, next(400.0, s(400, 12, 2), planned = plan(name, s(400, 10)))!!.reps)
        val maxed = Stats(listOf(workout(1, did(name, s(400, 10, 0)))), most = mapOf(name to 400.0))
        assertNull(maxed.suggestion(did(name, s(400, 10, 3)) + plan(name, s(400, 10))))
        assertEquals("reps to beat", RecordTarget(400.0, 11, false), maxed.target(plan(name, s(400, 6))))
        assertTrue("45-Degree Hip Extension" in ExerciseLibrary.closest(ExerciseLibrary.builtIn.first { it.name == name }, ExerciseLibrary.builtIn).map { it.name })
    }

    @Test fun readyIsOfferedForTheTopSetOnly() {
        val ready = Ready(190.0, 8)
        val sets = plan(bench, s(135, 8), s(185, 8), s(155, 8))
        assertEquals(sets[1].id, sets.setFor(ready, null)?.id)
        assertNull("already there", sets.withNumbers(sets[1].id, 190.0, 8).setFor(ready, null))
        assertNull("already done", sets.map { if (it.weightLb == 185.0) it.copy(completedAt = 5) else it }.setFor(ready, null))
    }

    // ---- The next set ----

    private fun suggest(before: PastSession?, done: List<List<Number?>>, next: List<Number?>) =
        stats(*listOfNotNull(before).toTypedArray()).suggestion(did(bench, *done.toTypedArray()) + plan(bench, next))
            ?.let { Triple(it.weightLb, it.reps, it.lighter) }

    @Test fun lighterWhenNothingIsLeftBeforeAHeavierSet() {
        assertEquals("205 x 8 takes more than 185 x 8 showed", Triple(185.0, 8, true), suggest(null, listOf(s(185, 8, 0)), s(205, 8)))
        assertNull("a lighter set is fine", suggest(null, listOf(s(185, 8, 0)), s(155, 8)))
        assertNull("so is the same weight", suggest(null, listOf(s(185, 8, 0)), s(185, 8)))
        assertNull("the reps drop enough", suggest(null, listOf(s(185, 8, 0)), s(205, 3)))
        assertNull("one was left", suggest(null, listOf(s(185, 8, 1)), s(205, 8)))
        assertNull("not answered", suggest(null, listOf(s(185, 8)), s(205, 8)))
    }

    @Test fun heavierWhenMuchEasierThanLastTime() {
        val before = workout(7, did(bench, s(135, 8, 1), s(185, 8, 0)))
        assertEquals(Triple(190.0, 8, false), suggest(before, listOf(s(135, 8, 3)), s(185, 8)))
        assertNull("only one more", suggest(before, listOf(s(135, 8, 2)), s(185, 8)))
        assertNull("other reps don't compare", suggest(before, listOf(s(135, 6, 3)), s(185, 8)))
        assertNull("already heavier than last time", suggest(before, listOf(s(135, 8, 3)), s(190, 8)))
        assertNull("a bad day says little", suggest(workout(7, before.sets, Condition.Fatigued), listOf(s(135, 8, 3)), s(185, 8)))
    }

    @Test fun suggestionsLeaveAStartedSetAlone() {
        val sets = did(bench, s(185, 8, 0)) + plan(bench, s(205, 8)).map { it.copy(startedAt = 200) }
        assertNull(stats().suggestion(sets))
    }

    // ---- Standing still ----

    private fun weekly(vararg tops: List<Number?>, condition: (Int) -> Condition? = { null }) =
        stats(*tops.mapIndexed { i, top -> workout((tops.size - 1 - i) * 7, did(bench, s(135, 8, 4), top), condition(i)) }.toTypedArray())

    private fun same(count: Int, vararg set: Number?) = Array(count) { set.toList() }

    @Test fun plateauNeedsFiveWorkoutsOverFiveWeeks() {
        assertEquals(Plateau(5, easy = false), weekly(*same(6, 185, 8, 1)).plateau(bench, now))
        assertEquals(Plateau(5, easy = true), weekly(*same(6, 185, 8, 2)).plateau(bench, now))
        assertNull("four weeks", weekly(*same(5, 185, 8, 1)).plateau(bench, now))
        assertNull("four workouts", stats(*List(4) { workout(it * 13, did(bench, s(185, 8, 1))) }.toTypedArray()).plateau(bench, now))
        assertEquals("five are enough", 6, stats(*List(5) { workout(it * 10, did(bench, s(185, 8, 1))) }.toTypedArray()).plateau(bench, now)?.weeks)
        assertNull("not done lately", weekly(*same(6, 185, 8, 1)).plateau(bench, now + 15 * day))
        assertEquals("no more than eight weeks back", 8, weekly(*same(20, 185, 8, 1)).plateau(bench, now)?.weeks)
    }

    @Test fun progressIsNotAPlateau() {
        assertNull(weekly(*same(3, 185, 8, 1), *same(3, 190, 8, 1)).plateau(bench, now))
        assertNull("the same set getting easier", weekly(*same(2, 185, 8, 0), *same(2, 185, 8, 1), *same(2, 185, 8, 2)).plateau(bench, now))
        assertNotNull("more weight with less left", weekly(*same(3, 185, 8, 2), *same(3, 190, 8, 1)).plateau(bench, now))
    }

    @Test fun plateauSkipsBadDaysAndUnratedSets() {
        val low = s(155, 8, 0)
        assertNull("a bad day at the end doesn't hide progress", weekly(s(185, 8, 1), s(185, 8, 1), s(190, 8, 1), s(190, 8, 1), s(195, 8, 1), s(195, 8, 1), low) { if (it == 6) Condition.Fatigued else null }.plateau(bench, now))
        assertNotNull(weekly(s(185, 8, 1), s(185, 8, 1), s(190, 8, 1), s(190, 8, 1), s(195, 8, 1), s(195, 8, 1), low).plateau(bench, now))
        assertNull("too few are left", weekly(s(185, 8), s(185, 8), *same(4, 185, 8, 1)).plateau(bench, now))
    }

    @Test fun oneSuggestionIsLesserKnown() {
        fun swaps(name: String) = stats().alternatives(name, ExerciseLibrary.builtIn, now).map { it.name }
        for (name in listOf("Bench Press", "Back Squat", "Overhead Press", "Lying Leg Curl", "Barbell Curl", "Lateral Raise", "Hip Abduction", "Leg Extension")) {
            assertTrue("$name: ${swaps(name)}", swaps(name).isNotEmpty() && ExerciseLibrary.about(swaps(name).last()) != null)
        }
        assertEquals("the rest are ones people know", 1, swaps("Bench Press").count { ExerciseLibrary.about(it) != null })
        assertEquals(3, swaps("Bench Press").size)
    }

    @Test fun alternativesAreSimilarAndNotRecent() {
        val all = ExerciseLibrary.all(listOf(CustomExercise("Floor Press", "Chest", "Bench Press")), emptySet())
        val none = stats().alternatives(bench, all, now).map { it.name }
        assertEquals(3, none.size)
        assertTrue("other equipment first: $none", none.all { ExerciseLibrary.equipment(it) != Equipment.Barbell })
        val recent = stats(workout(5, did(none[0], s(100, 8))), workout(60, did(none[1], s(100, 8)))).alternatives(bench, all, now).map { it.name }
        assertFalse(none[0] in recent)
        assertTrue("long ago is fine", none[1] in recent)
        assertTrue("your own also have some", stats().alternatives("Floor Press", all, now).isNotEmpty())
        assertEquals(emptyList<Exercise>(), stats().alternatives("Unknown", all, now))
    }

    // ---- Compared with usual ----

    @Test fun formNeedsTwoExercisesWithThreeWorkouts() {
        fun both(lb: Int) = did(bench, s(lb, 8, 1)) + did("Barbell Row", s(lb, 8, 1))
        val past = List(3) { workout(7 * (it + 1), both(200)) }
        val today = workout(0, both(210))
        val form = stats(today, *past.toTypedArray()).form(today)
        assertEquals(0.05, form.overall!!, 0.0001)
        assertEquals("5% stronger than usual", form.text())
        assertEquals("As strong as usual", stats(workout(0, both(200)), *past.toTypedArray()).form(workout(0, both(200))).text())
        assertNull(stats(today, past[0], past[1]).form(today).text())
        val one = workout(0, did(bench, s(190, 8, 1)))
        assertEquals(null to -0.05, stats(one, *past.toTypedArray()).form(one).let { it.text() to Math.round(it.byExercise.getValue(bench) * 100) / 100.0 })
    }

    @Test fun formComparesLikeWithLike() {
        val past = List(3) { workout(7 * (it + 1), did(bench, s(200, 8))) }
        val today = workout(0, did(bench, s(200, 8, 3)))
        assertEquals("reps left weren't known before", 0.0, stats(today, *past.toTypedArray()).form(today).byExercise.getValue(bench), 0.0001)
        val bad = past.map { it.copy(session = it.session.copy(condition = Condition.Limited)) }
        assertEquals(emptyMap<String, Double>(), stats(today, *bad.toTypedArray()).form(today).byExercise)
    }

    // ---- Over time ----

    @Test fun everyChartGoesByTheSameNumbers() {
        fun course(name: String, vararg days: PastSession) = stats(*days).course(name)!!
        // The same weight for more reps, all beyond the 12 where a one-rep max stops.
        val tibs = course("Tibialis Raise", workout(1, did("Tibialis Raise", s(40, 24, 0))), workout(2, did("Tibialis Raise", s(40, 20))))
        assertEquals(Gauge.LongSets, tibs.gauge)
        assertEquals(listOf(20, 24), tibs.points.map { it.set.reps })
        assertTrue("it rises", tibs.points[1].value > tibs.points[0].value)
        val benched = course(bench, workout(1, did(bench, s(165, 8, 2), s(135, 14))), workout(8, did(bench, s(155, 8))))
        assertEquals(Gauge.OneRepMax, benched.gauge)
        assertEquals(listOf(155 * (1 + 8 / 30.0), 165 * (1 + 10 / 30.0)).map { Math.round(it) }, benched.points.map { Math.round(it.value) })
        val hung = course("Hanging Knee Raise", workout(1, did("Hanging Knee Raise", s(0, 15))), workout(8, did("Hanging Knee Raise", s(10, 12))), workout(15, did("Hanging Knee Raise", s(0, 12))))
        assertEquals("the one with weight doesn't compare", Gauge.Reps to listOf(12.0, 15.0), hung.gauge to hung.points.map { it.value })
        assertNull(stats().course(bench))
    }

    @Test fun oneArmAtATimeTakesOneDumbbell() {
        assertTrue(ExerciseLibrary.isPair("Dumbbell Curl"))
        assertFalse(ExerciseLibrary.isPair("Dumbbell Curl", eachSide = true))
        assertTrue("a lunge takes both", ExerciseLibrary.isPair("Walking Lunge", eachSide = true))
        assertFalse(ExerciseLibrary.isPair("Dumbbell Row"))
    }

    @Test fun eachSideCountsTwiceInVolumeAndRestOnly() {
        val both = did("Tibialis Raise", s(40, 12, 1))
        val each = both.map { it.copy(eachSide = true) }
        assertEquals(480.0 to 960.0, both.volumeLb() to each.volumeLb())
        assertEquals(restTargetSec(did("Tibialis Raise", s(40, 24)).single()), restTargetSec(each.single()))
        assertEquals(both.single().oneRepMax(), each.single().oneRepMax(), 0.0)
        assertTrue("real exercises", ExerciseLibrary.oneSided.all { name -> ExerciseLibrary.builtIn.any { it.name == name } })
        val all = ExerciseLibrary.all(emptyList(), emptySet(), sides = mapOf("Tibialis Raise" to true, "Split Squat" to false)).associate { it.name to it.eachSide }
        assertEquals(listOf(true, false, true, false), listOf("Tibialis Raise", "Split Squat", "Reverse Lunge", "Bench Press").map { all[it] })
    }

    // ---- Rest and the library ----

    @Test fun usualRestIsTheMiddleOne() {
        fun rested(daysAgo: Int, vararg rests: Long): PastSession {
            var at = 1000L
            val sets = (listOf(0L) + rests.toList()).map { rest ->
                at += rest
                SessionSet(groupId = "g", exercise = bench, reps = 8, weightLb = 135.0, startedAt = at, completedAt = (at + 30).also { at = it })
            }
            return workout(daysAgo, sets)
        }
        assertNull(stats(rested(1, 90, 100, 110, 120)).usualRest(bench, now))
        assertEquals(110 to null, stats(rested(1, 90, 100, 111, 120, 900)).usualRest(bench, now))
        assertEquals(110 to 180, stats(rested(1, 90, 100, 111, 120, 900), rested(40, 180, 180, 180, 180, 180)).usualRest(bench, now))
    }

    @Test fun libraryKnowsItsOwnNames() {
        val names = ExerciseLibrary.builtIn.map { it.name }.toSet()
        fun field(name: String) = ExerciseLibrary::class.java.getDeclaredField(name).apply { isAccessible = true }.get(ExerciseLibrary)
        val families = (field("families") as List<*>).flatMap { it as List<*> }
        assertEquals("unknown", emptySet<Any?>(), families.toSet() - names)
        assertEquals("in two families", families.size, families.toSet().size)
        assertEquals("unknown", emptySet<Any?>(), (field("equipment") as Map<*, *>).keys - names)
        assertEquals("unknown", emptySet<Any?>(), field("oneDumbbell") as Set<*> - names)
        for (muscle in ExerciseLibrary.countedMuscles) assertTrue(muscle, ExerciseLibrary.kinds(muscle).all { it in names })
    }

    @Test fun yourOwnExercisesGetHelpers() {
        val all = ExerciseLibrary.all(listOf(CustomExercise("Floor Press", "Triceps", "Bench Press"), CustomExercise("Sled Drag", "Quads")), emptySet())
        assertEquals(mapOf("Chest" to 1.0, "Triceps" to 1.0, "Front delts" to 0.5), all.single { it.name == "Floor Press" }.shares)
        assertEquals(mapOf("Quads" to 1.0), all.single { it.name == "Sled Drag" }.shares)
    }
}
