package com.strengthlogger.app

import com.strengthlogger.app.data.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class HardSetsTest {
    private val today = LocalDate.of(2026, 12, 14)
    private fun at(daysAgo: Int) = today.minusDays(daysAgo.toLong()).atTime(12, 0).toEpochSecond(ZoneOffset.UTC)

    /** Sets in order, as weight to reps, or weight, reps and how many were left. */
    private fun did(name: String, vararg sets: List<Number>, from: Long = 1) = sets.mapIndexed { i, s ->
        SessionSet(
            groupId = name, exercise = name, weightLb = s[0].toDouble(), reps = s[1].toInt(),
            repsLeft = s.getOrNull(2)?.toInt(), completedAt = from + i,
        )
    }
    private fun s(vararg n: Number) = n.toList()
    private fun List<SessionSet>.numbers() = map { it.weightLb to it.reps }
    private fun hard(vararg sets: List<Number>) = did("Bench Press", *sets).hardSets().numbers()
    private fun workout(daysAgo: Int, sets: List<SessionSet>, bodyLb: Double? = null) =
        PastSession(Session(id = "$daysAgo", name = "W", startedAt = at(daysAgo), finishedAt = at(daysAgo) + 3600), sets, bodyLb)

    @Test fun rampUpSetsDoNotCount() {
        assertEquals(listOf(185.0 to 8, 205.0 to 8, 135.0 to 12), hard(s(45, 10), s(135, 8), s(185, 8), s(205, 8), s(135, 12)))
        assertEquals("more reps than the top set doesn't make it hard", listOf(200.0 to 6, 260.0 to 6), hard(s(100, 8), s(200, 6), s(260, 6)))
        assertEquals("straight sets all count", 3, hard(s(135, 8), s(135, 7), s(135, 6)).size)
        assertEquals("unweighted sets too", 2, hard(s(0, 20), s(0, 12)).size)
    }

    @Test fun theAnswerDecides() {
        assertEquals(listOf(95.0 to 8, 205.0 to 8), hard(s(95, 8, 3), s(185, 8, MORE_REPS_LEFT), s(205, 8, 1)))
    }

    @Test fun warmupsNeverCount() {
        val sets = did("Bench Press", s(185, 8, 0), s(205, 8, 0))
        assertEquals(1, sets.mapIndexed { i, set -> set.copy(warmup = i == 0) }.hardSets().size)
    }

    @Test fun heavyGoesByTheLastSixWeeks() {
        fun heavy(vararg workouts: PastSession) = Stats(workouts.toList()).sessions.first().let { listOf(it).credits(ExerciseLibrary.builtIn)["Chest"].total().heavy }
        val light = workout(0, did("Bench Press", s(135, 5, 3), s(135, 5, 3)))
        val strong = did("Bench Press", s(225, 5, 1))
        assertEquals("nothing to compare with", 2.0, heavy(light), 0.0)
        assertEquals("a light day isn't heavy", 0.0, heavy(light, workout(7, strong)), 0.0)
        assertEquals("too long ago", 2.0, heavy(light, workout(43, strong)), 0.0)
        assertEquals("what comes later doesn't matter", 2.0, Stats(listOf(workout(0, strong), workout(7, light.sets))).sessions.last().let { listOf(it).credits(ExerciseLibrary.builtIn)["Chest"].total().heavy }, 0.0)
        assertEquals("80% of the best", 1.0, heavy(workout(0, did("Bench Press", s(210, 5, 2))), workout(7, strong)), 0.0)
    }

    @Test fun backIsThreeMuscles() {
        fun hard(name: String) = listOf(workout(0, did(name, s(100, 8, 1)))).credits(ExerciseLibrary.builtIn).mapValues { it.value.total().hard }
        assertEquals(mapOf("Upper back" to 1.0, "Lats" to 0.5, "Biceps" to 0.5, "Rear delts" to 0.5, "Forearms" to 0.25), hard("Barbell Row"))
        assertEquals(mapOf("Lats" to 1.0, "Upper back" to 0.5, "Biceps" to 0.5, "Rear delts" to 0.25), hard("Lat Pulldown"))
        assertEquals(1.0, hard("Deadlift")["Lower back"])
        assertEquals(0.5, hard("Romanian Deadlift")["Lower back"])
        assertFalse("Back" in ExerciseLibrary.muscles)
    }

    @Test fun helpersGetHalf() {
        val workout = workout(0, did("Bench Press", s(135, 10), s(205, 5), s(205, 5)) + did("Triceps Pushdown", s(60, 12), from = 50))
        val credits = listOf(workout).credits(ExerciseLibrary.builtIn)
        assertEquals("135 is 75% of the best", Credit(3.0, 2.0), credits["Chest"].total())
        assertEquals(Credit(2.5, 1.0), credits["Triceps"].total())
        assertEquals(setOf("Bench Press", "Triceps Pushdown"), credits["Triceps"]!!.keys)
        assertNull(credits["Biceps"])
    }

    @Test fun timeAndVolumeAreDividedOverMuscles() {
        // Bench from 100 to 140, rest to 240, bench to 300, rest to 360, fly to 400. A warm-up takes time but adds no volume.
        fun set(name: String, lb: Double, from: Long, to: Long, warmup: Boolean = false) =
            SessionSet(groupId = name, exercise = name, reps = 10, weightLb = lb, startedAt = from, completedAt = to, warmup = warmup)
        val week = listOf(
            workout(0, listOf(set("Bench Press", 100.0, 100, 140, warmup = true), set("Bench Press", 200.0, 240, 300), set("Pec Deck", 50.0, 360, 400))),
            workout(1, listOf(set("Thruster", 80.0, 0, 40), set("Burpee", 0.0, 50, 80), set("Mystery", 10.0, 90, 100))),
        )
        val sec = week.timeByExercise()
        assertEquals(mapOf("Bench Press" to 260.0, "Pec Deck" to 40.0, "Thruster" to 50.0, "Burpee" to 40.0, "Mystery" to 10.0), sec)
        val shares = sec.byMuscle(ExerciseLibrary.builtIn)
        val time = shares.mapValues { it.value.values.sum() }
        assertEquals(mapOf("Bench Press" to 130.0, "Pec Deck" to 40 / 1.5), shares["Chest"])
        assertEquals(130 + 40 / 1.5, time.getValue("Chest"), 0.001)  // half of the bench, two thirds of the fly
        assertEquals("a quarter of the bench, and a seventh of the thruster", 65 + 50 / 7.0, time.getValue("Triceps"), 0.001)
        assertEquals("no helpers to name", 40.0, time.getValue("Full body"), 0.001)
        assertEquals(10.0, time.getValue("Other"), 0.001)
        assertEquals("it adds up", sec.values.sum(), time.values.sum(), 0.001)
        val volume = week.volumeByExercise().byMuscle(ExerciseLibrary.builtIn).mapValues { it.value.values.sum() }
        assertEquals(1000 + 500 / 1.5, volume.getValue("Chest"), 0.001)
        assertEquals(week.sumOf { it.volumeLb }, volume.values.sum(), 0.001)
        assertNull("nothing to show", volume["Full body"])
    }

    @Test fun libraryIsConsistent() {
        for (e in ExerciseLibrary.builtIn) {
            assertTrue(e.name, e.shares.keys.all { it in ExerciseLibrary.countedMuscles } && e.shares.values.all { it in setOf(0.25, 0.5, 1.0) })
            if (e.muscle in ExerciseLibrary.countedMuscles) assertEquals("${e.name} is listed under what it is for", 1.0, e.shares[e.muscle])
        }
        val names = ExerciseLibrary.builtIn.map { it.name }.toSet()
        val counted = ExerciseLibrary::class.java.getDeclaredField("shares").apply { isAccessible = true }.get(ExerciseLibrary) as Map<*, *>
        assertEquals("shares of unknown exercises", emptySet<Any?>(), counted.keys - names)
        assertEquals("no name twice", names.size, ExerciseLibrary.builtIn.size)
        val lesserKnown = ExerciseLibrary::class.java.getDeclaredField("lesserKnown").apply { isAccessible = true }.get(ExerciseLibrary) as Map<*, *>
        assertEquals("unknown", emptySet<Any?>(), lesserKnown.keys - names)
        for (muscle in ExerciseLibrary.countedMuscles) assertTrue(muscle, ExerciseLibrary.builtIn.any { it.shares[muscle] == 1.0 })
        assertEquals("Tibialis", ExerciseLibrary.builtIn.single { it.name == "Tibialis Raise" }.muscle)
    }

    @Test fun legPressWorksMoreThanQuads() {
        val press = listOf(workout(0, did("Leg Press", s(300, 10), s(300, 10), s(300, 10), s(300, 10))))
        fun hard(exercises: List<Exercise>) = press.credits(exercises).mapValues { it.value.total().hard }
        assertEquals(mapOf("Quads" to 4.0, "Glutes" to 4.0, "Adductors" to 2.0, "Hamstrings" to 1.0), hard(ExerciseLibrary.builtIn))
        // With your own shares, and those survive being stored.
        val own = OwnShares("Leg Press", mapOf("Quads" to 1.0, "Glutes" to 1.0, "Adductors" to 1.0, "Hamstrings" to 0.5, "Calves" to 0.0)).map()
        assertEquals(mapOf("Quads" to 4.0, "Glutes" to 4.0, "Adductors" to 4.0, "Hamstrings" to 2.0), hard(ExerciseLibrary.all(emptyList(), emptySet(), mapOf("Leg Press" to own))))
        assertEquals("nothing at all", emptyMap<String, Double>(), OwnShares("x", emptyMap<String, Double>()).map())
        assertEquals("a muscle there no longer is", mapOf("Quads" to 1.0), OwnShares("x", "Shoulders=1.0,Quads=1.0").map())
    }

    @Test fun neglectTakesTwoWeeks() {
        val goals = mapOf("Chest" to Goal.Maintain, "Triceps" to Goal.Maintain, "Quads" to Goal.Strength)
        val bench = Array(4) { s(135, 8, 1) }
        val squats = Array(6) { s(225, 10, 1) }
        fun neglected(vararg workouts: PastSession) = Stats(workouts.toList()).neglected(goals, ExerciseLibrary.builtIn, today, ZoneOffset.UTC)
        val early = workout(13, did("Back Squat", *squats))
        assertEquals("too early to say", emptySet<String>(), neglected(workout(12, did("Back Squat", *squats))))
        assertEquals("enough squats, but none of them heavy", setOf("Triceps", "Quads"), neglected(workout(8, did("Bench Press", *bench)), early))
        assertEquals(setOf("Chest", "Triceps", "Quads"), neglected(early))
    }

    @Test fun bodyweightCountsInPullUps() {
        val (plain, weighted) = did("Pull-Up", s(0, 10), s(45, 5))
        assertEquals(180 * (1 + 10 / 30.0), plain.oneRepMax(180.0), 0.001)
        assertEquals(225 * (1 + 5 / 30.0), weighted.oneRepMax(180.0), 0.001)
        assertEquals("not known", 0.0, plain.oneRepMax(), 0.0)
        assertEquals(130.0, did("Assisted Pull-Up", s(50, 8)).single().load(180.0), 0.0)
        assertEquals(135.0, did("Bench Press", s(135, 8)).single().load(180.0), 0.0)
        assertEquals("volume is only what was added", 225.0, listOf(plain, weighted).volumeLb(), 0.0)
    }

    @Test fun bodyweightRecords() {
        val log = BodyweightLog(listOf(Bodyweight("2026-11-01", 180.0), Bodyweight("2026-12-01", 190.0)))
        fun records(vararg newestFirst: List<List<Number>>) =
            Stats(newestFirst.mapIndexed { i, sets -> workout(i * 20, did("Pull-Up", *sets.toTypedArray()), log.at(at(i * 20), ZoneOffset.UTC)) }, log).records("0").size
        assertEquals("gaining weight isn't a record", 0, records(listOf(s(0, 10)), listOf(s(0, 10))))
        assertEquals(1, records(listOf(s(0, 11)), listOf(s(0, 10))))
        assertEquals("also past 12 reps", 1, records(listOf(s(0, 15)), listOf(s(0, 14))))
        assertEquals("one weighted set doesn't end records without", 1, records(listOf(s(0, 12)), listOf(s(10, 5))))
        assertEquals("an easier one isn't a record", 0, records(listOf(s(0, 3)), listOf(s(45, 5))))
        fun target(before: List<Number>, plan: List<Number>) =
            Stats(listOf(workout(5, did("Pull-Up", before), 190.0)), log).target(did("Pull-Up", plan).map { it.copy(completedAt = null) })
        assertEquals(RecordTarget(0.0, 11, false), target(s(0, 10), s(0, 10)))
        assertEquals(RecordTarget(0.0, 15, false), target(s(0, 14), s(0, 10)))
        assertEquals("a small weight and the same reps", RecordTarget(5.0, 8, false), target(s(0, 8), s(5, 6)))
        assertEquals("190 x 8 is 241, which takes 219 for 3 reps, so 30 added", RecordTarget(30.0, 3, false), target(s(0, 8), s(0, 3)))
    }

    @Test fun theWatchGuessesWeightedPullUpsFromTheWeightAdded() {
        val (done, next) = did("Pull-Up", s(45, 5, 1), s(25, 6))
        val best = bestFor(next, emptyList(), listOf(done), 180.0)!!
        // The watch's sum: reps possible = 30 * (best - weight) / weight.
        assertEquals(30 * (270.0 - 205) / 205, 30 * (best - 25) / 25, 0.001)
        assertNull("assisted without a body weight", bestFor(did("Assisted Pull-Up", s(50, 8)).single(), emptyList(), did("Assisted Pull-Up", s(50, 8))))
    }

    @Test fun bodyweightOfTheDay() {
        val log = BodyweightLog(listOf(Bodyweight("2026-12-01", 180.0), Bodyweight("2026-12-14", 184.0)))
        fun on(daysAgo: Int) = log.at(at(daysAgo), ZoneOffset.UTC)
        assertEquals(listOf(184.0, 180.0, 180.0, 180.0), listOf(on(0), on(1), on(13), on(40)))
        assertNull(BodyweightLog().at(at(0)))
        assertFalse(log.isStale(today.plusDays(30)))
        assertTrue(log.isStale(today.plusDays(31)))
    }

    @Test fun extraForOneMuscleDoesNotHideAnother() {
        fun got(hard: Double) = mapOf("x" to Credit(hard))
        val goals = mapOf("Chest" to Goal.Maintain, "Quads" to Goal.Size)
        assertEquals(4.0 to 14, goals.progress(mapOf("Chest" to got(12.0), "Lats" to got(5.0))))
        assertEquals(6.5 to 14, goals.progress(mapOf("Chest" to got(3.0), "Quads" to got(3.5))))
        assertNull(emptyMap<String, Goal>().progress(mapOf("Chest" to got(3.0))))
    }
}
