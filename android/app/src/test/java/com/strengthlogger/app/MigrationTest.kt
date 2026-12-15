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
        val db = open("m4.db")
        val repo = WorkoutRepository(db)
        val past = repo.stats.first().sessions.single()
        assertEquals("Tibialis Raise" to 1, past.sets.single().let { it.exercise to it.repsLeft })
        assertEquals(null, past.session.condition)
        assertEquals("Tibialis Raise", repo.template("t")!!.sets.single().exercise)
        assertEquals(listOf("Sled Drag" to null), repo.customExercises.first().map { it.name to it.similarTo })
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
            println("REAL credits " + listOf(past).credits(ExerciseLibrary.builtIn).mapValues { it.value.total() })
        }
        val all = repo.stats.first()
        val templates = repo.templates.first()
        val now = all.sessions.first().session.startedAt
        val last = java.time.Instant.ofEpochSecond(now).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        for (days in 0L..3L) println("REAL today +$days: " + all.nextUp(templates, ExerciseLibrary.builtIn, emptyMap(), last.plusDays(days))
            .joinToString { "${it.template.template.name} (need %.1f, ${it.gaps.joinToString { g -> "${g.muscle} ${g.done}" }}${if (it.tired) ", tired" else ""})".format(it.need) })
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
