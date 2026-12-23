package com.strengthlogger.app

import com.strengthlogger.app.data.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InsightsTest {
    private fun set(lb: Double, reps: Int, at: Long? = null, name: String = "Bench") =
        SessionSet(groupId = "g", exercise = name, reps = reps, weightLb = lb, completedAt = at, startedAt = at)

    private fun stats(vararg workouts: List<SessionSet>) = Stats(
        workouts.mapIndexed { i, sets -> PastSession(Session(id = "$i", name = "W", startedAt = 10_000L - i, finishedAt = 20_000), sets) },
    )

    private fun goal(lb: Double, reps: Int) = RecordTarget(lb, reps, reached = false)
    private val benched = stats(listOf(set(165.0, 8, 1)))  // an estimated max of 209

    @Test fun repMaxesRoundToLoadableWeights() {
        assertEquals(listOf(190.0, 180.0, 165.0, 155.0), repMaxes(209.0).map { it.weightLb })
        assertEquals(listOf(27.5, 25.0, 22.5, 22.5), repMaxes(30.0).map { it.weightLb })
    }

    @Test fun targetIsTheNearestRecord() {
        assertEquals(goal(165.0, 9), benched.target(listOf(set(165.0, 8))))
        assertEquals(goal(170.0, 7), benched.target(listOf(set(170.0, 8))))
        assertEquals("too light to get there by reps", goal(170.0, 8), benched.target(listOf(set(135.0, 8))))
        assertEquals("reps past 12 don't count", goal(150.0, 12), benched.target(listOf(set(100.0, 20))))
    }

    @Test fun targetAgreesWithRecords() {
        for (lb in listOf(20.0, 47.5, 95.0, 165.0, 222.5)) for (reps in 1..15) for (planned in listOf(lb - 15, lb, lb + 5)) {
            val before = listOf(set(lb, reps, 1))
            val t = stats(before).target(listOf(set(planned, 8))) ?: continue
            val after = stats(listOf(set(t.weightLb, t.reps, 2)), before)
            assertEquals("$lb x $reps then $t", 1, after.records("0").size)
            assertTrue(stats(before).target(listOf(set(t.weightLb, t.reps, 2)))!!.reached)
        }
    }

    @Test fun longSetsAreRecordsToo() {
        val before = listOf(set(40.0, 20, 1), set(20.0, 30, 1))
        fun records(vararg sets: SessionSet) = stats(sets.toList(), before).records("0").map { it.set.weightLb to it.set.reps }
        assertEquals(listOf(40.0 to 24), records(set(20.0, 20, 2), set(40.0, 24, 3), set(30.0, 24, 4)))
        assertEquals("as many as before", 0, records(set(40.0, 20, 2)).size)
        assertEquals("more reps, but with less weight", 0, records(set(30.0, 25, 2)).size)
        assertEquals("more weight", listOf(45.0 to 12), records(set(45.0, 12, 2)))
        assertEquals(goal(40.0, 21), stats(before).target(listOf(set(40.0, 20))))
        assertEquals(RecordTarget(40.0, 21, true), stats(before).target(listOf(set(40.0, 21, 2))))
        for (lb in listOf(20.0, 40.0, 95.0)) for (reps in 10..25) for (plan in 8..25) {
            val done = listOf(set(lb, reps, 1))
            val t = stats(done).target(listOf(set(lb, plan)))!!
            assertEquals("$lb x $reps, planned $plan, then $t", 1, stats(listOf(set(t.weightLb, t.reps, 2)), done).records("0").size)
        }
    }

    @Test fun targetSkipsFirstTimers() {
        assertEquals(goal(165.0, 9), benched.target(listOf(set(165.0, 8))))
        assertNull(stats().target(listOf(set(165.0, 8))))
        assertNull("nothing left to do", benched.target(listOf(set(135.0, 8, 5))))
        assertEquals(RecordTarget(170.0, 8, true), benched.target(listOf(set(170.0, 8, 5), set(170.0, 8))))
    }

    @Test fun bodyweightTargetsAreReps() {
        val pushups = stats(listOf(set(0.0, 20, 1)))
        assertEquals(goal(0.0, 21), pushups.target(listOf(set(0.0, 15))))
        assertEquals(RecordTarget(0.0, 22, true), pushups.target(listOf(set(0.0, 22, 5))))
    }

    @Test fun repsLeftCountTowardsTheEstimateButNotRecords() {
        val easy = set(165.0, 8, 1).copy(repsLeft = 3)
        assertEquals(set(165.0, 11, 1).oneRepMax(), easy.estimatedMax(), 0.001)
        assertEquals(set(165.0, 8, 1).oneRepMax(), easy.oneRepMax(), 0.001)
        assertEquals("at least three", easy.copy(repsLeft = MAX_REPS_LEFT).estimatedMax(), easy.copy(repsLeft = MORE_REPS_LEFT).estimatedMax(), 0.001)
        assertEquals(easy.oneRepMax(), easy.copy(repsLeft = null).estimatedMax(), 0.001)
        assertEquals("no more reps were done than before", 0, stats(listOf(easy), listOf(set(165.0, 8, 1))).records("0").size)
        assertEquals(goal(165.0, 9), stats(listOf(easy)).target(listOf(set(165.0, 8))))
    }

    @Test fun repsLeftAreGuessedForAnySet() {
        val stats = stats(listOf(set(165.0, 8, 1).copy(repsLeft = 2), set(0.0, 20, 2)))
        fun guess(next: SessionSet, vararg today: SessionSet) = stats.guessLeft(next, today.toList() + next)
        assertEquals(listOf(2, 0, 4, 0), listOf(guess(set(165.0, 8)), guess(set(165.0, 11)), guess(set(95.0, 8)), guess(set(225.0, 5))))
        assertEquals("tired by now", 0, guess(set(165.0, 8), set(165.0, 8, 10).copy(repsLeft = 0)))
        assertEquals("what came after it says nothing", 2, guess(set(165.0, 8, 9), set(165.0, 8, 10).copy(repsLeft = 0)))
        assertEquals("nor does its own answer", 2, guess(set(165.0, 8, 9).copy(repsLeft = 0)))
        assertEquals("bodyweight", 3, guess(set(0.0, 17)))
        assertNull(guess(set(50.0, 15)))
        assertNull(guess(set(165.0, 8, name = "Squat")))
    }

    @Test fun laterSetsAreMoreTired() {
        fun guess(next: SessionSet, last: SessionSet) = stats(listOf(set(200.0, 8, 1))).guessLeft(next, listOf(last, next))
        val last = set(200.0, 10, 10).copy(repsLeft = 1)
        assertEquals("11 were possible, now 9", listOf(1, 0), listOf(guess(set(200.0, 8), last), guess(set(200.0, 10), last)))
        assertEquals("lighter doesn't give 22 more", listOf(4, 3), listOf(guess(set(130.0, 8), last), guess(set(130.0, 12), last)))
        assertEquals("heavier as before", 1, guess(set(210.0, 8), last))
        assertEquals("bodyweight", 2, guess(set(0.0, 15), set(0.0, 17, 10).copy(repsLeft = 2)))
    }

    @Test fun repsLeftAreGuessedFromTodayFirst() {
        val next = set(165.0, 8)
        val history = listOf(set(165.0, 8, 1).copy(repsLeft = 2), set(225.0, 9, 2, name = "Squat"), set(0.0, 30, 3))
        assertEquals("165 x 10", 220.0, bestFor(next, emptyList(), history)!!, 0.001)
        val tired = set(165.0, 8, 10).copy(repsLeft = 0)
        assertEquals("the last rated set today, less what it took", 165 * (1 + 6.5 / 30), bestFor(next, listOf(set(165.0, 8, 9).copy(repsLeft = 3), tired), history)!!, 0.001)
        assertEquals("3+ says nothing", 220.0, bestFor(next, listOf(set(95.0, 8, 9).copy(repsLeft = MORE_REPS_LEFT)), history)!!, 0.001)
        assertEquals("unless unrated ones did better", 225 * 1.1, bestFor(next, listOf(set(225.0, 3, 9)), history)!!, 0.001)
        assertEquals("bodyweight goes by reps", 30.0, bestFor(set(0.0, 20), emptyList(), history)!!, 0.001)
        assertNull(bestFor(next, emptyList(), emptyList()))
    }
}
