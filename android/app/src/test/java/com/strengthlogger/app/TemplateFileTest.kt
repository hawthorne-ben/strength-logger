package com.strengthlogger.app

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.strengthlogger.app.data.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class TemplateFileTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    private val repo = WorkoutRepository(db)
    private val builtIn = BuiltInTemplates(repo, context.getSharedPreferences("templates", 0))

    @After fun tearDown() = db.close()

    private val push = """
        # Push day
        Bench Press: 45 x 10, 3 sets of 135 x 8, 137.5 x 6
        Sled Drag [Quads]: 90 x 20
        Push-Up: 2 sets of 15
    """.trimIndent() + "\n"

    private suspend fun text() = TemplateFile.write(repo.templatesNow(), repo.customExercises.first())

    @Test fun readsWhatItWrites() = runBlocking {
        builtIn.load(push)
        assertEquals(push, text())
        val sets = repo.templatesNow().single().sets
        assertEquals(listOf(10, 8, 8, 8, 6, 20, 15, 15), sets.map { it.reps })
        assertEquals(listOf(5, 1, 2), sets.groups().map { it.size })
        assertEquals("from when they were marked", 10, TemplateFile.read("# A\nBench Press: 45 x 10 warm-up").single().sets.single().reps)
        assertEquals("Quads", repo.customExercises.first().single().muscle)
    }

    @Test fun isEasyToTypeByHand() {
        val sets = TemplateFile.read("// from WHOOP\n\n#Legs\nback squat: 1 set of 225 lb × 5,235X3\n").single().sets
        assertEquals(listOf("Back Squat", "Back Squat"), sets.map { it.exercise })
        assertEquals(listOf(225.0 to 5, 235.0 to 3), sets.map { it.weightLb to it.reps })
        for ((bad, line) in listOf("Bench Press: 5" to 1, "# A\nBench Press 5" to 2, "# A\nBench Press: lots" to 2, "# A\n# a" to 2, "# A\nX [Wings]: 5" to 2, "# A\nX: 0" to 2)) {
            val error = runCatching { TemplateFile.read(bad) }.exceptionOrNull()
            assertTrue("$bad: $error", error is IllegalArgumentException && error.message!!.startsWith("Line $line:"))
        }
    }

    @Test fun changesOnThePhoneWin() = runBlocking {
        builtIn.load(push)
        val id = repo.templatesNow().single().template.id
        val heavier = push.replace("135", "140")
        builtIn.load(heavier)
        assertEquals("not touched on the phone, so it follows the file", heavier, text())
        assertEquals(id, repo.templatesNow().single().template.id)

        repo.saveTemplate(id, "Push day", newExercise("Bench Press", emptyList()))
        assertFalse(builtIn.untouched(repo.templatesNow().single()))
        val mine = text()
        builtIn.load(heavier); builtIn.load(push)
        assertEquals(mine, text())

        repo.deleteTemplate(id)
        builtIn.load(heavier)
        assertEquals("stays deleted", "", text())
        builtIn.load(push)
        assertEquals("unless the file has something new", push, text())
    }

    /** A new phone gets the built-in templates first, and then its backup. */
    @Test fun aBackupReplacesUntouchedTemplates() = runBlocking {
        builtIn.load(push)
        val template = repo.templatesNow().single().template
        repo.saveTemplate(template.id, template.name, newExercise("Deadlift", emptyList()))
        val mine = text()
        val backup = File(context.cacheDir, "b.db").also { repo.copyTo(it) }.readBytes()

        repo.deleteTemplate(template.id)
        context.getSharedPreferences("templates", 0).edit().clear().commit()
        builtIn.load(push)
        repo.restore(context, backup, builtIn::untouched)
        assertEquals(mine, text())
        repo.saveTemplate(template.id, template.name, newExercise("Snatch", emptyList()))
        repo.restore(context, backup, builtIn::untouched)
        assertTrue("edited here since, so it stays", "Snatch" in text())
    }

    /** Checks the file that is about to be built in, if there is one. */
    @Test fun theFileInThisFolder() {
        val file = File("../templates/templates.txt")
        org.junit.Assume.assumeTrue(file.exists())
        for (t in TemplateFile.read(file.readText())) println("TEMPLATE ${t.name}: ${t.sets.size} sets, not built in: ${t.exercises.map { it.name }}")
    }
}
