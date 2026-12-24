package com.strengthlogger.app

import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.metadata.Metadata
import com.strengthlogger.app.data.*
import com.strengthlogger.app.sync.slumber
import com.strengthlogger.app.ui.line
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.random.Random

class SleepTest {
    private val today = LocalDate.of(2026, 12, 15)
    private val utc = ZoneOffset.UTC
    private fun at(day: Int, hour: Double) = today.minusDays(day.toLong()).atStartOfDay().toEpochSecond(utc) + (hour * 3600).toLong()

    /** From and to in hours of that day, where below zero is the evening before. */
    private fun slept(day: Int, from: Double, to: Double, source: String = "pebble", offset: Int = 0) =
        Slumber(at(day, from) - offset * 3600, at(day, to) - offset * 3600, listOf(at(day, from) - offset * 3600..at(day, to) - offset * 3600), null, offset * 3600, source)
    private fun one(vararg all: Slumber) = nights(all.toList()).single()
    private fun night(day: Int, minutes: Int?, nap: Int = 0, bed: Double = -0.5) =
        SleepNight("${today.minusDays(day.toLong())}", minutes?.let { at(day, bed) }, minutes?.let { at(day, bed) + it * 60 }, minutes, nap, null, 0, "pebble")
    /** The last one is today's. */
    private fun log(vararg minutes: Int?) = SleepLog(minutes.reversed().mapIndexedNotNull { i, it -> it?.let { night(i, it) } })
    private fun state(vararg minutes: Int?) = log(*minutes).on(today)!!

    // ---- What a night is ----

    @Test fun aNightBelongsToTheDayYouWakeUp() {
        assertEquals("$today" to 450, one(slept(0, -0.5, 7.0)).let { it.day to it.minutes })
        assertEquals("after midnight too", "$today", one(slept(0, 0.5, 7.0)).day)
        assertEquals("at 6 in Tokyo it is still yesterday here", "$today", one(slept(0, -1.0, 6.0, offset = 9)).day)
        val night = one(slept(0, -1.0, 6.0, offset = 9))
        assertEquals("on the clock there", 300 to 720, night.bedClock to night.wakeClock)
    }

    @Test fun piecesCloseTogetherAreOne() {
        val night = one(slept(0, -1.0, 2.0), slept(0, 2.75, 7.0))
        assertEquals(435, night.minutes)
        assertEquals(at(0, -1.0) to at(0, 7.0), night.bedAt to night.wokeAt)
        assertEquals("further apart is another sleep", 285 to 180, one(slept(0, -1.0, 2.0), slept(0, 3.25, 8.0)).let { it.minutes to it.napMinutes })
        assertEquals("the same sleep twice", 480, one(slept(0, -1.0, 7.0), slept(0, -1.0, 7.0)).minutes)
    }

    @Test fun napsAreNotNights() {
        assertEquals(480 to 45, one(slept(0, -1.0, 7.0), slept(0, 14.0, 14.75), slept(0, 17.0, 17.25)).let { it.minutes to it.napMinutes })
        assertEquals("the watch was off at night", null to 45, one(slept(0, 14.0, 14.75)).let { it.minutes to it.napMinutes })
        assertEquals("a very bad night is one", 150, one(slept(0, 1.5, 4.0)).minutes)
        assertEquals("but dozing off in the evening isn't", null to 90, one(slept(0, -4.0, -2.5)).let { it.minutes to it.napMinutes })
        assertEquals(emptyList<SleepNight>(), nights(listOf(slept(0, 14.0, 14.25))))
        assertNull("and it says nothing about last night", SleepLog(nights(listOf(slept(0, 14.0, 14.75)))).on(today)!!.night)
    }

    @Test fun whatWasNoNapDoesNotCount() {
        // A nap, and a watch that then lay on a table.
        val day = one(slept(0, -1.0, 6.0), slept(0, 14.0, 14.75), slept(0, 15.5, 17.5))
        assertEquals(420 to 165, day.minutes to day.napMinutes)
        val (nap, table) = SleepLog(listOf(day)).naps(day)
        assertEquals(listOf(45, 120), listOf(nap.minutes, table.minutes))
        val log = SleepLog(listOf(day), listOf(NotNap(table.from + 60, table.to - 120)))
        assertEquals("also if its times changed a little", listOf(true, false), log.naps(day).map { it.counts })
        assertEquals(45, log[today]!!.napMinutes)
        assertEquals(0 to 0, SleepLog(listOf(day), listOf(NotNap(nap.from, table.to))).let { it[today]!!.napMinutes to it.on(today)!!.nap })
        assertEquals("from before the times were kept", 165, SleepLog(listOf(day.copy(naps = ""))).let { assertEquals(emptyList<Nap>(), it.naps(it[today]!!)); it[today]!!.napMinutes })
    }

    @Test fun onlyOneAppCounts() {
        val both = listOf(slept(0, -1.0, 7.0, "phone"), slept(0, -0.5, 6.5, "pebble"))
        assertEquals("phone" to 480, nights(both).single().let { it.source to it.minutes })
        assertEquals("pebble" to 420, nights(both, setOf("pebble")).single().let { it.source to it.minutes })
    }

    @Test fun healthConnectRecords() {
        fun time(hour: Double) = Instant.ofEpochSecond(at(0, hour))
        fun record(vararg stages: Triple<Double, Double, Int>, offset: ZoneOffset? = utc) = SleepSessionRecord(
            time(-1.0), offset, time(7.0), offset, Metadata.manualEntry(), stages = stages.map { (from, to, stage) -> SleepSessionRecord.Stage(time(from), time(to), stage) },
        ).slumber()
        // As the Pebble app writes it: light and deep, with nothing where there was neither.
        val pebble = one(record(Triple(-1.0, 1.0, SleepSessionRecord.STAGE_TYPE_LIGHT), Triple(1.0, 2.5, SleepSessionRecord.STAGE_TYPE_DEEP), Triple(4.0, 7.0, SleepSessionRecord.STAGE_TYPE_LIGHT)))
        assertEquals(390 to 90, pebble.minutes to pebble.stillMinutes)
        assertEquals("without being awake", 420, one(record(Triple(-1.0, 5.0, SleepSessionRecord.STAGE_TYPE_SLEEPING), Triple(5.0, 6.0, SleepSessionRecord.STAGE_TYPE_AWAKE), Triple(6.0, 7.0, SleepSessionRecord.STAGE_TYPE_REM))).minutes)
        assertEquals(480 to null, one(record()).let { it.minutes to it.stillMinutes })
        assertEquals(480, one(record(offset = null)).minutes)
    }

    // ---- Usual, debt and how bad it is ----

    @Test fun usualIsLearned() {
        fun usual(nights: Int, minutes: Int) = SleepLog(List(nights) { night(it, minutes) }).usual(today)
        assertEquals(450, usual(13, 470))
        assertEquals(470, usual(14, 470))
        assertEquals("sleeping in isn't what you need", 480, usual(14, 560))
        assertEquals("to five minutes", 455, usual(14, 453))
        assertEquals("never low, or the debt would go away by itself", 450, usual(30, 360))
        assertEquals("one night changes little", 460, SleepLog(List(20) { night(it, if (it == 0) 200 else 460) }).usual(today))
        assertEquals("only the last 30 days", 450, SleepLog(List(14) { night(it + 25, 475) }).usual(today))
    }

    @Test fun debtIsPaidBack() {
        assertEquals("anything from 7h 30m to 8 hours is enough", 0, state(450, 465, 480, 450).debt)
        assertEquals("only what is missing from that", 60, state(390).debt)
        assertEquals("yours this week", listOf(80, 105, 112, 65), (3L downTo 0).map { log(370, 414, 429, 512).on(today.minusDays(it))!!.debt })
        assertEquals("enough only lets it fade", listOf(130, 130), listOf(450, 480).map { state(300, it).debt })
        assertEquals("more than that pays some back", 100, state(300, 510).debt)
        assertEquals("but not ahead of time", 60, state(600, 600, 390).debt)
        assertEquals("a night that isn't known was enough", state(360, 465, 360).debt, state(360, null, 360).debt)
        assertEquals("a nap pays back too", 100, SleepLog(listOf(night(1, 300), night(0, 470, nap = 40))).on(today)!!.debt)
        assertEquals("also on a day without a night", 100, SleepLog(listOf(night(1, 300), night(0, null, nap = 45))).on(today)!!.debt)
        assertEquals("and saves a short night", 0, SleepLog(listOf(night(0, 420, nap = 30))).on(today)!!.debt)
        assertEquals("what is usual for you doesn't change it", listOf(480, 60), SleepLog(List(20) { night(it, if (it == 0) 390 else 480) }).on(today)!!.let { listOf(it.usual, it.debt) })
        assertNull(SleepLog(listOf(night(8, 300))).on(today))
        assertNull(SleepLog().on(today))
    }

    @Test fun debtFades() {
        fun after(days: Int) = state(180, *IntArray(days) { 465 }.toTypedArray()).debt
        assertEquals("without dropping off after a week", listOf(270, 115, 99, 37, 0), listOf(0, 6, 7, 14, 28).map(::after))
        fun nights(minutes: Int) = listOf(120, 180, 300).map { most -> (1..30).firstOrNull { state(*Array(it) { minutes }).debt >= most } }
        assertEquals("of 6 hours", listOf(2, 3, 5), nights(360))
        assertEquals("of 6 and a half", listOf(3, 4, 8), nights(390))
        assertEquals("of 7", listOf(6, 12, null), nights(420))
        assertEquals("of 7 and a quarter", listOf(null, null, null), nights(435))
    }

    @Test fun levels() {
        fun last(minutes: Int) = state(460, 460, minutes).level
        assertEquals(listOf(391, 390, 389, 361, 360, 301, 300).map { it to when { it >= 390 -> SleepLevel.Fine; it > 360 -> SleepLevel.Mild; it > 300 -> SleepLevel.Short; else -> SleepLevel.Severe } },
            listOf(391, 390, 389, 361, 360, 301, 300).map { it to last(it) })
        fun debt(minutes: Int) = SleepState(450, 0, 450, minutes).level
        assertEquals(listOf(SleepLevel.Fine, SleepLevel.Mild, SleepLevel.Mild, SleepLevel.Short, SleepLevel.Short, SleepLevel.Severe), listOf(120, 121, 179, 180, 299, 300).map(::debt))
        assertEquals("the same distance from another usual", listOf(SleepLevel.Mild, SleepLevel.Short, SleepLevel.Severe), listOf(391, 390, 330).map { SleepState(it, 0, 480, 0).level })
        assertEquals("a nap helps the same day", SleepLevel.Mild, SleepState(330, 45, 450, 45).level)
        assertEquals("the watch was off", SleepLevel.Fine, state(460, null).level)
        assertEquals("five nights of 5h 30m", SleepLevel.Severe, state(330, 330, 330, 330, 330).level)
        assertTrue(state(330, 330, 330, 330, 330).byDebt)
        assertFalse(state(460, 320).byDebt)
    }

    /** Nights like yours shouldn't set anything off. */
    @Test fun ordinarySleepIsQuiet() {
        val chance = Random(7)
        fun gauss() = List(12) { chance.nextDouble() }.sum() - 6
        for ((spread, most) in listOf(25 to 0.01, 40 to 0.06)) {
            val all = List(4000) { night(it, (460 + spread * gauss()).toInt()) }
            val logs = (0..3900).map { i -> SleepLog(all.subList(i, i + 30)).on(today.minusDays(i.toLong()))!!.level }
            val short = logs.count { it >= SleepLevel.Short } / logs.size.toDouble()
            println("SIM sleep ±$spread: short or worse %.3f, severe %.4f".format(short, logs.count { it == SleepLevel.Severe } / logs.size.toDouble()))
            assertTrue("$spread $short", short <= most)
        }
    }

    @Test fun whenToGoToBed() {
        // To bed at 11 PM, up at 7 AM, and 20 minutes of that awake.
        fun nights(count: Int, minutes: Int = 460) = List(count) { SleepNight("${today.minusDays(it.toLong())}", at(it, -1.0), at(it, 7.0), minutes, 0, null, 0, "pebble") }
        val rested = SleepLog(nights(7))
        assertEquals("for 8h to 7h 30m", Tonight(280, 310, 0, false), rested.tonight(today, false))
        assertEquals("the early end", Tonight(280, 280, 0, true), rested.tonight(today, true))
        assertNull(SleepLog(nights(6)).tonight(today, false))
        // The night in the middle still had 20 awake.
        fun after(minutes: Int) = SleepLog(listOf(nights(1, minutes).single()) + nights(8).drop(1))
        assertEquals("as much as there is", Tonight(260, 290, 20, false), after(430).tonight(today, false))
        assertEquals("but not too early", Tonight(250, 280, 30, false), after(300).tonight(today, false))
        assertEquals(Tonight(250, 250, 30, true), after(300).tonight(today, true))
    }

    @Test fun howRegular() {
        val regular = SleepLog(List(7) { night(it, 460, bed = if (it % 2 == 0) -0.75 else -0.25) })
        assertEquals(Steady(330 - 2, 16), regular.bedtime(today))
        assertNull(SleepLog(List(4) { night(it, 460) }).bedtime(today))
        assertEquals(1, SleepLog(List(4) { night(it, 460) }).untilAverage(today))
        assertTrue(regular.bedtime(today)!!.isSteady)
        // In minutes after midnight.
        fun beds(vararg at: Int) = SleepLog(at.mapIndexed { i, it -> night(i, 460, bed = it / 60.0) }).bedtime(today)!!
        val week = beds(-60, 40, -20, 0, -50, 30, 150)
        assertEquals(Triple(71, false, true), Triple(week.give, week.isSteady, week.isIrregular))
        val rest = beds(-60, 40, -20, 0, -50, 30, 10)
        assertEquals("without the late one, still to aim for", Triple(38, false, false), Triple(rest.give, rest.isSteady, rest.isIrregular))
        assertEquals(460, regular.average(today.minusDays(6), today))
        assertNull(regular.average(today.minusDays(60), today.minusDays(50)))
    }

    @Test fun fourWeeks() {
        // Longer every week further back, and to bed earlier.
        val log = SleepLog(List(28) { night(it, 420 + it / 7 * 10, bed = -it / 7 * 0.5) })
        val weeks = log.weeks(today)
        assertEquals(listOf(420, 430, 440, 450), weeks.map { it.minutes })
        assertEquals("the first has none before it", listOf(-10, -10, -10, null), weeks.map { it.change })
        assertEquals(listOf(360, 330, 300, 270), weeks.map { it.bed })
        assertEquals(today.minusDays(6) to today, weeks[0].let { it.from to it.to })
        assertEquals(today.minusDays(27), weeks.last().from)
        assertEquals("only the last 7 days, or all of them", 420 to 435, log.usually(today) to log.usually(today, SLEEP_ALL))
        val few = SleepLog(List(9) { night(it, 460) })
        assertNull("two nights don't make a week", few.weeks(today)[1].minutes)
        assertNull(few.weeks(today)[0].change)
        assertNull("nor nine four weeks", few.usually(today, SLEEP_ALL))
        assertEquals(460, SleepLog(List(10) { night(it, 460) }).usually(today, SLEEP_ALL))
    }

    /** Said of a workout only if it could explain something. */
    @Test fun trendsAreMoreThanUpsAndDowns() {
        fun by(vararg minutes: Int) = SleepLog(minutes.mapIndexed { i, m -> night(i, m) }).trend(today) { it.minutes }
        val usual = listOf(450, 460, 440, 455, 445, 450, 450).toIntArray()
        assertEquals(-40, by(410, 420, 400, 415, 405, 410, 410, *usual))
        assertNull("too little", by(435, 445, 425, 440, 430, 435, 435, *usual))
        assertNull("all over the place", by(300, 520, 330, 540, 310, 500, 370, *usual))
        assertNull("too few nights", by(410, 420, 400, 415, 405, 410, 410, 450, 450))
        fun debt(vararg minutes: Int) = SleepLog(minutes.mapIndexed { i, m -> night(i, m) }).debtTrend(today)
        assertTrue(debt(*IntArray(7) { 400 }, *usual)!! > 60)
        assertTrue(debt(*usual, *IntArray(7) { 400 })!! < -60)
        assertNull(debt(*usual, *usual))
        assertEquals("from the first night on", 9, SleepLog(listOf(night(8, 450), night(0, 460))).course(today) { 1 }.size)
    }

    @Test fun workoutsOnlySayItWhenItWasShort() {
        assertNull(SleepState(458, 0, 460, 0).line())
        assertNull("mild", SleepState(380, 0, 460, 0).line())
        assertNull(SleepState(null, 0, 460, 60).line())
        assertEquals("Slept 5h 10m, 2h 30m less than usual", SleepState(310, 0, 460, 150).line())
        assertEquals("3h 20m of sleep debt", SleepState(450, 0, 460, 200).line())
        assertEquals("Slept 5h 10m, 2h 30m less than usual, 4h of sleep debt", SleepState(310, 0, 460, 240).line())
    }

    // ---- Today ----

    private fun sets(vararg names: String) = names.flatMap { name -> List(3) { SessionSet(groupId = name, exercise = name, reps = 8, weightLb = 100.0) } }
    private fun template(id: String, vararg names: String) = TemplateWithSets(Template(id, id), sets(*names).mapIndexed { i, set -> set.toTemplateSet(id, i) })
    private fun lift(daysAgo: Int, vararg names: String, id: String = "x") =
        PastSession(Session("$id$daysAgo", id, at(daysAgo, 18.0), at(daysAgo, 19.0), id), sets(*names).mapIndexed { i, set -> set.copy(completedAt = at(daysAgo, 18.0) + i, repsLeft = 1) })
    private fun ride(daysAgo: Int, min: Int = 60) = Activity(daysAgo + 100L, "Ride", "", at(daysAgo, 12.0), min * 60, 40_000.0, 0.0)
    private val upper = template("Upper", "Bench Press", "Barbell Row")
    private val legs = template("Legs", "Back Squat", "Romanian Deadlift", "Leg Press")
    private val arms = template("Arms", "Barbell Curl", "Triceps Pushdown")
    private fun goals(vararg kinds: Kind) = Sports(goals = kinds.associateWith { usualGoal(it) })
    private fun plan(sleep: SleepLog, sports: Sports, done: List<Activity>, past: List<PastSession>, vararg templates: TemplateWithSets) =
        Stats(past).todayPlan(templates.toList(), ExerciseLibrary.builtIn, emptyMap(), done, sports, today, utc, sleep)

    @Test fun mildOnlyMovesCloseCalls() {
        val heavy = template("Heavy", "Bench Press")
        val light = template("Light", "Dumbbell Fly")
        fun first(sleep: SleepLog, vararg all: TemplateWithSets) = plan(sleep, Sports(), emptyList(), listOf(lift(4, "Bench Press")), *all).let { (it.first as Proposal.Lift).next.template.template.id to it.sleep }
        assertEquals("Heavy" to null, first(SleepLog(), heavy, light))
        assertEquals("Heavy" to null, first(log(460), heavy, light))
        assertNull("nothing is said of it", first(log(460, 375), heavy, light).second)
        assertEquals("a lighter one once it is short", "Light", first(log(460, 310), heavy, light).first)
        assertEquals("unless it does far less for you", "Legs", first(log(460, 310), legs, arms).first)
    }

    @Test fun shortMakesRidesEasyAndLeavesSportsUntilTheyAreDue() {
        val riding = plan(log(460, 340), goals(Kind.Ride, Kind.Hike), listOf(ride(1)), listOf(lift(3, "Bench Press")), upper)
        assertEquals(EasyBecause.Sleep, (riding.second as Proposal.Sport).up.easy)
        assertEquals(340, riding.sleep!!.night)
        val climbing = goals(Kind.Climb)
        fun climbed(daysAgo: Int) = Activity(50, "RockClimbing", "", at(daysAgo, 12.0), 3600, 0.0, 0.0)
        val want = climbing.copy(goals = mapOf(Kind.Climb to SportGoal(Kind.Climb, 2.0, 7)))
        assertTrue(plan(log(460), want, listOf(climbed(4)), emptyList(), upper).second is Proposal.Sport)
        assertEquals(RestBecause.Sleep, (plan(log(340), want, listOf(climbed(4)), emptyList(), upper).second as Proposal.Rest).why)
        assertTrue("it has been too long", plan(log(340), want, listOf(climbed(8)), emptyList(), upper).first is Proposal.Sport)
    }

    @Test fun severeLeavesOnlyRecovery() {
        for (sleep in listOf(log(460, 290), log(330, 330, 330, 330, 330))) {
            val plan = plan(sleep, goals(Kind.Ride, Kind.Climb), listOf(ride(9)), listOf(lift(9, "Bench Press")), upper, legs)
            assertEquals("even with all of them overdue", Proposal.Rest(true, RestBecause.Sleep), plan.first)
            assertNull(plan.second)
            assertEquals("still there to start", 2, plan.others.size)
            assertEquals(SleepLevel.Severe, plan.sleep!!.level)
        }
        assertEquals("without any sports", Proposal.Rest(false, RestBecause.Sleep), plan(log(250), Sports(), emptyList(), emptyList(), upper).first)
    }

    /** Twelve weeks of doing what it says, sleeping badly now and then. */
    @Test fun followingItWithBadNights() {
        val chance = Random(3)
        val nights = List(120) { i -> night(i - 90, if (chance.nextInt(9) == 0) 240 + chance.nextInt(100) else 430 + chance.nextInt(60)) }
        val log = SleepLog(nights)
        fun yoga(daysAgo: Int) = PastSession(Session("y$daysAgo", "Yoga", at(daysAgo, 12.0), at(daysAgo, 13.0)), listOf(Yoga.set(60).copy(completedAt = at(daysAgo, 13.0), effort = Effort.Easy)))
        var past = listOf(yoga(5))
        var rides = listOf(ride(2))
        val names = mapOf("Upper" to arrayOf("Bench Press", "Barbell Row"), "Legs" to arrayOf("Back Squat", "Romanian Deadlift", "Leg Press"), "Arms" to arrayOf("Barbell Curl", "Triceps Pushdown"))
        val did = (0 until 84).map { n ->
            val plan = Stats(past).todayPlan(listOf(upper, legs, arms), ExerciseLibrary.builtIn, emptyMap(), rides, goals(Kind.Ride, Kind.Yoga), today.plusDays(n.toLong()), utc, log)
            when (val first = plan.first) {
                is Proposal.Lift -> first.next.template.template.id.also { past = listOf(lift(-n, *names.getValue(it), id = it)) + past }
                is Proposal.Sport -> "${first.up.goal.sport}".also { if (it == "Ride") rides = listOf(ride(-n)) + rides else past = listOf(yoga(-n)) + past }
                else -> "rest"
            }
        }
        val counts = did.groupingBy { it }.eachCount()
        println("SIM plan with sleep $counts")
        assertEquals(setOf("Upper", "Legs", "Arms", "Ride", "Yoga", "rest"), counts.keys)
        assertTrue("$counts", counts.getValue("Legs") >= 8 && counts.getValue("rest") <= 20)
    }
}
