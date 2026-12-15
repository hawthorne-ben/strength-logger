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
    val warmup: Boolean,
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
    /** Left out of volume and records. */
    @ColumnInfo(defaultValue = "0") val warmup: Boolean = false,
    /** Reps in reserve: how many more there would have been, or [MORE_REPS_LEFT]. Null if not answered. */
    val repsLeft: Int? = null,
) {
    val done get() = completedAt != null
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

/** Guesses beyond this are noise, so there is one answer for anything more. */
const val MAX_REPS_LEFT = 3
const val MORE_REPS_LEFT = MAX_REPS_LEFT + 1

fun SessionSet.toTemplateSet(templateId: String, position: Int) =
    TemplateSet(newId(), templateId, groupId, position, exercise, reps, weightLb, warmup)

fun TemplateSet.toSet() = SessionSet(
    id = id, groupId = groupId, position = position, exercise = exercise,
    reps = reps, weightLb = weightLb, warmup = warmup,
)
