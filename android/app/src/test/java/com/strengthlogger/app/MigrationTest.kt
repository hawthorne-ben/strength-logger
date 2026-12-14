package com.strengthlogger.app

import android.app.Application
import android.content.Context
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.strengthlogger.app.data.AppDatabase
import com.strengthlogger.app.data.WorkoutRepository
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

    /** Give it a copy of a real database: REAL_DB=/path/to/strength.db */
    @Test fun realDatabase() = runBlocking {
        val source = System.getenv("REAL_DB")?.let(::File)
        assumeTrue(source != null && source.exists())
        val target = context.getDatabasePath("real.db").apply { parentFile!!.mkdirs() }
        for (suffix in listOf("", "-wal")) File(source!!.path + suffix).copyTo(File(target.path + suffix), overwrite = true)
        val db = open("real.db")
        val repo = WorkoutRepository(db)
        println("REAL active=${repo.activeNow()?.sets?.map { "${it.exercise} ${it.reps} done=${it.done}" }} finished=${repo.stats.first().sessions.size}")
        db.close()
    }
}
