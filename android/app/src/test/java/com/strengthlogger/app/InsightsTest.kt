package com.strengthlogger.app

import com.strengthlogger.app.data.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InsightsTest {
    private fun set(lb: Double, reps: Int, at: Long? = null, warmup: Boolean = false, name: String = "Bench") =
        SessionSet(groupId = "g", exercise = name, reps = reps, weightLb = lb, completedAt = at, startedAt = at, warmup = warmup)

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

    @Test fun targetSkipsWarmupsAndFirstTimers() {
        assertEquals(goal(165.0, 9), benched.target(listOf(set(95.0, 8, warmup = true), set(165.0, 8))))
        assertNull(stats().target(listOf(set(165.0, 8))))
        assertNull("nothing left to do", benched.target(listOf(set(135.0, 8, 5))))
        assertEquals(RecordTarget(170.0, 8, true), benched.target(listOf(set(170.0, 8, 5), set(170.0, 8))))
    }

    @Test fun bodyweightTargetsAreReps() {
        val pushups = stats(listOf(set(0.0, 20, 1)))
        assertEquals(goal(0.0, 21), pushups.target(listOf(set(0.0, 15))))
        assertEquals(RecordTarget(0.0, 22, true), pushups.target(listOf(set(0.0, 22, 5))))
    }

    /** Workouts of three sets, [gap] seconds apart, losing [loss] reps each time. */
    private fun rested(count: Int, gap: Int, loss: Int) =
        List(count) { w -> List(3) { set(135.0, 10 - loss * it, 1000L + w % 2 + gap * it) } }

    @Test fun restEffectComparesShortAndLong() {
        val found = stats(*(rested(5, 90, 2) + rested(5, 200, 0)).toTypedArray()).restEffect("Bench") as RestEffect.Found
        assertTrue(found.clear)
        assertEquals(2.0, found.shortLoss, 0.0)
        assertEquals(0.0, found.longLoss, 0.0)
        assertEquals(150, found.splitSec)
        val uneven = stats(*(rested(4, 105, 1) + rested(5, 190, 0)).toTypedArray()).restEffect("Bench")
        assertEquals(RestEffect.Found(150, 1.0, 0.0, true), uneven)
    }

    @Test fun restEffectDoesNotOverclaim() {
        assertNull(benched.restEffect("Bench"))
        assertEquals(RestEffect.NotEnough(12), stats(*rested(2, 90, 1).toTypedArray()).restEffect("Bench"))
        assertEquals(RestEffect.TooAlike(120), stats(*rested(10, 120, 1).toTypedArray()).restEffect("Bench"))
        val noDifference = stats(*(rested(5, 90, 1) + rested(5, 200, 1)).toTypedArray()).restEffect("Bench") as RestEffect.Found
        assertFalse(noDifference.clear)
        // Wildly varying reps with a small difference between the averages.
        val noisy = List(16) { i -> listOf(set(135.0, 10, 1000), set(135.0, if (i % 4 < 2) 10 else if (i % 2 == 0) 3 else 5, if (i % 2 == 0) 1090 else 1200)) }
        assertFalse((stats(*noisy.toTypedArray()).restEffect("Bench") as RestEffect.Found).clear)
    }

    @Test fun restEffectIgnoresWhatCannotBeCompared() {
        assertNull("no start times", stats(listOf(set(135.0, 8, 100), set(135.0, 8, 200).copy(startedAt = null))).restEffect("Bench"))
        assertNull("different weight", stats(listOf(set(135.0, 8, 100), set(145.0, 8, 200))).restEffect("Bench"))
        assertNull("warm-up", stats(listOf(set(135.0, 8, 100, warmup = true), set(135.0, 8, 200))).restEffect("Bench"))
        assertNull(
            "another exercise in between",
            stats(listOf(set(135.0, 8, 100), set(50.0, 8, 150, name = "Row"), set(135.0, 8, 200))).restEffect("Bench"),
        )
    }
}
