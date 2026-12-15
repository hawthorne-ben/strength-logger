package com.strengthlogger.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.material3.Surface
import com.strengthlogger.app.ui.Navigator
import com.strengthlogger.app.ui.ExerciseDetail
import com.strengthlogger.app.ui.StrengthTheme
import com.strengthlogger.app.data.ExerciseLibrary
import com.strengthlogger.app.data.Stats
import com.strengthlogger.app.data.Session
import com.strengthlogger.app.data.PastSession
import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.view.View
import android.view.inspector.WindowInspector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.strengthlogger.app.data.AppDatabase
import com.strengthlogger.app.data.SessionSet
import com.strengthlogger.app.data.newExercise
import com.strengthlogger.app.data.withNumbers
import com.strengthlogger.app.data.withWarmup
import com.strengthlogger.app.data.WorkoutRepository
import com.strengthlogger.app.sync.Drive
import com.strengthlogger.app.sync.Strava
import com.strengthlogger.app.sync.Sync
import com.strengthlogger.app.ui.StrengthApp
import com.strengthlogger.app.watch.WatchLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Walks through a workout by hand. Pictures go to app/build/screens. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
@OptIn(ExperimentalTestApi::class)
class ScreenTest {
    @get:Rule val ui = createComposeRule()

    private lateinit var view: View

    private fun picture(name: String) {
        ui.waitForIdle()
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        ui.runOnUiThread { view.draw(Canvas(bitmap)) }
        val file = File("build/screens/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Dialogs and menus live in windows of their own. */
    private fun topWindow(name: String) {
        ui.waitForIdle()
        ui.runOnUiThread { view = WindowInspector.getGlobalWindowViews().last() }
        picture(name)
    }

    @Test fun inLight() = planStartLogAndFinish("light")

    @Test @Config(qualifiers = "+night") fun inDark() = planStartLogAndFinish("dark")

    @Test fun opensToTheWorkoutUnderWay() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = WorkoutRepository(Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build())
        runBlocking { repo.start(null) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val link = WatchLink(FakeSender(), repo, context.getSharedPreferences("s", 0), scope)
        val strava = Strava(context.getSharedPreferences("strava", 0), "id", "secret", "http://localhost")
        val sync = Sync(context, repo, strava, Drive(FakeAuth(), "http://localhost"), FakeAuth(), context.getSharedPreferences("drive", 0), scope) {}
        ui.setContent { StrengthApp(repo, link, Writer(scope), sync) }
        ui.waitUntilExactlyOneExists(hasText("Add your first exercise", substring = true), 5000)
        // It can still be minimized.
        ui.onNodeWithContentDescription("Minimize workout").performClick()
        ui.waitUntilExactlyOneExists(hasText("No templates yet"), 5000)
    }

    @Test fun longSetsShowAsSets() {
        fun day(id: String, at: Long, reps: Int) = PastSession(
            Session(id, "Legs", at, at + 600), listOf(SessionSet(groupId = id, exercise = "Tibialis Raise", reps = reps, weightLb = 40.0, completedAt = at + 60, repsLeft = 0)),
        )
        val now = System.currentTimeMillis() / 1000
        val stats = Stats(listOf(day("b", now - 3600, 24), day("a", now - 90_000, 20)))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = WorkoutRepository(Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build())
        ui.setContent {
            view = LocalView.current
            StrengthTheme { Surface { ExerciseDetail("Tibialis Raise", stats, ExerciseLibrary.builtIn, emptyList(), null, Navigator(remember { mutableStateListOf() }), repo, Writer(CoroutineScope(Dispatchers.Default))) } }
        }
        ui.onNodeWithText("24").assertExists()
        ui.onNodeWithText("reps with 40 lb, best set").assertExists()
        ui.onNodeWithText("What you could probably lift").assertDoesNotExist()
        ui.onNodeWithContentDescription("Progress from 40 lb × 20, 0 left to 40 lb × 24, 0 left").assertExists()
        picture("light_18_long")
    }

    @Test fun repsPerSideCanBeChanged() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = WorkoutRepository(Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build())
        runBlocking {
            repo.saveTemplate("t", "Legs", newExercise("Tibialis Raise", emptyList()).map { it.copy(weightLb = 40.0, reps = 12) })
            repo.start("t")
            repo.activeNow()!!.sets.forEach { repo.complete(it.id, repsLeft = 0) }
            repo.finish()
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val link = WatchLink(FakeSender(), repo, context.getSharedPreferences("s", 0), scope)
        val strava = Strava(context.getSharedPreferences("strava", 0), "id", "secret", "http://localhost")
        val sync = Sync(context, repo, strava, Drive(FakeAuth(), "http://localhost"), FakeAuth(), context.getSharedPreferences("drive", 0), scope) {}
        ui.setContent {
            view = LocalView.current
            StrengthApp(repo, link, Writer(scope), sync)
        }
        ui.onNodeWithText("Lifts").performClick()
        ui.waitUntilExactlyOneExists(hasText("Tibialis Raise"), 5000)
        ui.onNodeWithText("Tibialis Raise").performClick()
        ui.waitUntilExactlyOneExists(hasText("Tibialis"), 5000)
        ui.onNodeWithText("Reps are per side").assertDoesNotExist()
        ui.onNodeWithText("Tibialis").performClick()
        ui.onNode(hasScrollAction()).performScrollToNode(hasText("Reps are per side"))
        ui.onNodeWithContentDescription("Reps are per side, off").performClick()
        ui.waitUntilExactlyOneExists(hasContentDescription("Reps are per side, on"), 5000)
        picture("light_19_sides")
        ui.onNode(hasScrollAction()).performScrollToIndex(0)
        ui.onNodeWithContentDescription("Back").performClick()
        ui.waitUntilExactlyOneExists(hasText("40 lb × 12/side"), 5000)
        picture("light_19b_sides")
        runBlocking { assertEquals(2880.0, repo.stats.first().sessions.single().volumeLb, 0.0) }
    }

    private fun planStartLogAndFinish(look: String) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        var now = 0L
        val repo = WorkoutRepository(db) { if (now > 0) now else System.currentTimeMillis() / 1000 }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val link = WatchLink(FakeSender(), repo, context.getSharedPreferences("s", 0), scope)
        fun exercise(name: String, lb: Double, vararg reps: Int) = newExercise(
            name, reps.map { SessionSet(groupId = "", exercise = name, reps = it, weightLb = lb) },
        )
        // Nine weeks of made-up training.
        runBlocking {
            repo.saveTemplate("push", "Push day", exercise("Bench Press", 155.0, 8, 8, 8) + exercise("Overhead Press", 95.0, 10, 10))
            val today = System.currentTimeMillis() / 1000
            listOf(125.0, 130.0, 130.0, 135.0, 140.0, 140.0, 145.0, 150.0, 155.0).forEachIndexed { i, lb ->
                now = today - (63 - 7 * i) * 86_400L
                repo.start("push")
                repo.edit { it.mapIndexed { n, set -> set.copy(weightLb = if (n < 3) lb else if (i > 2) 95.0 else 85.0 + i) } }
                val start = now
                now += 3000
                val short = i % 2 == 1  // rests, which cost a rep or so
                repo.activeNow()!!.sets.forEachIndexed { n, set ->
                    val at = start + 400 + 20 * i + n * (if (short) 105L else 190L)
                    if (short && n < 3) repo.setNumbers(set.id, set.weightLb, set.reps - n)
                    repo.complete(set.id, at = at + 38, startedAt = at, repsLeft = if (n < 3 && i > 5) 2 - n else if (n >= 3 && i > 2) 0 else null)
                }
                repo.finish()
            }
            now = 0
        }
        link.start()
        val sites = FakeSites()
        val strava = Strava(context.getSharedPreferences("strava", 0), "id", "secret", sites.url)
        val sync = Sync(context, repo, strava, Drive(FakeAuth(), sites.url), FakeAuth(), context.getSharedPreferences("drive", 0), scope) {}
        ui.setContent {
            view = LocalView.current
            StrengthApp(repo, link, Writer(scope), sync)
        }

        // With one template, that is what to do. What is different this time is below it, and can go into the plan.
        ui.waitUntilExactlyOneExists(hasText("160 lb × 8"), 5000)
        ui.onNodeWithText("No progress in 5 weeks").assertExists()
        picture("${look}_1a_home")
        ui.onNodeWithText("Use it").performClick()
        ui.waitUntilDoesNotExist(hasText("Use it"), 5000)
        runBlocking {
            val top = repo.template("push")!!.sets.first()
            assertEquals(160.0, top.weightLb, 0.0)
            repo.setTemplateNumbers(top.id, 155.0, 8)
            repo.saveTemplate("pull", "Pull day", exercise("Deadlift", 275.0, 5, 5) + exercise("Lat Pulldown", 130.0, 12, 12, 12))
        }
        ui.waitUntilExactlyOneExists(hasText("Pull day"), 5000)
        ui.waitUntilExactlyOneExists(hasText("Push day"), 5000)
        ui.onNodeWithText("Hard sets in 7 days: Back 0", substring = true).assertExists()  // so it comes first
        picture("${look}_1_home")
        ui.onAllNodesWithText("Start").onLast().performClick()
        ui.waitUntilExactlyOneExists(hasText("0/5 sets", substring = true), 5000)
        ui.waitUntilExactlyOneExists(hasText("usually 8:00"), 5000)
        ui.mainClock.advanceTimeBy(2000)
        picture("${look}_2d_warmup")
        // Last time left two, so the top set can go up. The press has been standing still.
        ui.onNodeWithText("Top set: ready for 160 lb × 8").assertExists()
        ui.onNodeWithText("Use it").performClick()
        ui.waitUntil(5000) { runBlocking { repo.activeNow()!!.sets.map { it.weightLb } == listOf(160.0, 155.0, 155.0, 95.0, 95.0) } }
        ui.waitUntilDoesNotExist(hasText("Use it"), 5000)
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("No progress in 5 weeks"))
        ui.onNodeWithContentDescription("Options for Overhead Press").performClick()
        ui.onNodeWithText("Swap exercise").performClick()
        ui.waitUntilExactlyOneExists(hasText("Similar, and not done lately"), 5000)
        ui.mainClock.advanceTimeBy(2000)
        picture("${look}_3b_swap")
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("No progress in 5 weeks"))
        picture("${look}_2f_flat")
        ui.onNodeWithText("Details").performClick()
        ui.waitUntilExactlyOneExists(hasText("You already go close", substring = true), 5000)
        picture("${look}_6c_flat")
        ui.onNodeWithContentDescription("Back").performClick()
        ui.waitUntilExactlyOneExists(hasText("Start set"), 5000)
        ui.onNode(hasScrollToNodeAction()).performScrollToIndex(0)
        ui.onNodeWithContentDescription("Bench Press set 1 weight").performTextReplacement("165")
        ui.onNodeWithText("Start set").performClick()
        ui.waitUntilExactlyOneExists(hasText("Finish set"), 5000)
        ui.mainClock.advanceTimeBy(2000)
        picture("${look}_2a_lifting")
        ui.onNodeWithText("Finish set").performClick()
        ui.waitUntilExactlyOneExists(hasText("1/5 sets  ·  1,320 lb", substring = true), 5000)
        ui.waitUntilExactlyOneExists(hasText("Start set"), 5000)
        runBlocking { assertEquals(listOf(165.0, 155.0, 155.0, 95.0, 95.0), repo.activeNow()!!.sets.map { it.weightLb }) }
        fun rate(set: Int, typed: String, kept: Int?) {
            ui.onNodeWithContentDescription("Bench Press set $set reps left").performTextReplacement(typed)
            ui.onNodeWithContentDescription("Bench Press set $set reps left").performImeAction()
            ui.waitUntil(5000) { runBlocking { repo.activeNow()!!.sets[set - 1].repsLeft == kept } }
        }
        rate(1, "7", com.strengthlogger.app.data.MORE_REPS_LEFT)
        ui.waitUntilExactlyOneExists(hasText("3+"), 5000)
        rate(1, "", null)
        rate(1, "2", 2)
        ui.mainClock.advanceTimeBy(2000)
        ui.onNodeWithText("165 × 8", substring = true).assertExists()
        picture("${look}_2_session")

        // Rep maxes from the exercise page go into the next set.
        ui.onNodeWithText("Bench Press").performClick()
        ui.waitUntilExactlyOneExists(hasText("Tap one to use", substring = true), 5000)
        ui.onNodeWithText("lb × 5").performClick()
        ui.waitUntilExactlyOneExists(hasText("1/5 sets", substring = true), 5000)
        ui.waitUntil(5000) { runBlocking { repo.activeNow()!!.sets.map { it.reps } == listOf(8, 5, 8, 10, 10) } }
        runBlocking { repo.edit { it.withNumbers(it[1].id, 165.0, 8).withNumbers(it[2].id, 165.0, 8) } }

        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Add exercise"))
        ui.onNodeWithText("Add exercise").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("cable")
        ui.waitUntilExactlyOneExists(hasText("Cable Crunch"), 5000)
        picture("${look}_3_picker")
        ui.onNodeWithText("Cable Crunch").performClick()
        ui.waitUntilExactlyOneExists(hasText("1/8 sets", substring = true), 5000)

        // Two sets with their rest, first part of the way through the next one and then past it.
        runBlocking {
            val now = System.currentTimeMillis() / 1000
            fun restingFor(sec: Long): (List<SessionSet>) -> List<SessionSet> = { sets ->
                sets.mapIndexed { i, set ->
                    when (i) {
                        0 -> set.copy(startedAt = now - sec - 260, completedAt = now - sec - 221)
                        1 -> set.copy(startedAt = now - sec - 44, completedAt = now - sec)
                        else -> set
                    }
                }.withWarmup(sets[3].id, true)
            }
            repo.edit(restingFor(55))
            ui.waitUntil(5000) { ui.onAllNodesWithText("2:57 rest").fetchSemanticsNodes().isNotEmpty() }
            ui.mainClock.advanceTimeBy(3000)
            picture("${look}_2b_resting")
            repo.edit(restingFor(172))
            ui.waitUntil(5000) { ui.onAllNodesWithText("−0:2", substring = true).fetchSemanticsNodes().isNotEmpty() }
            ui.mainClock.advanceTimeBy(3000)
            picture("${look}_2c_late")
            val before = repo.activeNow()!!.sets
            repo.edit { sets -> sets.map { if (it.done) it else it.copy(startedAt = now - 100, completedAt = now - 65) } }
            ui.waitUntilExactlyOneExists(hasText("last ", substring = true), 5000)
            ui.mainClock.advanceTimeBy(3000)
            picture("${look}_2e_cooldown")
            repo.edit { before }
            ui.waitUntil(5000) { ui.onAllNodesWithText("−0:", substring = true).fetchSemanticsNodes().isNotEmpty() }
        }
        val screen = view
        ui.onNodeWithContentDescription("Options for Bench Press set 3").performClick()
        topWindow("${look}_9_menu")
        view = screen
        ui.onNodeWithText("Make it a warm-up").performClick()
        ui.waitForIdle()
        ui.onNodeWithText("Finish").performClick()
        val main = view
        topWindow("${look}_8_dialog")
        view = main
        ui.onAllNodesWithText("Finish").onLast().performClick()
        ui.waitUntilExactlyOneExists(hasText("New record"), 5000)
        ui.onNodeWithText("Fatigued").performClick()
        ui.waitUntilExactlyOneExists(hasText("Fatigued") and isSelected(), 5000)
        picture("${look}_4_done")
        ui.onNodeWithText("Update template").performClick()
        ui.waitUntilExactlyOneExists(hasText("now matches", substring = true), 5000)
        runBlocking { assertEquals(8, repo.template("push")!!.sets.size) }  // unfinished sets stay planned
        ui.onNodeWithText("Close").performScrollTo().performClick()

        ui.onNodeWithText("Week").performClick()
        ui.waitForIdle()
        picture("${look}_5_history")
        ui.onNodeWithText("Body weight").assertDoesNotExist()
        ui.onNodeWithText("Show more").performScrollTo().performClick()
        ui.waitUntilExactlyOneExists(hasText("Set goals by muscle"), 5000)
        ui.onNodeWithText("Body weight").assertExists()
        ui.onNodeWithText("Set goals by muscle").performScrollTo().performClick()
        ui.waitUntilExactlyOneExists(hasText("Hard sets in the last 7 days", substring = true), 5000)
        ui.onNodeWithText("Chest").performClick()
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Size and strength"))
        ui.onNodeWithText("Maintain").performClick()
        ui.waitUntil(5000) { ui.onAllNodes(hasText("Maintain") and isSelected()).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(hasScrollToNodeAction()).performScrollToIndex(0)
        picture("${look}_12_muscle")
        ui.onNodeWithContentDescription("Back").performClick()
        picture("${look}_13_goals")
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithText("Show less").performScrollTo().performClick()
        runBlocking { repo.setGoal("Quads", com.strengthlogger.app.data.Goal.Both); repo.setGoal("Triceps", com.strengthlogger.app.data.Goal.Size) }
        ui.waitUntilExactlyOneExists(hasText(" / 10", substring = true), 5000)
        ui.onNodeWithText("Quads").assertDoesNotExist()
        picture("${look}_5d_history")
        ui.onNodeWithText("Show more").performClick()
        ui.waitUntilExactlyOneExists(hasText("Quads"), 5000)
        picture("${look}_5c_history")
        ui.onNodeWithText("Body weight").performScrollTo().performClick()
        ui.onNode(hasSetTextAction()).performTextInput("182.5")
        ui.onNodeWithText("Save").performClick()
        ui.waitUntilExactlyOneExists(hasText("182.5 lb"), 5000)
        picture("${look}_14_bodyweight")
        ui.onNodeWithContentDescription("Back").performClick()
        ui.waitUntilExactlyOneExists(hasText("182.5 lb, today"), 5000)  // still unfolded
        ui.onNode(hasScrollToNodeAction()).performScrollToIndex(0)
        ui.onNode(hasText("Time") and isSelectable()).performClick()
        ui.onNodeWithContentDescription("Time by week", substring = true).performTouchInput { click(Offset(width * 0.75f, height * 0.5f)) }
        ui.waitForIdle()
        picture("${look}_5b_history")
        ui.onNodeWithText("Time by muscle").assertExists()
        ui.onNode(hasText("Volume") and isSelectable()).performClick()
        ui.waitUntilExactlyOneExists(hasText("Volume by muscle"), 5000)
        picture("${look}_5e_history")
        // A muscle opens with the same figure and week, and going back changes neither.
        ui.onNodeWithText("Chest").performClick()
        ui.waitUntilExactlyOneExists(hasText("volume, ", substring = true), 5000)
        ui.onNodeWithText("Goal for 7 days").assertDoesNotExist()
        picture("${look}_12b_muscle")
        ui.onNodeWithContentDescription("Back").performClick()
        ui.waitUntilExactlyOneExists(hasText("Volume by muscle"), 5000)
        ui.onNodeWithText("Last 7 days").assertDoesNotExist()
        ui.onNode(hasText("Time") and isSelectable()).performClick()
        ui.onNodeWithText("Triceps").performClick()
        ui.waitUntilExactlyOneExists(hasText("lifting and rest, ", substring = true), 5000)
        picture("${look}_12c_muscle")
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("All 10 workouts"))
        picture("${look}_5f_week")
        ui.onNodeWithText("All 10 workouts").performClick()
        ui.waitUntilExactlyOneExists(hasText("December"), 5000)
        picture("${look}_15_log")
        ui.onNode(hasSetTextAction()).performTextInput("overhead")
        ui.waitUntil(5000) { ui.onAllNodesWithText("Overhead Press  95 × 10, 95 × 10").fetchSemanticsNodes().isNotEmpty() }
        picture("${look}_15b_log")
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithText("Lifts").performClick()
        ui.waitUntilExactlyOneExists(hasText("No progress in 5 weeks"), 5000)
        picture("${look}_16_lifts")
        ui.onNode(hasSetTextAction()).performTextInput("bench")
        ui.waitUntilExactlyOneExists(hasText("Not done yet"), 5000)
        picture("${look}_16b_lifts")
        ui.onNodeWithText("Bench Press").performClick()
        ui.waitUntilExactlyOneExists(hasText("lb, estimated one-rep max"), 5000)
        picture("${look}_6_exercise")
        ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Usually", substring = true))
        ui.waitForIdle()
        picture("${look}_6b_exercise")
        ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Update Push day"))
        ui.onNodeWithText("Update Push day").performClick()
        ui.waitUntilDoesNotExist(hasText("Update Push day"), 5000)
        runBlocking { assertEquals("only the top set", 1, repo.template("push")!!.sets.count { it.exercise == "Bench Press" && it.weightLb == 170.0 }) }

        // What it counts for can be changed, and put back.
        ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Chest, ½ triceps, ½ front delts"))
        picture("${look}_6d_exercise")
        ui.onNodeWithText("Chest, ½ triceps, ½ front delts").performClick()
        ui.onNodeWithContentDescription("Triceps 1").performClick()
        ui.waitUntil(5000) { runBlocking { repo.ownShares.first()["Bench Press"]?.get("Triceps") == 1.0 } }
        ui.waitForIdle()
        picture("${look}_17_shares")
        ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Undo my changes"))
        ui.onNodeWithText("Undo my changes").performClick()
        ui.waitUntil(5000) { runBlocking { repo.ownShares.first().isEmpty() } }
        ui.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        ui.onNodeWithContentDescription("Back").performClick()
        ui.waitForIdle()
        ui.onNode(hasScrollToIndexAction()).performScrollToIndex(0)

        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNode(hasSetTextAction()).performTextClearance()
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("All exercises, or add your own"))
        ui.onNodeWithText("All exercises, or add your own").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("Zercher Squat")
        ui.onNodeWithText("Add “Zercher Squat”").performClick()
        ui.onNodeWithText("Quads").performClick()
        ui.waitUntilExactlyOneExists(hasText("What is Zercher Squat most like?"), 5000)
        picture("${look}_3c_kind")
        ui.onNodeWithText("Back Squat").performClick()
        ui.waitUntilExactlyOneExists(hasText("Zercher Squat"), 5000)
        ui.waitUntil(5000) { runBlocking { repo.customExercises.first().single().similarTo == "Back Squat" } }
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithContentDescription("Back").performClick()

        ui.onNode(hasText("Today") and isSelectable()).performClick()
        ui.waitUntilExactlyOneExists(hasText("2 hard sets", substring = true), 5000)
        picture("${look}_1b_home")
        ui.onNodeWithText("Pull day").performClick()
        ui.waitUntilExactlyOneExists(hasText("Lat Pulldown"), 5000)
        picture("${look}_7_template")

        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Backup and Strava"))
        ui.onNodeWithText("Backup and Strava").performClick()
        ui.waitUntilExactlyOneExists(hasText("streak", substring = true), 5000)
        picture("${look}_10_connections")
        sites.driveFile = ByteArray(1)
        ui.onAllNodesWithText("Connect").onLast().performClick()
        ui.waitUntilExactlyOneExists(hasText("Restore"), 5000)
        ui.onNodeWithText("Start a new one").performClick()
        ui.waitUntilExactlyOneExists(hasText("Last backup", substring = true), 5000)
        val state = Uri.parse(strava.authorizeUrl()).getQueryParameter("state")
        sync.finishStrava(Uri.parse("${Strava.REDIRECT}?state=$state&code=c&scope=read,activity:write,activity:read_all"))
        ui.waitUntilExactlyOneExists(hasText("Connected.", substring = true), 5000)
        picture("${look}_11_connected")

        ui.onNodeWithContentDescription("Back").performClick()
        ui.onAllNodesWithText("Start").onLast().performScrollTo().performClick()
        ui.waitUntilExactlyOneExists(hasText("Start set"), 5000)
        runBlocking {
            val workout = repo.activeNow()!!
            workout.sets.forEach { repo.complete(it.id) }
            repo.finishFromWatch(workout.session.startedAt, System.currentTimeMillis() / 1000)
        }
        ui.waitUntil("finishing on the watch shows the result here", 5000) { ui.onAllNodesWithText("Volume").fetchSemanticsNodes().isNotEmpty() }
        ui.mainClock.advanceTimeBy(2000)
        picture("${look}_4b_done")
        sites.stop()
    }
}
