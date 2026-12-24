package com.strengthlogger.app

import androidx.compose.runtime.getValue
import com.strengthlogger.app.data.withGrade
import com.strengthlogger.app.data.withEffort
import com.strengthlogger.app.data.withFar
import com.strengthlogger.app.data.Effort
import java.time.ZoneId
import java.time.LocalDate
import com.strengthlogger.app.ui.ConsistencyScreen
import com.strengthlogger.app.ui.WeekScreen
import com.strengthlogger.app.data.*
import com.strengthlogger.app.ui.TodayScreen
import com.strengthlogger.app.ui.GoalsScreen
import com.strengthlogger.app.ui.SportScreen
import com.strengthlogger.app.ui.LoadScreen
import com.strengthlogger.app.ui.LogCardioScreen
import com.strengthlogger.app.ui.LoggedScreen
import com.strengthlogger.app.ui.StrainLead
import com.strengthlogger.app.ui.BoxButton
import com.strengthlogger.app.ui.LineField
import com.strengthlogger.app.ui.SearchPage
import com.strengthlogger.app.ui.Page
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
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

    /** Also clear of the bars that float over the end of the page, like a thumb would scroll it. */
    private fun SemanticsNodeInteraction.inSight(): SemanticsNodeInteraction {
        performScrollTo()
        val under = fetchSemanticsNode().boundsInRoot.bottom - (view.height - 360)
        if (under > 0) ui.onAllNodes(hasScrollToNodeAction()).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.ScrollBy) { it(0f, under) }
        ui.waitForIdle()
        return this
    }

    /** Dialogs and menus live in windows of their own. */
    private fun topWindow(name: String) {
        ui.waitForIdle()
        ui.runOnUiThread { view = WindowInspector.getGlobalWindowViews().last() }
        picture(name)
    }

    /** The page with the small things that lie over it, which are windows of their own. */
    private fun withPopups(name: String) {
        ui.waitForIdle()
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        ui.runOnUiThread {
            val canvas = Canvas(bitmap)
            view.draw(canvas)
            WindowInspector.getGlobalWindowViews().forEach { window ->
                val at = window.layoutParams as? android.view.WindowManager.LayoutParams ?: return@forEach
                if (window === view.rootView) return@forEach
                canvas.save(); canvas.translate(at.x.toFloat(), at.y.toFloat()); window.draw(canvas); canvas.restore()
            }
        }
        File("build/screens/$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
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

    @Test fun barsStayAndPlacesAreKept() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = WorkoutRepository(Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build())
        val names = listOf("Bench Press", "Overhead Press", "Cable Crossover", "Triceps Pushdown", "Lateral Raise", "Push-Up", "Cable Curl")
        runBlocking {
            repo.saveTemplate("t", "Push day", names.flatMap { name -> newExercise(name, emptyList()).map { it.copy(weightLb = 100.0) } })
            repo.start("t")
            repo.activeNow()!!.sets.forEach { repo.complete(it.id, repsLeft = 1) }
            repo.finish()
            repo.start("t")
            repo.startSet(repo.activeNow()!!.sets[0].id)
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val link = WatchLink(FakeSender(), repo, context.getSharedPreferences("s", 0), scope)
        val strava = Strava(context.getSharedPreferences("strava", 0), "id", "secret", "http://localhost")
        val sync = Sync(context, repo, strava, Drive(FakeAuth(), "http://localhost"), FakeAuth(), context.getSharedPreferences("drive", 0), scope) {}
        ui.setContent {
            view = LocalView.current
            StrengthApp(repo, link, Writer(scope), sync)
        }
        fun swipe(up: Boolean, times: Int = 1) = repeat(times) {
            ui.onNode(hasScrollToNodeAction()).performTouchInput { if (up) swipeUp(height * 0.8f, height * 0.4f, 400) else swipeDown(height * 0.4f, height * 0.8f, 400) }
            ui.waitForIdle()
        }
        fun frames(name: String, vararg at: Long, act: () -> Unit) {
            ui.mainClock.autoAdvance = false
            act()
            var now = 0L
            for (ms in at) {
                ui.mainClock.advanceTimeBy(ms - now); now = ms
                val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                ui.runOnUiThread { view.draw(Canvas(bitmap)) }
                File("build/screens/motion_${name}_$ms.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            ui.mainClock.autoAdvance = true
            ui.waitForIdle()
        }
        ui.waitUntilExactlyOneExists(hasText("Finish set"), 5000)
        ui.onNodeWithText("0/21").assertDoesNotExist()
        frames("finish", 60, 150, 600) { ui.onNodeWithText("Finish set").performClick(); ui.waitUntil(5000) { runBlocking { repo.activeNow()!!.sets[0].done } }; Thread.sleep(300) }
        frames("add", 60, 120, 600) { ui.onAllNodesWithText("Add set").onFirst().performClick(); ui.waitUntil(5000) { runBlocking { repo.activeNow()!!.sets.size == 22 } }; Thread.sleep(300) }
        swipe(up = true, times = 2)
        ui.onNodeWithText("1/22").assertIsDisplayed()
        picture("light_20_scrolled")
        // The timer comes along, and coming back finds the same place.
        val stuck = "Cable Crossover"
        val before = ui.onNodeWithText(stuck).fetchSemanticsNode().boundsInRoot
        frames("open", 120, 200, 280, 800) { ui.onNodeWithText(stuck).performClick() }
        ui.waitUntilExactlyOneExists(hasText("estimated one-rep max", substring = true), 5000)
        ui.onNodeWithText("resting", substring = true).assertIsDisplayed()
        picture("light_20b_timer")
        ui.onNodeWithText("resting", substring = true).performClick()
        ui.waitUntilExactlyOneExists(hasText("Start set"), 5000)
        assertEquals(before, ui.onNodeWithText(stuck).fetchSemanticsNode().boundsInRoot)
        ui.onNode(hasScrollToNodeAction()).performTouchInput { swipeUp(height * 0.6f, height * 0.5f, 600) }
        ui.waitForIdle()
        picture("light_20f_stuck")
        swipe(up = false, times = 4)
        ui.onNodeWithText("1/22").assertDoesNotExist()
        frames("minimize", 120, 200, 280, 800) { ui.onNodeWithContentDescription("Minimize workout").performClick() }

        // Changes to a template are asked about before going to the workout.
        ui.onAllNodesWithText("Push day")[1].performClick()
        ui.waitUntilExactlyOneExists(hasText("Edit"), 5000)
        ui.onNodeWithText("Edit").performClick()
        ui.waitUntilExactlyOneExists(hasText("Save"), 5000)
        ui.waitUntilExactlyOneExists(hasText("Bench Press"), 5000)
        ui.onAllNodesWithText("Add set").onFirst().performClick()
        ui.onNodeWithText("resting", substring = true).performClick()
        ui.waitUntilExactlyOneExists(hasText("Discard changes?"), 5000)
        ui.onNodeWithText("Cancel").performClick()
        swipe(up = true)
        ui.onNodeWithText("Save").assertIsDisplayed()
        picture("light_20c_template")
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithText("Discard").performClick()
        ui.waitUntilExactlyOneExists(hasText("Edit"), 5000)
        ui.onNodeWithContentDescription("Back").performClick()

        // The title makes way, and the search stays.
        ui.onNode(hasText("Lifts") and isSelectable()).performClick()
        ui.onNodeWithText("All exercises, or add your own").inSight().performClick()
        ui.waitUntilExactlyOneExists(hasText("Recent"), 5000)
        swipe(up = true, times = 2)
        ui.onNode(hasSetTextAction()).assertIsDisplayed()
        ui.onNode(hasText("Front delts") and isSelectable()).assertIsNotDisplayed()
        picture("light_20d_picker")
        swipe(up = false)
        ui.onNode(hasText("Front delts") and isSelectable()).assertIsDisplayed()
        picture("light_20e_picker")
    }

    @Test fun weekShowsWhatIsOnStravaInLight() = weekWithStrava("light")
    @Config(qualifiers = "+night") @Test fun weekShowsWhatIsOnStravaInDark() = weekWithStrava("dark")

    private fun weekWithStrava(look: String) {
        val noon = LocalDate.now().atTime(12, 0).atZone(ZoneId.systemDefault()).toEpochSecond()
        fun at(daysAgo: Int) = noon - daysAgo * 86_400L
        fun lift(daysAgo: Int, name: String) = PastSession(Session("$name$daysAgo", name, at(daysAgo), at(daysAgo) + 3000),
            List(6) { SessionSet(groupId = if (it < 3) "a" else "b", exercise = if (it < 3) "Bench Press" else "Barbell Row", reps = 8, weightLb = 155.0, repsLeft = 1, completedAt = at(daysAgo) + 300 * it + 60) })
        val stats = Stats(listOf(lift(0, "Upper"), lift(3, "Upper"), lift(9, "Upper")))
        fun did(id: Long, daysAgo: Int, sport: String, name: String, mi: Double, ft: Double, min: Int, kj: Double? = null) =
            Activity(id, sport, name, at(daysAgo) + 7200, min * 60, mi * 1609.344, ft * 0.3048, kj)
        val activities = listOf(
            did(1, 0, "Ride", "Afternoon Ride", 38.2, 2450.0, 151, 1120.0), did(2, 1, "Hike", "Dipsea with a friend and the dog, all the way to the beach", 6.1, 1820.0, 168),
            did(3, 3, "Run", "Run", 3.0, 90.0, 27), did(4, 4, "RockClimbing", "Mission Cliffs", 0.0, 0.0, 95), did(5, 5, "EMountainBikeRide", "", 12.0, 900.0, 80), did(6, 10, "Walk", "Old walk", 2.0, 10.0, 40),
        )
        var asked = 0
        var busy by mutableStateOf(false)
        ui.setContent {
            view = LocalView.current
            StrengthTheme { Surface { WeekScreen(stats, ExerciseLibrary.builtIn, emptyMap(), Navigator(remember { mutableStateListOf() }), activities, busy, null, onRefresh = { asked++; busy = true }) } }
        }
        picture("${look}_21_week")
        ui.onAllNodesWithText("Climb").onFirst().assertIsDisplayed()
        val list = ui.onNode(hasScrollToNodeAction())
        list.performScrollToNode(hasText("E-mountain bike ride"))
        picture("${look}_21b_week")
        list.performScrollToNode(hasText("38.2 mi", substring = true))
        ui.onNodeWithText("38.2 mi  ·  2,450 ft  ·  2h 31m  ·  1,120 kJ").assertExists()
        ui.onNodeWithText("Old walk").assertDoesNotExist()
        ui.onNodeWithText("Afternoon Ride").assertDoesNotExist()
        // Rides count in the time as they do in the strain.
        list.performScrollToNode(hasText("Total, last 7 days"))
        ui.onNodeWithText("10h 21m").assertExists()
        list.performScrollToIndex(0)
        ui.waitForIdle()
        list.performTouchInput { swipeDown(height * 0.2f, height * 0.8f, 400) }
        ui.waitForIdle()
        assertEquals(1, asked)
        picture("${look}_21c_week")
        busy = false
        ui.waitForIdle()
    }

    @Test fun otherSportsInLight() = otherSports("light")
    @Config(qualifiers = "+night") @Test fun otherSportsInDark() = otherSports("dark")

    private fun otherSports(look: String) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = WorkoutRepository(Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build())
        fun noon(daysAgo: Int) = LocalDate.now().minusDays(daysAgo.toLong()).atTime(12, 0).atZone(ZoneId.systemDefault()).toEpochSecond()
        fun lift(daysAgo: Int, name: String, vararg exercises: String) = PastSession(Session("$name$daysAgo", name, noon(daysAgo), noon(daysAgo) + 3000, name),
            exercises.flatMap { e -> List(3) { SessionSet(groupId = e, exercise = e, reps = 8, weightLb = 155.0, repsLeft = 1, completedAt = noon(daysAgo) + 300 * it + 60) } })
        val stats = Stats((1..30 step 3).flatMap { listOf(lift(it + 1, "Upper", "Bench Press", "Barbell Row")) } + lift(5, "Legs", "Leg Press", "Lying Leg Curl"))
        fun ride(id: Long, daysAgo: Int, mi: Double, ft: Double, min: Int, kj: Double? = null, name: String = "Morning Ride") = Activity(id, "Ride", name, noon(daysAgo) - 14_400, min * 60, mi * 1609.344, ft * 0.3048, kj)
        val strava = listOf(ride(1, 1, 38.2, 3150.0, 171, 1420.0), ride(2, 2, 3.1, 60.0, 16), ride(3, 4, 14.0, 900.0, 62, 560.0)) + (8L..30L step 4).map { ride(it, it.toInt(), 22.0, 1200.0, 95, 760.0) }
        runBlocking {
            repo.setSportGoal(Kind.Ride, usualGoal(Kind.Ride)); repo.setSportGoal(Kind.Climb, usualGoal(Kind.Climb))
            repo.saveTemplate("Upper", "Upper", newExercise("Bench Press", emptyList()) + newExercise("Barbell Row", emptyList()))
            repo.saveTemplate("Legs", "Functional Legs", newExercise("Leg Press", emptyList()) + newExercise("Lying Leg Curl", emptyList()))
            repo.saveTemplate("Arms", "Arms", newExercise("Barbell Curl", emptyList()) + newExercise("Triceps Pushdown", emptyList()) + newExercise("Lateral Raise", emptyList()))
            repo.saveTemplate("B", "Bouldering", newExercise("Bouldering", emptyList()))
        }
        val writer = Writer(CoroutineScope(Dispatchers.Default))
        val aims = mapOf("Chest" to com.strengthlogger.app.data.Goal.Size, "Lats" to com.strengthlogger.app.data.Goal.Maintain, "Quads" to com.strengthlogger.app.data.Goal.Size, "Triceps" to com.strengthlogger.app.data.Goal.Maintain)
        var shown by mutableStateOf("today")
        var gone = 0L..0L
        var extra by mutableStateOf(emptyList<Activity>())
        var new by mutableStateOf(false)
        var stuck by mutableStateOf(false)
        var asked = 0
        val stack = androidx.compose.runtime.mutableStateListOf<String>()
        val nav = Navigator(stack)
        ui.setContent {
            view = LocalView.current
            val sports by repo.sports.collectAsState(Sports())
            val templates by repo.templates.collectAsState(emptyList())
            val all = (extra + strava.filter { it.id !in gone }).withOwn(sports)
            StrengthTheme { Surface { key(shown) { when (shown) {
                "today" -> TodayScreen(templates, stats, ExerciseLibrary.builtIn, emptyMap(), false, {}, nav, all, sports, onRefresh = { asked++ }, backupStuck = stuck)
                "week" -> WeekScreen(stats, ExerciseLibrary.builtIn, aims, nav, all, sports = sports, onCommute = { ride, commute -> writer { repo.setCommute(ride.id, commute) } })
                "sport" -> SportScreen(Kind.Ride, sports, nav, { writer { repo.setSportGoal(Kind.Ride, it) } }) { writer { repo.setFtp(it) } }
                "consistency" -> ConsistencyScreen(stats, ExerciseLibrary.builtIn, aims, sports, all + listOf(34, 41, 48, 60).map { ride(100L + it, it, 18.0, 700.0, 80) }, nav)
                "newconsistency" -> ConsistencyScreen(Stats(stats.sessions.take(1)), ExerciseLibrary.builtIn, aims, sports, all, nav)
                "loadweek" -> LoadScreen(stats, all, ExerciseLibrary.builtIn, sports, nav, lead = StrainLead.Week)
                "loadpast" -> LoadScreen(stats, all, ExerciseLibrary.builtIn, sports, nav, lead = StrainLead.Week, past = LocalDate.now().minusDays(7))
                "loadhigh" -> LoadScreen(stats, all, ExerciseLibrary.builtIn, sports, nav, lead = StrainLead.Recent)
                "load" -> LoadScreen(if (new) Stats(stats.sessions.take(1)) else stats, all, ExerciseLibrary.builtIn, sports, nav)
                "goals" -> GoalsScreen(stats, ExerciseLibrary.builtIn, emptyMap(), sports, nav)
                "logged" -> LoggedScreen(sports.cardio.firstOrNull()?.id ?: "", sports, SleepLog(), nav) { writer { repo.deleteCardio(it.id) } }
                "log" -> LogCardioScreen(null, sports, true, nav) { writer { repo.addCardio(it) } }
            } } } }
        }
        ui.waitUntilAtLeastOneExists(hasText("Arms"), 5000)
        ui.waitForIdle()
        picture("${look}_30_today")
        ui.onNodeWithText("Log a ride, hike, run or yoga").performClick()
        assertEquals("cardio/", stack.last())
        ui.onNodeWithText("Your workouts aren't being backed up").assertDoesNotExist()
        stuck = true
        ui.onNodeWithText("Your workouts aren't being backed up").performClick()
        assertEquals("connections/", stack.last())
        picture("${look}_30b_stuck")
        stuck = false
        // Two alternatives are enough, so what is tired is only there without better ones.
        ui.onNodeWithText("Functional Legs").assertDoesNotExist()
        for (one in listOf("Easy ride or yoga", "Upper")) ui.onNodeWithText(one).assertExists()
        val better = runBlocking { listOf("Upper", "B").map { id -> repo.template(id)!!.also { repo.deleteTemplate(id) } } }
        ui.waitUntilAtLeastOneExists(hasText("Functional Legs"), 5000)
        ui.onAllNodesWithText("Your legs might be tired from yesterday's ride", substring = true).onFirst().assertExists()
        runBlocking { better.forEach { repo.saveTemplate(it.template.id, it.template.name, it.sets) } }

        shown = "week"
        ui.onNodeWithText("Lifting").assertExists()
        // A commute has no mark, until it isn't one.
        val commuted = LocalDate.now().minusDays(2).dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault())
        ui.onNodeWithContentDescription("$commuted: Lift").assertExists()
        picture("${look}_31_week")
        // The days lead to what was done on them.
        ui.onNodeWithContentDescription("$commuted: Lift").performClick()
        ui.waitForIdle()
        org.junit.Assert.assertTrue("up under the title", ui.onNodeWithText("Activities").fetchSemanticsNode().boundsInRoot.top < view.height / 4)
        picture("${look}_31a_week")
        val list = ui.onNode(hasScrollToNodeAction())
        list.performScrollToNode(hasText("Commute"))
        picture("${look}_31b_week")
        ui.onNode(hasText("View on Strava")).assertDoesNotExist()
        ui.onNode(hasContentDescription("Options for", substring = true) and hasAnyAncestor(hasText("Commute"))).performClick()
        ui.onNodeWithText("View on Strava").assertExists()
        picture("${look}_31j_menu")
        ui.onNodeWithText("Not a commute").performClick()
        ui.waitUntilDoesNotExist(hasText("Commute"), 5000)
        assertEquals(mapOf(2L to false), runBlocking { repo.sports.first().commutes })
        list.performScrollToIndex(0)
        ui.onNodeWithContentDescription("$commuted: Lift, Ride").assertExists()

        list.performScrollToNode(hasText("Total, last 7 days"))
        ui.onNode(hasText("Strain") and isSelectable()).inSight().performClick()
        ui.waitUntilExactlyOneExists(hasText("Strain by sport"), 5000)
        picture("${look}_31c_week")
        // Scrolling over the chart picks nothing, also if it isn't quite straight.
        val chart = ui.onNodeWithContentDescription("Strain by week", substring = true)
        val showWeek = hasText("Show ", substring = true) and !hasText("Show more")
        fun scroll(up: Float) = chart.performTouchInput { down(Offset(width * 0.7f, height * 0.5f)); repeat(10) { moveBy(Offset(1f, up * 12f)) }; up() }
        scroll(-1f); scroll(1f)
        ui.waitForIdle()
        ui.onNode(showWeek).assertDoesNotExist()
        // A tap reads a week there, and the page stays with its own.
        chart.performTouchInput { click(Offset(width * 0.87f, height * 0.5f)) }
        ui.waitUntilExactlyOneExists(showWeek, 5000)
        ui.onNodeWithText("Total, last 7 days").assertDoesNotExist()
        picture("${look}_31d_week")
        ui.onNode(showWeek).inSight().performClick()
        ui.waitUntilDoesNotExist(hasText("Last 7 days"), 5000)
        ui.waitForIdle()
        ui.onNodeWithText("7-day strain").assertDoesNotExist()
        ui.onAllNodesWithText("Strain").onFirst().performClick()
        assertEquals("load/Week/${LocalDate.now().minusDays(7)}", stack.last())
        picture("${look}_31e_week")
        ui.onNodeWithContentDescription("Week after").performClick()
        ui.waitUntilExactlyOneExists(hasText("Last 7 days"), 5000)
        ui.onNodeWithContentDescription("Week after").assertIsNotEnabled()
        ui.onNodeWithContentDescription("Week before").assertIsEnabled()

        list.performScrollToNode(hasText("Total, last 7 days"))
        ui.onNodeWithText("Consistency").inSight().performClick()
        assertEquals("consistency/", stack.last())
        shown = "consistency"
        ui.onNodeWithText("Share of each sport goal").assertExists()
        ui.onNodeWithText("so far", substring = true).assertDoesNotExist()
        ui.onNodeWithText("Time a week, and in the 4 weeks before").assertExists()
        picture("${look}_31f_consistency")
        ui.onNodeWithText("12 weeks").performClick()
        ui.waitUntilExactlyOneExists(hasText("4 weeks so far, all 12 from", substring = true), 5000)
        picture("${look}_31g_consistency")
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Time a week"))
        picture("${look}_31h_consistency")
        shown = "newconsistency"
        ui.waitUntilExactlyOneExists(hasText("Muscle goals show from", substring = true), 5000)
        picture("${look}_31i_consistency")

        shown = "load"; picture("${look}_32_load")
        ui.onNodeWithText("Usually", substring = true).assertExists()
        ui.onNodeWithText("today").assertExists()
        val yesterday = ui.onNodeWithContentDescription(LocalDate.now().minusDays(1).format(java.time.format.DateTimeFormatter.ofPattern("EEE d")), substring = true)
        yesterday.performClick()
        picture("${look}_32d_load_day")
        yesterday.performClick()
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasContentDescription("7-day average strain", substring = true))
        ui.onNodeWithText("4 weeks").assertExists()
        ui.onNodeWithContentDescription("7-day average strain", substring = true).performTouchInput { click(Offset(width * 0.6f, height * 0.5f)) }
        ui.onNodeWithText("·  average", substring = true).assertExists()
        picture("${look}_32b_load")
        new = true  // three workouts, after months of rides
        ui.waitUntilExactlyOneExists(hasText("Compares from", substring = true), 5000)
        picture("${look}_32c_load")
        shown = "loadweek"; picture("${look}_32e_load_week")
        ui.onNodeWithText("a day over", substring = true).assertExists()
        shown = "loadpast"; picture("${look}_32f_load_past")
        ui.onNodeWithText("Today").assertDoesNotExist()
        shown = "loadhigh"; picture("${look}_32g_load_high")

        shown = "today"
        ui.waitForIdle()
        ui.onNode(hasScrollToNodeAction()).performTouchInput { swipeDown(height * 0.2f, height * 0.8f, 400) }
        ui.waitForIdle()
        assertEquals(1, asked)
        shown = "goals"; picture("${look}_33_goals")
        ui.onNodeWithText("4 hours, every 4 days").performClick()
        assertEquals("sport/Ride", stack.last())
        shown = "sport"
        ui.onNodeWithContentDescription("Hours in 7 days, more").performClick()
        ui.waitUntilExactlyOneExists(hasText("4.5"), 5000)
        ui.onNodeWithContentDescription("Most days between, less").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("265")
        ui.onNodeWithText("Save").performClick()
        ui.waitForIdle()
        picture("${look}_34_sport")
        ui.waitUntil(5000) { runBlocking { repo.sports.first().let { it.ftp == 265 && it.goals[Kind.Ride] == SportGoal(Kind.Ride, 4.5, 3) } } }

        shown = "log"
        ui.waitForIdle()
        ui.onNodeWithText("Save").assertDoesNotExist()
        ui.onNode(hasSetTextAction()).performTextInput("45")
        ui.onNodeWithText("Hard").performClick()
        picture("${look}_35_log")
        ui.onNodeWithText("Save").performClick()
        ui.waitUntil(5000) { runBlocking { repo.sports.first().cardio.isNotEmpty() } }
        runBlocking { repo.sports.first().cardio.single() }.let { assertEquals(listOf(Kind.Ride, true, 45, Effort.Hard, true), listOf(it.kind, it.indoor, it.minutes, it.effort, it.toStrava)) }
        shown = "today"
        picture("${look}_36_after")
        shown = "week"
        ui.waitForIdle()
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Indoor ride"))
        ui.onNode(hasScrollToNodeAction()).performTouchInput { swipeUp(height * 0.6f, height * 0.3f, 600) }
        ui.waitForIdle()
        picture("${look}_36b_week")
        ui.onNodeWithText("Indoor ride").performClick()
        assertEquals("logged/" + runBlocking { repo.sports.first().cardio.single().id }, stack.last())
        shown = "logged"; picture("${look}_36c_logged")
        for (one in listOf("45m", "43", "Hard", "Waiting to go to Strava")) ui.onNodeWithText(one).assertExists()
        ui.onNodeWithContentDescription("Options for Indoor ride").performClick()
        ui.onNodeWithText("View on Strava").assertDoesNotExist()
        ui.onNodeWithText("Delete").performClick()
        ui.onNodeWithText("This can't be undone.").assertExists()
        ui.onNodeWithText("Delete").performClick()
        ui.waitUntil(5000) { runBlocking { repo.sports.first().cardio.isEmpty() } }

        // Without yesterday's ride, the one before that was too long ago.
        gone = 1L..2L
        shown = "week"; ui.waitForIdle(); shown = "today"
        ui.waitUntilAtLeastOneExists(hasText("4 days ago", substring = true), 5000)
        picture("${look}_37_due")

        // What was done today is above what is next, but not a commute.
        gone = 0L..0L
        extra = listOf(
            Activity(90, "Hike", "Dipsea", noon(0), 168 * 60, 6.1 * 1609.344, 555.0), Activity(91, "Run", "Morning Run", noon(0) - 9000, 27 * 60, 3.0 * 1609.344, 20.0),
            Activity(92, "Ride", "Morning Ride", noon(0) - 12_000, 16 * 60, 3.1 * 1609.344, 18.0),
        )
        ui.waitUntilExactlyOneExists(hasText("6.1 mi  ·  2h 48m"), 5000)
        ui.onNodeWithText(LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("EEEE, MMMM d"))).assertExists()
        ui.onNodeWithText("3.0 mi  ·  27m").assertExists()
        ui.onNodeWithText("Next").assertExists()
        ui.onNodeWithText("3.1 mi", substring = true).assertDoesNotExist()
        picture("${look}_38_done")
    }

    @Test fun climbsCanBePlanned() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = WorkoutRepository(Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val link = WatchLink(FakeSender(), repo, context.getSharedPreferences("s", 0), scope)
        val strava = Strava(context.getSharedPreferences("strava", 0), "id", "secret", "http://localhost")
        val sync = Sync(context, repo, strava, Drive(FakeAuth(), "http://localhost"), FakeAuth(), context.getSharedPreferences("drive", 0), scope) {}
        ui.setContent {
            view = LocalView.current
            StrengthApp(repo, link, Writer(scope), sync)
        }
        runBlocking { repo.saveTemplate("t", "Gym", newExercise("Bouldering", emptyList())) }
        ui.waitUntilExactlyOneExists(hasText("Gym"), 5000)
        ui.onNodeWithText("Gym").performClick()
        ui.waitUntilExactlyOneExists(hasText("1 exercise, 1 climb", substring = true), 5000)
        ui.onNodeWithText("Edit").performClick()
        ui.waitUntilExactlyOneExists(hasText("Add climb"), 5000)
        ui.onNodeWithText("Add climb").performClick()
        ui.onNodeWithContentDescription("Bouldering climb 2, harder").performClick()
        ui.onNodeWithText("Add climb").performClick()
        ui.onNodeWithContentDescription("Bouldering climb 3, harder").performClick()
        ui.waitForIdle()
        picture("light_25_template")
        ui.onNodeWithText("Save").performClick()
        ui.waitForIdle()
        runBlocking {
            assertEquals(listOf("V2", "V3", "V4"), repo.templatesNow().single().sets.map { it.grade })
        }
        ui.waitUntilExactlyOneExists(hasText("V2, V3, V4"), 5000)
        picture("light_26_workout")
        ui.onNodeWithContentDescription("Back").performClick()
        ui.waitForIdle()
        ui.onNodeWithText("Edit").assertDoesNotExist()

        // A suggested one can be changed, and done without saving it. The only goal there is decides what is in it.
        runBlocking { repo.setGoal("Chest", com.strengthlogger.app.data.Goal.Size) }
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Suggest a workout"))
        ui.onNodeWithText("Suggest a workout").inSight().performClick()
        ui.waitUntilExactlyOneExists(hasText("Bench Press"), 5000)
        ui.onNodeWithText("Chest").assertExists()
        ui.waitForIdle()
        picture("light_28_suggested")
        ui.onNodeWithText("Start").performClick()
        ui.waitUntil(5000) { runBlocking { repo.activeNow() != null } }
        runBlocking {
            assertEquals(listOf("Chest", null), repo.activeNow()!!.session.let { listOf(it.name, it.templateId) })
            assertEquals(4, repo.activeNow()!!.sets.count { it.exercise == "Bench Press" })
            assertEquals(1, repo.templatesNow().size)
        }
        ui.waitUntilExactlyOneExists(hasContentDescription("Minimize workout"), 5000)
        ui.onNodeWithContentDescription("Minimize workout").performClick()
        ui.waitUntilExactlyOneExists(hasText("Today") and isSelectable(), 5000)
        runBlocking { repo.discard(); repo.setGoal("Chest", null) }
        ui.waitForIdle()

        // A new one lands on its page too, ready to start or delete.
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("All templates", substring = true))
        ui.onNodeWithText("All templates", substring = true).inSight().performClick()
        ui.waitUntilExactlyOneExists(hasText("New template"), 5000)
        ui.waitForIdle()
        picture("light_29_templates")
        ui.onNodeWithText("New template").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("Short")
        ui.onNodeWithText("Add exercise").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("leg press")
        ui.waitUntilExactlyOneExists(hasText("Leg Press"), 5000)
        ui.onNodeWithText("Leg Press").performClick()
        ui.onNodeWithText("Save").performClick()
        ui.waitUntilExactlyOneExists(hasText("3 sets of 10 reps"), 5000)
        ui.onNodeWithContentDescription("Options for Short").performClick()
        ui.onNodeWithText("Delete").performClick()
        ui.onAllNodesWithText("Delete").onLast().performClick()
        ui.waitUntil(5000) { runBlocking { repo.templatesNow().size == 1 } }
        ui.waitForIdle()
        ui.onNodeWithText("Short").assertDoesNotExist()

        ui.onNode(hasScrollToNodeAction()).performScrollToIndex(0)
        ui.onNodeWithText("Gym").performClick()
        ui.onAllNodesWithText("Start").onLast().performClick()
        ui.waitUntil(5000) { runBlocking { repo.activeNow()?.session?.templateId == "t" } }
        // Meanwhile there is nothing to start, only the way back to it.
        ui.waitUntilExactlyOneExists(hasContentDescription("Minimize workout"), 5000)
        ui.onNodeWithContentDescription("Minimize workout").performClick()
        ui.waitUntilDoesNotExist(hasContentDescription("Minimize workout"), 5000)
        ui.onAllNodesWithText("Gym").onFirst().performClick()
        ui.waitUntilExactlyOneExists(hasText("Edit"), 5000)
        ui.waitForIdle()
        ui.onNodeWithText("Start").assertDoesNotExist()
        picture("light_27_meanwhile")
    }

    @Test fun climbingInLight() = climbing("light")
    @Config(qualifiers = "+night") @Test fun climbingInDark() = climbing("dark")

    private fun climbing(look: String) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var at = System.currentTimeMillis() / 1000 - 40 * 86_400
        val repo = WorkoutRepository(Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()) { at }
        suspend fun session(grades: List<String>, last: Boolean = false) {
            repo.start(null)
            repo.edit { newExercise("Bouldering", emptyList()) }
            grades.forEachIndexed { i, text ->
                val set = repo.activeNow()!!.sets.last()
                val (grade, how) = text.split(' ').let { it[0] to it.getOrNull(1) }
                repo.edit { it.withGrade(set.id, grade).let { sets -> if (how == "e") sets.withEffort(set.id, Effort.Easy) else sets.withEffort(set.id, Effort.Hard).withFar(set.id, how?.toInt()) } }
                repo.startSet(set.id, at + 10); at += 50 + 10 * i; repo.complete(set.id, at); at += 150
            }
            if (!last) repo.finish()
        }
        runBlocking {
            session(listOf("V1 e", "V2", "V3", "V3")); at += 14 * 86_400
            session(listOf("V2 e", "V3", "V4", "V4 75", "V3")); at += 14 * 86_400
            session(listOf("V2 e", "V4", "V5 50", "V5", "V3"))
            at = System.currentTimeMillis() / 1000 - 1200
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val link = WatchLink(FakeSender(), repo, context.getSharedPreferences("s", 0), scope)
        val strava = Strava(context.getSharedPreferences("strava", 0), "id", "secret", "http://localhost")
        val sync = Sync(context, repo, strava, Drive(FakeAuth(), "http://localhost"), FakeAuth(), context.getSharedPreferences("drive", 0), scope) {}
        ui.setContent {
            view = LocalView.current
            StrengthApp(repo, link, Writer(scope), sync)
        }
        ui.waitUntilExactlyOneExists(hasText("No templates yet"), 5000)
        val list = { ui.onNode(hasScrollToNodeAction()) }
        list().performScrollToNode(hasText("New template, or start from scratch"))
        ui.onNodeWithText("New template, or start from scratch").inSight().performClick()
        ui.waitUntilExactlyOneExists(hasText("Start an empty workout"), 5000)
        ui.onNodeWithText("Start an empty workout").performClick()
        ui.waitUntilExactlyOneExists(hasText("Add climb"), 5000)
        picture("${look}_22_empty")
        ui.onNodeWithText("Add climb").performClick()
        // It carries on from last time: bouldering, at the middle grade.
        ui.waitUntilExactlyOneExists(hasText("V4"), 5000)
        picture("${look}_22b_climb")
        ui.onNodeWithContentDescription("Bouldering climb 1, harder").performClick()
        ui.waitUntilExactlyOneExists(hasText("V5"), 5000)
        ui.onNodeWithText("Sent").assertIsSelected(); ui.onNodeWithText("Hard").assertIsSelected()
        ui.onNodeWithText("75%").performClick()
        ui.waitUntilExactlyOneExists(hasText("75%") and isSelected(), 5000)
        picture("${look}_22c_fell")
        ui.onNodeWithContentDescription("Bouldering climb 1 not done").performClick()
        ui.waitUntilExactlyOneExists(hasText("hard to 75%"), 5000)
        ui.waitUntilExactlyOneExists(hasContentDescription("Bouldering climb 2 not done"), 5000)
        ui.onNodeWithText("Easy").performClick()
        ui.onNodeWithContentDescription("Bouldering climb 2 not done").performClick()
        ui.waitUntilExactlyOneExists(hasContentDescription("Bouldering climb 3 not done"), 5000)
        picture("${look}_22d_going")
        runBlocking {
            assertEquals(listOf(Effort.Hard to 75, Effort.Easy to null, null to null), repo.activeNow()!!.sets.map { it.climbEffort to it.climbProgressPct })
            repo.edit { it + newExercise("Pull-Up", emptyList()) }
        }
        ui.waitForIdle()
        picture("${look}_22e_both")
        ui.onNodeWithContentDescription("Minimize workout").performClick()
        ui.waitUntilExactlyOneExists(hasText("Lifts"), 5000)
        ui.onNodeWithText("Lifts").performClick()
        ui.waitUntilExactlyOneExists(hasText("Bouldering"), 5000)
        picture("${look}_23_lifts")
        ui.onNodeWithText("Bouldering").performClick()
        ui.waitUntilExactlyOneExists(hasText("highest send in 90 days"), 5000)
        picture("${look}_23b_bouldering")
        ui.onNodeWithContentDescription("Back").performClick()
        runBlocking { repo.finish() }
        ui.waitUntilExactlyOneExists(hasText("Week"), 5000)
        ui.onNodeWithText("Week").performClick()
        ui.waitUntilExactlyOneExists(hasText("Last 7 days"), 5000)
        picture("${look}_24_week")
        list().performScrollToNode(hasText("2 climbs, top V5", substring = true))
        picture("${look}_24_week")
        ui.onAllNodesWithText("climbs, top", substring = true)[0].performClick()
        ui.waitForIdle()
        picture("${look}_24b_past")
        ui.onNodeWithContentDescription("Workout options").performClick()
        ui.onNodeWithText("Save as template").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("Boulders ")
        ui.onNodeWithText("Save").performClick()
        ui.waitUntilExactlyOneExists(hasText("Saved as Boulders."), 5000)
        ui.waitUntil(5000) { runBlocking { repo.templates.first().any { it.template.name == "Boulders" } } }
    }

    /** Pictures of the title partway to the bar, and that it never stays there. */
    @Test fun titleMovesIntoTheBar() {
        var page by mutableStateOf(0)
        ui.setContent {
            view = LocalView.current
            StrengthTheme {
                val rows: LazyListScope.() -> Unit = { items(40) { Text("Row $it", Modifier.padding(20.dp)) } }
                Surface {
                    key(page) {
                        when (page) {
                            0 -> Page("Bench Press", {}, content = rows)
                            1 -> Page("Week", content = rows)
                            2 -> Page("Single-arm Cable Lateral Raise", {}, note = "2/8", action = { BoxButton("Finish") {} }, content = rows)
                            3 -> SearchPage("Lifts", search = { LineField("", {}, "Search", Modifier.padding(horizontal = 20.dp)) }, content = rows)
                            4 -> Page("Push day", {}, large = { LineField("Push day", {}, "Name", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), MaterialTheme.typography.headlineLarge, moving = it) }, content = rows)
                            else -> Page("Today", moves = false, large = { Text("12 days", Modifier.padding(20.dp), style = MaterialTheme.typography.displayLarge) }, content = rows)
                        }
                    }
                }
            }
        }
        for (n in 0..5) {
            page = n
            ui.waitForIdle()
            val list = ui.onNode(hasScrollToNodeAction())
            val step = with(ui.density) { (if (n == 1 || n == 3) 9.dp else 18.dp).toPx() }
            val top = ui.onNodeWithText("Row 0").fetchSemanticsNode().positionInRoot
            val slop = with(ui.density) { 18.dp.toPx() }
            list.performTouchInput { down(center); moveBy(Offset(0f, -slop - 1)) }
            for (i in 0..4) {
                if (i > 0) list.performTouchInput { moveBy(Offset(0f, -step), 100) }
                ui.waitForIdle()
                picture("title_${n}_$i")
            }
            // Back to a third of the way, then let go: it goes back down.
            list.performTouchInput { moveBy(Offset(0f, step * 2.8f), 200); advanceEventTime(500); up() }
            ui.waitForIdle()
            picture("title_${n}_5")
            if (n < 3) assertEquals(top, ui.onNodeWithText("Row 0").fetchSemanticsNode().positionInRoot)
        }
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

        // With one template, that is what to do. Its page has what is in it and what is different this time, which can go into the plan.
        ui.waitUntilExactlyOneExists(hasText("2 exercises, 5 sets"), 5000)
        picture("${look}_1a_home")
        ui.onNodeWithText("Push day").performClick()
        ui.waitUntilExactlyOneExists(hasText("Ready for 160 lb × 8"), 5000)
        ui.onNodeWithText("3 sets of 155 × 8").assertExists()
        ui.onNodeWithText("No progress in 5 weeks").assertExists()
        ui.waitForIdle()
        picture("${look}_1b_workout")
        ui.onNodeWithText("Use it").performClick()
        ui.waitUntilExactlyOneExists(hasText("160 × 8, 2 sets of 155 × 8"), 5000)
        ui.onNodeWithText("Use it").assertDoesNotExist()
        ui.onNodeWithContentDescription("Back").performClick()
        runBlocking {
            val top = repo.template("push")!!.sets.first()
            assertEquals(160.0, top.weightLb, 0.0)
            repo.setTemplateNumbers(top.id, 155.0, 8)
            repo.saveTemplate("pull", "Pull day", exercise("Deadlift", 275.0, 5, 5) + exercise("Lat Pulldown", 130.0, 12, 12, 12))
        }
        ui.waitUntilExactlyOneExists(hasText("Pull day"), 5000)
        ui.waitUntilExactlyOneExists(hasText("Push day"), 5000)
        ui.onNodeWithText("Targets muscles", substring = true).assertExists()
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
        ui.onNodeWithText("No progress in", substring = true).performClick()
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
        fun rate(set: Int, picked: String, kept: Int?) {
            ui.onNodeWithContentDescription("Bench Press set $set reps left").performClick()
            if (picked == "2") withPopups("${look}_2g_left")
            if (kept == null) withPopups("${look}_2h_left")
            ui.onNodeWithContentDescription("$picked left").performClick()
            ui.waitUntil(5000) { runBlocking { repo.activeNow()!!.sets[set - 1].repsLeft == kept } }
        }
        rate(1, "3+", com.strengthlogger.app.data.MORE_REPS_LEFT)
        ui.waitUntilExactlyOneExists(hasText("3+"), 5000)
        rate(1, "3+", null)  // the same one again takes it back
        rate(1, "2", 2)
        // Plus and minus next to the number, which save at once, and what is typed still replaces it.
        fun kept(set: Int) = runBlocking { repo.activeNow()!!.sets[set - 1].let { it.weightLb to it.reps } }
        ui.onNodeWithContentDescription("Bench Press set 2 weight, more").assertDoesNotExist()
        ui.onNodeWithContentDescription("Bench Press set 2 weight").performClick()
        withPopups("${look}_2f_steppers")
        ui.onAllNodesWithText("Last time").onFirst().performTouchInput { click() }  // nothing to tap there
        ui.onNodeWithContentDescription("Bench Press set 2 weight, more").assertDoesNotExist()
        ui.onNodeWithContentDescription("Bench Press set 2 weight").performClick()
        repeat(2) { ui.onNodeWithContentDescription("Bench Press set 2 weight, more").performClick() }
        ui.waitUntil(5000) { kept(2) == 165.0 to 8 }
        repeat(2) { ui.onNodeWithContentDescription("Bench Press set 2 weight, less").performClick() }
        ui.waitUntil(5000) { kept(2) == 155.0 to 8 }
        ui.onNodeWithContentDescription("Bench Press set 2 reps").performClick()
        ui.onNodeWithContentDescription("Bench Press set 2 weight, more").assertDoesNotExist()
        ui.onNodeWithContentDescription("Bench Press set 2 reps, more").performClick()
        ui.waitUntil(5000) { kept(2) == 155.0 to 9 }
        ui.onNodeWithContentDescription("Bench Press set 2 reps").performTextInput("8")
        ui.onNodeWithContentDescription("Bench Press set 2 weight").performClick()
        ui.waitUntil(5000) { kept(2) == 155.0 to 8 }
        ui.onNodeWithContentDescription("Bench Press set 2 weight").performImeAction()
        ui.onNodeWithContentDescription("Bench Press set 2 reps").performImeAction()
        ui.mainClock.advanceTimeBy(2000)
        ui.onNodeWithText("165 × 8", substring = true).assertExists()
        picture("${look}_2_session")

        // Rep maxes from the exercise page go into the next set.
        ui.onNodeWithText("Bench Press").performClick()
        ui.waitUntilExactlyOneExists(hasText("lb, estimated one-rep max"), 5000)
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Tap one to use", substring = true))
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
                }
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
            ui.waitUntilExactlyOneExists(hasText("Cooldown"), 5000)
            ui.mainClock.advanceTimeBy(3000)
            picture("${look}_2e_cooldown")
            repo.edit { before }
            ui.waitUntil(5000) { ui.onAllNodesWithText("−0:", substring = true).fetchSemanticsNodes().isNotEmpty() }
        }
        val screen = view
        ui.onNodeWithContentDescription("Options for Overhead Press set 2").performClick()
        topWindow("${look}_9_menu")
        view = screen
        ui.onNodeWithText("Do next").performClick()
        ui.waitUntil(5000) { runBlocking { repo.activeNow()!!.sets.first().exercise == "Overhead Press" } }
        fun top(of: String) = ui.onNodeWithContentDescription("Options for $of").fetchSemanticsNode().boundsInRoot.top
        ui.waitUntil(5000) { ui.mainClock.advanceTimeBy(100); top("Overhead Press") < top("Bench Press") }
        ui.mainClock.advanceTimeBy(3000)
        picture("${look}_9b_next")
        ui.onNodeWithContentDescription("Options for Overhead Press").performClick()
        ui.onNodeWithText("Do next").assertDoesNotExist()
        ui.onNodeWithText("Move down").performClick()
        ui.waitUntil(5000) { runBlocking { repo.activeNow()!!.sets.first().exercise == "Bench Press" } }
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
        ui.onNodeWithText("Close").performClick()

        ui.onNodeWithText("Week").performClick()
        ui.waitForIdle()
        picture("${look}_5_history")
        ui.onNodeWithText("Body weight").assertDoesNotExist()
        ui.onNodeWithText("Show more").inSight().performClick()
        ui.waitUntilExactlyOneExists(hasText("Set goals"), 5000)
        ui.onNodeWithText("Set goals").inSight().performClick()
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
        ui.onNodeWithText("Show less").inSight().performClick()
        runBlocking { repo.setGoal("Quads", com.strengthlogger.app.data.Goal.Both); repo.setGoal("Triceps", com.strengthlogger.app.data.Goal.Size) }
        ui.waitUntilAtLeastOneExists(hasText("Quads"), 5000)
        ui.onNodeWithText("Quads").assertExists()  // nothing for it yet, so it leads
        ui.onNode(hasScrollToNodeAction()).performScrollToIndex(0)
        picture("${look}_5d_history")
        ui.onNodeWithText("Show more").inSight().performClick()
        ui.waitUntilExactlyOneExists(hasText("Show less"), 5000)
        picture("${look}_5c_history")
        // What was above comes down, and the button stays where it was pressed.
        ui.onNodeWithText("Show less").performScrollTo()
        val pressed = ui.onNodeWithText("Show less").getUnclippedBoundsInRoot().top
        ui.onNodeWithText("Show less").performClick()
        ui.waitUntilExactlyOneExists(hasText("Show more"), 5000)
        val folded = ui.onNodeWithText("Show more").getUnclippedBoundsInRoot().top
        // Unless the page is at its top already, with nothing above to come down.
        if (ui.onAllNodesWithText("Last 7 days").fetchSemanticsNodes().isEmpty()) assertEquals(pressed.value, folded.value, 1f)
        else org.junit.Assert.assertTrue("$folded", folded <= pressed)
        picture("${look}_5g_folded")
        // Another tab and back: at the top again.
        ui.onNodeWithText("Lifts").performClick()
        ui.waitForIdle()
        ui.onNodeWithText("Body weight").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("182.5")
        ui.onNodeWithText("Save").performClick()
        ui.waitUntilExactlyOneExists(hasText("182.5 lb"), 5000)
        picture("${look}_14_bodyweight")
        ui.onNodeWithContentDescription("Back").performClick()
        ui.waitUntilExactlyOneExists(hasText("182.5 lb, today"), 5000)
        ui.onNodeWithText("Week").performClick()
        ui.waitForIdle()
        ui.onNodeWithText("Last 7 days").assertIsDisplayed()
        ui.onNode(hasText("Strain") and isSelectable()).assertIsSelected()
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Total, last 7 days"))
        ui.onNode(hasText("Time") and isSelectable()).inSight().performClick()
        ui.onNodeWithContentDescription("Time by week", substring = true).performScrollTo().performTouchInput { click(Offset(width * 0.75f, height * 0.5f)) }
        ui.waitForIdle()
        picture("${look}_5b_history")
        ui.onNodeWithText("Time by sport").assertExists()
        ui.onNode(hasText("Volume") and isSelectable()).performClick()
        ui.waitUntilExactlyOneExists(hasText("Volume by muscle"), 5000)
        picture("${look}_5e_history")
        // A muscle opens with the same figure and week, and going back changes neither.
        ui.onAllNodesWithText("Chest").onLast().inSight().performClick()
        ui.waitUntilExactlyOneExists(hasText("volume, ", substring = true), 5000)
        ui.onNodeWithText("Goal for 7 days").assertDoesNotExist()
        picture("${look}_12b_muscle")
        ui.onNodeWithContentDescription("Back").performClick()
        ui.waitUntilExactlyOneExists(hasText("Volume by muscle"), 5000)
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
        ui.onNode(hasText("Week") and isSelectable()).performClick()
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Connections"))
        ui.onNodeWithText("Connections").inSight()
        picture("${look}_9z_week_end")
        ui.onNodeWithText("Connections").performClick()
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
        ui.onNode(hasText("Today") and isSelectable()).performClick()
        ui.onAllNodesWithText("Start").onLast().inSight().performClick()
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
