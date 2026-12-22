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
import com.strengthlogger.app.sync.Drive
import com.strengthlogger.app.sync.Strava
import com.strengthlogger.app.sync.Sync
import com.strengthlogger.app.ui.*
import com.strengthlogger.app.watch.WatchLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/** Sleep and yoga, on the screens they are on. Pictures go to app/build/screens. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
@OptIn(ExperimentalTestApi::class)
class SleepScreenTest {
    @get:Rule val ui = createComposeRule()
    private lateinit var view: View

    private fun picture(name: String) {
        ui.waitForIdle()
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        ui.runOnUiThread { view.draw(Canvas(bitmap)) }
        File("build/screens/$name.png").apply { parentFile!!.mkdirs() }.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private var now = System.currentTimeMillis() / 1000
    private fun repo() = WorkoutRepository(Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java).build()) { now }

    @Test fun sleepInLight() = sleep("light")
    @Config(qualifiers = "+night") @Test fun sleepInDark() = sleep("dark")

    private fun sleep(look: String) {
        val zone = ZoneId.systemDefault()
        val repo = repo()
        val today = LocalDate.now()
        fun noon(daysAgo: Int) = today.minusDays(daysAgo.toLong()).atTime(12, 0).atZone(zone).toEpochSecond()
        fun lift(daysAgo: Int, name: String, vararg exercises: String) = PastSession(Session("$name$daysAgo", name, noon(daysAgo), noon(daysAgo) + 3000, name),
            exercises.flatMap { e -> List(3) { SessionSet(groupId = e, exercise = e, reps = 8, weightLb = 155.0, repsLeft = 1, completedAt = noon(daysAgo) + 300 * it + 60) } })
        val yoga = PastSession(Session("y", "Yoga", noon(2), noon(2) + 3720), listOf(Yoga.set(62).copy(startedAt = noon(2), completedAt = noon(2) + 3720, effort = Effort.Moderate)))
        val stats = Stats(listOf(yoga) + (1..30 step 3).map { lift(it + 2, "Upper", "Bench Press", "Barbell Row") })
        fun night(daysAgo: Int, minutes: Int, late: Int = 0, nap: Int = 0): SleepNight {
            val bed = today.minusDays(daysAgo + 1L).atTime(23, 5).atZone(zone).toEpochSecond() + late * 60
            return SleepNight("${today.minusDays(daysAgo.toLong())}", bed, bed + (minutes + 14) * 60, minutes, nap, null, zone.rules.getOffset(java.time.Instant.ofEpochSecond(bed)).totalSeconds, "x")
        }
        val before = listOf(462, 448, 471, 440, 455, 480, 431, 466, 452, 475, 444, 460, 470).mapIndexed { i, m -> night(i + 1, m, (i * 17) % 50, if (i == 3) 35 else 0) }.filterIndexed { i, _ -> i != 7 }
        val logs = mapOf("fine" to SleepLog(before + night(0, 458)), "short" to SleepLog(before + night(0, 320, 70)), "severe" to SleepLog(before + night(0, 272, 120)),
            "debt" to SleepLog((0..5).map { night(it, 390 + it) }),
            "irregular" to SleepLog(listOf(0, 100, 40, 60, 10, 90, 70, 210).mapIndexed { i, late -> night(i, 520 - late * 3 / 4, late) }))
        runBlocking {
            for (sport in listOf(Kind.Ride, Kind.Climb, Kind.Yoga)) repo.setSportGoal(sport, usualGoal(sport))
            repo.saveTemplate("Upper", "Upper", newExercise("Bench Press", emptyList()) + newExercise("Barbell Row", emptyList()))
            repo.saveTemplate("Arms", "Arms", newExercise("Barbell Curl", emptyList()) + newExercise("Triceps Pushdown", emptyList()))
        }
        val strava = listOf(Activity(1, "Ride", "", noon(5), 1500, 8_000.0, 20.0, 150.0)) + (3..30 step 3).map { Activity(it.toLong(), "Ride", "Morning Ride", noon(it) - 14_400, 5400, 35_000.0, 300.0, 700.0) }
        var shown by mutableStateOf("today" to "fine")
        val stack = mutableStateListOf<String>()
        val nav = Navigator(stack)
        val started = mutableListOf<String?>()
        val writer = Writer(CoroutineScope(Dispatchers.Default))
        ui.setContent {
            view = LocalView.current
            val sports by repo.sports.collectAsState(Sports())
            val templates by repo.templates.collectAsState(emptyList())
            val log = logs.getValue(shown.second)
            StrengthTheme { Surface { key(shown) { when (shown.first) {
                "today" -> TodayScreen(templates, stats, ExerciseLibrary.builtIn, emptyMap(), false, { started += it }, nav, strava, sports, log)
                "week" -> WeekScreen(stats, ExerciseLibrary.builtIn, emptyMap(), nav, strava, sports = sports, sleep = log)
                "sleep" -> SleepScreen(log, nav)
                "bigday" -> SleepScreen(log, nav, true)
                "exercise" -> ExerciseDetail(Yoga.NAME, stats, ExerciseLibrary.builtIn, templates, null, nav, repo, writer)
                "lifts" -> LiftsScreen(stats, ExerciseLibrary.builtIn, templates, nav)
            } } } }
        }
        ui.waitUntilAtLeastOneExists(hasText("Arms"), 5000)
        ui.onNodeWithText("You slept", substring = true).assertDoesNotExist()
        ui.onNodeWithText("7:38").assertExists()
        picture("${look}_60_today_fine")
        shown = "today" to "short"; picture("${look}_61_today_short")
        ui.onAllNodesWithText("You slept 2h 10m less than usual", substring = true).onFirst().assertExists()
        shown = "today" to "severe"; picture("${look}_62_today_severe")
        ui.onNodeWithText("You slept 2h 58m less than usual").assertExists()
        ui.onAllNodesWithText("Start yoga").onFirst().performClick()
        assertEquals(listOf<String?>(YOGA), started)
        ui.onNodeWithText("Upper").assertExists()
        shown = "today" to "debt"; picture("${look}_63_today_debt")
        ui.onNodeWithText("short on sleep", substring = true).assertExists()

        shown = "week" to "severe"; picture("${look}_64_week")
        ui.onNodeWithText("Sleep debt").performClick()
        assertEquals("sleep/", stack.last())
        shown = "sleep" to "severe"; picture("${look}_65_sleep")
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Waking up"))
        picture("${look}_65b_sleep")
        shown = "sleep" to "fine"; picture("${look}_65d_sleep_tonight")
        ui.onNodeWithText("Bedtime tonight").assertExists()
        shown = "bigday" to "severe"; picture("${look}_65e_sleep_bigday")
        ui.onNodeWithText("After a big day, 30m earlier for the debt").assertExists()
        shown = "sleep" to "irregular"
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Waking up"))
        picture("${look}_65c_sleep_irregular")
        ui.onNodeWithText("± 1h 6m").assertExists()
        shown = "sleep" to "debt"; picture("${look}_66_sleep_new")
        ui.onNodeWithText("Shows after 1 more night").assertExists()
        ui.onNodeWithText("7h 30m to 8h a night is enough").assertExists()
        shown = "exercise" to "fine"; picture("${look}_67_exercise")
        shown = "lifts" to "fine"; picture("${look}_68_lifts")
    }

    @Test fun yogaInLight() = yoga("light")
    @Config(qualifiers = "+night") @Test fun yogaInDark() = yoga("dark")

    private fun yoga(look: String) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = repo()
        val scope = CoroutineScope(Dispatchers.Default)
        runBlocking { now -= 3700; repo.start(YOGA); now += 3700 }
        val writer = Writer(scope)
        val link = WatchLink(FakeSender(), repo, context.getSharedPreferences("s", 0), scope)
        val sync = Sync(context, repo, Strava(context.getSharedPreferences("strava", 0), "id", "secret", "http://localhost"), Drive(FakeAuth(), "http://localhost"), FakeAuth(), context.getSharedPreferences("drive", 0), scope) {}
        val start = now - 40_000
        runBlocking { repo.saveNights(listOf(SleepNight("${LocalDate.now()}", start, start + 19_000, 310, 0, null, 0, "x"))) }
        ui.setContent { view = LocalView.current; StrengthApp(repo, link, writer, sync) }
        ui.waitUntilAtLeastOneExists(hasText("Finish yoga"), 5000)
        picture("${look}_70_yoga")
        ui.onNodeWithText("Hard").performClick()
        ui.waitUntil(5000) { runBlocking { repo.activeNow()!!.sets.single().effort == Effort.Hard } }
        // The button at the top ends the practice as well, rather than throwing it away.
        ui.onNodeWithText("Finish").performClick()
        ui.onNodeWithText("The practice will be logged.").assertExists()
        ui.onAllNodesWithText("Finish").onLast().performClick()
        ui.waitUntil(5000) { runBlocking { repo.activeNow() == null } }
        runBlocking { repo.stats.first().sessions.single() }.let { past -> assertEquals("62 min, hard", past.sets.yogaText()) }
        ui.waitUntilExactlyOneExists(hasText("Slept 5h 10m, 2h 20m less than usual"), 5000)
        picture("${look}_71_finished")
    }
}
