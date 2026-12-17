package com.strengthlogger.app

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.strengthlogger.app.data.*
import com.strengthlogger.app.watch.*
import io.rebble.pebblekit2.client.PebbleSender
import io.rebble.pebblekit2.common.model.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class FakeSender : PebbleSender {
    val sent = CopyOnWriteArrayList<PebbleDictionary>()
    @Volatile var result: TransmissionResult = TransmissionResult.Success
    private val watch = WatchIdentifier("test")

    override suspend fun sendDataToPebble(
        watchappUUID: UUID, data: PebbleDictionary, watches: List<WatchIdentifier>?,
    ): Map<WatchIdentifier, TransmissionResult>? { sent += data; return mapOf(watch to result) }
    override suspend fun startAppOnTheWatch(watchappUUID: UUID, watches: List<WatchIdentifier>?) =
        mapOf(watch to result)
    override suspend fun stopAppOnTheWatch(watchappUUID: UUID, watches: List<WatchIdentifier>?) =
        mapOf(watch to result)
    override fun close() = Unit
}

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class WorkoutTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var db: AppDatabase
    private lateinit var repo: WorkoutRepository
    private var now = 1000L

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        repo = WorkoutRepository(db) { now }
    }

    @After fun tearDown() { scope.cancel(); db.close() }

    private fun plan(name: String, lb: Double, vararg reps: Int) = newExercise(
        name, reps.map { SessionSet(groupId = "", exercise = name, reps = it, weightLb = lb) },
    )

    private suspend fun startPushDay() {
        repo.saveTemplate("push", "Push", plan("Bench", 135.0, 8, 8, 8) + plan("Press", 95.0, 8, 8))
        repo.start("push")
    }

    private suspend fun active() = repo.activeNow()!!
    private suspend fun sets() = active().sets
    private suspend fun names() = sets().map { it.exercise }
    private suspend fun stats() = repo.stats.first()

    /** A whole finished workout with one exercise. */
    private suspend fun didWorkout(at: Long, name: String, lb: Double, vararg reps: Int): String {
        now = at
        repo.start(null)
        repo.edit { it + plan(name, lb, *reps) }
        sets().forEach { repo.complete(it.id) }
        val id = active().session.id
        now = at + 1800
        repo.finish()
        return id
    }

    @Test fun weightsStepAsOnTheWatch() {
        fun up(lb: Double, planned: Double = lb) = weightStepped(lb, true, planned)
        fun down(lb: Double, planned: Double = lb) = weightStepped(lb, false, planned)
        assertEquals(listOf(11.0, 27.5, 102.5, 105.0, 190.0), listOf(up(10.0), up(25.0), up(100.0, 72.5), up(100.0), up(185.0)))
        assertEquals(listOf(95.0, 97.5, 24.0, 22.5, 0.0), listOf(down(100.0, 100.0) - 2.5, down(100.0), down(25.0), down(25.0, 12.5), down(0.0)))
        for (lb in listOf(0.0, 10.0, 24.0, 25.0, 60.0, 97.5, 100.0, 102.5, 225.0)) assertEquals("$lb", lb, down(up(lb), lb), 0.0)
    }

    @Test fun completingTwiceCountsOnce() = runBlocking {
        startPushDay()
        val id = sets()[0].id
        repeat(2) { repo.setNumbers(id, 135.0, 7); repo.complete(id, at = 950L + it) }
        assertEquals(950L, sets()[0].completedAt)
        assertEquals(7, sets()[0].reps)
        assertEquals(7 * 135.0, sets().volumeLb(), 0.0)
    }

    @Test fun numbersFromTheWatch() = runBlocking {
        startPushDay()
        val (a, b, c) = sets()
        repo.setNumbers(b.id, 140.0, 8)
        assertEquals("only that set", listOf(135.0, 140.0, 135.0), sets().take(3).map { it.weightLb })
        repo.complete(a.id, at = 1050, reps = 6)
        assertEquals("a missed rep doesn't lower the plan", listOf(6, 8, 8), sets().take(3).map { it.reps })
        repo.setNumbers(a.id, 500.0, 1)
        assertEquals("too late", a.weightLb to 6, sets()[0].let { it.weightLb to it.reps })
        repo.edit { it.withoutSet(c.id) }
        repo.finish()
        val session = c.sessionId
        repo.setNumbers(c.id, 150.0, 6); repo.complete(c.id, at = 1200)
        val late = db.dao().setNow(c.id)!!
        assertEquals("done offline, after it was removed and the workout finished", Triple(150.0, 6, session), Triple(late.weightLb, late.reps, late.sessionId))
        assertEquals(WatchProtocol.Numbers(22.5, 8), WatchProtocol.numbers(mapOf(60u to PebbleDictionaryItem.Int32(2250), 70u to PebbleDictionaryItem.Int32(8))))
        assertNull("unchanged on the watch", WatchProtocol.numbers(mapOf(0u to PebbleDictionaryItem.UInt8(2))))
        val ack = WatchProtocol.ackUpdate("x", null, WatchProtocol.Numbers(22.5, 8))
        assertEquals(PebbleDictionaryItem.Int32(2250), ack[60u])
        assertNull(ack[WatchProtocol.STARTED_TS])
    }

    @Test fun repsLeftBelongToTheSetJustDone() = runBlocking {
        repo.start(null)
        repo.edit { newExercise("Bench Press", emptyList()) }
        val (a, b) = repo.activeNow()!!.sets
        repo.complete(a.id, repsLeft = 1)
        repo.complete(a.id, repsLeft = 4)
        assertEquals("a resent message changes nothing", 1, repo.activeNow()!!.sets[0].repsLeft)
        repo.edit { it.withRepsLeft(a.id, 3).withRepsLeft(b.id, 2).withSetAdded(a.groupId) }
        repo.complete(b.id)
        val sets = repo.activeNow()!!.sets
        assertEquals("typed before ticking is kept", listOf(3, 2, null, null), sets.map { it.repsLeft })
        assertTrue("next time starts blank", newExercise("Bench Press", sets).all { it.repsLeft == null })
        repo.edit { it.withRepsLeft(a.id, null) }
        assertEquals(listOf(null, 2, null, null), repo.activeNow()!!.sets.map { it.repsLeft })
    }

    @Test fun startingTwiceKeepsTheFirstAndTemplatesStayIndependent() = runBlocking {
        startPushDay()
        repo.start(null)
        assertEquals("Push", active().session.name)
        repo.edit { it.withNumbers(it[0].id, weightLb = 200.0) }
        assertEquals(135.0, repo.template("push")!!.sets[0].weightLb, 0.0)
    }

    @Test fun reorderingAddingAndSkipping() = runBlocking {
        startPushDay()
        val press = sets().last().groupId
        repo.edit { it.withExerciseMoved(press, -1).withSetAdded(press) }
        assertEquals(listOf("Press", "Press", "Press", "Bench", "Bench", "Bench"), names())
        repo.complete(sets()[0].id)
        repo.edit { it.withoutExercise(press) }
        assertEquals(listOf("Press", "Bench", "Bench", "Bench"), names())
    }

    @Test fun swappingKeepsFinishedSets() = runBlocking {
        startPushDay()
        repo.complete(sets()[0].id)
        repo.edit { it.withExerciseSwapped(it[0].groupId, plan("Dips", 0.0, 10, 10)) }
        assertEquals(listOf("Bench", "Dips", "Dips", "Press", "Press"), names())
    }

    @Test fun newNumbersChangeOneSetOnly() = runBlocking {
        repo.start(null)
        repo.edit { it + plan("Bench", 135.0, 8, 8, 8) }
        repo.edit { it.withNumbers(it[0].id, weightLb = 145.0) }
        repo.edit { it.withNumbers(it[1].id, reps = 6) }
        assertEquals(listOf(145.0 to 8, 135.0 to 6, 135.0 to 8), sets().map { it.weightLb to it.reps })
        repo.setNumbers(sets()[0].id, 155.0, 4)  // from the watch
        repo.complete(sets()[0].id, reps = 3)
        assertEquals(listOf(155.0 to 3, 135.0 to 6, 135.0 to 8), sets().map { it.weightLb to it.reps })
    }

    @Test fun setRemovedOnPhoneButDoneOnWatchIsKept() = runBlocking {
        startPushDay()
        val id = sets()[2].id
        repo.edit { it.withoutSet(id) }
        assertEquals(4, sets().size)
        repo.complete(id, at = 990)
        assertEquals(990L, sets().single { it.id == id }.completedAt)
    }

    private suspend fun phaseAt(t: Long) = active().phase(t)

    @Test fun setsAndRestsTakeTurns() = runBlocking {
        startPushDay()
        val (a, b) = sets()
        assertEquals(Phase.WarmingUp(a, 1000, null), phaseAt(1005))
        assertEquals("not for ever", Phase.Ready(a), phaseAt(1000 + MAX_WARMUP_SEC + 1))
        repo.startSet(a.id, 1010)
        assertEquals(1010L, (phaseAt(1020) as Phase.Lifting).since)
        repo.complete(a.id, 1050)
        val rest = phaseAt(1060) as Phase.Resting
        assertEquals(b.id, rest.next.id)
        assertEquals(1050L, rest.since)
        assertEquals("late rests carry on", rest, phaseAt(1050 + 900))
        assertEquals("but not for ever", Phase.Ready(b), phaseAt(1050 + MAX_REST_SEC + 1))
        repo.startSet(b.id, 1200)
        repo.cancelStart(b.id)
        assertEquals("a cancelled start puts the rest back", rest, phaseAt(1210))
        repo.startSet(b.id, 1230); repo.complete(b.id, 1260)
        assertEquals(Timing(liftSec = 40, restSec = null), sets().timings()[a.id])
        assertEquals(Timing(liftSec = 30, restSec = 180), sets().timings()[b.id])
        sets().filter { !it.done }.forEach { repo.complete(it.id, 1300) }
        assertEquals(Phase.CoolingDown(1300), phaseAt(1301))
        assertEquals(Phase.Idle, phaseAt(1300 + MAX_REST_SEC + 1))
        assertNull("only ticked off", sets().timings()[sets().last().id]!!.liftSec)
    }

    @Test fun startsCopeWithLateAndRepeatedMessages() = runBlocking {
        startPushDay()
        val (a, b) = sets()
        repo.complete(a.id, at = 1050, startedAt = 1010)  // its start never arrived
        repo.startSet(a.id, 1010)                        // and now it does
        assertEquals(1010L, sets()[0].startedAt)
        assertTrue(sets()[0].done)
        assertTrue(phaseAt(1060) is Phase.Resting)
        repo.startSet(b.id, 1100)
        repo.startSet(sets()[2].id, 1110)
        assertEquals("one at a time", 1, sets().count { it.startedAt != null && !it.done })
        repo.uncomplete(a.id)
        assertNull(sets()[0].startedAt)
        repo.edit { it.withSetAdded(it[0].groupId) }
        assertEquals("copies aren't started", 1, sets().count { it.startedAt != null })
    }

    @Test fun restTargetGrowsWithTheSet() {
        fun target(lb: Double, reps: Int) =
            restTargetSec(SessionSet(groupId = "", exercise = "", reps = reps, weightLb = lb))
        assertEquals(listOf(105, 150, 195, 240), listOf(target(30.0, 12), target(165.0, 8), target(315.0, 10), target(800.0, 10)))
        assertEquals("bodyweight goes by reps", listOf(120, 150), listOf(target(0.0, 6), target(0.0, 13)))
        assertEquals(60, target(0.0, 0))
    }

    @Test fun warmupsAndCooldowns() = runBlocking {
        suspend fun workout(at: Long, warmup: Long, cooldown: Long, lb: Double = 135.0): PastSession {
            now = at
            startPushDay()
            repo.setNumbers(sets()[0].id, lb, 8)
            sets().forEachIndexed { i, s -> repo.complete(s.id, at + warmup + 120 * i + 40, at + warmup + 120 * i) }
            now = at + warmup + 520 + cooldown
            repo.finish()
            return stats().sessions.first()
        }
        val first = workout(10_000, 400, 300)
        assertEquals(400L to 300L, first.warmupSec to first.cooldownSec)
        assertEquals((400 + 520 + 300) / 60, first.minutes)
        assertEquals("a forgotten workout ends in time", MAX_REST_SEC, workout(20_000, 5, 50_000).cooldownSec)
        startPushDay()
        assertNull("too few to call usual", active().usualWarmupSec)
        repo.discard()
        workout(100_000, 500, 0); val last = workout(110_000, 470, 60, lb = 155.0)
        now = 120_000; startPushDay()
        assertEquals("the middle of 400, 470 and 500, not of one without", 480, active().usualWarmupSec)
        assertEquals(Phase.WarmingUp(sets()[0], 120_000, 480), phaseAt(120_010))
        assertEquals(last.session.id, active().last!!.session.id)
        assertEquals("last 4,920 lb, 8m", active().lastSummary())
        sets().forEach { repo.complete(it.id, 121_800, null) }
        val s = WatchProtocol.state(active())
        assertEquals("4,760 lb, 0m" to "last 4,920 lb, 8m", s.string(20u) to s.string(40u))
        assertEquals(PebbleDictionaryItem.UInt32(121_800) to PebbleDictionaryItem.UInt16(0), s[WatchProtocol.REST_START] to s[WatchProtocol.REST_TARGET])
        now = 122_000; repo.finish()
        assertNull("only ticked off", stats().sessions.first().warmupSec)
    }

    @Test fun finishingFromTheWatch() = runBlocking {
        startPushDay()
        sets().drop(1).forEach { repo.complete(it.id, 1100) }
        repo.finishFromWatch(1000, 1200)
        assertNotNull("there is a set to do", repo.activeNow())
        repo.complete(sets()[0].id, 1150)
        repo.finishFromWatch(900, 1200)
        assertNotNull("that was another workout", repo.activeNow())
        now = 5000
        repo.finishFromWatch(1000, 1400)
        assertEquals("when it was pressed, not when it arrived", 1400L, stats().sessions.single().session.finishedAt)
        repo.start(null)
        repo.finishFromWatch(1000, 1400)
        assertNotNull(repo.activeNow())
    }

    @Test fun heavySetsGetALongerRest() {
        fun set(lb: Double, reps: Int, name: String = "Bench", done: Boolean = true, left: Int? = null) =
            SessionSet(groupId = "", exercise = name, reps = reps, weightLb = lb, completedAt = if (done) 1 else null, repsLeft = left)
        val top = set(225.0, 3)
        assertEquals("the top of a pyramid", listOf(165, 180), listOf(restTargetSec(set(135.0, 12), listOf(top)), restTargetSec(top)))
        assertEquals("few reps at a light weight", 120, restTargetSec(set(135.0, 5), listOf(top)))
        assertEquals("only if that was done", 180, restTargetSec(set(135.0, 5), listOf(set(225.0, 3, done = false), set(225.0, 3, "Squat"))))
        assertEquals("stopping early isn't heavy", 120, restTargetSec(set(225.0, 3, left = 3)))
        assertEquals("even without a rep", 180, restTargetSec(set(225.0, 0), listOf(top)))
    }

    /** The phone's timer and the watch both judge by earlier workouts. */
    @Test fun restTargetsKnowTheHistory() = runBlocking {
        repo.start(null); repo.edit { it + plan("Bench", 315.0, 3) }
        repo.complete(sets()[0].id, 1000); repo.finish()
        repo.start(null); repo.edit { it + plan("Bench", 135.0, 5) + plan("Bench", 275.0, 5) }
        repo.complete(sets()[0].id, 2000)
        assertEquals(120, (phaseAt(2010) as Phase.Resting).targetSec)
        val s = WatchProtocol.state(active())
        assertEquals("275 x 5 would be heavy without the 315 x 3", 180, restTargetSec(sets()[1]))
        assertEquals(PebbleDictionaryItem.UInt16(120) to PebbleDictionaryItem.UInt16(150), s[WatchProtocol.REST_TARGET] to s[50u])
    }

    @Test fun lateStartsLeaveTheSetUnderWayAlone() = runBlocking {
        startPushDay()
        val (a, b, c) = sets()
        repo.edit { sets -> sets.filter { it.id != a.id } }
        repo.complete(b.id, 1050)
        repo.startSet(c.id, 1100)
        repo.startSet(a.id, 1010); repo.startSet(b.id, 1010)
        assertEquals("not for a set that was removed or is done", c.id, (phaseAt(1110) as Phase.Lifting).set.id)
        repo.setNumbers(a.id, 145.0, 6); repo.complete(a.id, 1060, 1010)
        assertEquals("but a removed set that was done after all keeps its numbers", 145.0, sets().single { it.id == a.id }.weightLb, 0.0)
    }

    @Test fun lateSetReachesAFinishedWorkout() = runBlocking {
        startPushDay()
        val (a, b) = sets()
        repo.complete(a.id); repo.finish(); repo.complete(b.id, at = 999)
        val s = stats().sessions.single()
        assertEquals(2, s.workingSets)
        assertEquals(2 * 8 * 135.0, s.volumeLb, 0.0)
    }

    @Test fun recordsCompareWithEarlierWorkoutsOnly() = runBlocking {
        val first = didWorkout(10_000, "Bench", 135.0, 8, 8)
        val heavier = didWorkout(20_000, "Bench", 145.0, 8)
        val lighter = didWorkout(30_000, "Bench", 140.0, 8)
        val pushups = listOf(40_000L to 20, 50_000L to 25).map { (at, reps) -> didWorkout(at, "Push-Up", 0.0, reps) }
        val stats = stats()
        assertTrue("nothing to beat the first time", stats.records(first).isEmpty())
        assertEquals(145.0, stats.records(heavier).single().set.weightLb, 0.0)
        assertTrue(stats.records(lighter).isEmpty())
        assertEquals(25, stats.records(pushups[1]).single().set.reps)
        assertEquals(140.0, stats.last("Bench").single().weightLb, 0.0)
    }

    @Test fun doingAnotherExerciseNext() = runBlocking {
        fun List<SessionSet>.names() = map { it.exercise.take(1) + it.reps }
        repo.start(null)
        repo.edit { plan("Bench", 135.0, 8, 7) + plan("Fly", 50.0, 12, 11) + plan("Press", 95.0, 6, 5, 4) }
        repo.edit { it.withNext(it.find { s -> s.reps == 6 }!!.id) }
        assertEquals("nothing done yet", listOf("P6", "P5", "P4", "B8", "B7", "F12", "F11"), sets().names())
        repo.complete(sets()[0].id)
        repo.startSet(sets()[1].id)
        repo.edit { it.withNext(it.find { s -> s.reps == 11 }!!.id) }
        assertEquals(listOf("F11", "F12", "P6", "P5", "P4", "B8", "B7"), sets().names())
        assertEquals("what is under way is finished first", "P5", listOf(sets().current()!!).names().single())
        assertEquals(PebbleDictionaryItem.Text("Fly"), WatchProtocol.state(active())[21u])
        repo.complete(sets()[3].id)
        assertEquals("F11", listOf(sets().current()!!).names().single())
        assertEquals("the watch goes on from there", PebbleDictionaryItem.Text(sets().current()!!.id), WatchProtocol.state(active())[WatchProtocol.SET_ID])
        sets().take(2).forEach { repo.complete(it.id) }
        assertEquals("then back to what was skipped", "P4", listOf(sets().current()!!).names().single())
        repo.edit { it.withNext(it.last().id) }
        assertEquals("done sets stay where they were", listOf("F11", "F12", "B7", "B8", "P6", "P5", "P4"), sets().names())
        assertEquals("not if it is done", sets(), sets().withNext(sets()[0].id))
    }

    @Test fun aTemplateKeepsItsOrder() {
        val template = plan("Bench", 135.0, 8) + plan("Fly", 50.0, 12) + plan("Press", 95.0, 6)
        val did = plan("Press", 100.0, 6) + plan("Bench", 135.0, 8) + plan("Dip", 0.0, 9)
        assertEquals(listOf("Bench", "Dip", "Press"), did.forTemplate(template).map { it.exercise })
        assertEquals(listOf("Press", "Bench", "Dip"), did.forTemplate().map { it.exercise })
    }

    @Test fun previousLinesUpSetBySet() = runBlocking {
        repo.start(null)
        repo.edit { it + plan("Squat", 225.0, 8, 5, 4) }
        sets().forEach { repo.complete(it.id) }
        repo.finish()
        val group = newExercise("Squat", stats().last("Squat"))
        assertEquals(listOf(8, 5, 4), group.map { stats().previous(it, group)!!.reps })
        val longer = group.withSetAdded(group[0].groupId)
        assertNull(stats().previous(longer.last(), longer))
    }

    @Test fun weeksCountBackFromToday() = runBlocking {
        val sunday = LocalDate.of(2026, 12, 6).atTime(18, 0).toEpochSecond(ZoneOffset.UTC)
        didWorkout(sunday, "Bench", 135.0, 8)
        didWorkout(sunday + 86_400, "Bench", 135.0, 8)
        suspend fun volumes(day: Int) = stats().weeks(3, LocalDate.of(2026, 12, day), ZoneOffset.UTC).map { "${it.start}" to it.volumeLb }
        assertEquals("Sunday to Saturday", listOf("2026-11-22" to 0.0, "2026-11-29" to 0.0, "2026-12-06" to 2160.0), volumes(12))
        assertEquals("a day later", listOf("2026-11-23" to 0.0, "2026-11-30" to 1080.0, "2026-12-07" to 1080.0), volumes(13))
    }

    @Test fun goalsBodyweightAndConditionSurviveARestore() = runBlocking {
        val id = didWorkout(10_000, "Pull-Up", 0.0, 10)
        repo.setCondition(id, Condition.Limited)
        repo.saveBodyweight(Bodyweight("1970-01-01", 180.0))
        repo.setGoal("Lats", Goal.Both); repo.setGoal("Chest", Goal.Size); repo.setGoal("Chest", null)
        val backup = java.io.File(context.cacheDir, "b.db")
        repo.copyTo(backup)
        val other = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val restored = WorkoutRepository(other) { now }
        restored.saveBodyweight(Bodyweight("1970-01-01", 181.0))
        restored.restore(context, backup.readBytes())
        assertEquals(mapOf("Lats" to Goal.Both), restored.goals.first())
        val past = restored.stats.first().sessions.single()
        assertEquals(Condition.Limited, past.session.condition)
        assertEquals("what is on the phone stays", 181.0, past.bodyLb)
        other.close()
    }

    @Test fun searchFindsWordStarts() {
        assertTrue(ExerciseLibrary.matches("Incline Dumbbell Press", "inc press"))
        assertTrue(ExerciseLibrary.matches("Push-Up", "push up"))
        assertFalse(ExerciseLibrary.matches("Leg Press", "inc press"))
        val names = ExerciseLibrary.builtIn.map { it.name }
        assertEquals("no duplicates", names.size, names.toSet().size)
        assertTrue(ExerciseLibrary.builtIn.all { it.muscle in ExerciseLibrary.muscles })
        assertTrue("fits the watch", names.filter { it.toByteArray().size > 24 }.size < 6)
    }

    @Test fun stateMatchesTheWatchProtocol() = runBlocking {
        startPushDay()
        repo.complete(sets()[0].id)
        val s = WatchProtocol.state(active())
        assertEquals(PebbleDictionaryItem.UInt8(4), s[WatchProtocol.SET_COUNT])
        assertEquals("Set 2 of 3", s.string(30u))
        assertEquals(PebbleDictionaryItem.Int32(13500) to PebbleDictionaryItem.Int32(8), s[60u] to s[70u])
        assertEquals("Press", s.string(22u))
        assertEquals("Set 1 of 2", s.string(32u))
        assertEquals("Set 2 of 2", s.string(33u))
        assertEquals(PebbleDictionaryItem.UInt16(restTargetSec(sets()[1])), s[50u])
        assertEquals(PebbleDictionaryItem.UInt32(1000), s[WatchProtocol.REST_START])
        assertEquals(PebbleDictionaryItem.UInt16(restTargetSec(sets()[0])), s[WatchProtocol.REST_TARGET])
        assertEquals(PebbleDictionaryItem.UInt32(0), s[WatchProtocol.STARTED_TS])
        assertTrue("fits the watch inbox", s.values.sumOf { it.size + 8 } + 12 < 1024)
        val third = sets()[2].id
        repo.startSet(third, 1200)
        val lifting = WatchProtocol.state(active())
        assertEquals("the set under way comes first", third, lifting.string(10u))
        assertEquals(PebbleDictionaryItem.UInt32(1200), lifting[WatchProtocol.STARTED_TS])
        assertEquals(PebbleDictionaryItem.UInt32(0), WatchProtocol.state(null)[WatchProtocol.REST_START])
    }

    @Test fun longNamesFitTheWatchBuffer() = runBlocking {
        repo.start(null)
        repo.edit { it + plan("Développé couché haltères incliné 💪💪", 22.5, 8) }
        val name = WatchProtocol.state(active()).string(20u)!!
        assertTrue(name.toByteArray().size <= 24)
        assertTrue("Développé couché haltères".startsWith(name))
        assertEquals(PebbleDictionaryItem.Int32(2250), WatchProtocol.state(active())[60u])
    }

    @Test fun linkPushesChangesAcksAndRecovers() = runBlocking {
        val sender = FakeSender()
        val link = WatchLink(sender, repo, context.getSharedPreferences("t", 0), scope)
        fun pushes() = sender.sent.filter { it[0u] == PebbleDictionaryItem.UInt8(WatchProtocol.STATE_PUSH) }
        suspend fun until(what: String, check: () -> Boolean) =
            try { withTimeout(5000) { while (!check()) delay(20) } } catch (e: Exception) { fail(what) }

        startPushDay(); link.start()
        until("first push") { pushes().isNotEmpty() }
        val first = sets()[0]
        assertEquals(first.id, pushes().last().string(10u))

        repo.complete(first.id); link.acknowledge(first.id)
        until("ack") { sender.sent.any { it[0u] == PebbleDictionaryItem.UInt8(WatchProtocol.ACK) && it.string(10u) == first.id } }
        until("next set pushed") { pushes().last().string(30u) == "Set 2 of 3" }
        assertEquals("what it is judged against, from today", PebbleDictionaryItem.Int32(17100), pushes().last()[80u])
        delay(200)
        val count = pushes().size
        link.acknowledge(first.id); delay(300)
        assertEquals("a duplicate ack does not push again", count, pushes().size)

        sender.result = TransmissionResult.FailedWatchNotConnected
        repo.complete(sets()[1].id)
        until("status") { link.status.value == WatchStatus.NotConnected }
        sender.result = TransmissionResult.Success
        link.resend()
        until("recovers") { link.status.value == WatchStatus.InSync && pushes().last().string(30u) == "Set 3 of 3" }

        val seqs = pushes().map { (it[1u] as PebbleDictionaryItem.Int32).value }
        assertEquals("sequence only rises", seqs.sorted().distinct(), seqs)
    }
}
