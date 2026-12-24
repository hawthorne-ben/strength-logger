package com.strengthlogger.app.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

fun newId(): String = UUID.randomUUID().toString()

@Entity
data class Template(@PrimaryKey val id: String = newId(), val name: String)

/** A planned set. Same shape as [SessionSet], so both are edited the same way. */
@Entity(
    foreignKeys = [ForeignKey(Template::class, ["id"], ["templateId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("templateId")],
)
data class TemplateSet(
    @PrimaryKey val id: String = newId(),
    val templateId: String,
    val groupId: String,
    val position: Int,
    val exercise: String,
    val reps: Int,
    val weightLb: Double,
    /** See [SessionSet.eachSide]. */
    @ColumnInfo(defaultValue = "0") val eachSide: Boolean = false,
    /** See [SessionSet.grade]. */
    val grade: String? = null,
)

@Entity
data class Session(
    @PrimaryKey val id: String = newId(),
    val name: String,
    val startedAt: Long,
    val finishedAt: Long? = null,
    val templateId: String? = null,
    /** Null if it was a normal day. */
    val condition: Condition? = null,
)

/** Why a workout may say little about how strong you are. Stored by name. */
enum class Condition { Fatigued, Limited }

/**
 * One planned or completed set. Sets are a flat list in the order they will be
 * performed, so alternating exercises (supersets) need no schema change.
 */
@Entity(
    foreignKeys = [ForeignKey(Session::class, ["id"], ["sessionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("sessionId"), Index("exercise")],
)
data class SessionSet(
    @PrimaryKey val id: String = newId(),
    val sessionId: String = "",
    /** Shared by the sets of one exercise within the session. */
    val groupId: String,
    val position: Int = 0,
    val exercise: String,
    val reps: Int,
    val weightLb: Double,
    /** Epoch seconds. Null if it was only ticked off, so there is no telling how long it took. */
    val startedAt: Long? = null,
    /** Epoch seconds. Null until done. */
    val completedAt: Long? = null,
    /** Hidden rather than deleted: the watch may still report it as done. */
    val removed: Boolean = false,
    /** Reps in reserve: how many more there would have been, or [MORE_REPS_LEFT]. Null if not answered. */
    val repsLeft: Int? = null,
    /** Done one side at a time: [reps] and [weightLb] are for one side, and the other did the same. Set by the repository, from [OwnSide] and [ExerciseLibrary]. */
    @ColumnInfo(defaultValue = "0") val eachSide: Boolean = false,
    /**
     * Like "V4" or "5.11b", which makes it a climb: [weightLb] and [reps] mean nothing then. Anything
     * more about climbs, such as which problem it was, belongs in a table of its own.
     */
    val grade: String? = null,
    /** Null until done, unless you said so before. */
    val climbEffort: Effort? = null,
    /** How far you got before the first fall or hang. Null for a send. */
    val climbProgressPct: Int? = null,
    /** How hard it was, for [Yoga] once it is done: [reps] are its minutes. */
    val effort: Effort? = null,
) {
    val done get() = completedAt != null
    /** Of both sides together. */
    val totalReps get() = if (eachSide) reps * 2 else reps
}

/** Where a finished workout has got to on its way to Strava. */
@Entity(foreignKeys = [ForeignKey(Session::class, ["id"], ["sessionId"], onDelete = ForeignKey.CASCADE)])
data class StravaUpload(
    @PrimaryKey val sessionId: String,
    val uploadId: Long? = null,
    val activityId: Long? = null,
    /** Nothing more will be tried. It worked if there is no [error]. */
    val finished: Boolean = false,
    val error: String? = null,
)

/** An exercise the user added. Built-in ones are in [ExerciseLibrary]. */
@Entity
data class CustomExercise(
    @PrimaryKey val name: String,
    val muscle: String,
    /** A built-in exercise that works the same muscles and could take its place. */
    val similarTo: String? = null,
)

/** What you weighed on [day], like "2026-12-14". */
@Entity
data class Bodyweight(@PrimaryKey val day: String, val weightLb: Double)

/** What to aim for with a muscle. Those without a row have no goal. */
@Entity
data class MuscleGoal(@PrimaryKey val muscle: String, val goal: Goal)

/** What a set of [exercise] counts for, where that was changed. [shares] is like "Quads=1.0,Glutes=0.5". */
@Entity
data class OwnShares(@PrimaryKey val exercise: String, val shares: String) {
    constructor(exercise: String, shares: Map<String, Double>) :
        this(exercise, shares.filterValues { it > 0 }.entries.joinToString(",") { "${it.key}=${it.value}" })

    fun map(): Map<String, Double> = shares.split(',').mapNotNull { part ->
        val share = part.substringAfter('=', "").toDoubleOrNull() ?: return@mapNotNull null
        part.substringBefore('=').takeIf { it in ExerciseLibrary.countedMuscles }?.let { it to share }
    }.toMap()
}

/** Whether the reps of [exercise] are for each side, where that was changed. */
@Entity
data class OwnSide(@PrimaryKey val exercise: String, val eachSide: Boolean)

/** The most weight there is for [exercise], like the whole stack of a machine. */
@Entity
data class OwnMost(@PrimaryKey val exercise: String, val weightLb: Double)

/** How much of a sport you want in seven days, and how many days may go by without it. */
@Entity
data class SportGoal(
    @PrimaryKey val sport: Kind,
    /** Hours, or times where [byTimes] says so. */
    val amount: Double,
    val maxGapDays: Int,
)

/** A ride, hike, run or yoga you typed in, because nothing recorded it. */
@Entity
data class Cardio(
    @PrimaryKey val id: String = newId(),
    val kind: Kind,
    val indoor: Boolean,
    val startedAt: Long,
    val minutes: Int,
    val effort: Effort,
    /** Still has to go to Strava. */
    val toStrava: Boolean = false,
    /** What it is on Strava, once it is there. */
    val activityId: Long? = null,
    val error: String? = null,
)

/** How hard a ride, hike, run or yoga was. Stored by name. */
enum class Effort { Easy, Moderate, Hard }

/** How you slept before waking up on [day], like "2026-12-14". See [nights]. */
@Entity
data class SleepNight(
    @PrimaryKey val day: String,
    /** Epoch seconds. Null, like [wokeAt] and [minutes], if only naps are known of that day. */
    val bedAt: Long?,
    val wokeAt: Long?,
    /** Asleep, which is less than the time in between. */
    val minutes: Int?,
    val napMinutes: Int,
    /** Of those without moving, which is all that a watch can tell about how deep it was. Not used yet. */
    val stillMinutes: Int?,
    /** East of UTC, where you woke up. */
    val offsetSec: Int,
    /** The app that recorded it. */
    val source: String,
    /** When the naps were, like "1797000000-1797002400-38": from, to, and the minutes asleep. See [napList]. */
    @ColumnInfo(defaultValue = "''") val naps: String = "",
)

/** Something recorded as a nap that wasn't one, like the watch lying on a table. In epoch seconds. */
@Entity
data class NotNap(@PrimaryKey val startedAt: Long, val endedAt: Long)

/** Whether a ride on Strava was a commute, where you said so yourself. */
@Entity
data class OwnCommute(@PrimaryKey val activityId: Long, val commute: Boolean)

/** A number you can set, like [FTP]. */
@Entity
data class Setting(@PrimaryKey val name: String, val number: Int)

/** The most watts you can keep up for an hour. */
const val FTP = "ftp"

/** Guesses beyond this are noise, so there is one answer for anything more. */
const val MAX_REPS_LEFT = 3
const val MORE_REPS_LEFT = MAX_REPS_LEFT + 1

fun SessionSet.toTemplateSet(templateId: String, position: Int) =
    TemplateSet(newId(), templateId, groupId, position, exercise, reps, weightLb, eachSide, grade)

fun TemplateSet.toSet() = SessionSet(
    id = id, groupId = groupId, position = position, exercise = exercise,
    reps = reps, weightLb = weightLb, eachSide = eachSide, grade = grade,
)
