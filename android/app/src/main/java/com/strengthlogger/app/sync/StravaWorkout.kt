package com.strengthlogger.app.sync

import com.strengthlogger.app.data.PastSession
import com.strengthlogger.app.data.SessionSet
import com.strengthlogger.app.data.climbCredit
import com.strengthlogger.app.data.climbText
import com.strengthlogger.app.data.climbing
import com.strengthlogger.app.data.effortText
import com.strengthlogger.app.data.groups
import com.strengthlogger.app.data.isClimb
import com.strengthlogger.app.data.isYoga
import com.strengthlogger.app.data.yogaText
import com.strengthlogger.app.data.lifting
import com.strengthlogger.app.watch.WatchProtocol
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/** A finished workout, the way Strava wants it. */
class StravaWorkout(past: PastSession, private val zone: ZoneId = ZoneId.systemDefault()) {
    private val done = past.sets.filter { it.done }
    private val known = done.filter { it.exercise in STRAVA_EXERCISES }
    private val start = past.session.startedAt


    val name = past.session.name
    val elapsedSec = maxOf(1, past.endedAt - start, if (done.any { it.isYoga && it.startedAt == null }) past.minutes * 60L else 0)
    val startLocal: String = DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(at(start).withNano(0).toLocalDateTime()) + "Z"

    private val lifts = done.lifting()
    private val total = listOfNotNull(
        if (lifts.isEmpty()) null else "${lifts.size} ${if (lifts.size == 1) "set" else "sets"}, ${WatchProtocol.formatVolume(past.volumeLb)}",
        done.climbText()?.let { "$it, ${done.climbing().count { climb -> climb.climbCredit >= 1 }} hard" },
        done.yogaText(),
    ).joinToString("\n")

    /** Strava takes the sets of weight training only, so what was both is that. */
    val sport = if (lifts.isNotEmpty() || done.isEmpty()) "WeightTraining" else if (done.any { it.isClimb }) "RockClimbing" else "Yoga"

    /** Goes with [json], so it only spells out the exercises Strava has no name for. */
    val description = (listOf(total) + lines(done - known.toSet())).joinToString("\n")

    /** For when there is nothing but the description to show what was done. */
    val fullDescription = (listOf(total) + lines(done)).joinToString("\n")

    /** Null if there isn't a single exercise Strava knows. */
    val json: JSONObject? = if (known.isEmpty()) null else JSONObject()
        .put("version", "1.0")
        .put("start_time", utc(start))
        .put("utc_offset", at(start).offset.totalSeconds)
        .put("elapsed_time", elapsedSec)
        .put("creator", JSONObject().put("name", "Caliber"))
        .put("sets", JSONArray(known.map { set ->
            JSONObject().put("exercise_type", STRAVA_EXERCISES[set.exercise]).put("repetitions", set.totalReps)
                .put("start_time", utc(set.startedAt ?: set.completedAt!!))
                .apply { if (set.weightLb > 0) put("weight", (set.weightLb * KG_PER_LB * 100).roundToInt() / 100.0) }
        }))

    private fun at(epochSec: Long) = Instant.ofEpochSecond(epochSec).atZone(zone)
    private fun utc(epochSec: Long) = Instant.ofEpochSecond(epochSec).toString()

    private fun lines(sets: List<SessionSet>) = sets.groups().map { group ->
        "${group.first().exercise}: " + group.joinToString(", ") {
            if (it.isYoga) listOf(it).yogaText().orEmpty() else if (it.isClimb) listOfNotNull(it.grade, it.effortText()).joinToString(" ") else (if (it.weightLb > 0) "${WatchProtocol.formatWeight(it.weightLb)} lb × ${it.reps}" else "${it.reps}") +
                (if (it.eachSide) "/side" else "") +
                if (it.warmup) " (warm-up)" else ""
        }
    }

    private companion object {
        const val KG_PER_LB = 0.45359237
    }
}

/** Strava's names for the built-in exercises, from https://developers.strava.com/docs/uploads. The nearest one where there is no exact match. */
val STRAVA_EXERCISES: Map<String, String> = """
    Bench Press=BARBELL_BENCH_PRESS
    Incline Bench Press=INCLINE_BARBELL_BENCH_PRESS
    Decline Bench Press=MACHINE_DECLINE_BENCH_PRESS
    Close-Grip Bench Press=CLOSE_GRIP_BARBELL_BENCH_PRESS
    Dumbbell Bench Press=DUMBBELL_BENCH_PRESS
    Incline Dumbbell Press=INCLINE_DUMBBELL_BENCH_PRESS
    Dumbbell Fly=DUMBBELL_CHEST_FLY
    Incline Dumbbell Fly=INCLINE_DUMBBELL_FLYE
    Cable Crossover=CABLE_CROSSOVER
    Machine Chest Press=MACHINE_CHEST_PRESS
    Smith Machine Bench Press=BENCH_PRESS_GENERIC
    Pec Deck=PEC_DECK_BUTTERFLY
    Push-Up=PUSH_UP_GENERIC
    Chest Dip=CHEST_DIP
    Deadlift=BARBELL_DEADLIFT
    Barbell Row=BENT_OVER_BARBELL_ROW
    Pendlay Row=BENT_OVER_BARBELL_ROW
    Dumbbell Row=DUMBBELL_ROW
    Chest-Supported Row=CHEST_SUPPORTED_ROW
    T-Bar Row=T_BAR_ROW
    Seated Cable Row=SEATED_CABLE_ROW
    Machine Row=MACHINE_SEATED_ROW
    Lat Pulldown=LAT_PULLDOWN
    Close-Grip Lat Pulldown=CABLE_LAT_PULLDOWN_CLOSE_GRIP
    Pull-Up=PULL_UP_GENERIC
    Chin-Up=CLOSE_GRIP_CHIN_UP
    Assisted Pull-Up=MACHINE_ASSISTED_PULL_UP
    Straight-Arm Pulldown=STRAIGHT_ARM_PULLDOWN
    Inverted Row=INVERTED_ROW
    Rack Pull=RACK_PULL
    Back Extension=BACK_EXTENSION
    Barbell Shrug=BARBELL_SHRUG
    Dumbbell Shrug=DUMBBELL_SHRUG
    Overhead Press=OVERHEAD_BARBELL_PRESS
    Seated Barbell Press=SEATED_BARBELL_PRESS
    Push Press=PUSH_PRESS
    Dumbbell Shoulder Press=OVERHEAD_DUMBBELL_PRESS
    Arnold Press=ARNOLD_PRESS
    Machine Shoulder Press=MACHINE_SEATED_SHOULDER_PRESS
    Landmine Press=SHOULDER_PRESS_GENERIC
    Lateral Raise=LATERAL_RAISE_GENERIC
    Cable Lateral Raise=CABLE_LATERAL_RAISE
    Front Raise=FRONT_RAISE
    Rear Delt Fly=DUMBBELL_REAR_DELT_FLY
    Reverse Pec Deck=MACHINE_REAR_DELT_REVERSE_FLY
    Face Pull=FACE_PULL
    Upright Row=BARBELL_UPRIGHT_ROW
    Barbell Curl=BARBELL_BICEPS_CURL
    EZ-Bar Curl=STANDING_EZ_BAR_BICEPS_CURL
    Dumbbell Curl=STANDING_DUMBBELL_BICEPS_CURL
    Incline Dumbbell Curl=INCLINE_DUMBBELL_BICEPS_CURL
    Hammer Curl=DUMBBELL_HAMMER_CURL
    Preacher Curl=EZ_BAR_PREACHER_CURL
    Concentration Curl=CONCENTRATION_CURL
    Cable Curl=CABLE_BICEPS_CURL
    Machine Curl=MACHINE_BICEP_CURL
    Reverse Curl=BARBELL_REVERSE_CURL
    Triceps Pushdown=CABLE_TRICEPS_PUSHDOWN
    Rope Pushdown=CABLE_TRICEPS_PUSHDOWN
    Overhead Triceps Extension=OVERHEAD_DUMBBELL_TRICEPS_EXTENSION
    Cable Overhead Extension=CABLE_OVERHEAD_TRICEPS_EXTENSION
    Skull Crusher=SKULL_CRUSHER
    Triceps Kickback=DUMBBELL_KICKBACK
    Triceps Dip=TRICEP_DIP
    Bench Dip=BENCH_DIP
    Back Squat=BARBELL_BACK_SQUAT
    Front Squat=BARBELL_FRONT_SQUAT
    Goblet Squat=GOBLET_SQUAT
    Hack Squat=MACHINE_HACK_SQUAT
    Smith Machine Squat=SMITH_MACHINE_SQUAT
    Leg Press=LEG_PRESS
    Leg Extension=MACHINE_LEG_EXTENSION
    Bulgarian Split Squat=DUMBBELL_BULGARIAN_SPLIT_SQUATS
    Split Squat=DUMBBELL_SPLIT_SQUAT
    Walking Lunge=WALKING_LUNGE
    Reverse Lunge=REVERSE_LUNGE
    Step-Up=STEP_UP
    Box Squat=BARBELL_BOX_SQUAT
    Romanian Deadlift=BARBELL_ROMANIAN_DEADLIFT
    Dumbbell Romanian Deadlift=DUMBBELL_ROMANIAN_DEADLIFTS
    Stiff-Leg Deadlift=BARBELL_STRAIGHT_LEG_DEADLIFT
    Lying Leg Curl=LEG_CURL_GENERIC
    Seated Leg Curl=MACHINE_LEG_CURL_SEATED
    Nordic Curl=NORDIC_CURL
    Good Morning=BARBELL_GOOD_MORNING
    Single-Leg Romanian Deadlift=SINGLE_LEG_ROMANIAN_DEADLIFTS
    Hip Thrust=BARBELL_HIP_THRUST
    Glute Bridge=GLUTE_BRIDGE
    Sumo Deadlift=SUMO_DEADLIFT
    Cable Pull-Through=HIP_RAISE_GENERIC
    Cable Kickback=CABLE_KICKBACK
    Hip Abduction=MACHINE_HIP_ABDUCTION
    Hip Adduction=MACHINE_HIP_ADDUCTION
    Standing Calf Raise=STANDING_CALF_RAISE
    Seated Calf Raise=SEATED_CALF_RAISE
    Leg Press Calf Raise=MACHINE_CALF_PRESS
    Single-Leg Calf Raise=SINGLE_LEG_STANDING_CALF_RAISE
    Tibialis Raise=TIBIALIS_RAISE
    Hanging Leg Raise=HANGING_LEG_RAISE
    Hanging Knee Raise=HANGING_KNEE_RAISE
    Captain's Chair Leg Raise=LEG_RAISE_PARALLEL_BARS
    Cable Crunch=CABLE_CRUNCH
    Crunch=CRUNCH
    Sit-Up=SIT_UP_GENERIC
    Decline Sit-Up=DECLINE_CRUNCH
    Russian Twist=RUSSIAN_TWIST
    Ab Wheel Rollout=AB_WHEEL_ROLLOUT
    Pallof Press=PALLOF_PRESS
    Cable Woodchop=CABLE_WOODCHOP
    Trap Bar Deadlift=TRAP_BAR_DEADLIFT
    Power Clean=BARBELL_POWER_CLEAN
    Clean and Jerk=CLEAN_AND_JERK
    Snatch=BARBELL_SNATCH
    Thruster=THRUSTER
    Kettlebell Swing=KETTLEBELL_SWING
    Burpee=BURPEE
    Larsen Press=BARBELL_FEET_UP_BENCH_PRESS
    Spoto Press=PAUSED_BENCH_PRESS
    Deficit Push-Up=PUSH_UP_GENERIC
    Low-to-High Cable Fly=LOW_CABLE_FLY_CROSSOVERS
    Meadows Row=MEADOWS_ROW
    Seal Row=SEAL_ROW
    Single-Arm Lat Pulldown=SINGLE_ARM_LAT_PULLDOWN
    Dumbbell Pullover=DUMBBELL_PULLOVER
    Deficit Deadlift=BARBELL_DEADLIFT
    Snatch-Grip Deadlift=SNATCH_GRIP_DEADLIFT
    Z Press=FLOOR_SEATED_DOUBLE_ARM_SHOULDER_PRESS
    Behind-Back Cable Raise=CABLE_LATERAL_RAISE
    Cable Y-Raise=CABLE_LATERAL_RAISE
    Cable Rear Delt Fly=CABLE_REAR_DELT_FLY
    Bayesian Curl=BAYESIAN_CURL
    Spider Curl=SPIDER_CURL
    JM Press=JM_PRESS
    Cross-Body Extension=TRICEPS_EXTENSION_GENERIC
    Safety Bar Squat=BARBELL_SQUAT
    Belt Squat=BELT_SQUAT
    Pendulum Squat=PENDULUM_SQUAT
    Sissy Squat=SISSY_SQUAT
    Reverse Nordic Curl=LEG_EXTENSIONS
    Deficit Split Squat=DUMBBELL_SPLIT_SQUAT
    Lateral Step-Up=STEP_UP
    Curtsy Lunge=CURTSY_LUNGE
    Deficit RDL=BARBELL_ROMANIAN_DEADLIFT
    45-Degree Hip Extension=GHD_BACK_EXTENSIONS
    Glute-Ham Raise=GLUTE_HAM_RAISE
    B-Stance Hip Thrust=STAGGERED_HIP_THRUST
    Cossack Squat=COSSACK_SQUAT
    Copenhagen Plank=LL_COPENHAGEN_PLANK
    Cable Hip Adduction=MACHINE_HIP_ADDUCTION
    Cable Hip Abduction=CABLE_HIP_ABDUCTION
    Side-Lying Hip Raise=SIDE_LYING_LEG_RAISE
    Donkey Calf Raise=STANDING_CALF_RAISE
    Dragon Flag=DRAGON_FLAG
    Wrist Curl=BARBELL_WRIST_CURL
    Reverse Wrist Curl=BARBELL_REVERSE_WRIST_CURL
""".trimIndent().lines().associate { it.substringBefore('=') to it.substringAfter('=') }
