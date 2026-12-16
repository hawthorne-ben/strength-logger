package com.strengthlogger.app.watch

import com.strengthlogger.app.data.ActiveWorkout
import com.strengthlogger.app.data.Climbing
import com.strengthlogger.app.data.SessionSet
import com.strengthlogger.app.data.gradeRank
import com.strengthlogger.app.data.isClimb
import com.strengthlogger.app.data.isYoga
import com.strengthlogger.app.data.minutesLabel
import com.strengthlogger.app.data.bestFor
import com.strengthlogger.app.data.current
import com.strengthlogger.app.data.lastDone
import com.strengthlogger.app.data.lastSummary
import com.strengthlogger.app.data.restTargetSec
import com.strengthlogger.app.data.setLabel
import com.strengthlogger.app.data.summary
import io.rebble.pebblekit2.common.model.PebbleDictionary
import io.rebble.pebblekit2.common.model.PebbleDictionaryItem
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

/** Mirrors messageKeys in watch/package.json and the enum in watch/src/c/comm.c. */
object WatchProtocol {
    val APP_UUID: UUID = UUID.fromString("436f93b1-8204-4e78-be48-cb7a03910060")

    /** The active set plus the next three, so the watch can keep going offline. */
    const val WINDOW_SIZE = 4

    const val STATE_PUSH = 1
    const val SET_DONE = 2
    const val ACK = 3
    const val HELLO = 4
    const val SET_UPDATE = 5
    const val UPDATE_ACK = 6
    const val FINISH = 7

    const val MSG_TYPE = 0u
    const val STATE_SEQ = 1u
    const val SET_COUNT = 2u
    const val COMPLETED_TS = 3u
    const val REPS_DONE = 4u
    const val REST_START = 5u
    const val REST_TARGET = 6u
    const val STARTED_TS = 7u
    const val REPS_LEFT = 8u
    const val WORKOUT_START = 9u
    const val SET_ID = 10u
    const val EXERCISE_NAME = 20u
    const val SET_LABEL = 30u
    const val TARGET_TEXT = 40u
    const val REST_SEC = 50u
    const val WEIGHT = 60u  // hundredths of a pound
    const val REPS = 70u
    const val USUAL_WARMUP = 90u  // seconds, or 0
    const val CLIMB = 100u  // 0 for a lift, 1 for a boulder, 2 for a rope, whose REPS are the rank of the grade and REPS_LEFT an index in Climbing.answers. 3 for yoga, whose REPS are minutes and REPS_LEFT an index in Yoga.answers
    const val BEST = 80u  // to guess the reps left from: hundredths of a pound, or minus the reps if unweighted

    // Buffer sizes in watch/src/c/workout.h, less the terminating zero.
    private const val MAX_TEXT = 24
    private const val MAX_LABEL = 12

    /** What the watch should show, without the sequence number. Null means no workout. */
    fun state(workout: ActiveWorkout?): PebbleDictionary {
        val sets = workout?.sets
        val current = sets.orEmpty().current()
        // The set under way goes first, even if the order was changed since.
        val todo = (listOfNotNull(current) + sets.orEmpty().filter { !it.done && it != current }).take(WINDOW_SIZE)
        val last = workout?.lastDone()
        val out = mutableMapOf<UInt, PebbleDictionaryItem>(
            MSG_TYPE to PebbleDictionaryItem.UInt8(STATE_PUSH),
            SET_COUNT to PebbleDictionaryItem.UInt8(todo.size),
            REST_START to PebbleDictionaryItem.UInt32(last?.completedAt ?: 0),
            // Without a target, the watch takes the time since the last set for the cooldown.
            REST_TARGET to PebbleDictionaryItem.UInt16(last?.takeIf { todo.isNotEmpty() }?.let { workout.restTargetSec(it) } ?: 0),
            WORKOUT_START to PebbleDictionaryItem.UInt32(workout?.session?.startedAt ?: 0),
            USUAL_WARMUP to PebbleDictionaryItem.UInt16(workout?.usualWarmupSec ?: 0),
            STARTED_TS to PebbleDictionaryItem.UInt32(current?.startedAt ?: 0),
        )
        todo.forEachIndexed { i, set ->
            val slot = i.toUInt()
            val group = sets.orEmpty().filter { it.groupId == set.groupId }
            // The watch draws its squares from this wording.
            val label = if (set.isYoga) "Practice" else if (set.isClimb) "Climb ${group.setLabel(set)}" else if (set.warmup) "Warm-up" else "Set ${group.setLabel(set)} of ${group.count { !it.warmup }}"
            out[SET_ID + slot] = PebbleDictionaryItem.Text(set.id)
            out[EXERCISE_NAME + slot] = text(set.exercise, MAX_TEXT)
            out[SET_LABEL + slot] = text(label, MAX_LABEL)
            out[WEIGHT + slot] = PebbleDictionaryItem.Int32(weight(set.weightLb))
            out[REPS + slot] = PebbleDictionaryItem.Int32(if (set.isClimb) set.gradeRank else set.reps)
            out[CLIMB + slot] = PebbleDictionaryItem.UInt8(if (set.isYoga) 3 else if (!set.isClimb) 0 else if (set.exercise == Climbing.BOULDERING) 1 else 2)
            val best = bestFor(set, sets.orEmpty(), workout!!.history, workout.bodyLb)
            out[BEST + slot] =
                PebbleDictionaryItem.Int32(if (best == null) 0 else if (set.weightLb > 0) weight(best) else -best.toInt())
            out[REST_SEC + slot] = PebbleDictionaryItem.UInt16(workout.restTargetSec(set))
        }
        if (todo.isEmpty() && sets != null) {
            // Slot 0 carries a message when there is no set to show.
            val empty = sets.isEmpty()
            out[EXERCISE_NAME] = text(if (empty) "Workout started" else summary(sets), MAX_TEXT)
            out[TARGET_TEXT] = text(if (empty) "Add an exercise" else workout.lastSummary().orEmpty(), MAX_TEXT)
        }
        return out
    }

    fun ack(setId: String): PebbleDictionary = mapOf(
        MSG_TYPE to PebbleDictionaryItem.UInt8(ACK),
        SET_ID to PebbleDictionaryItem.Text(setId),
    )

    /** Repeats what it confirms, so the watch can tell if it has changed something since. */
    fun ackUpdate(setId: String, startedAt: Long?, numbers: Numbers?): PebbleDictionary = buildMap {
        put(MSG_TYPE, PebbleDictionaryItem.UInt8(UPDATE_ACK))
        put(SET_ID, PebbleDictionaryItem.Text(setId))
        startedAt?.let { put(STARTED_TS, PebbleDictionaryItem.UInt32(it)) }
        numbers?.let {
            put(WEIGHT, PebbleDictionaryItem.Int32(weight(it.weightLb)))
            put(REPS, PebbleDictionaryItem.Int32(it.reps))
        }
    }

    data class Numbers(val weightLb: Double, val reps: Int)

    /** The weight and reps in a message, if they were changed on the watch. */
    fun numbers(data: PebbleDictionary): Numbers? {
        val weight = data.long(WEIGHT)?.takeIf { it >= 0 } ?: return null
        val reps = data.long(REPS)?.takeIf { it >= 0 } ?: return null
        return Numbers(weight / 100.0, reps.toInt())
    }

    private fun weight(lb: Double) = (lb * 100).roundToInt()

    fun target(set: SessionSet): String =
        set.grade ?: if (set.isYoga) set.minutesLabel else if (set.weightLb > 0) "${formatWeight(set.weightLb)} lb x ${set.reps}" else "${set.reps} reps"

    fun formatWeight(lb: Double): String =
        if (lb % 1.0 == 0.0) lb.toLong().toString() else lb.toString()

    fun formatVolume(lb: Double): String = String.format(Locale.US, "%,.0f lb", lb)

    /** Shortens to a byte limit without splitting a character. */
    private fun text(value: String, maxBytes: Int): PebbleDictionaryItem.Text {
        var s = value
        while (s.toByteArray().size > maxBytes) s = s.substring(0, s.offsetByCodePoints(s.length, -1))
        return PebbleDictionaryItem.Text(s)
    }
}

/** Numbers from the watch always arrive as 32-bit, signed or unsigned. */
fun PebbleDictionary.long(key: UInt): Long? = when (val item = this[key]) {
    is PebbleDictionaryItem.UInt32 -> item.value.toLong()
    is PebbleDictionaryItem.Int32 -> item.value.toLong()
    else -> null
}

fun PebbleDictionary.string(key: UInt): String? = (this[key] as? PebbleDictionaryItem.Text)?.value
