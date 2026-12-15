package com.strengthlogger.app

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.strengthlogger.app.data.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.random.asJavaRandom

/**
 * Months of training by made-up lifters whose real strength is known, to see whether what the app
 * says about them is true. Good and bad days vary by 2%, and reps left is a rep off a third of the time.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class LongTermTest {
    private val day = 86_400L
    private val start = 1_800_000_000L

    private class Visit(val stats: Stats, val now: Long, val week: Double, val form: Form, val trueChange: Double, val added: Boolean, val missed: Boolean)

    /** [gain] is the true progress per week, given the week. Adds weight whenever the app says so, if [follows]. */
    private fun train(
        seed: Int, weeks: Int, every: Int, names: List<String> = listOf("Bench Press", "Barbell Row"), follows: Boolean = true,
        noise: Double = 0.02, top: Double = 200.0, reps: Int = 8, gain: (Double) -> Double,
    ): List<Visit> {
        val random = Random(seed)
        val gauss = random.asJavaRandom()
        val plan = names.associateWith { top }.toMutableMap()
        var strength = top * (1 + (reps + 1.5) / 30)  // one or two left to begin with
        val sessions = ArrayDeque<PastSession>()
        val truths = ArrayDeque<Pair<Long, Double>>()
        val visits = mutableListOf<Visit>()
        var at = start
        var last = start
        while (at < start + weeks * 7 * day) {
            val week = (at - start) / (7.0 * day)
            strength *= (1 + gain(week)).pow((at - last) / (7.0 * day))
            last = at
            val today = strength * (1 + noise * gauss.nextGaussian())
            val added = sessions.isNotEmpty() && names.any { plan[it]!! > sessions.first().sets.filter { s -> s.exercise == it }.maxOf { s -> s.weightLb } }
            var missed = false
            var clock = at
            val sets = names.flatMap { name ->
                listOf(0.7, 0.85, 1.0).map { share ->
                    val lb = (plan[name]!! * share / 5).roundToInt() * 5.0
                    val possible = floor(30 * (today / lb - 1)).toInt().coerceAtLeast(1)
                    val did = minOf(reps, possible)
                    if (share == 1.0 && did < reps) missed = true
                    val slip = random.nextInt(6).let { if (it == 0) -1 else if (it == 1) 1 else 0 }
                    clock += 240
                    SessionSet(groupId = name, exercise = name, reps = did, weightLb = lb, startedAt = clock - 40, completedAt = clock,
                        repsLeft = (possible - did + slip).coerceIn(0, MORE_REPS_LEFT))
                }
            }
            val past = PastSession(Session("$at", "W", at, clock, null), sets)
            val before = truths.filter { at - it.first <= 42 * day }
            val weights = before.map { 0.5.pow((at - it.first) / (14.0 * day)) }
            val usual = before.indices.sumOf { before[it].second * weights[it] } / weights.sum()
            truths.addFirst(at to today)
            sessions.addFirst(past)
            val stats = Stats(sessions.toList())
            visits += Visit(stats, at + 3600, week, stats.form(past), today / usual - 1, added, missed)
            if (follows) for (name in names) stats.ready(name, emptyList(), at + 3600)?.let { plan[name] = it.weightLb }
            at += every * day
        }
        return visits
    }

    private fun share(visits: List<Visit>, what: (Visit) -> Boolean) = visits.count(what).toDouble() / visits.size

    private val Visit.flat get() = stats.plateau("Bench Press", now) != null

    /** With the rule it started with, three weeks and four workouts, 66% of the steady ones got a false alarm. */
    @Test fun noProgressIsRarelyWrong() {
        for (every in listOf(7, 4)) {
            val steady = (1..100).map { train(it, 26, every) { 0.01 } }
            assertTrue("gaining 1% a week, every $every days", steady.count { run -> run.any { it.flat } } <= 20)
            assertTrue(share(steady.flatten()) { it.flat } < 0.02)
            val slow = (1..100).flatMap { train(it, 26, every) { 0.005 } }
            assertTrue("gaining half a percent a week", share(slow) { it.flat } < 0.2)
        }
    }

    @Test fun aRealStallIsFound() {
        for (every in listOf(7, 4)) {
            val delays = (1..100).map { seed ->
                val run = train(seed, 30, every) { if (it < 10) 0.01 else 0.0 }
                run.firstOrNull { it.week >= 10 && it.flat }?.let { it.week - 10 } ?: 99.0
            }.sorted()
            assertTrue("half of them within 7 weeks, not ${delays[50]}", delays[50] <= 7)
            assertTrue("nearly all within 12 weeks, not ${delays[90]}", delays[90] <= 12)
            val losing = (1..100).flatMap { train(it, 26, every) { -0.01 } }.filter { it.week >= 8 }
            assertTrue("getting weaker", share(losing) { it.flat } > 0.95)
        }
    }

    @Test fun strongerThanUsualIsTrue() {
        for (gain in listOf(-0.005, 0.0, 0.01)) {
            val judged = (1..100).flatMap { train(it, 26, 7) { gain } }.filter { it.week >= 3 }
            val off = judged.map { it.form.overall!! - it.trueChange }
            assertTrue("off by ${off.map { abs(it) }.average()} on average", off.map { abs(it) }.average() < 0.0125)
            assertTrue("leans ${off.average()}", abs(off.average()) < 0.005)
            val clear = judged.filter { abs(it.trueChange) >= 0.03 }
            assertTrue("a clear change points the right way", share(clear) { it.form.overall!! * it.trueChange > 0 } > 0.97)
        }
        assertTrue("says nothing before the fourth workout", (1..20).all { seed -> train(seed, 3, 7) { 0.0 }.all { it.form.overall == null } })
    }

    @Test fun readyKeepsUpWithProgress() {
        // It may ask for a little more than you have, but that must not add up over time.
        for (every in listOf(7, 4)) for (gain in listOf(0.0, 0.005, 0.01)) for (weeks in listOf(26, 78)) {
            val lifted = (1..100).map { train(it, weeks, every) { gain }.last().stats.last("Bench Press").maxOf { s -> s.weightLb } / 200 }.average()
            val ahead = lifted / (1 + gain).pow(weeks - 0.5) - 1
            assertTrue("every $every days at $gain, $weeks weeks: ahead by $ahead", ahead in -0.03..0.055)
        }
        val added = (1..100).flatMap { train(it, 26, 7) { 0.01 } }.filter { it.added }
        assertTrue("the planned reps mostly still work", share(added) { it.missed } < 0.15)
    }

    // ---- Through the database ----

    /** From September to the end of March in New York, so over both clock changes. */
    @Test fun halfAYearThroughTheDatabase() = runBlocking {
        val zone = ZoneId.of("America/New_York")
        val context = ApplicationProvider.getApplicationContext<Context>()
        fun database() = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        var now = 0L
        val db = database()
        val repo = WorkoutRepository(db) { now }
        fun plan(name: String, lb: Double) = newExercise(name, List(3) { SessionSet(groupId = "", exercise = name, reps = 8, weightLb = lb) })
        repo.saveTemplate("a", "Upper", plan("Bench Press", 200.0) + plan("Barbell Row", 150.0))
        repo.saveTemplate("b", "Legs", plan("Back Squat", 250.0) + plan("Lying Leg Curl", 100.0))
        repo.setGoal("Chest", Goal.Maintain)
        repo.setGoal("Triceps", Goal.Maintain)
        repo.setGoal("Quads", Goal.Maintain)

        val first = LocalDate.of(2026, 9, 1)
        val trained = mutableListOf<Triple<LocalDate, String, Int>>()  // what was done, kept apart from the app
        val benched = mutableListOf<Double>()
        for (n in 0 until 7 * 30) {
            val date = first.plusDays(n.toLong())
            val template = when { date.dayOfWeek.value == 2 -> "a"; date.dayOfWeek.value == 5 && n !in 100..120 -> "b"; else -> continue }
            now = date.atTime(if (n % 2 == 0) 23 else 6, 15).atZone(zone).toEpochSecond()
            repo.start(template)
            val tired = n / 7 % 10 == 5
            if (tired) repo.edit { sets -> sets.map { it.copy(weightLb = it.weightLb * 0.8) } }
            val id = repo.activeNow()!!.session.id
            repo.activeNow()!!.sets.forEach { set ->
                now += 150
                repo.startSet(set.id)
                now += 40
                // Bench Press always has two left, so it goes up every time. The curl never gets anywhere.
                repo.complete(set.id, repsLeft = if (set.exercise == "Lying Leg Curl") 0 else 2)
            }
            now += 300
            repo.finish()
            if (tired) repo.setCondition(id, Condition.Fatigued)
            trained += Triple(date, template, 6)

            val stats = repo.stats.first()
            assertEquals(trained.size, stats.sessions.size)
            for ((i, week) in stats.weeks(12, date, zone).reversed().withIndex()) {
                val days = date.minusDays(i * 7L + 6)..date.minusDays(i * 7L)
                assertEquals("$date, week $i", trained.filter { it.first in days }.sumOf { it.third }, week.hardSets)
            }
            fun sets(of: String, back: Long) = trained.count { it.second == of && it.first in date.minusDays(back + 6)..date.minusDays(back) } * 3
            val low = buildSet {
                if (date >= first.plusDays(13)) {
                    if (listOf(0L, 7L).none { sets("a", it) >= 4 }) add("Chest")      // three a week is one short
                    if (listOf(0L, 7L).none { sets("a", it) / 2.0 >= 4 }) add("Triceps")
                    if (listOf(0L, 7L).none { sets("b", it) >= 4 }) add("Quads")
                }
            }
            assertEquals("$date", low, stats.neglected(repo.goals.first(), ExerciseLibrary.builtIn, date, zone))

            val ready = stats.ready("Bench Press", repo.templates.first(), now)
            if (template == "a") {
                assertEquals("$date: a tired day isn't a reason to add", !tired, ready != null)
                if (ready != null) {
                    benched += ready.weightLb
                    repo.setTemplateNumbers(ready.setId!!, ready.weightLb, ready.reps)
                    assertNull("once it is used, it is gone", repo.stats.first().ready("Bench Press", repo.templates.first(), now))
                }
            }
        }
        assertTrue("goes up every time: $benched", benched.zipWithNext().all { (a, b) -> b > a } && benched.size >= 25)

        val stats = repo.stats.first()
        assertNull(stats.plateau("Bench Press", now))
        assertEquals(Plateau(8, easy = false), stats.plateau("Lying Leg Curl", now)?.copy(weeks = 8))
        assertTrue(stats.form(stats.sessions.first { it.session.name == "Upper" }).byExercise.getValue("Bench Press") > 0.02)
        assertEquals(0.0, stats.form(stats.sessions.first { it.session.name == "Legs" }).byExercise.getValue("Lying Leg Curl"), 0.0001)
        assertEquals(150, stats.usualRest("Bench Press", now)?.first)

        // All of it survives a new phone.
        val file = File(context.cacheDir, "half-a-year.db")
        repo.copyTo(file)
        val other = database()
        val restored = WorkoutRepository(other) { now }
        restored.restore(context, file.readBytes())
        val again = restored.stats.first()
        assertEquals(stats.sessions, again.sessions)
        for (name in stats.exercises) {
            assertEquals(stats.plateau(name, now), again.plateau(name, now))
            assertEquals(stats.ready(name, repo.templates.first(), now)?.weightLb, again.ready(name, restored.templates.first(), now)?.weightLb)
        }
        db.close()
        other.close()
    }
}
