package com.strengthlogger.app

import android.app.Application
import android.content.Context
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.strengthlogger.app.data.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class MigrationTest {
    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun open(name: String) = AppDatabase.builder(context, name).allowMainThreadQueries().build()

    @Test fun version1KeepsWorkoutsAndTemplates() = runBlocking {
        helper.createDatabase("m.db", 1).use {
            it.execSQL("INSERT INTO Template VALUES ('t', 'Push')")
            it.execSQL("INSERT INTO TemplateExercise VALUES ('e2', 't', 1, 'Press', 2, 10, 95, 60)")
            it.execSQL("INSERT INTO TemplateExercise VALUES ('e1', 't', 0, 'Bench', 3, 8, 135, 90)")
            it.execSQL("INSERT INTO Session VALUES ('s', 'Push', 100, NULL)")
            it.execSQL("INSERT INTO SessionSet VALUES ('a', 's', 'g', 0, 'Bench', 8, 135, 90, 150, 0)")
        }
        helper.runMigrationsAndValidate("m.db", 2, true, AppDatabase.MIGRATION_1_2).close()
        helper.runMigrationsAndValidate("m.db", 3, true, AppDatabase.MIGRATION_2_3).close()
        helper.runMigrationsAndValidate("m.db", 4, true, AppDatabase.MIGRATION_3_4).close()
        helper.runMigrationsAndValidate("m.db", 5, true, AppDatabase.MIGRATION_4_5).close()
        helper.runMigrationsAndValidate("m.db", 6, true, AppDatabase.MIGRATION_5_6).close()
        val db = open("m.db")
        val repo = WorkoutRepository(db)
        val sets = repo.template("t")!!.sets
        assertEquals(listOf("Bench", "Bench", "Bench", "Press", "Press"), sets.map { it.exercise })
        assertEquals(2, sets.map { it.groupId }.toSet().size)
        val done = repo.activeNow()!!.sets.single()
        assertEquals(150L, done.completedAt)
        assertEquals(null, done.startedAt)
        assertEquals(null, done.repsLeft)
        assertEquals(8 to 135.0, done.reps to done.weightLb)
        db.close()
    }

    @Test fun version4MergesTheDuplicateExercise() = runBlocking {
        helper.createDatabase("m4.db", 4).use {
            it.execSQL("INSERT INTO Session VALUES ('s', 'Legs', 100, 900, NULL)")
            it.execSQL("INSERT INTO SessionSet (id, sessionId, groupId, position, exercise, reps, weightLb, startedAt, completedAt, removed, repsLeft) VALUES ('a', 's', 'g', 0, 'Tibialis Raises', 20, 40, 150, 200, 0, 1)")
            it.execSQL("INSERT INTO Template VALUES ('t', 'Legs')")
            it.execSQL("INSERT INTO TemplateSet VALUES ('b', 't', 'g', 0, 'Tibialis Raises', 20, 40, 0)")
            it.execSQL("INSERT INTO CustomExercise VALUES ('Tibialis Raises', 'Calves')")
            it.execSQL("INSERT INTO CustomExercise VALUES ('Sled Drag', 'Quads')")
        }
        helper.runMigrationsAndValidate("m4.db", 5, true, AppDatabase.MIGRATION_4_5).close()
        helper.runMigrationsAndValidate("m4.db", 6, true, AppDatabase.MIGRATION_5_6).close()
        helper.runMigrationsAndValidate("m4.db", 7, true, AppDatabase.MIGRATION_6_7).close()
        helper.runMigrationsAndValidate("m4.db", 8, true, AppDatabase.MIGRATION_7_8).close()
        helper.runMigrationsAndValidate("m4.db", 9, true, AppDatabase.MIGRATION_8_9).close()
        val db = open("m4.db")
        val repo = WorkoutRepository(db)
        val past = repo.stats.first().sessions.single()
        assertEquals("now for each side", 10, past.sets.single().reps)
        assertEquals("Tibialis Raise" to 1, past.sets.single().let { it.exercise to it.repsLeft })
        assertEquals(null, past.session.condition)
        assertEquals("Tibialis Raise", repo.template("t")!!.sets.single().exercise)
        assertEquals(listOf("Sled Drag" to null), repo.customExercises.first().map { it.name to it.similarTo })
        db.close()
    }

    @Test fun version6SplitsShoulders() = runBlocking {
        helper.createDatabase("m6.db", 6).use {
            it.execSQL("INSERT INTO MuscleGoal VALUES ('Shoulders', 'Size')")
            it.execSQL("INSERT INTO MuscleGoal VALUES ('Quads', 'Both')")
            it.execSQL("INSERT INTO CustomExercise VALUES ('Plate Press', 'Shoulders', 'Overhead Press')")
            it.execSQL("INSERT INTO CustomExercise VALUES ('Band Fly', 'Shoulders', 'Rear Delt Fly')")
            it.execSQL("INSERT INTO CustomExercise VALUES ('Band Raise', 'Shoulders', NULL)")
            it.execSQL("INSERT INTO CustomExercise VALUES ('Sled Drag', 'Quads', NULL)")
        }
        helper.runMigrationsAndValidate("m6.db", 7, true, AppDatabase.MIGRATION_6_7).close()
        helper.runMigrationsAndValidate("m6.db", 8, true, AppDatabase.MIGRATION_7_8).close()
        val db = open("m6.db")
        val repo = WorkoutRepository(db)
        assertEquals(mapOf("Front delts" to Goal.Size, "Side delts" to Goal.Size, "Rear delts" to Goal.Size, "Quads" to Goal.Both), repo.goals.first())
        assertEquals(mapOf("Plate Press" to "Front delts", "Band Fly" to "Rear delts", "Band Raise" to "Side delts", "Sled Drag" to "Quads"),
            repo.customExercises.first().associate { it.name to it.muscle })
        repo.setShares("Leg Press", mapOf("Quads" to 1.0, "Adductors" to 1.0))
        assertEquals(mapOf("Leg Press" to mapOf("Quads" to 1.0, "Adductors" to 1.0)), repo.ownShares.first())
        repo.setShares("Leg Press", null)
        assertEquals(emptyMap<String, Any>(), repo.ownShares.first())
        db.close()
    }

    @Test fun version7TurnsTibialisIntoRepsPerSide() = runBlocking {
        fun row(id: String, exercise: String, reps: Int) =
            "INSERT INTO SessionSet (id, sessionId, groupId, position, exercise, reps, weightLb, completedAt, removed) VALUES ('$id', 's', '$exercise', 0, '$exercise', $reps, 40, 200, 0)"
        helper.createDatabase("m7.db", 7).use {
            it.execSQL("INSERT INTO Session VALUES ('s', 'Legs', 100, 900, NULL, NULL)")
            listOf(row("a", "Tibialis Raise", 24), row("b", "Tibialis Raise", 13), row("c", "Split Squat", 8), row("d", "Leg Press", 10)).forEach(it::execSQL)
            it.execSQL("INSERT INTO Template VALUES ('t', 'Legs')")
            it.execSQL("INSERT INTO TemplateSet VALUES ('e', 't', 'g', 0, 'Tibialis Raise', 20, 40, 0)")
        }
        helper.runMigrationsAndValidate("m7.db", 8, true, AppDatabase.MIGRATION_7_8).close()
        val db = open("m7.db")
        val repo = WorkoutRepository(db)
        suspend fun sets() = repo.stats.first().sessions.single().sets.associateBy { it.id }
        assertEquals(mapOf("a" to (12 to true), "b" to (7 to true), "c" to (8 to false), "d" to (10 to false)), sets().mapValues { it.value.reps to it.value.eachSide })
        assertEquals(10 to true, repo.template("t")!!.sets.single().let { it.reps to it.eachSide })
        assertEquals(mapOf("Tibialis Raise" to true, "Split Squat" to false), repo.ownSides.first())
        // What is added later goes by the setting, and otherwise by the library.
        repo.saveTemplate("u", "New", listOf("Tibialis Raise", "Split Squat", "Reverse Lunge", "Leg Press").flatMap { newExercise(it, emptyList()).take(1) })
        assertEquals(listOf(true, false, true, false), repo.template("u")!!.sets.map { it.eachSide })
        repo.start("u")
        assertEquals(listOf(true, false, true, false), repo.activeNow()!!.sets.map { it.eachSide })
        repo.setEachSide("Split Squat", true)
        assertEquals("the number stays", 8 to true, sets()["c"]!!.let { it.reps to it.eachSide })
        assertEquals(listOf(true, true, true, false), repo.activeNow()!!.sets.map { it.eachSide })
        assertEquals(listOf(true, true, true, false), repo.template("u")!!.sets.map { it.eachSide })
        db.close()
    }

    @Test fun version8SplitsBack() = runBlocking {
        helper.createDatabase("m8.db", 8).use {
            it.execSQL("INSERT INTO MuscleGoal VALUES ('Back', 'Size')")
            it.execSQL("INSERT INTO MuscleGoal VALUES ('Quads', 'Both')")
            listOf("'Band Row', 'Back', 'Barbell Row'", "'Band Pulldown', 'Back', 'Lat Pulldown'", "'Reverse Hyper', 'Back', 'Back Extension'", "'Sled Pull', 'Back', NULL", "'Sled Drag', 'Quads', NULL")
                .forEach { row -> it.execSQL("INSERT INTO CustomExercise VALUES ($row)") }
            listOf("'Pull-Up', 'Back=1.0,Biceps=1.0'", "'Barbell Row', 'Back=0.5'", "'Face Pull', 'Rear delts=1.0,Back=0.25'", "'Deadlift', 'Back=1.0,Glutes=0.5'", "'Band Pulldown', 'Back=0.25'", "'Leg Press', 'Quads=1.0'")
                .forEach { row -> it.execSQL("INSERT INTO OwnShares VALUES ($row)") }
        }
        helper.runMigrationsAndValidate("m8.db", 9, true, AppDatabase.MIGRATION_8_9).close()
        val db = open("m8.db")
        val repo = WorkoutRepository(db)
        assertEquals(mapOf("Lats" to Goal.Size, "Upper back" to Goal.Size, "Quads" to Goal.Both), repo.goals.first())
        assertEquals(mapOf("Band Row" to "Upper back", "Band Pulldown" to "Lats", "Reverse Hyper" to "Lower back", "Sled Pull" to "Upper back", "Sled Drag" to "Quads"),
            repo.customExercises.first().associate { it.name to it.muscle })
        assertEquals(mapOf(
            "Pull-Up" to mapOf("Lats" to 1.0, "Upper back" to 0.5, "Biceps" to 1.0), "Barbell Row" to mapOf("Upper back" to 0.5, "Lats" to 0.25),
            "Face Pull" to mapOf("Rear delts" to 1.0, "Upper back" to 0.25), "Deadlift" to mapOf("Lower back" to 1.0, "Glutes" to 0.5),
            "Band Pulldown" to mapOf("Lats" to 0.25), "Leg Press" to mapOf("Quads" to 1.0),
        ), repo.ownShares.first())
        db.close()
    }

    @Test fun version9GetsClimbs() = runBlocking {
        helper.createDatabase("m9.db", 9).use {
            it.execSQL("INSERT INTO Session (id, name, startedAt, finishedAt) VALUES ('s', 'Push', 1000, 2000)")
            it.execSQL("INSERT INTO SessionSet (id, sessionId, groupId, position, exercise, reps, weightLb, completedAt, removed) VALUES ('a', 's', 'g', 0, 'Bench Press', 8, 135.0, 1100, 0)")
            it.execSQL("INSERT INTO Template (id, name) VALUES ('t', 'Push')")
            it.execSQL("INSERT INTO TemplateSet (id, templateId, groupId, position, exercise, reps, weightLb, warmup) VALUES ('b', 't', 'g', 0, 'Bench Press', 8, 135.0, 0)")
        }
        helper.runMigrationsAndValidate("m9.db", 10, true, AppDatabase.MIGRATION_9_10).close()
        val db = open("m9.db")
        val repo = WorkoutRepository(db)
        val past = repo.stats.first().sessions.single()
        assertEquals(1080.0, past.volumeLb, 0.0)
        assertFalse(past.sets.single().isClimb || repo.templatesNow().single().sets.single().isClimb)
        db.close()
    }

    @Test fun version10GetsOtherSports() = runBlocking {
        helper.createDatabase("m10.db", 10).use { it.execSQL("INSERT INTO Session (id, name, startedAt, finishedAt) VALUES ('s', 'Push', 1000, 2000)") }
        helper.runMigrationsAndValidate("m10.db", 11, true, AppDatabase.MIGRATION_10_11).close()
        val db = open("m10.db")
        val repo = WorkoutRepository(db)
        assertEquals(listOf(SportGoal(Kind.Ride, 4.0, 4), SportGoal(Kind.Climb, 1.0, 7)), repo.sports.first().goals.values.toList())
        assertEquals(1, repo.stats.first().sessions.size)
        db.close()
    }

    @Test fun version11GetsYogaAndSleep() = runBlocking {
        helper.createDatabase("m11.db", 11).use {
            it.execSQL("INSERT INTO Session (id, name, startedAt, finishedAt) VALUES ('s', 'Push', 1000, 2000)")
            it.execSQL("INSERT INTO SessionSet (id, sessionId, groupId, position, exercise, reps, weightLb, completedAt, removed) VALUES ('a', 's', 'g', 0, 'Bench Press', 8, 135.0, 1100, 0)")
        }
        helper.runMigrationsAndValidate("m11.db", 12, true, AppDatabase.MIGRATION_11_12).close()
        val db = open("m11.db")
        val repo = WorkoutRepository(db)
        assertEquals(1080.0, repo.stats.first().sessions.single().volumeLb, 0.0)
        assertEquals(emptyList<SleepNight>(), repo.sleep.first().nights)
        db.close()
    }

    @Test fun version12LosesWarmupSets() = runBlocking {
        helper.createDatabase("m12.db", 12).use {
            it.execSQL("INSERT INTO Session (id, name, startedAt, finishedAt) VALUES ('s', 'Push', 1000, 2000)")
            fun row(id: String, at: Int, warmup: Int, left: String) = it.execSQL(
                "INSERT INTO SessionSet (id, sessionId, groupId, position, exercise, reps, weightLb, startedAt, completedAt, removed, warmup, repsLeft, eachSide) " +
                    "VALUES ('$id', 's', 'g', $at, 'Bench Press', 8, 135.0, 1050, ${1100 + at}, 0, $warmup, $left, 1)")
            row("a", 0, 1, "NULL"); row("b", 1, 0, "1"); row("c", 2, 0, "NULL")
            it.execSQL("INSERT INTO Template (id, name) VALUES ('t', 'Push')")
            it.execSQL("INSERT INTO TemplateSet (id, templateId, groupId, position, exercise, reps, weightLb, warmup, grade) VALUES ('d', 't', 'g', 0, 'Bouldering', 1, 0, 1, 'V4')")
        }
        helper.runMigrationsAndValidate("m12.db", 13, true, AppDatabase.MIGRATION_12_13).close()
        val db = open("m12.db")
        val repo = WorkoutRepository(db)
        val past = repo.stats.first().sessions.single()
        assertEquals(listOf("a" to 4, "b" to 1, "c" to null), past.sets.map { it.id to it.repsLeft })
        assertEquals(listOf(1050L, 1102L, 8, 135.0, true), past.sets.last().let { listOf(it.startedAt, it.completedAt, it.reps, it.weightLb, it.eachSide) })
        assertEquals("V4", repo.template("t")!!.sets.single().grade)
        repo.deleteTemplate("t")
        assertEquals(null, repo.template("t"))
        db.close()
    }

    @Test fun version14KnowsWhatMachinesGoTo() = runBlocking {
        helper.createDatabase("m14.db", 14).close()
        helper.runMigrationsAndValidate("m14.db", 15, true, AppDatabase.MIGRATION_14_15).close()
        val db = open("m14.db")
        val repo = WorkoutRepository(db)
        repo.setMost("Back Extension", 400.0)
        assertEquals(400.0, repo.stats.first().most("Back Extension")!!, 0.0)
        repo.setMost("Back Extension", null)
        assertEquals(null, repo.stats.first().most("Back Extension"))
        db.close()
    }

    @Test fun version13FallsWereHard() = runBlocking {
        helper.createDatabase("m13.db", 13).use {
            it.execSQL("INSERT INTO Session (id, name, startedAt, finishedAt) VALUES ('s', 'Bouldering', 1000, 2000)")
            listOf("'Easy', NULL", "'Hard', NULL", "'Fell', 85", "NULL, NULL").forEachIndexed { at, how -> it.execSQL(
                "INSERT INTO SessionSet (id, sessionId, groupId, position, exercise, reps, weightLb, completedAt, removed, grade, climbEffort, climbProgressPct) " +
                    "VALUES ('$at', 's', 'g', $at, 'Bouldering', 1, 0, ${1100 + at}, 0, 'V4', $how)") }
        }
        helper.runMigrationsAndValidate("m13.db", 14, true, AppDatabase.MIGRATION_13_14).close()
        val db = open("m13.db")
        val sets = WorkoutRepository(db).stats.first().sessions.single().sets
        assertEquals(listOf(Effort.Easy to null, Effort.Hard to null, Effort.Hard to 85, null to null), sets.map { it.climbEffort to it.climbProgressPct })
        assertEquals(listOf(true, true, false, true), sets.map { it.sent })
        db.close()
    }

    @Test fun version15KeepsNights() = runBlocking {
        helper.createDatabase("m15.db", 15).use { it.execSQL("INSERT INTO SleepNight VALUES ('2026-12-15', 1000, 30000, 440, 60, 80, 0, 'x')") }
        helper.runMigrationsAndValidate("m15.db", 16, true, AppDatabase.MIGRATION_15_16).close()
        val db = open("m15.db")
        val repo = WorkoutRepository(db)
        assertEquals(60, repo.sleep.first().nights.single().napMinutes)
        repo.saveNights(listOf(SleepNight("2026-12-15", 1000, 30000, 440, 60, 80, 0, "x", "50000-53600-60")))
        val nap = repo.sleep.first().let { it.naps(it.nights.single()).single() }
        repo.setNap(nap, false)
        assertEquals(0, repo.sleep.first().nights.single().napMinutes)
        repo.setNap(nap, true)
        assertEquals(60, repo.sleep.first().nights.single().napMinutes)
        db.close()
    }

    /** Give it a copy of a real database: REAL_DB=/path/to/strength.db */
    @Test fun realDatabase() = runBlocking {
        val source = System.getenv("REAL_DB")?.let(::File)
        assumeTrue(source != null && source.exists())
        val target = context.getDatabasePath("real.db").apply { parentFile!!.mkdirs() }
        for (suffix in listOf("", "-wal")) File(source!!.path + suffix).takeIf { it.exists() }?.copyTo(File(target.path + suffix), overwrite = true)
        val db = open("real.db")
        val repo = WorkoutRepository(db)
        println("REAL active=${repo.activeNow()?.sets?.map { "${it.exercise} ${it.reps} done=${it.done}" }} finished=${repo.stats.first().sessions.size}")
        for (past in repo.stats.first().sessions) {
            println("REAL ${past.session.name}: ${past.hardSets.size} hard of ${past.workingSets}, not " +
                (past.sets.filter { it.done } - past.hardSets.toSet()).joinToString { "${it.exercise} ${it.weightLb}x${it.reps}" })
            println("REAL records " + repo.stats.first().records(past.session.id).map { "${it.exercise} ${it.set.weightLb}x${it.set.reps}" })
            println("REAL credits " + listOf(past).credits(ExerciseLibrary.builtIn).mapValues { it.value.total() })
        }
        val all = repo.stats.first()
        println("REAL sides ${repo.ownSides.first()}")
        for (past in all.sessions) println("REAL volume ${past.session.name} ${past.volumeLb} tibs " + past.sets.filter { it.exercise == "Tibialis Raise" }.map { "${it.weightLb}x${it.reps} ${it.eachSide}" })
        println("REAL templates " + repo.templates.first().map { t -> t.template.name + t.sets.filter { it.exercise == "Tibialis Raise" }.map { it.reps } })
        val templates = repo.templates.first()
        val now = all.sessions.first().session.startedAt
        val last = java.time.Instant.ofEpochSecond(now).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        for (days in 0L..3L) println("REAL today +$days: " + all.nextUp(templates, ExerciseLibrary.builtIn, emptyMap(), last.plusDays(days))
            .joinToString { "${it.template.template.name} (need %.1f, ${it.gaps.joinToString { g -> "${g.muscle} ${g.done}" }}${if (it.tired) ", tired" else ""})".format(it.need) })
        for (days in 1L..3L) println("REAL suggest +$days: " + all.suggestWorkout(templates, ExerciseLibrary.builtIn, repo.goals.first(), last.plusDays(days)).let { one ->
            "${one.name}, ${one.sets.size} sets: " + one.sets.groupBy { it.exercise }.map { (name, sets) -> "$name " + sets.joinToString(" ") { "${it.weightLb}x${it.reps}" } } })
        val sports = repo.sports.first()
        println("REAL sports $sports load ${all.load(emptyList(), ExerciseLibrary.builtIn, null, last)}")
        for (days in 0L..3L) println("REAL plan +$days: " + all.todayPlan(templates, ExerciseLibrary.builtIn, repo.goals.first(), emptyList(), sports, last.plusDays(days)).let { plan ->
            listOf(plan.first, plan.second).joinToString(" or ") { if (it is Proposal.Lift) it.next.template.template.name else "$it" } + ", then " + plan.others.map { it.template.template.name } })
        for (name in all.exercises) println("REAL course $name ${all.course(name)?.let { c -> "${c.gauge} " + c.points.map { "${it.set.weightLb}x${it.set.reps} %.0f".format(it.value) } }}")
        for (name in all.exercises) println("REAL next $name ${all.days(name).first().sets.map { "${it.weightLb}x${it.reps}/${it.repsLeft}" }} " +
            "ready=${all.ready(name, templates, now)?.let { "${it.weightLb}x${it.reps} ${it.template?.name}" }} plateau=${all.plateau(name, now)} " +
            "rest=${all.usualRest(name, now)} swaps=${all.alternatives(name, ExerciseLibrary.builtIn, now).map { it.name }}")
        // What it would have said before each set, taking what was done as the plan.
        for ((i, past) in all.sessions.withIndex()) for (sets in past.sets.filter { it.done }.groupBy { it.exercise }.values) for (n in 1 until sets.size) {
            val before = Stats(all.sessions.drop(i + 1), all.body)
            val group = sets.take(n) + sets.drop(n).map { it.copy(startedAt = null, completedAt = null, repsLeft = null) }
            before.suggestion(group)?.let { println("REAL suggest ${sets[n].exercise} set ${n + 1}, did ${sets[n].weightLb}x${sets[n].reps}/${sets[n].repsLeft}: $it") }
        }
        db.close()
    }
}
