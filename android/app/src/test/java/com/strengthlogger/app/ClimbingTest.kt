package com.strengthlogger.app

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.strengthlogger.app.data.*
import com.strengthlogger.app.sync.StravaWorkout
import com.strengthlogger.app.watch.WatchProtocol
import com.strengthlogger.app.watch.long
import com.strengthlogger.app.watch.string
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class ClimbingTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: WorkoutRepository
    private val day = 86_400L
    private val today = LocalDate.parse("2026-12-15")
    private var now = Instant.parse("2026-12-15T18:00:00Z").epochSecond

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java).allowMainThreadQueries().build()
        repo = WorkoutRepository(db) { now }
    }

    @After fun tearDown() = db.close()

    private fun climb(grade: String, effort: ClimbEffort = ClimbEffort.Hard, pct: Int? = null, at: Long = now, exercise: String = "Bouldering") =
        SessionSet(groupId = exercise, exercise = exercise, reps = 1, weightLb = 0.0, grade = grade, climbEffort = effort, climbProgressPct = pct, completedAt = at, startedAt = at - 40)

    private fun lift(reps: Int, lb: Double, left: Int? = 1, at: Long = now, exercise: String = "Bench Press") =
        SessionSet(groupId = exercise, exercise = exercise, reps = reps, weightLb = lb, repsLeft = left, completedAt = at, startedAt = at - 40)

    private fun past(id: String, daysAgo: Int, vararg sets: SessionSet) =
        (now - daysAgo * day).let { at -> PastSession(Session(id, id, at, at + 3600), sets.mapIndexed { i, s -> s.copy(id = "$id-$i", startedAt = at + 300 * i, completedAt = at + 300 * i + 60) }) }

    @Test fun gradesAreInOrderAndEvenlySpaced() {
        val ropes = GradeScale.Yosemite
        assertEquals(listOf("5.5", "5.9", "5.10a", "5.14d"), listOf(0, 4, 5, 24).map(ropes::grade))
        assertEquals("one step, not seven", 1, ropes.rank("5.11a") - ropes.rank("5.10d"))
        assertEquals(listOf(0, 1, 13), listOf("VB", "V0", "V12").map(GradeScale.V::rank))
        assertEquals("V12", GradeScale.V.grade(99))
    }

    @Test fun creditGoesByHowItWent() {
        fun credit(effort: ClimbEffort, pct: Int? = null) = climb("V4", effort, pct).climbCredit
        assertEquals(listOf(0.0, 1.0), listOf(credit(ClimbEffort.Easy), credit(ClimbEffort.Hard)))
        assertEquals(listOf(0.0, 0.5, 0.5, 1.0, 1.0), listOf(25, 30, 69, 70, 90).map { credit(ClimbEffort.Fell, it) })
        val week = Stats(listOf(past("a", 0, climb("V4"), climb("V5", ClimbEffort.Fell, 50), climb("V5", ClimbEffort.Fell, 85), climb("V2", ClimbEffort.Easy), climb("V3"))))
        val credits = week.sessions.credits(ExerciseLibrary.builtIn)
        assertEquals("V3 is near V4, and falls aren't heavy", Credit(3.5, 2.0), credits["Forearms"].total())
        assertEquals(Credit(1.75, 1.0), credits["Lats"].total())
        assertEquals(3, week.sessions.single().hardSets.size)
    }

    @Test fun heavyGoesByTheLast90Days() {
        fun heavy(grade: String, exercise: String, vararg before: PastSession) =
            Stats(listOf(past("now", 0, climb(grade, exercise = exercise))) + before).sessions.take(1).credits(ExerciseLibrary.builtIn)["Forearms"].total().heavy
        assertEquals(1.0, heavy("5.10d", Climbing.LEAD, past("x", 30, climb("5.11b", exercise = Climbing.LEAD))), 0.0)
        assertEquals(0.0, heavy("5.10c", Climbing.LEAD, past("x", 30, climb("5.11b", exercise = Climbing.LEAD))), 0.0)
        assertEquals("another discipline says nothing", 1.0, heavy("5.10c", Climbing.LEAD, past("x", 30, climb("5.11b", exercise = Climbing.TOP_ROPE))), 0.0)
        assertEquals("nor does long ago", 1.0, heavy("V3", "Bouldering", past("x", 91, climb("V6"))), 0.0)
        assertEquals(0.0, heavy("V3", "Bouldering", past("x", 89, climb("V6"))), 0.0)
    }

    /** With or without climbs, everything about lifting has to say the same. */
    @Test fun climbsStayOutOfLifting() {
        fun history(climbs: Boolean) = Stats((0..7).map { i ->
            val sets = listOf(lift(8, 135.0 + i % 2), lift(8, 145.0, 2), lift(5, 95.0, exercise = "Barbell Row"), lift(8, 95.0, exercise = "Barbell Row"))
            past("w$i", i * 5, *(if (climbs) sets + climb("V4") + climb("V6", ClimbEffort.Fell, 50) else sets).toTypedArray())
        })
        fun said(stats: Stats) = listOf("Bench Press", "Barbell Row").map { name ->
            val at = now + 3600
            listOf(stats.ready(name, emptyList(), at), stats.plateau(name, at), stats.course(name), stats.target(newExercise(name, stats.last(name))).toString(), stats.days(name).map { it.best })
        } + stats.sessions.map { listOf(it.volumeLb, it.sets.lifting().size, it.bests, stats.form(it), stats.records(it.session.id)) } +
            listOf(stats.sessions.volumeByExercise(), stats.sessions.credits(ExerciseLibrary.builtIn)["Chest"].total())
        val (with, without) = history(true) to history(false)
        assertEquals(said(without).toString().replace(Regex("id=[^,]*"), ""), said(with).toString().replace(Regex("id=[^,]*"), ""))
        assertNull(with.ready("Bouldering", emptyList(), now)); assertNull(with.course("Bouldering"))
        assertEquals(emptyList<PersonalRecord>(), with.records("w0").filter { it.exercise == "Bouldering" })
        assertNull(with.target(newExercise("Bouldering", with.last("Bouldering"))))
    }

    @Test fun sendsAndTops() {
        val stats = Stats(listOf(
            past("a", 1, climb("V4"), climb("V4", ClimbEffort.Easy), climb("V6", ClimbEffort.Fell, 90), climb("V2")),
            past("b", 8, climb("V5"), lift(8, 135.0)), past("c", 100, climb("V7")), past("d", 120, climb("V9", ClimbEffort.Fell, 25)),
        ))
        assertEquals(listOf("V5" to 1, "V4" to 2, "V2" to 1), stats.sends("Bouldering", now))
        assertEquals(listOf("V7", "V5", "V4"), stats.topSends("Bouldering").map { it.second.grade })
        assertEquals("4 climbs, top V4", stats.sessions[0].sets.climbText())
        assertEquals("1 climb", stats.sessions[3].sets.climbText())
        assertEquals("Bouldering", stats.lastClimbing())
        assertEquals("the one in the middle", "V4", newExercise("Bouldering", stats.last("Bouldering")).single().grade)
        assertEquals("5.9", newExercise("Top Rope", emptyList()).single().grade)
    }

    private suspend fun active() = repo.activeNow()!!.sets
    private suspend fun grades() = active().map { it.grade to it.climbEffort }

    @Test fun thereIsAlwaysAnotherClimb() = runBlocking {
        repo.start(null)
        repo.edit { newExercise("Bouldering", emptyList()) + newExercise("Pull-Up", emptyList()) }
        val first = active().first().id
        repo.edit { it.withGrade(first, "V4").withEffort(first, ClimbEffort.Fell) }
        repo.startSet(first); now += 30; repo.complete(first)
        assertEquals(listOf("V4" to ClimbEffort.Fell, "V4" to null), grades().take(2))
        assertEquals(50, active()[0].climbProgressPct)
        assertEquals("before what comes after", listOf("Bouldering", "Bouldering", "Pull-Up", "Pull-Up", "Pull-Up"), active().map { it.exercise })
        assertEquals(Climbing.nextId(first), active()[1].id)

        repo.uncomplete(first)
        assertEquals("the added one goes again", 4, active().size)
        repo.complete(first)
        assertEquals(5, active().size)
        assertEquals("the next climb is there to rest for, not to be counted", 4, active().planned().size)

        repo.edit { it.withoutExercise(it.first().groupId) }
        assertEquals(listOf("V4" to ClimbEffort.Fell), grades().filter { it.first != null })
        repo.edit { it.withSetAdded(it.first().groupId) }
        repo.complete(active()[1].id)
        assertEquals("without an answer it was a hard send", "V4" to ClimbEffort.Hard, grades()[1])
        repo.finish()
        assertEquals("the pull-ups were never done", "Bouldering", repo.stats.first().sessions.single().session.name)
    }

    /** The watch went on by itself, with ids it worked out, while the phone was in a locker. */
    @Test fun climbsFromTheWatch() = runBlocking {
        repo.start(null)
        repo.edit { newExercise("Lead Climbing", emptyList()) }
        val first = active().single().id
        val state = WatchProtocol.state(repo.activeNow())
        assertEquals(listOf("Climb 1", first), listOf(state.string(WatchProtocol.SET_LABEL), state.string(WatchProtocol.SET_ID)))
        assertEquals(GradeScale.Yosemite.rank("5.9").toLong(), state.long(WatchProtocol.REPS))
        assertEquals(2, (state[WatchProtocol.CLIMB] as io.rebble.pebblekit2.common.model.PebbleDictionaryItem.UInt8).value.toInt())
        val ids = generateSequence(first, Climbing::nextId).take(4).toList()
        ids.take(3).forEachIndexed { i, id ->
            if (i == 1) repo.setNumbers(id, 0.0, GradeScale.Yosemite.rank("5.10b"))
            repo.complete(id, now + 600 * i + 200, now + 600 * i, GradeScale.Yosemite.rank(if (i == 0) "5.9" else "5.10b"), i)
            if (i == 1) repo.complete(id, now + 9999, null, 0, 0)  // sent twice
        }
        assertEquals(listOf("5.9" to ClimbEffort.Easy, "5.10b" to ClimbEffort.Hard, "5.10b" to ClimbEffort.Fell, "5.10b" to null), grades())
        assertEquals(85, active()[2].climbProgressPct)
        assertEquals(ids, active().map { it.id })
        assertEquals(emptyList<Double>(), active().map { it.weightLb }.filter { it != 0.0 })
        now += 2400
        repo.finish()
        val past = repo.stats.first().sessions.single()
        assertEquals("Lead Climbing", past.session.name)
        assertEquals(3, past.sets.count { it.done })
    }

    /** In watch/src/c/workout.c as well. */
    @Test fun nextIds() {
        assertEquals("0f3a-000000000010", Climbing.nextId("0f3a-00000000000f"))
        assertEquals("0f3a-00000000a000", Climbing.nextId("0f3a-000000009fff"))
        assertEquals("0f3a-000000000000", Climbing.nextId("0f3a-ffffffffffff"))
    }

    @Test fun onStrava() {
        val climbs = arrayOf(climb("V3", ClimbEffort.Easy), climb("V5"), climb("V6", ClimbEffort.Fell, 50))
        val only = StravaWorkout(past("Bouldering", 0, *climbs), ZoneOffset.UTC)
        assertEquals("RockClimbing", only.sport)
        assertNull(only.json)
        assertEquals("3 climbs, top V5, 1 hard\nBouldering: V3 easy, V5, V6 fell at 50%", only.fullDescription)
        val both = StravaWorkout(past("Both", 0, *climbs, lift(8, 135.0)), ZoneOffset.UTC)
        assertEquals("WeightTraining", both.sport)
        assertEquals(1, both.json!!.getJSONArray("sets").length())
        assertEquals("1 set, 1,080 lb\n3 climbs, top V5, 1 hard\nBouldering: V3 easy, V5, V6 fell at 50%", both.description)
    }

    @Test fun climbsInTemplates() = runBlocking {
        val text = "# Gym\nBouldering: V2, 2 sets of V4, V5\nLead Climbing: 5.10a\nPull-Up: 3 sets of 8\n"
        val read = TemplateFile.read(text).single()
        assertEquals(text, TemplateFile.write(read.name, read.sets))
        assertTrue(runCatching { TemplateFile.read("# Gym\nBouldering: 5.9") }.exceptionOrNull()!!.message!!.startsWith("Line 2"))

        val done = listOf(climb("V2"), climb("V4", ClimbEffort.Fell, 50), climb("V5"), lift(8, 135.0))
        assertEquals(listOf("V2", "V4", "V5", null), done.forTemplate().map { it.grade })
        assertTrue(done.forTemplate().all { it.climbEffort == null && it.climbProgressPct == null })
        assertEquals("the plan stays, not the day's grades", listOf("V2", "V4", "V4", "V5", null), done.forTemplate(read.sets).map { it.grade })
        // Which climbs there will be isn't certain, so a template isn't ranked by them.
        val t = TemplateWithSets(Template("t", "Gym"), done.forTemplate().mapIndexed { i, s -> s.toTemplateSet("t", i) })
        assertEquals(listOf("Chest"), Stats().nextUp(listOf(t), ExerciseLibrary.builtIn, emptyMap(), today, ZoneOffset.UTC).single().gaps.map { it.muscle })

        // Planned climbs come first, and only then another.
        repo.saveTemplate("g", "Gym", TemplateFile.read("# Gym\nBouldering: V2, V3").single().sets)
        repo.start("g")
        repo.complete(active()[0].id, repsLeft = 0)
        assertEquals(listOf("V2", "V3"), active().map { it.grade })
        repo.complete(active()[1].id)
        assertEquals(listOf("V2", "V3", "V3"), active().map { it.grade })
    }
}
