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
class YogaTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: WorkoutRepository
    private val today = LocalDate.parse("2026-12-15")
    private var now = Instant.parse("2026-12-15T18:00:00Z").epochSecond

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java).allowMainThreadQueries().build()
        repo = WorkoutRepository(db) { now }
    }

    @After fun tearDown() = db.close()

    private suspend fun set() = repo.activeNow()!!.sets.single()
    private fun yoga(minutes: Int = 60, effort: Effort = Effort.Moderate, at: Long = now) = Yoga.set(minutes).copy(effort = effort, startedAt = at, completedAt = at + minutes * 60)
    private fun past(daysAgo: Int, vararg sets: SessionSet) = (now - daysAgo * 86_400L).let { at -> PastSession(Session("$daysAgo", "Yoga", at, at + 3600), sets.toList()) }
    private fun lift() = SessionSet(groupId = "b", exercise = "Bench Press", reps = 8, weightLb = 135.0, startedAt = now, completedAt = now + 40)

    @Test fun startsAtOnceAndIsTimed() = runBlocking {
        repo.start(YOGA)
        assertEquals("Yoga", repo.activeNow()!!.session.name)
        assertEquals(now, set().startedAt)
        assertTrue(repo.activeNow()!!.phase(now + 60) is Phase.Lifting)
        now += 71 * 60
        repo.edit { it.withEffort(it.single().id, Effort.Hard) }
        repo.complete(set().id)
        assertEquals(71 to Effort.Hard, set().let { it.reps to it.effort })
        assertEquals("no other one follows", 1, repo.activeNow()!!.sets.size)
        repo.finish()
        val past = repo.stats.first().sessions.single()
        assertEquals(71, past.minutes)
        assertEquals("71 min, hard", past.sets.yogaText())
        assertEquals("longer than any set", 71 * 60L, past.sets.timings().values.single().liftSec)

        repo.start(YOGA)
        assertEquals("as long as last time", 71 to null, set().let { it.reps to it.effort })
    }

    @Test fun onlyTickedOffIsAsPlanned() = runBlocking {
        repo.start(YOGA)
        repo.cancelStart(set().id)
        repo.edit { it.withNumbers(it.single().id, reps = 30) }
        now += 120
        repo.complete(set().id)
        assertEquals(30 to Effort.Moderate, set().let { it.reps to it.effort })
        repo.finish()
        assertEquals(30, repo.stats.first().sessions.single().minutes)
        repo.start(YOGA); now += 9 * 3600; repo.complete(set().id)
        assertEquals("the clock was left running", 30, set().reps)
    }

    @Test fun fromTheWatch() = runBlocking {
        repo.start(YOGA)
        val state = WatchProtocol.state(repo.activeNow())
        assertEquals(listOf("Yoga", "Practice"), listOf(state.string(WatchProtocol.EXERCISE_NAME), state.string(WatchProtocol.SET_LABEL)))
        assertEquals(3, (state[WatchProtocol.CLIMB] as io.rebble.pebblekit2.common.model.PebbleDictionaryItem.UInt8).value.toInt())
        assertEquals(45L, state.long(WatchProtocol.REPS))
        val id = set().id
        repo.complete(id, now + 3000, now, 45, 0)
        repo.complete(id, now + 9999, null, 45, 2)  // sent twice
        assertEquals(50 to Effort.Easy, set().let { it.reps to it.effort })
    }

    @Test fun loadGoesByMinutesAndEffort() {
        val known = emptyMap<String, Exercise>()
        assertEquals(listOf(12.0, 24.0, 36.0), Effort.entries.map { past(0, yoga(60, it)).load(known) })
        val typed = emptyList<Activity>().withOwn(Sports(cardio = listOf(Cardio(kind = Kind.Yoga, indoor = false, startedAt = now, minutes = 60, effort = Effort.Hard))), ZoneOffset.UTC).single()
        assertEquals("typed in or done here", 36.0, typed.load(), 0.01)
        assertEquals(24.0, Activity(1, "Yoga", "", now, 3600, 0.0, 0.0).load(), 0.01)
        assertEquals(emptySet<String>(), typed.strainOn(today, ZoneOffset.UTC))
    }

    @Test fun staysOutOfLifting() {
        val stats = Stats(listOf(past(0, yoga(), lift())))
        val one = stats.sessions.single()
        assertEquals(1080.0, one.volumeLb, 0.0)
        assertEquals(1, one.hardSets.size)
        assertEquals(emptyList<PersonalRecord>(), stats.records("0"))
        assertNull(stats.ready(Yoga.NAME, emptyList(), now)); assertNull(stats.course(Yoga.NAME)); assertNull(stats.plateau(Yoga.NAME, now))
        assertFalse(Yoga.NAME in ExerciseLibrary.countedMuscles)
        assertEquals(emptySet<String>(), Stats(listOf(past(0, yoga()))).justTrained(ExerciseLibrary.builtIn, today, ZoneOffset.UTC))
    }

    @Test fun hasItsOwnGoal() {
        val sports = Sports(goals = mapOf(Kind.Yoga to usualGoal(Kind.Yoga)))
        val bench = TemplateWithSets(Template("b", "Bench"), listOf(lift().copy(startedAt = null, completedAt = null).toTemplateSet("b", 0)))
        val flow = TemplateWithSets(Template("y", "Flow"), listOf(Yoga.set(20).toTemplateSet("y", 0)))
        fun plan(vararg past: PastSession, templates: List<TemplateWithSets> = listOf(bench), activities: List<Activity> = emptyList()) =
            Stats(past.toList()).todayPlan(templates, ExerciseLibrary.builtIn, emptyMap(), activities, sports, today, ZoneOffset.UTC)
        val due = plan(past(8, yoga())).first as Proposal.Sport
        assertEquals(Kind.Yoga to null, due.up.goal.sport to due.up.template)
        assertTrue("enough this week", plan(past(3, yoga())).let { it.first is Proposal.Lift && it.second == null })
        assertEquals("what Strava has of it counts", null, plan(activities = listOf(Activity(1, "Yoga", "", now - 3 * 86_400, 3600, 0.0, 0.0))).second)
        assertEquals("with its own template", "Flow", (plan(past(8, yoga()), templates = listOf(bench, flow)).first as Proposal.Sport).up.template?.template?.template?.name)
        assertEquals("flow", "Bench", (Stats().todayPlan(listOf(flow, bench), ExerciseLibrary.builtIn, emptyMap(), emptyList(), Sports(), today, ZoneOffset.UTC).first as Proposal.Lift).next.template.template.name)
    }

    @Test fun onStrava() {
        val only = StravaWorkout(past(0, yoga(60, Effort.Hard)), ZoneOffset.UTC)
        assertEquals("Yoga", only.sport)
        assertNull(only.json)
        assertTrue(only.fullDescription, "60 min, hard" in only.fullDescription)
        assertEquals(3600L, only.elapsedSec)
        assertEquals("WeightTraining", StravaWorkout(past(0, yoga(), lift()), ZoneOffset.UTC).sport)
        val strava = Activity(1, "Yoga", "", now, 3600, 0.0, 0.0)
        assertEquals(Kind.Yoga, strava.kind)
        assertEquals("sent from here", emptyList<Activity>(), listOf(strava).besides(listOf(past(0, yoga())), emptyList()))
    }

    @Test fun inTemplates() {
        val text = "# Evening\nYoga: 30 min\nPull-Up: 3 sets of 8\n"
        val read = TemplateFile.read(text).single()
        assertEquals(text, TemplateFile.write(read.name, read.sets))
        assertEquals(30, TemplateFile.read("# A\nYoga: 30").single().sets.single().reps)
        assertTrue(runCatching { TemplateFile.read("# A\nYoga: long") }.exceptionOrNull()!!.message!!.startsWith("Line 2"))
        assertNull(listOf(yoga()).forTemplate().single().effort)
    }

    @Test fun nightsAreKept() = runBlocking {
        val night = SleepNight("2026-12-15", now - 30_000, now - 3000, 440, 0, 80, 0, "pebble")
        repo.saveNights(listOf(night))
        repo.saveNights(listOf(night.copy(minutes = 450, napMinutes = 30)))
        assertEquals(450 to 30, repo.sleep.first().nights.single().let { it.minutes to it.napMinutes })
    }
}
