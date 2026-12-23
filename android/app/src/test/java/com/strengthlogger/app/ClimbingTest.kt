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

    private fun climb(grade: String, effort: Effort = Effort.Hard, pct: Int? = null, at: Long = now, exercise: String = "Bouldering") =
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

    @Test fun creditGoesByHowHardItWas() {
        fun credit(pct: Int?, exercise: String = "Bouldering") = Effort.entries.map { climb(if (exercise == "Bouldering") "V4" else "5.10a", it, pct, exercise = exercise).climbCredit }
        for (pct in listOf(null, 90, 75, 50)) assertEquals(listOf(0.0, 0.5, 1.0), credit(pct))
        assertEquals("over after a few moves", listOf(0.0, 0.25, 0.5), credit(25))
        for (rope in listOf(Climbing.TOP_ROPE, Climbing.LEAD)) for (pct in Climbing.far) assertEquals(listOf(0.0, 0.5, 1.0), credit(pct, rope))
        val week = Stats(listOf(past("a", 0, climb("V4"), climb("V5", pct = 25), climb("V5", pct = 75), climb("V2", Effort.Easy), climb("V3", Effort.Moderate), climb("V2"))))
        val credits = week.sessions.credits(ExerciseLibrary.builtIn)
        assertEquals("V3 is near V4, and so is falling off a V5", Credit(4.0, 3.0), credits["Forearms"].total())
        assertEquals(Credit(2.0, 1.5), credits["Lats"].total())
        assertEquals(3, week.sessions.single().hardSets.size)
    }

    @Test fun heavyGoesByTheLast90Days() {
        fun heavy(grade: String, exercise: String, vararg before: PastSession) =
            Stats(listOf(past("now", 0, climb(grade, exercise = exercise))) + before).sessions.take(1).credits(ExerciseLibrary.builtIn)["Forearms"].total().heavy
        assertEquals("a rope is endurance", 0.0, heavy("5.11b", Climbing.LEAD, past("x", 30, climb("5.11b", exercise = Climbing.LEAD))), 0.0)
        assertEquals("long ago says nothing", 1.0, heavy("V3", "Bouldering", past("x", 91, climb("V6"))), 0.0)
        assertEquals(0.0, heavy("V3", "Bouldering", past("x", 89, climb("V6"))), 0.0)
        val fell = past("now", 0, climb("V5", pct = 50))
        fun of(vararg all: PastSession) = Stats(all.toList()).sessions.take(1).credits(ExerciseLibrary.builtIn)["Forearms"].total().heavy
        assertEquals("nothing sent to judge it by", 0.0, of(fell), 0.0)
        assertEquals(1.0, of(fell, past("x", 5, climb("V5"))), 0.0)
    }

    @Test fun strainGoesByHowMuchWasClimbed() {
        fun strain(exercise: String, effort: Effort, pct: Int? = null) = past("a", 0, climb(if (exercise == "Bouldering") "V4" else "5.10a", effort, pct, exercise = exercise)).load(emptyMap())
        assertEquals(listOf(1.5, 3.0, 5.0), Effort.entries.map { strain("Bouldering", it) })
        assertEquals(listOf(3.0, 6.0, 10.0), Effort.entries.map { strain(Climbing.TOP_ROPE, it) })
        assertEquals(listOf(3.5, 7.0, 11.5), Effort.entries.map { strain(Climbing.LEAD, it) })
        assertEquals(listOf(5.0, 2.5, 5.0), listOf(strain(Climbing.TOP_ROPE, Effort.Hard, 50), strain("Bouldering", Effort.Hard, 25), strain("Bouldering", Effort.Hard, 50)))
    }

    /** The watch test asks the watch for the same ones. */
    @Test fun guessesHowHardItWas() {
        fun guesses(limit: Int, exercise: String, vararg ranks: Int) =
            ranks.map { climb(Climbing.scale(exercise).grade(it), exercise = exercise).guessEffort(limit).ordinal }
        assertEquals(listOf(2, 2, 1, 0), guesses(6, "Bouldering", 6, 5, 4, 3))
        assertEquals(listOf(2, 1, 1, 0), guesses(17, Climbing.TOP_ROPE, 15, 14, 12, 11))
        assertEquals("with nothing to go by", listOf(1, 1), guesses(0, "Bouldering", 0, 13))
        val sets = listOf(climb("V3"), climb("V6", pct = 90), climb("V5", Effort.Easy), climb("V8", at = now - 91 * day), climb("5.11a", exercise = "Top Rope"))
        assertEquals("only a hard send lately says where your limit is", GradeScale.V.rank("V3") + 1, sets.limit("Bouldering", now))
        assertEquals(0, sets.limit(Climbing.LEAD, now))
    }

    /** With or without climbs, everything about lifting has to say the same. */
    @Test fun climbsStayOutOfLifting() {
        fun history(climbs: Boolean) = Stats((0..7).map { i ->
            val sets = listOf(lift(8, 135.0 + i % 2), lift(8, 145.0, 2), lift(5, 95.0, exercise = "Barbell Row"), lift(8, 95.0, exercise = "Barbell Row"))
            past("w$i", i * 5, *(if (climbs) sets + climb("V4") + climb("V6", pct = 50) else sets).toTypedArray())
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
            past("a", 1, climb("V4"), climb("V4", Effort.Easy), climb("V6", pct = 90), climb("V2")),
            past("b", 8, climb("V5"), lift(8, 135.0)), past("c", 100, climb("V7")), past("d", 120, climb("V9", pct = 25)),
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
        repo.edit { it.withGrade(first, "V4").withEffort(first, Effort.Hard).withFar(first, 50) }
        repo.startSet(first); now += 30; repo.complete(first)
        assertEquals(listOf("V4" to Effort.Hard, "V4" to null), grades().take(2))
        assertEquals(50, active()[0].climbProgressPct)
        assertEquals("before what comes after", listOf("Bouldering", "Bouldering", "Pull-Up", "Pull-Up", "Pull-Up"), active().map { it.exercise })
        assertEquals(Climbing.nextId(first), active()[1].id)

        repo.uncomplete(first)
        assertEquals("the added one goes again", 4, active().size)
        repo.complete(first)
        assertEquals(5, active().size)
        assertEquals("the next climb is there to rest for, not to be counted", 4, active().planned().size)

        repo.edit { it.withoutExercise(it.first().groupId) }
        assertEquals(listOf("V4" to Effort.Hard), grades().filter { it.first != null })
        repo.edit { it.withSetAdded(it.first().groupId) }
        repo.complete(active()[1].id)
        assertEquals("without an answer it is a guess, and a fall doesn't say where the limit is", "V4" to Effort.Moderate, grades()[1])
        assertTrue(active()[1].sent)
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
            repo.complete(id, now + 600 * i + 200, now + 600 * i, GradeScale.Yosemite.rank(if (i == 0) "5.9" else "5.10b"), listOf(0, 2, 11)[i])
            if (i == 1) repo.complete(id, now + 9999, null, 0, 0)  // sent twice
        }
        assertEquals(listOf("5.9" to Effort.Easy, "5.10b" to Effort.Hard, "5.10b" to Effort.Hard, "5.10b" to null), grades())
        assertEquals("one more than the rank of the hard send", GradeScale.Yosemite.rank("5.10b") + 1L, WatchProtocol.state(repo.activeNow()).long(WatchProtocol.BEST))
        assertEquals(50, active()[2].climbProgressPct)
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
        val climbs = arrayOf(climb("V3", Effort.Easy), climb("V5"), climb("V6", pct = 50))
        val only = StravaWorkout(past("Bouldering", 0, *climbs), ZoneOffset.UTC)
        assertEquals("RockClimbing", only.sport)
        assertNull(only.json)
        assertEquals("3 climbs, top V5, 2 hard\nBouldering: V3 easy, V5 hard, V6 hard to 50%", only.fullDescription)
        val both = StravaWorkout(past("Both", 0, *climbs, lift(8, 135.0)), ZoneOffset.UTC)
        assertEquals("WeightTraining", both.sport)
        assertEquals(1, both.json!!.getJSONArray("sets").length())
        assertEquals("1 set, 1,080 lb\n3 climbs, top V5, 2 hard\nBouldering: V3 easy, V5 hard, V6 hard to 50%", both.description)
    }

    @Test fun climbsInTemplates() = runBlocking {
        val text = "# Gym\nBouldering: V2, 2 sets of V4, V5\nLead Climbing: 5.10a\nPull-Up: 3 sets of 8\n"
        val read = TemplateFile.read(text).single()
        assertEquals(text, TemplateFile.write(read.name, read.sets))
        assertTrue(runCatching { TemplateFile.read("# Gym\nBouldering: 5.9") }.exceptionOrNull()!!.message!!.startsWith("Line 2"))

        val done = listOf(climb("V2"), climb("V4", pct = 50), climb("V5"), lift(8, 135.0))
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
