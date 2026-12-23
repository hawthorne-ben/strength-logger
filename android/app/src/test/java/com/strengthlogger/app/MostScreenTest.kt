package com.strengthlogger.app

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.strengthlogger.app.data.*
import com.strengthlogger.app.ui.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Saying that a machine doesn't go heavier, on the page of its exercise. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
@OptIn(ExperimentalTestApi::class)
class MostScreenTest {
    @get:Rule val ui = createComposeRule()

    @Test fun itDoesNotGoHeavier() {
        val name = "Back Extension"
        var now = System.currentTimeMillis() / 1000 - 86_400
        val repo = WorkoutRepository(Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java).build()) { now }
        runBlocking {
            repo.saveTemplate("t", "Back", newExercise(name, listOf(SessionSet(groupId = "", exercise = name, reps = 10, weightLb = 200.0))))
            repo.start("t")
            repo.activeNow()!!.sets.forEach { now += 200; repo.complete(it.id, now, repsLeft = 2) }
            repo.finish()
        }
        lateinit var view: View
        ui.setContent {
            view = LocalView.current
            val stats by repo.stats.collectAsState(Stats())
            val templates by repo.templates.collectAsState(emptyList())
            StrengthTheme { Surface { ExerciseDetail(name, stats, ExerciseLibrary.builtIn, templates, null, Navigator(remember { mutableStateListOf() }), repo, Writer(CoroutineScope(Dispatchers.Default))) } }
        }
        ui.waitUntilExactlyOneExists(hasText("Ready for 205 lb × 10"), 5000)
        ui.onNodeWithContentDescription("Options for $name").performClick()
        ui.onNodeWithText("It doesn't go heavier than 200 lb").performClick()
        ui.waitUntilExactlyOneExists(hasText("Ready for 200 lb × 11"), 5000)
        ui.onNodeWithText("45-Degree Hip Extension").assertExists()
        ui.onNodeWithText("Heaviest it goes").assertExists()
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        ui.runOnUiThread { view.draw(Canvas(bitmap)) }
        File("build/screens/light_70_maxed_out.png").apply { parentFile!!.mkdirs() }.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        ui.onNodeWithContentDescription("Options for $name").performClick()
        ui.onNodeWithText("It goes heavier than 200 lb").performClick()
        ui.waitUntilExactlyOneExists(hasText("Ready for 205 lb × 10"), 5000)
    }
}
