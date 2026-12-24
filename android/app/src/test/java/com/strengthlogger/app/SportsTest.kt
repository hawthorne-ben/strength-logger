package com.strengthlogger.app

import com.strengthlogger.app.data.*
import com.strengthlogger.app.ui.why
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class SportsTest {
    private val today = LocalDate.of(2026, 12, 15)
    private val utc = ZoneOffset.UTC
    private fun at(daysAgo: Int, hour: Int = 12) = today.minusDays(daysAgo.toLong()).atTime(hour, 0).toEpochSecond(utc)
    private var id = 1L
    private fun ride(daysAgo: Int, min: Int, up: Double = 0.0, kj: Double? = null, km: Double = 40.0, watts: Int? = null, sport: String = "Ride", commute: Boolean = false, own: Boolean? = null) =
        Activity(id++, sport, "", at(daysAgo), min * 60, km * 1000, up, kj, watts = watts, commute = commute, ownCommute = own)
    private fun typed(daysAgo: Int, min: Int, effort: Effort, kind: Kind = Kind.Ride) = Cardio(kind = kind, indoor = kind == Kind.Ride, startedAt = at(daysAgo), minutes = min, effort = effort)
    private fun own(vararg all: Cardio, sports: Sports = Sports()) = emptyList<Activity>().withOwn(sports.copy(cardio = all.toList()), utc)

    private fun sets(vararg names: String) = names.flatMap { name -> List(3) { SessionSet(groupId = name, exercise = name, reps = 8, weightLb = 100.0) } }
    private fun template(id: String, vararg names: String) = TemplateWithSets(Template(id, id), sets(*names).mapIndexed { i, set -> set.toTemplateSet(id, i) })
    private fun climbs(id: String) = TemplateWithSets(Template(id, id), listOf(SessionSet(groupId = "c", exercise = "Bouldering", reps = 0, weightLb = 0.0, grade = "V2").toTemplateSet(id, 0)))
    private fun lift(daysAgo: Int, vararg names: String, id: String = "x") =
        PastSession(Session("$id$daysAgo", id, at(daysAgo, 18), at(daysAgo, 19), id), sets(*names).mapIndexed { i, set -> set.copy(completedAt = at(daysAgo, 18) + i, repsLeft = 1) })
    private fun climbed(daysAgo: Int, hard: Int, id: String = "b") = PastSession(Session("$id$daysAgo", id, at(daysAgo), at(daysAgo) + 3600, id),
        List(hard) { SessionSet(groupId = "c", exercise = "Bouldering", reps = 0, weightLb = 0.0, grade = "V4", climbEffort = Effort.Hard, completedAt = at(daysAgo) + it) })

    private val upper = template("Upper", "Bench Press", "Barbell Row")
    private val legs = template("Legs", "Leg Press", "Lying Leg Curl")
    private val squats = template("Squats", "Back Squat", "Leg Extension")
    private val goals = Sports(goals = listOf(usualGoal(Kind.Ride), usualGoal(Kind.Climb)).associateBy { it.sport })
    private val riding = goals.copy(goals = goals.goals - Kind.Climb)
    private fun plan(past: List<PastSession>, done: List<Activity>, vararg templates: TemplateWithSets, sports: Sports = goals) =
        Stats(past.sortedByDescending { it.session.startedAt }).todayPlan(templates.toList(), ExerciseLibrary.builtIn, emptyMap(), done, sports, today, utc)
    private val Proposal?.name get() = when (this) {
        is Proposal.Lift -> next.template.template.id
        is Proposal.Sport -> "${up.goal.sport}${if (up.easy != null) " easy" else ""}"
        is Proposal.Rest -> if (ride) "Easy or rest" else "Rest"
        null -> null
    }

    @Test fun commutesAreShortOrMarked() {
        assertTrue(ride(0, 20, km = 6.0).isCommute)
        assertFalse("too far", ride(0, 40, km = 17.0).isCommute)
        assertFalse("too long", ride(0, 50, km = 10.0).isCommute)
        assertFalse("too high", ride(0, 40, 320.0, km = 10.0).isCommute)
        assertFalse("too hard", ride(0, 40, kj = 450.0, km = 15.0).isCommute)
        assertTrue("Strava says so", ride(0, 90, commute = true).isCommute)
        assertFalse("you say not", ride(0, 20, km = 6.0, commute = true, own = false).isCommute)
        assertTrue(ride(0, 90, own = true).isCommute)
        assertFalse(ride(0, 20, km = 6.0, sport = "VirtualRide").isCommute)
        assertFalse(ride(0, 20, km = 0.0).copy(indoor = true, commute = true).isCommute)
        assertFalse(ride(0, 20, km = 6.0, sport = "Run").isCommute)
        assertFalse(own(typed(0, 30, Effort.Easy)).single().isCommute)
    }

    @Test fun aBigDay() {
        fun big(vararg rides: Activity) = Stats().isBigDay(today, rides.toList(), ExerciseLibrary.builtIn, zone = utc)
        assertTrue(big(ride(0, 150, 900.0)))
        assertFalse(big(ride(0, 60)))
        assertFalse("that was yesterday", big(ride(1, 150, 900.0)))
        assertTrue("two together", big(ride(0, 100), ride(0, 100)))
    }

    @Test fun theWorkoutUnderWayCountsAsYouGo() {
        val past = lift(0, "Bench Press")
        fun today(done: Int) = Stats(listOf(lift(1, "Bench Press"))).with(ActiveWorkout(past.session.copy(finishedAt = null), past.sets.mapIndexed { i, set -> if (i < done) set else set.copy(completedAt = null) }))
            .loadByDay(emptyList(), ExerciseLibrary.builtIn, zone = utc)[today]
        assertNull(today(0))
        assertEquals(today(3)!! / 3, today(1)!!, 1e-9)
    }

    @Test fun loadOfEachSport() {
        assertEquals(27.0, ride(0, 60).load(), 0.1)
        assertEquals(94.5, ride(0, 150, 900.0).load(), 0.1)
        assertEquals(50.0, ride(0, 60, kj = 900.0).load(), 0.1)
        assertEquals("an hour at your limit", 65.0, ride(0, 60, kj = 900.0, watts = 250).load(250), 0.1)
        assertEquals("no limit known", 50.0, ride(0, 60, kj = 900.0, watts = 250).load(null), 0.1)
        assertEquals(60.0, ride(0, 150, 750.0, sport = "Hike").load(), 0.1)
        assertEquals(52.5, ride(0, 45, 100.0, sport = "Run").load(), 0.1)
        assertArrayEquals(doubleArrayOf(22.5, 31.5, 42.75), Effort.entries.map { own(typed(0, 45, it)).single().load() }.toDoubleArray(), 0.001)
        val known = ExerciseLibrary.builtIn.associateBy { it.name.lowercase() }
        fun set(name: String) = known[name.lowercase()].loadPerSet()
        for ((name, load) in listOf("Deadlift" to 8.3, "Leg Press" to 7.0, "Back Squat" to 6.4, "Back Extension" to 4.2, "Seated Cable Row" to 4.1, "Lat Pulldown" to 3.6,
            "Leg Extension" to 3.5, "Bench Press" to 3.1, "Lying Leg Curl" to 2.6, "Triceps Pushdown" to 2.0, "Barbell Curl" to 1.8, "Tibialis Raise" to 1.4,
            "Burpee" to 7.0, "Something Else" to 1.6)) assertEquals(name, load, set(name), 0.06)
        assertEquals(25.0, climbed(1, 5).load(known), 0.0)
        assertEquals("from Strava", 15.0, ride(0, 60, sport = "RockClimbing").load(), 0.0)
    }

    @Test fun closerToFailureIsMoreStrain() {
        val known = ExerciseLibrary.builtIn.associateBy { it.name.lowercase() }
        fun load(exercise: String, vararg sets: Pair<Int, Int?>) = PastSession(Session("s", "s", at(0), at(0) + 3600), sets.mapIndexed { i, (lb, left) ->
            SessionSet(groupId = "g", exercise = exercise, reps = 8, weightLb = lb.toDouble(), completedAt = at(0) + i, repsLeft = left) }).load(known) / known[exercise.lowercase()].loadPerSet()
        assertEquals(listOf(1.1, 1.1, 1.0, 0.9, 0.5, 1.0), listOf(0, 1, 2, 3, 4, null).map { load("Bench Press", 200 to it) }.map { Math.round(it * 100) / 100.0 })
        assertEquals("a warm-up is a little", 0.125 + 0.25 + 1, load("Bench Press", 50 to 4, 100 to 4, 200 to 2), 1e-9)
        assertEquals("without any weight", 0.5 + 1.1, load("Push-Up", 0 to 4, 0 to 0), 1e-9)
    }

    @Test fun whatTiresTheLegs() {
        fun days(one: Activity) = (0L..3L).count { one.strainOn(one.date(utc).plusDays(it), utc).isNotEmpty() }
        assertEquals("long and flat", 0, days(ride(0, 200, 200.0, 700.0)))
        assertEquals(1, days(ride(0, 90, 300.0, 900.0)))
        assertEquals(1, days(ride(0, 90, 500.0)))
        assertEquals(2, days(ride(0, 150, 950.0)))
        assertEquals(2, days(ride(0, 150, 300.0, 1500.0)))
        assertEquals("a commute never does", 0, days(ride(0, 90, 500.0, own = true)))
        assertEquals(listOf(0, 0, 1), Effort.entries.map { days(own(typed(0, 60, it)).single()) })
        assertEquals(1, days(own(typed(0, 75, Effort.Moderate)).single()))
        assertEquals(setOf("Quads", "Calves", "Tibialis"), ride(0, 45, sport = "Run").strainOn(today, utc))
        assertEquals(0, days(ride(0, 44, sport = "Run")))
        assertEquals(1, days(ride(0, 100, 500.0, sport = "Hike")))
        assertEquals(0, days(ride(0, 100, 100.0, sport = "Hike")))
        assertEquals("not before it happened", emptySet<String>(), ride(0, 150, 950.0).strainOn(today.minusDays(1), utc))
    }

    @Test fun typedInRidesAreNotCountedTwice() {
        val spin = typed(0, 45, Effort.Easy)
        fun both(vararg strava: Activity, mine: Cardio = spin) = strava.toList().withOwn(Sports(cardio = listOf(mine)), utc)
        assertEquals(2, both(ride(1, 45)).size)
        fun trainer(min: Int) = ride(0, min).copy(indoor = true)
        assertEquals("recorded too", null, both(trainer(47)).single().logged)
        assertEquals("without distance", 1, both(ride(0, 47, km = 0.0)).size)
        assertEquals("the same day, as long", 1, both(trainer(44).copy(startedAt = at(0, 7))).size)
        assertEquals("much longer", 2, both(trainer(100)).size)
        assertEquals("a commute left running through it", 2, both(ride(0, 40, km = 8.0).copy(startedAt = at(0) - 1200)).size)
        assertEquals("one as long outside", 2, both(ride(0, 45)).size)
        val twice = listOf(spin, spin.copy(id = "again", startedAt = spin.startedAt + 6000))
        assertEquals("one recorded of two", listOf("again", null), listOf(trainer(45)).withOwn(Sports(cardio = twice), utc).map { it.logged?.id })
        assertEquals("another one that day", 2, both(ride(0, 90).copy(startedAt = at(0, 6))).size)
        assertEquals("another sport", 2, both(ride(0, 45, sport = "Run")).size)
        val sent = ride(0, 45)
        assertEquals("sent from here", spin.id, both(sent, mine = spin.copy(activityId = sent.id)).single().logged?.id)
        assertEquals(true, listOf(sent).withOwn(Sports(commutes = mapOf(sent.id to true)), utc).single().isCommute)
    }

    @Test fun loadNeedsTwoWeeks() {
        fun state(past: List<PastSession>, done: List<Activity> = emptyList()) = Stats(past).load(done, ExerciseLibrary.builtIn, null, today, utc)
        val rides = (0..80 step 4).map { ride(it, 60) }
        assertNull("the lifting is too new", state(listOf(lift(2, "Bench Press")), rides).state)
        val lifts = (2..34 step 2).map { lift(it, "Bench Press", "Barbell Row", "Back Squat") }
        assertEquals(LoadState.Usual, state(lifts, rides).state)
        assertEquals(LoadState.High, state(lifts, rides + ride(1, 150, 800.0)).state)
        assertEquals(LoadState.Low, state(lifts.drop(2), rides.drop(2)).state)
        assertEquals("one huge day needs no history", LoadState.High, state(emptyList(), listOf(ride(1, 240, 1500.0))).state)
        assertEquals(LoadState.High, state(emptyList(), listOf(ride(1, 150, 600.0), ride(2, 150, 600.0))).state)
        assertNull(state(emptyList(), listOf(ride(1, 150, 600.0), ride(3, 150, 600.0))).state)
        assertEquals(0.0, state(emptyList()).recent, 0.0)
        val morning = state(listOf(lift(1, "Back Squat")))
        assertEquals("today counts once there is something", today.minusDays(1), morning.to)
        assertEquals(today, state(listOf(lift(0, "Back Squat"))).to)
    }

    @Test fun liftingLeadsUntilARideIsDue() {
        val past = listOf(lift(3, "Leg Press", id = "Legs"))
        plan(past, listOf(ride(3, 60)), upper, legs).let { assertEquals("Upper" to "Ride", it.first.name to it.second.name); assertEquals(listOf("Legs"), it.others.map { o -> o.template.template.id }) }
        plan(past, listOf(ride(4, 60)), upper, legs).let { assertEquals("Ride", it.first.name); assertNull(it.second); assertEquals("Upper", it.others.first().template.template.id) }
        assertEquals("commutes don't reset it", "Ride", plan(past, listOf(ride(4, 60), ride(1, 20, km = 5.0)), upper).first.name)
        assertEquals("already done today", "Upper" to "Climb", plan(past, listOf(ride(0, 60)), upper).let { it.first.name to it.second.name })
        assertEquals("nothing known of rides", "Upper" to "Ride", plan(past, emptyList(), upper).let { it.first.name to it.second.name })
        assertEquals("enough this week", "Upper" to "Climb", plan(past, listOf(ride(2, 130), ride(1, 130)), upper).let { it.first.name to it.second.name })
        assertEquals("no goals", "Upper" to null, plan(past, listOf(ride(9, 60)), upper, sports = Sports()).let { it.first.name to it.second.name })
    }

    @Test fun anOverdueRideWaitsForYourLegs() {
        val past = listOf(lift(1, "Back Squat", "Leg Press"))
        val tired = plan(past, listOf(ride(8, 60)), upper, legs)
        assertEquals("Upper", (tired.first as Proposal.Lift).next.template.template.id)
        assertEquals(EasyBecause.Legs, (tired.second as Proposal.Sport).up.easy)
        assertEquals(today.minusDays(1), tired.legDay)
        val onlyLegs = plan(past, listOf(ride(8, 60)), legs)
        assertTrue("with nothing else to lift it is still an easy one", onlyLegs.first is Proposal.Sport)
        val rested = plan(listOf(lift(3, "Back Squat", "Leg Press")), listOf(ride(8, 60)), upper, legs)
        assertNull((rested.first as Proposal.Sport).up.easy)
        assertNull(rested.legDay)
    }

    @Test fun climbingNeedsRestedLatsAndStartsItsTemplate() {
        val only = goals.copy(goals = goals.goals - Kind.Ride)
        val due = plan(listOf(climbed(8, 5)), emptyList(), upper, climbs("Bouldering"), sports = only)
        assertEquals("Climb", due.first.name)
        assertEquals("Bouldering", (due.first as Proposal.Sport).up.template?.template?.template?.id)
        assertEquals("only listed once", listOf("Upper"), due.others.map { it.template.template.id })
        assertEquals("Upper" to null, plan(listOf(climbed(8, 5), lift(1, "Lat Pulldown")), emptyList(), template("Upper", "Bench Press"), sports = only).let { it.first.name to it.second.name })
        assertEquals("once a week is enough", null, plan(listOf(climbed(3, 5)), emptyList(), upper, sports = only).second)
        val list = plan(emptyList(), emptyList(), upper, climbs("Bouldering"), legs, sports = Sports())
        assertNotEquals("Bouldering", list.first.name)
        assertEquals("Bouldering", list.others.last().template.template.id)
        assertEquals("with nothing else", "Bouldering", plan(emptyList(), emptyList(), climbs("Bouldering"), sports = Sports()).first.name)
    }

    @Test fun neverDoneCountsFromYourFirstWorkout() {
        val only = goals.copy(goals = goals.goals - Kind.Ride)
        fun first(daysAgo: Int, sports: Sports, vararg rides: Activity) = plan(listOf(lift(daysAgo, "Leg Press")), rides.toList(), upper, sports = sports)
        assertEquals("Upper" to "Climb", first(6, only).let { it.first.name to it.second.name })
        val due = first(7, only).first as Proposal.Sport
        assertEquals(Kind.Climb, due.up.goal.sport)
        assertNull("it has no last time", due.up.days)
        assertEquals("nothing to count from", false, (plan(emptyList(), emptyList(), upper, sports = only).second as Proposal.Sport).up.due)
        assertEquals("rides may just not be here", "Upper", first(7, riding).first.name)
        assertEquals("one with a last time goes first", "Ride", first(9, goals, ride(4, 60)).first.name)
        assertEquals("then this", "Climb", first(9, goals, ride(1, 60)).first.name)
        assertEquals("there are only commutes", "Ride", first(7, riding, ride(1, 20, km = 5.0)).first.name)
    }

    @Test fun backWaitsWhenClimbingIsNext() {
        val only = goals.copy(goals = goals.goals - Kind.Ride)
        val back = template("Back", "Lat Pulldown", "Seated Cable Row", "Crunch")
        val press = template("Press", "Bench Press")
        fun at(climbedAgo: Int, vararg templates: TemplateWithSets) = plan(listOf(climbed(climbedAgo, 5)), emptyList(), *templates, sports = only)
        assertEquals("in two days it will have rested", "Back", at(5, press, back).first.name)
        val before = at(6, press, back)
        assertEquals("Press", before.first.name)
        assertEquals("still there to pick", listOf("Back"), before.others.map { it.template.template.id })
        assertEquals("with nothing else to lift", "Back", at(6, back).first.name)
        assertEquals("no goal for it", "Back", plan(listOf(climbed(6, 5)), emptyList(), press, back, sports = Sports()).first.name)
    }

    @Test fun tiredLegsMoveLegDaysBack() {
        val past = listOf(lift(3, "Bench Press", "Barbell Row", id = "Upper"), lift(9, "Leg Press", id = "Legs"))
        assertEquals("Legs", plan(past, listOf(ride(1, 60)), upper, legs, sports = riding).first.name)
        val big = plan(past, listOf(ride(1, 180, 1000.0)), upper, squats, sports = riding)
        assertEquals("Upper", big.first.name)
        assertEquals("Ride easy", plan(past, listOf(ride(1, 150, 950.0)), upper, sports = riding).second.name)
        assertTrue(big.others.single().let { it.tired && it.strained })
        assertEquals(1, big.strain!!.date(utc).until(today).days)
        assertEquals("medium is only that day", false, plan(past, listOf(ride(1, 90, 500.0)), squats, sports = riding).others.any { it.tired })
    }

    @Test fun tiredEverywhereMeansSportOrRest() {
        val past = listOf(lift(1, "Bench Press", "Barbell Row", "Back Squat"))
        assertEquals("Ride easy", plan(past, listOf(ride(2, 60)), upper, squats).first.name)
        assertEquals("Climb", plan(past, listOf(ride(2, 130), ride(1, 130)), upper, squats).first.name)
        assertEquals("Easy or rest", plan(past + climbed(3, 2), listOf(ride(2, 130), ride(1, 130)), upper, squats).first.name)
        assertEquals("without other sports it says what it always did", "Upper", plan(past, emptyList(), upper, sports = Sports()).first.name)
        val heavy = plan(listOf(lift(5, "Bench Press")), listOf(ride(1, 240, 300.0, 2300.0)), upper)
        assertEquals("Upper" to "Easy or rest", heavy.first.name to heavy.second.name)
        assertTrue((heavy.second as Proposal.Rest).why == RestBecause.Load)
    }

    @Test fun easyAfterHard() {
        fun easy(vararg done: Activity) = (plan(listOf(lift(9, "Bench Press")), done.toList(), upper, sports = goals.copy(goals = goals.goals - Kind.Climb, ftp = 250)).second as Proposal.Sport).up.easy
        assertEquals(EasyBecause.LastRide, easy(ride(1, 60, watts = 230)))
        assertNull(easy(ride(1, 60, watts = 150)))
        assertNull("a while ago", easy(ride(3, 60, watts = 230)))
        assertEquals(EasyBecause.LastRides, easy(ride(3, 60, watts = 200), ride(7, 60, watts = 200), ride(9, 60, watts = 230)))
        assertNull(easy(ride(3, 60, watts = 200), ride(7, 60, watts = 150), ride(9, 60, watts = 230)))
        assertEquals("without watts, by how big it was", EasyBecause.BigRide, easy(ride(2, 150, 400.0)))
        assertNull(easy(ride(2, 60)))
    }

    @Test fun ridesWithoutPowerGoBySize() {
        fun effort(min: Int, up: Double = 0.0, kj: Double? = null, watts: Int? = null, ftp: Int? = 250) = ride(1, min, up, kj, watts = watts).effort(ftp)
        assertEquals(Effort.Easy, effort(60))
        assertEquals(Effort.Moderate, effort(90, 300.0))
        assertEquals(Effort.Hard, effort(120, 700.0))
        assertEquals("the work says more than the time", Effort.Hard, effort(60, kj = 1200.0))
        assertEquals("power wins", Effort.Easy, effort(180, 700.0, 1400.0, watts = 150))
        assertEquals("no FTP", Effort.Hard, effort(180, 700.0, 1400.0, watts = 150, ftp = null))
        assertNull(ride(1, 60, sport = "Run").effort(250))
    }

    @Test fun loadOfEveryDayWithItsAverage() {
        val days = loadDays((0..9).associate { today.minusDays(it.toLong()) to if (it == 0) 70.0 else 7.0 }, today)
        assertEquals(10, days.size)
        assertEquals(today, days.last().date)
        assertEquals(16.0, days.last().average!!, 0.001)
        assertEquals("needs seven days", List(6) { null }, days.take(6).map { it.average })
        assertEquals(7.0, days[6].average!!, 0.001)
        assertEquals("today only counts once there is something", today.minusDays(1), loadDays(mapOf(today.minusDays(100) to 5.0), today).last().date)
        assertEquals(84, loadDays(mapOf(today.minusDays(100) to 5.0), today).size)
        assertTrue(loadDays(emptyMap(), today).isEmpty())
    }

    @Test fun averagesAreADay() {
        val rides = (0..40).map { ride(it, 60) }  // 27 each
        fun load(done: List<Activity>, day: LocalDate = today, over: Boolean = false) = Stats().load(done, ExerciseLibrary.builtIn, null, day, utc, over)
        load(rides).let { assertEquals(listOf(27.0, 27.0, 27.0), listOf(it.recentADay, it.week, it.usually!!).map { a -> Math.round(a * 10) / 10.0 }) }
        assertEquals("days off count", 27.0 * 4 / 7, load(rides.filterIndexed { i, _ -> i !in 1..3 }).week, 0.01)
        assertEquals("a morning isn't a day off", 27.0, load(rides.drop(1)).week, 0.01)
        assertEquals("but a day in the past is", 27.0 * 6 / 7, load(rides.filterIndexed { i, _ -> i != 7 }, today.minusDays(7), over = true).week, 0.01)
        val hard = load(rides.drop(3) + (0..2).map { ride(it, 100) })
        assertEquals(LoadState.High to true, hard.state to hard.overUsual)
        assertEquals("45 strain a day over the last 3 days, usually 27", hard.why())
    }

    @Test fun saysWhyItIsHeavy() {
        fun load(vararg done: Activity) = Stats().load(done.toList(), ExerciseLibrary.builtIn, null, today, utc)
        assertEquals(168.0, load(ride(1, 240, 2000.0)).huge!!, 0.1)
        assertNull("two big days", load(ride(1, 150, 600.0), ride(2, 150, 600.0)).huge)
        assertEquals("86 and 95 strain in two days", load(ride(1, 150, 900.0), ride(2, 150, 600.0)).why())
        assertEquals("168 strain in one day", load(ride(1, 240, 2000.0)).why())
        assertEquals(today.plusDays(13), load(ride(1, 60)).knownFrom)
        assertNull(load().knownFrom)
    }

    /** Doing what it says each day for 12 weeks. Every ride is a hilly one unless it says easy. */
    @Test fun followingItFitsEverythingIn() {
        val templates = listOf(upper, legs, squats, template("Pull", "Lat Pulldown", "Barbell Curl"), climbs("Bouldering"))
        val plans = mapOf("Upper" to arrayOf("Bench Press", "Barbell Row"), "Legs" to arrayOf("Leg Press", "Lying Leg Curl"), "Squats" to arrayOf("Back Squat", "Leg Extension"), "Pull" to arrayOf("Lat Pulldown", "Barbell Curl"))
        var past = emptyList<PastSession>()
        var rides = listOf(ride(2, 60))
        val done = mutableListOf<String>()
        for (n in 0 until 84) {
            val day = today.plusDays(n.toLong())
            val plan = Stats(past).todayPlan(templates, ExerciseLibrary.builtIn, emptyMap(), rides, goals, day, utc)
            // It is raining, or the gym is closed: every fifth day it's the other thing.
            val pick = if (n % 5 == 4) plan.second ?: plan.first else plan.first
            done += pick.name!!
            when (pick) {
                is Proposal.Lift -> past = listOf(lift(-n, *plans.getValue(pick.name!!), id = pick.name!!)) + past
                is Proposal.Sport -> if (pick.up.goal.sport == Kind.Climb) past = listOf(climbed(-n, 5, "Bouldering")) + past
                    else rides = listOf(if (pick.up.easy != null) ride(-n, 45, 50.0, km = 18.0) else ride(-n, 120, 700.0, 1000.0)) + rides
                else -> {}
            }
        }
        val counts = done.groupingBy { it }.eachCount()
        println("SIM plan $counts\n$done")
        assertEquals("every template", plans.keys, counts.keys intersect plans.keys)
        val rode = rides.map { it.date(utc).toEpochDay() }.sorted().zipWithNext { a, b -> b - a }
        assertTrue("$counts rides $rode", rode.max() <= 5)
        assertTrue("$counts", (counts["Legs"] ?: 0) + (counts["Squats"] ?: 0) >= 10)
    }
}
