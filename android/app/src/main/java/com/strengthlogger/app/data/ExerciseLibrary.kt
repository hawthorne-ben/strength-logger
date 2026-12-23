package com.strengthlogger.app.data

import kotlin.math.abs

/**
 * [muscle] is where it is listed. [shares] is how much of a set counts for each muscle, from a
 * quarter to 1. [similarTo] is the built-in exercise it counts as when looking for a replacement,
 * which is itself if it is built in.
 */
data class Exercise(
    val name: String, val muscle: String, val custom: Boolean = false, val shares: Map<String, Double> = emptyMap(),
    val similarTo: String? = null,
    /** Whether its reps are for each side. */
    val eachSide: Boolean = false,
)

enum class Equipment { Barbell, Dumbbell, Cable, Machine, Body, Kettlebell }

object ExerciseLibrary {
    val muscles = listOf(
        "Chest", "Lats", "Upper back", "Lower back", "Front delts", "Side delts", "Rear delts", "Biceps", "Triceps", "Forearms",
        "Quads", "Hamstrings", "Glutes", "Adductors", "Abductors", "Calves", "Tibialis", "Core", "Full body", "Climbing", Yoga.NAME, "Other",
    )

    /** The ones to count sets and set goals for. */
    val countedMuscles = muscles - setOf("Full body", "Climbing", Yoga.NAME, "Other")

    /**
     * What a set counts for, by kind of movement. Exercises that aren't here only count for the
     * muscle they are listed under.
     *
     * A muscle gets 1 if it grows about as much as from an exercise of its own, 1/2 if it clearly
     * helps, and 1/4 if it does a little. Growth measured over weeks of training decides where
     * there is any, then muscle activity, then what the joints do:
     * - Leg press: glutes +15%, adductor magnus +6%, quads +5%, hamstrings +3% (MRI, 12 weeks; leg curls give hamstrings 9 to 14%).
     * - Deep squats: glutes and adductors 6 to 7%, quads 5%, hamstrings nothing (Kubo 2019).
     * - Shoulder press and lateral raise work the side delts about as much, bench press and flies the front delts (Campos 2020).
     * - Counting sets for helpers as a half fits measured growth best (Pelland).
     * Upper back is the traps and what lies under them, lower back the muscles along the spine. Forearms get a share from
     * what is hard to hold on to.
     * Climbs give the lats a half, so that a day of climbing doesn't stand in for a day of pulling.
     * Most exercises were never measured like that, so these are estimates.
     */
    private val shares: Map<String, Map<String, Double>> = listOf(
        "Chest, 1/2 Triceps, 1/2 Front delts" to "Bench Press, Incline Bench Press, Decline Bench Press, Dumbbell Bench Press, Incline Dumbbell Press, " +
            "Machine Chest Press, Smith Machine Bench Press, Push-Up, Chest Dip, Larsen Press, Spoto Press, Deficit Push-Up",
        "Chest, Triceps, 1/2 Front delts" to "Close-Grip Bench Press",
        "Chest, 1/2 Front delts" to "Dumbbell Fly, Incline Dumbbell Fly, Cable Crossover, Pec Deck, Low-to-High Cable Fly",
        "Upper back, 1/2 Lats, 1/2 Biceps, 1/2 Rear delts, 1/4 Forearms" to "Barbell Row, Pendlay Row, Dumbbell Row, Chest-Supported Row, T-Bar Row, " +
            "Meadows Row, Seal Row",
        "Upper back, 1/2 Lats, 1/2 Biceps, 1/2 Rear delts" to "Seated Cable Row, Machine Row, Inverted Row",
        "Lats, 1/2 Upper back, 1/2 Biceps, 1/4 Rear delts" to "Lat Pulldown, Close-Grip Lat Pulldown, Single-Arm Lat Pulldown",
        "Lats, 1/2 Upper back, 1/2 Biceps, 1/4 Rear delts, 1/4 Forearms" to "Pull-Up, Chin-Up, Assisted Pull-Up",
        "Lats, 1/2 Chest" to "Dumbbell Pullover",
        "Upper back, 1/4 Forearms" to "Barbell Shrug, Dumbbell Shrug",
        "Lower back, Glutes, 1/2 Upper back, 1/2 Hamstrings, 1/2 Forearms, 1/4 Quads, 1/4 Adductors" to "Deadlift, Deficit Deadlift, Snatch-Grip Deadlift",
        "Lower back, 1/2 Upper back, 1/2 Glutes, 1/2 Hamstrings, 1/2 Forearms" to "Rack Pull",
        "Lower back, 1/2 Glutes, 1/2 Hamstrings" to "Back Extension",
        "Biceps, 1/2 Forearms" to "Hammer Curl, Reverse Curl",
        "Front delts, 1/2 Side delts, 1/2 Triceps" to "Overhead Press, Seated Barbell Press, Push Press, Dumbbell Shoulder Press, Arnold Press, " +
            "Machine Shoulder Press, Z Press",
        "Front delts, 1/2 Triceps, 1/4 Chest" to "Landmine Press",
        "Side delts, 1/4 Rear delts" to "Lateral Raise, Cable Lateral Raise, Behind-Back Cable Raise",
        "Side delts, 1/2 Upper back" to "Upright Row, Cable Y-Raise",
        "Rear delts, 1/2 Upper back" to "Rear Delt Fly, Reverse Pec Deck, Face Pull, Cable Rear Delt Fly",
        "Triceps, 1/2 Chest, 1/2 Front delts" to "Triceps Dip, Bench Dip, JM Press",
        "Quads, Glutes, 1/2 Adductors" to "Back Squat, Front Squat, Goblet Squat, Hack Squat, Smith Machine Squat, Box Squat, " +
            "Safety Bar Squat, Belt Squat, Pendulum Squat",
        "Quads, Glutes, 1/2 Adductors, 1/4 Hamstrings" to "Leg Press",
        "Quads, Glutes, 1/2 Adductors, 1/4 Hamstrings, 1/4 Abductors" to "Bulgarian Split Squat, Split Squat, Walking Lunge, Reverse Lunge, Step-Up, " +
            "Deficit Split Squat",
        "Quads, Glutes, 1/2 Abductors" to "Lateral Step-Up, Curtsy Lunge",
        "Adductors, 1/2 Quads, 1/2 Glutes" to "Cossack Squat",
        "Hamstrings, Glutes, 1/2 Lower back, 1/2 Forearms, 1/4 Adductors" to "Romanian Deadlift, Dumbbell Romanian Deadlift, Stiff-Leg Deadlift, " +
            "Single-Leg Romanian Deadlift, Deficit RDL",
        "Hamstrings, Glutes, 1/2 Lower back, 1/4 Adductors" to "Good Morning",
        "Hamstrings, Glutes, 1/4 Lower back" to "45-Degree Hip Extension",
        "Hamstrings, 1/4 Glutes" to "Glute-Ham Raise",
        "Glutes, 1/4 Hamstrings" to "Hip Thrust, Glute Bridge, B-Stance Hip Thrust",
        "Glutes, 1/2 Hamstrings" to "Cable Pull-Through",
        "Abductors, 1/4 Glutes" to "Hip Abduction, Cable Hip Abduction, Side-Lying Hip Raise",
        "Glutes, 1/2 Quads, 1/2 Hamstrings, 1/2 Adductors, 1/2 Lower back, 1/4 Upper back, 1/2 Forearms" to "Sumo Deadlift",
        "Quads, Glutes, 1/2 Hamstrings, 1/2 Lower back, 1/4 Upper back, 1/2 Forearms" to "Trap Bar Deadlift",
        "1/2 Quads, 1/2 Glutes, 1/2 Hamstrings, 1/2 Upper back, 1/4 Lower back" to "Power Clean",
        "1/2 Quads, 1/2 Glutes, 1/2 Hamstrings, 1/2 Upper back, 1/4 Lower back, 1/2 Front delts" to "Clean and Jerk, Snatch",
        "Quads, Glutes, Front delts, 1/2 Triceps" to "Thruster",
        "Glutes, 1/2 Hamstrings, 1/2 Lower back" to "Kettlebell Swing",
        "Forearms, 1/2 Lats, 1/2 Biceps, 1/2 Upper back, 1/2 Core" to "Bouldering, Lead Climbing",
        "Forearms, 1/2 Lats, 1/2 Biceps, 1/2 Upper back, 1/4 Core" to "Top Rope",
    ).flatMap { (muscles, names) ->
        val parts = muscles.split(", ").associate { part ->
            when {
                part.startsWith("1/2 ") -> part.drop(4) to 0.5
                part.startsWith("1/4 ") -> part.drop(4) to 0.25
                else -> part to 1.0
            }
        }
        names.split(", ").map { it to parts }
    }.toMap()

    /** Good ones that fewer people know, with what they are. One of these is among the suggestions when an exercise stalls. */
    private val lesserKnown: Map<String, String> = mapOf(
        "Larsen Press" to "Bench press with your legs straight and off the floor, so the chest and arms do all of it.",
        "Spoto Press" to "Bench press that stops and holds about an inch above the chest.",
        "Deficit Push-Up" to "Hands on blocks or plates, so your chest goes below them.",
        "Low-to-High Cable Fly" to "Cables from the bottom, up and together at chin height. For the upper chest.",
        "Meadows Row" to "One end of a barbell in a corner, rowed with one hand from the side.",
        "Seal Row" to "Lying face down on a raised bench, so you can't swing the weight.",
        "Single-Arm Lat Pulldown" to "One side at a time, letting the shoulder blade go all the way up.",
        "Dumbbell Pullover" to "Lying on a bench, one dumbbell from over your chest to behind your head.",
        "Deficit Deadlift" to "Standing on a 1 to 3 inch platform. Harder off the floor.",
        "Snatch-Grip Deadlift" to "Hands very wide, which is harder on the upper back. Use less weight.",
        "Z Press" to "Overhead press sitting on the floor with straight legs and no back support.",
        "Behind-Back Cable Raise" to "Lateral raise with the cable running behind you, which is hardest at the bottom.",
        "Cable Y-Raise" to "Cables crossed in front of you, raised up and out into a Y.",
        "Cable Rear Delt Fly" to "Cables crossed at shoulder height, pulled apart with nearly straight arms.",
        "Bayesian Curl" to "Facing away from a low cable with your arm behind you, so the biceps starts stretched.",
        "Spider Curl" to "Chest on an incline bench with your arms hanging straight down.",
        "JM Press" to "Between a close-grip bench press and a skull crusher. Lower the bar to your chin.",
        "Cross-Body Extension" to "One arm, with the cable coming from the other side at shoulder height.",
        "Safety Bar Squat" to "A padded bar with handles, which keeps you more upright and spares the shoulders.",
        "Belt Squat" to "The weight hangs from your hips, so your back isn't what gives out.",
        "Pendulum Squat" to "A machine that swings in an arc. Deep, and hardest at the bottom.",
        "Sissy Squat" to "Knees forward and body straight, leaning back. Works the quads without the glutes.",
        "Reverse Nordic Curl" to "Kneeling, leaning back with a straight body, then up again with the quads.",
        "Deficit Split Squat" to "Front foot on a low step, so you can go deeper.",
        "Lateral Step-Up" to "Stepping up sideways onto a box, which the side of the hip has to control.",
        "Curtsy Lunge" to "Stepping back and across behind the other leg.",
        "Deficit RDL" to "Romanian deadlift standing on a plate, for a longer stretch at the bottom.",
        "45-Degree Hip Extension" to "On a back extension bench with the pad below your hips, bending only there.",
        "Glute-Ham Raise" to "Like a Nordic curl on a bench made for it, which also extends the hips.",
        "B-Stance Hip Thrust" to "One foot does nearly all the work, the other only keeps balance.",
        "Cossack Squat" to "Feet very wide, sitting down onto one leg while the other stays straight.",
        "Copenhagen Plank" to "A side plank with your top leg on a bench. Hard on the inner thigh.",
        "Cable Hip Adduction" to "Standing beside a low cable, pulling your leg in across the other.",
        "Cable Hip Abduction" to "Standing beside a low cable, lifting your outer leg away from it.",
        "Side-Lying Hip Raise" to "Lying on your side, raising your hips off the floor with your knees apart.",
        "Donkey Calf Raise" to "Bent over at the hips with straight legs, for a longer stretch.",
        "Dragon Flag" to "Holding a bench behind your head, lowering your whole body in one straight line.",
    )

    fun about(exercise: String): String? = lesserKnown[exercise]

    /** Exercises that can stand in for each other, the most typical one first. */
    private val families: List<List<String>> = listOf(
        "Bench Press, Incline Bench Press, Decline Bench Press, Dumbbell Bench Press, Incline Dumbbell Press, Machine Chest Press, " +
            "Smith Machine Bench Press, Push-Up, Chest Dip, Larsen Press, Spoto Press, Deficit Push-Up",
        "Dumbbell Fly, Incline Dumbbell Fly, Cable Crossover, Pec Deck, Low-to-High Cable Fly",
        "Barbell Row, Pendlay Row, Dumbbell Row, Chest-Supported Row, T-Bar Row, Seated Cable Row, Machine Row, Inverted Row, " +
            "Seal Row, Meadows Row",
        "Straight-Arm Pulldown, Dumbbell Pullover",
        "Lat Pulldown, Close-Grip Lat Pulldown, Pull-Up, Chin-Up, Assisted Pull-Up, Single-Arm Lat Pulldown",
        "Deadlift, Rack Pull, Sumo Deadlift, Trap Bar Deadlift, Deficit Deadlift, Snatch-Grip Deadlift",
        "Barbell Shrug, Dumbbell Shrug",
        "Overhead Press, Seated Barbell Press, Push Press, Dumbbell Shoulder Press, Arnold Press, Machine Shoulder Press, Landmine Press, " +
            "Z Press",
        "Lateral Raise, Cable Lateral Raise, Upright Row, Behind-Back Cable Raise, Cable Y-Raise",
        "Rear Delt Fly, Reverse Pec Deck, Face Pull, Cable Rear Delt Fly",
        "Barbell Curl, EZ-Bar Curl, Dumbbell Curl, Incline Dumbbell Curl, Hammer Curl, Preacher Curl, Concentration Curl, " +
            "Cable Curl, Machine Curl, Reverse Curl, Bayesian Curl, Spider Curl",
        "Wrist Curl, Reverse Wrist Curl",
        "Triceps Pushdown, Rope Pushdown, Overhead Triceps Extension, Cable Overhead Extension, Skull Crusher, Triceps Kickback, " +
            "Cross-Body Extension",
        "Triceps Dip, Bench Dip, Close-Grip Bench Press, JM Press",
        "Back Squat, Front Squat, Goblet Squat, Hack Squat, Smith Machine Squat, Leg Press, Box Squat, " +
            "Pendulum Squat, Belt Squat, Safety Bar Squat",
        "Leg Extension, Reverse Nordic Curl, Sissy Squat",
        "Split Squat, Bulgarian Split Squat, Walking Lunge, Reverse Lunge, Step-Up, Deficit Split Squat, Lateral Step-Up, Curtsy Lunge",
        "Romanian Deadlift, Dumbbell Romanian Deadlift, Stiff-Leg Deadlift, Good Morning, Single-Leg Romanian Deadlift, Back Extension, " +
            "45-Degree Hip Extension, Deficit RDL",
        "Lying Leg Curl, Seated Leg Curl, Nordic Curl, Glute-Ham Raise",
        "Hip Thrust, Glute Bridge, Cable Pull-Through, Cable Kickback, B-Stance Hip Thrust",
        "Hip Adduction, Cable Hip Adduction, Copenhagen Plank, Cossack Squat",
        "Hip Abduction, Cable Hip Abduction, Side-Lying Hip Raise",
        "Standing Calf Raise, Seated Calf Raise, Leg Press Calf Raise, Single-Leg Calf Raise, Donkey Calf Raise",
        "Hanging Leg Raise, Hanging Knee Raise, Captain's Chair Leg Raise, Dragon Flag",
        "Cable Crunch, Crunch, Sit-Up, Decline Sit-Up, Ab Wheel Rollout",
        "Russian Twist, Cable Woodchop, Pallof Press",
    ).map { it.split(", ") }

    /** What the legs get sore from after a long time without, by what to call it. */
    val legMoves: Map<String, Set<String>> = listOf("squats" to listOf("Back Squat", "Split Squat"), "hinges" to listOf("Deadlift", "Romanian Deadlift"))
        .associate { (move, typical) -> move to families.filter { family -> typical.any { it in family } }.flatten().toSet() }

    /** The other exercises that could stand in for [exercise], those with other equipment first. */
    fun similar(exercise: Exercise, all: List<Exercise>): List<Exercise> {
        val family = families.find { exercise.similarTo in it } ?: return emptyList()
        return all.filter { it.name != exercise.name && it.similarTo in family }
            .sortedWith(compareBy({ equipment(it.name) == equipment(exercise.name) }, { family.indexOf(it.similarTo) }))
    }

    /** The three most like [exercise], for when it can't get any heavier. */
    fun closest(exercise: Exercise, all: List<Exercise>): List<Exercise> {
        val family = families.find { exercise.similarTo in it } ?: return emptyList()
        return similar(exercise, all).sortedBy { abs(family.indexOf(it.similarTo) - family.indexOf(exercise.similarTo)) }.take(3)
    }

    /** Whether one could take the place of the other, or they are the same. */
    fun interchangeable(a: Exercise, b: Exercise) = a.name == b.name || families.any { a.similarTo in it && b.similarTo in it }

    /** How far from the most typical of its kind it is. */
    fun typical(exercise: Exercise): Int = families.firstNotNullOfOrNull { family -> family.indexOf(exercise.similarTo).takeIf { it >= 0 } } ?: 0

    /** One of each kind for [muscle], to pick what a new exercise is most like. */
    fun kinds(muscle: String): List<String> =
        if (muscle !in countedMuscles) emptyList()
        else families.mapNotNull { family -> family.firstOrNull { name -> builtIn.any { it.name == name && it.muscle == muscle } } }

    private val equipment: Map<String, Equipment> = listOf(
        Equipment.Dumbbell to "Arnold Press, Lateral Raise, Front Raise, Rear Delt Fly, Hammer Curl, Concentration Curl, Chest-Supported Row, " +
            "Overhead Triceps Extension, Triceps Kickback, Goblet Squat, Bulgarian Split Squat, Split Squat, Walking Lunge, " +
            "Reverse Lunge, Step-Up, Single-Leg Romanian Deadlift, Spider Curl, Deficit Split Squat, Lateral Step-Up, Curtsy Lunge",
        Equipment.Cable to "Lat Pulldown, Close-Grip Lat Pulldown, Straight-Arm Pulldown, Face Pull, Triceps Pushdown, Rope Pushdown, Pallof Press, " +
            "Single-Arm Lat Pulldown, Bayesian Curl",
        Equipment.Machine to "Pec Deck, Reverse Pec Deck, Hack Squat, Leg Press, Leg Extension, Lying Leg Curl, Seated Leg Curl, Hip Abduction, " +
            "Hip Adduction, Standing Calf Raise, Seated Calf Raise, Leg Press Calf Raise, T-Bar Row, Assisted Pull-Up, " +
            "Belt Squat, Pendulum Squat, Donkey Calf Raise",
        Equipment.Body to "Push-Up, Chest Dip, Pull-Up, Chin-Up, Inverted Row, Triceps Dip, Bench Dip, Nordic Curl, Back Extension, Glute Bridge, " +
            "Single-Leg Calf Raise, Tibialis Raise, Hanging Leg Raise, Hanging Knee Raise, Captain's Chair Leg Raise, Crunch, Sit-Up, " +
            "Decline Sit-Up, Russian Twist, Ab Wheel Rollout, Burpee, Deficit Push-Up, Sissy Squat, Reverse Nordic Curl, " +
            "45-Degree Hip Extension, Glute-Ham Raise, Cossack Squat, Copenhagen Plank, Side-Lying Hip Raise, Dragon Flag",
        Equipment.Kettlebell to "Kettlebell Swing",
    ).flatMap { (kind, names) -> names.split(", ").map { it to kind } }.toMap()

    fun equipment(exercise: String): Equipment = equipment[exercise] ?: when {
        "Dumbbell" in exercise -> Equipment.Dumbbell
        "Cable" in exercise -> Equipment.Cable
        "Machine" in exercise -> Equipment.Machine
        else -> Equipment.Barbell
    }

    private val oneDumbbell = setOf("Dumbbell Row", "Concentration Curl", "Overhead Triceps Extension", "Triceps Kickback", "Goblet Squat", "Dumbbell Pullover")

    /** Its weight is two dumbbells together, so it goes up by twice as much. One arm at a time takes one, a lunge still takes both. */
    fun isPair(exercise: String, eachSide: Boolean = exercise in oneSided) =
        equipment(exercise) == Equipment.Dumbbell && exercise !in oneDumbbell && (!eachSide || exercise in oneSided)

    /** Nearly always done one side at a time, so their reps are for each side unless you say otherwise. */
    val oneSided: Set<String> = (
        "Dumbbell Row, Meadows Row, Single-Arm Lat Pulldown, Cable Lateral Raise, Behind-Back Cable Raise, Concentration Curl, Triceps Kickback, " +
            "Cross-Body Extension, Split Squat, Bulgarian Split Squat, Deficit Split Squat, Walking Lunge, Reverse Lunge, Step-Up, Lateral Step-Up, " +
            "Curtsy Lunge, Cossack Squat, Single-Leg Romanian Deadlift, B-Stance Hip Thrust, Cable Kickback, Single-Leg Calf Raise, " +
            "Copenhagen Plank, Cable Hip Adduction, Cable Hip Abduction, Side-Lying Hip Raise, Pallof Press, Cable Woodchop"
        ).split(", ").toSet()

    /** How much of your body weight is lifted along with any weight added. */
    private val bodyShares = mapOf(
        "Pull-Up" to 1.0, "Chin-Up" to 1.0, "Assisted Pull-Up" to 1.0, "Chest Dip" to 1.0, "Triceps Dip" to 1.0,
        "Push-Up" to 0.65, "Deficit Push-Up" to 0.65, "Inverted Row" to 0.6,
    )

    fun bodyShare(exercise: String): Double = bodyShares[exercise] ?: 0.0

    /** Its weight takes load off instead of adding it. */
    fun isAssisted(exercise: String) = exercise == "Assisted Pull-Up"

    val builtIn: List<Exercise> = listOf(
        "Chest" to "Bench Press, Incline Bench Press, Decline Bench Press, Close-Grip Bench Press, " +
            "Dumbbell Bench Press, Incline Dumbbell Press, Dumbbell Fly, Incline Dumbbell Fly, Cable Crossover, " +
            "Machine Chest Press, Smith Machine Bench Press, Pec Deck, Push-Up, Chest Dip, " +
            "Larsen Press, Spoto Press, Deficit Push-Up, Low-to-High Cable Fly",
        "Lats" to "Lat Pulldown, Close-Grip Lat Pulldown, Pull-Up, Chin-Up, Assisted Pull-Up, Straight-Arm Pulldown, " +
            "Single-Arm Lat Pulldown, Dumbbell Pullover",
        "Upper back" to "Barbell Row, Pendlay Row, Dumbbell Row, Chest-Supported Row, T-Bar Row, Seated Cable Row, Machine Row, " +
            "Inverted Row, Barbell Shrug, Dumbbell Shrug, Meadows Row, Seal Row",
        "Lower back" to "Deadlift, Rack Pull, Back Extension, Deficit Deadlift, Snatch-Grip Deadlift",
        "Front delts" to "Overhead Press, Seated Barbell Press, Push Press, Dumbbell Shoulder Press, Arnold Press, " +
            "Machine Shoulder Press, Landmine Press, Front Raise, Z Press",
        "Side delts" to "Lateral Raise, Cable Lateral Raise, Upright Row, Behind-Back Cable Raise, Cable Y-Raise",
        "Rear delts" to "Rear Delt Fly, Reverse Pec Deck, Face Pull, Cable Rear Delt Fly",
        "Biceps" to "Barbell Curl, EZ-Bar Curl, Dumbbell Curl, Incline Dumbbell Curl, Hammer Curl, Preacher Curl, " +
            "Concentration Curl, Cable Curl, Machine Curl, Reverse Curl, Bayesian Curl, Spider Curl",
        "Triceps" to "Triceps Pushdown, Rope Pushdown, Overhead Triceps Extension, Cable Overhead Extension, " +
            "Skull Crusher, Triceps Kickback, Triceps Dip, Bench Dip, JM Press, Cross-Body Extension",
        "Forearms" to "Wrist Curl, Reverse Wrist Curl",
        "Quads" to "Back Squat, Front Squat, Goblet Squat, Hack Squat, Smith Machine Squat, Leg Press, " +
            "Leg Extension, Bulgarian Split Squat, Split Squat, Walking Lunge, Reverse Lunge, Step-Up, Box Squat, " +
            "Safety Bar Squat, Belt Squat, Pendulum Squat, Sissy Squat, Reverse Nordic Curl, Deficit Split Squat, Lateral Step-Up, Curtsy Lunge",
        "Hamstrings" to "Romanian Deadlift, Dumbbell Romanian Deadlift, Stiff-Leg Deadlift, Lying Leg Curl, " +
            "Seated Leg Curl, Nordic Curl, Good Morning, Single-Leg Romanian Deadlift, Deficit RDL, 45-Degree Hip Extension, Glute-Ham Raise",
        "Glutes" to "Hip Thrust, Glute Bridge, Sumo Deadlift, Cable Pull-Through, Cable Kickback, B-Stance Hip Thrust",
        "Adductors" to "Hip Adduction, Cable Hip Adduction, Copenhagen Plank, Cossack Squat",
        "Abductors" to "Hip Abduction, Cable Hip Abduction, Side-Lying Hip Raise",
        "Calves" to "Standing Calf Raise, Seated Calf Raise, Leg Press Calf Raise, Single-Leg Calf Raise, Donkey Calf Raise",
        "Tibialis" to "Tibialis Raise",
        "Core" to "Hanging Leg Raise, Hanging Knee Raise, Captain's Chair Leg Raise, Cable Crunch, Crunch, Sit-Up, Decline Sit-Up, " +
            "Russian Twist, Ab Wheel Rollout, Pallof Press, Cable Woodchop, Dragon Flag",
        "Full body" to "Trap Bar Deadlift, Power Clean, Clean and Jerk, Snatch, Thruster, Kettlebell Swing, Burpee",
        "Climbing" to Climbing.exercises.joinToString(", "),
        Yoga.NAME to Yoga.NAME,
    ).flatMap { (muscle, names) -> names.split(", ").map { Exercise(it, muscle, shares = shares[it] ?: alone(muscle), similarTo = it, eachSide = it in oneSided) } }

    private fun alone(muscle: String) = if (muscle in countedMuscles) mapOf(muscle to 1.0) else emptyMap()

    /** Built-in and custom exercises, plus any name that only appears in history. [own] are the shares you changed, by exercise, and [sides] whether reps are for each side. */
    fun all(custom: List<CustomExercise>, used: Set<String>, own: Map<String, Map<String, Double>> = emptyMap(), sides: Map<String, Boolean> = emptyMap()): List<Exercise> {
        val known = (builtIn + custom.map {
            Exercise(it.name, it.muscle, custom = true, shares = shares[it.similarTo].orEmpty() + alone(it.muscle), similarTo = it.similarTo)
        }).distinctBy { it.name.lowercase() }
        val names = known.mapTo(HashSet()) { it.name.lowercase() }
        return (known + used.filter { it.lowercase() !in names }.map { Exercise(it, "Other", custom = true) })
            .map { exercise -> own[exercise.name]?.let { exercise.copy(shares = it) } ?: exercise }
            .map { exercise -> sides[exercise.name]?.let { exercise.copy(eachSide = it) } ?: exercise }
            .sortedBy { it.name.lowercase() }
    }

    /** Every word typed must start a word in the name: "inc press" finds Incline Dumbbell Press. */
    fun matches(name: String, query: String): Boolean {
        val words = name.lowercase().split(' ', '-')
        return query.lowercase().split(' ', '-').filter { it.isNotBlank() }.all { q -> words.any { it.startsWith(q) } }
    }
}
