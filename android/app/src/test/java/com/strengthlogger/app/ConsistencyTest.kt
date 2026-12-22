package com.strengthlogger.app

import com.strengthlogger.app.data.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class ConsistencyTest {
    private val today = LocalDate.of(2026, 12, 15)
    private val utc = ZoneOffset.UTC
    private fun at(daysAgo: Int) = today.minusDays(daysAgo.toLong()).atTime(12, 0).toEpochSecond(utc)
    private fun lift(daysAgo: Int, sets: Int, exercise: String = "Leg Extension") = PastSession(Session("$exercise$daysAgo", "x", at(daysAgo), at(daysAgo) + 3600),
        List(sets) { SessionSet(groupId = "g", exercise = exercise, reps = 8, weightLb = 100.0, completedAt = at(daysAgo) + 3000 + it, repsLeft = 1) })
    private fun climb(daysAgo: Int) = PastSession(Session("c$daysAgo", "c", at(daysAgo), at(daysAgo) + 5400),
        listOf(SessionSet(groupId = "c", exercise = "Bouldering", reps = 0, weightLb = 0.0, grade = "V4", climbEffort = Effort.Hard, completedAt = at(daysAgo) + 5000)))
    private fun ride(daysAgo: Int, hours: Double) = Activity(daysAgo.toLong(), "Ride", "", at(daysAgo), (hours * 3600).toInt(), 40_000.0, 0.0)
    private val quads = mapOf("Quads" to Goal.Size)
    private fun of(count: Int, past: List<PastSession>, rides: List<Activity> = emptyList(), goals: Map<String, Goal> = quads, vararg sports: SportGoal) =
        Stats(past.sortedByDescending { it.session.startedAt }).consistency(count, ExerciseLibrary.builtIn, goals, Sports(sports.associateBy { it.sport }), rides, today, utc)

    @Test fun shareOfAMuscleGoal() {
        val all = of(4, listOf(lift(27, 10), lift(20, 5), lift(8, 14), lift(0, 9)))
        val quads = all.muscles.single().second
        assertEquals("more than the goal doesn't make up for less", listOf(1.0, 0.5, 1.0, 0.9), quads.weeks.map { it!! })
        assertEquals(0.85, quads.average!!, 1e-9)
        assertEquals(quads, all.lifting)
        assertEquals("a week without any is known too", listOf(1.0, 0.0, 0.0, 0.0), of(4, listOf(lift(27, 10))).lifting!!.weeks)
    }

    @Test fun onlyWholeWeeksSinceTheFirstWorkout() {
        val early = of(4, listOf(lift(5, 10)))
        assertEquals("six days say nothing yet", 0 to null, early.lifting!!.known to early.lifting!!.average)
        assertTrue(early.times.isEmpty())
        assertEquals(listOf(null, null, null, 1.0), of(4, listOf(lift(6, 10))).lifting!!.weeks)
        assertEquals("the first day isn't in a whole week", listOf(null, null, null, 0.4), of(4, listOf(lift(7, 10), lift(3, 4))).lifting!!.weeks)
        val from = of(4, listOf(lift(7, 10))).allFrom!!
        assertEquals(today.plusDays(20), from)
        fun known(on: LocalDate) = Stats(listOf(lift(7, 10))).consistency(4, ExerciseLibrary.builtIn, quads, Sports(), emptyList(), on, utc).lifting!!.known
        assertEquals("all of them from then, and not before", 4 to 3, known(from) to known(from.minusDays(1)))
        assertNull(of(4, emptyList()).allFrom)
    }

    @Test fun sportsGoBackAsFarAsTheyAreKnown() {
        val riding = SportGoal(Kind.Ride, 4.0, 4)
        val climbing = SportGoal(Kind.Climb, 1.0, 7)
        val all = of(4, listOf(lift(13, 10), climb(9)), listOf(ride(40, 1.0), ride(22, 4.0), ride(15, 3.0), ride(1, 2.0), ride(2, 2.0)), quads, riding, climbing)
        assertEquals(listOf(1.0, 0.75, 0.0, 1.0), all.sports.getValue(Kind.Ride).weeks)
        assertEquals("a week without riding counts as none of it", 0.6875, all.sports.getValue(Kind.Ride).average!!, 1e-9)
        assertEquals("from the first workout", listOf(null, null, 1.0, 0.0), all.sports.getValue(Kind.Climb).weeks)
        assertEquals("nothing to go by", 0, of(4, listOf(lift(30, 1)), emptyList(), quads, riding).sports.getValue(Kind.Ride).known)
        assertNull("without goals", of(4, listOf(lift(30, 1)), goals = emptyMap()).lifting)
    }

    @Test fun timeAWeek() {
        val rides = listOf(ride(60, 1.0), ride(50, 2.0), ride(30, 2.0), ride(20, 6.0), ride(3, 2.0))
        val four = of(4, listOf(lift(13, 10), lift(3, 10), climb(9)), rides).times
        assertEquals(listOf(Kind.Ride, Kind.Lift, Kind.Climb), four.map { it.kind })
        assertEquals(TimeSpent(Kind.Ride, 2.0, 1.0), four[0])
        assertEquals("over the two weeks there are", TimeSpent(Kind.Lift, 1.0, null), four[1])
        assertEquals(0.75, four[2].hours, 1e-9)
        assertNull("not known that far back", of(12, listOf(lift(13, 10)), rides).times.first().before)
        assertEquals("stopped", TimeSpent(Kind.Ride, 0.0, 0.5), of(4, emptyList(), listOf(ride(60, 1.0), ride(30, 2.0))).times.single())
    }
}
