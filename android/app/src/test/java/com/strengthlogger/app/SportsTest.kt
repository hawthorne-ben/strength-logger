package com.strengthlogger.app

import com.strengthlogger.app.data.*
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
        List(hard) { SessionSet(groupId = "c", exercise = "Bouldering", reps = 0, weightLb = 0.0, grade = "V4", climbEffort = ClimbEffort.Hard, completedAt = at(daysAgo) + it) })

    private val upper = template("Upper", "Bench Press", "Barbell Row")
    private val legs = template("Legs", "Leg Press", "Lying Leg Curl")
    private val squats = template("Squats", "Back Squat", "Leg Extension")
    private val goals = Sports(goals = listOf(usualGoal(Kind.Ride), usualGoal(Kind.Climb)).associateBy { it.sport })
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
        fun set(name: String) = lift(1, name).load(known) / 3
        for (name in listOf("Back Squat", "Romanian Deadlift", "Leg Press", "Split Squat", "Deadlift", "Pull-Up", "Back Extension")) assertEquals(name, 5.5, set(name), 0.0)
        for (name in listOf("Bench Press", "Barbell Row", "Lat Pulldown", "Overhead Press")) assertEquals(name, 3.0, set(name), 0.0)
        for (name in listOf("Barbell Curl", "Lateral Raise", "Dumbbell Fly", "Leg Extension", "Standing Calf Raise", "Crunch")) assertEquals(name, 1.5, set(name), 0.0)
        assertEquals(20.0, climbed(1, 5).load(known), 0.0)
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
        assertEquals("recorded too", null, both(ride(0, 47)).single().logged)
        assertEquals("the same day, as long", 1, both(ride(0, 44).copy(startedAt = at(0, 7))).size)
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
        assertEquals(LoadState.Heavy, state(lifts, rides + ride(1, 150, 800.0)).state)
        assertEquals(LoadState.Light, state(lifts.drop(2), rides.drop(2)).state)
        assertEquals("one huge day needs no history", LoadState.Heavy, state(emptyList(), listOf(ride(1, 240, 1500.0))).state)
        assertEquals(LoadState.Heavy, state(emptyList(), listOf(ride(1, 150, 600.0), ride(2, 150, 600.0))).state)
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

    @Test fun tiredLegsMoveLegDaysBack() {
        val past = listOf(lift(3, "Bench Press", "Barbell Row", id = "Upper"), lift(9, "Leg Press", id = "Legs"))
        assertEquals("Legs", plan(past, listOf(ride(1, 60)), upper, legs).first.name)
        val big = plan(past, listOf(ride(1, 180, 1000.0)), upper, squats)
        assertEquals("Upper", big.first.name)
        assertEquals("Ride easy", plan(past, listOf(ride(1, 150, 950.0)), upper).second.name)
        assertTrue(big.others.single().let { it.tired && it.strained })
        assertEquals(1, big.strain!!.date(utc).until(today).days)
        assertEquals("medium is only that day", false, plan(past, listOf(ride(1, 90, 500.0)), squats).others.any { it.tired })
    }

    @Test fun tiredEverywhereMeansSportOrRest() {
        val past = listOf(lift(1, "Bench Press", "Barbell Row", "Back Squat"))
        assertEquals("Ride easy", plan(past, listOf(ride(2, 60)), upper, squats).first.name)
        assertEquals("Climb", plan(past, listOf(ride(2, 130), ride(1, 130)), upper, squats).first.name)
        assertEquals("Easy or rest", plan(past + climbed(3, 2), listOf(ride(2, 130), ride(1, 130)), upper, squats).first.name)
        assertEquals("without other sports it says what it always did", "Upper", plan(past, emptyList(), upper, sports = Sports()).first.name)
        val heavy = plan(listOf(lift(5, "Bench Press")), listOf(ride(1, 240, 300.0, 2300.0)), upper)
        assertEquals("Upper" to "Easy or rest", heavy.first.name to heavy.second.name)
        assertTrue((heavy.second as Proposal.Rest).heavy)
    }

    @Test fun easyAfterHard() {
        fun easy(vararg done: Activity) = (plan(listOf(lift(9, "Bench Press")), done.toList(), upper, sports = goals.copy(ftp = 250)).second as Proposal.Sport).up.easy
        assertEquals(EasyBecause.LastRide, easy(ride(1, 60, watts = 230)))
        assertNull(easy(ride(1, 60, watts = 150)))
        assertNull("a while ago", easy(ride(3, 60, watts = 230)))
        assertEquals(EasyBecause.LastRides, easy(ride(3, 60, watts = 200), ride(7, 60, watts = 200), ride(9, 60, watts = 230)))
        assertNull(easy(ride(3, 60, watts = 200), ride(7, 60, watts = 150), ride(9, 60, watts = 230)))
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
