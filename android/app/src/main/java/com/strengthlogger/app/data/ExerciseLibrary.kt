package com.strengthlogger.app.data

/** [helpers] are muscles that work along, and get half the credit for a set. */
data class Exercise(val name: String, val muscle: String, val custom: Boolean = false, val helpers: List<String> = emptyList())

object ExerciseLibrary {
    val muscles = listOf("Chest", "Back", "Shoulders", "Biceps", "Triceps", "Quads", "Hamstrings", "Glutes", "Calves", "Tibialis", "Core", "Full body", "Other")

    /** The ones to count sets and set goals for. */
    val countedMuscles = muscles - setOf("Full body", "Other")

    private val helpers: Map<String, List<String>> = listOf(
        "Triceps, Shoulders" to "Bench Press, Incline Bench Press, Decline Bench Press, Close-Grip Bench Press, Dumbbell Bench Press, " +
            "Incline Dumbbell Press, Machine Chest Press, Smith Machine Bench Press, Push-Up, Chest Dip",
        "Biceps" to "Barbell Row, Pendlay Row, Dumbbell Row, Chest-Supported Row, T-Bar Row, Seated Cable Row, Machine Row, " +
            "Lat Pulldown, Close-Grip Lat Pulldown, Pull-Up, Chin-Up, Assisted Pull-Up, Inverted Row",
        "Hamstrings, Glutes" to "Deadlift, Rack Pull, Back Extension",
        "Triceps" to "Overhead Press, Seated Barbell Press, Push Press, Dumbbell Shoulder Press, Arnold Press, " +
            "Machine Shoulder Press, Landmine Press",
        "Back" to "Rear Delt Fly, Reverse Pec Deck, Face Pull",
        "Chest, Shoulders" to "Triceps Dip, Bench Dip",
        "Glutes" to "Back Squat, Front Squat, Goblet Squat, Hack Squat, Smith Machine Squat, Leg Press, Bulgarian Split Squat, " +
            "Split Squat, Walking Lunge, Reverse Lunge, Step-Up, Box Squat",
        "Glutes, Back" to "Romanian Deadlift, Dumbbell Romanian Deadlift, Stiff-Leg Deadlift, Good Morning, Single-Leg Romanian Deadlift",
        "Hamstrings" to "Hip Thrust, Glute Bridge, Cable Pull-Through",
        "Quads, Hamstrings, Back" to "Sumo Deadlift",
        "Quads, Glutes, Hamstrings, Back" to "Trap Bar Deadlift, Power Clean",
        "Quads, Glutes, Hamstrings, Back, Shoulders" to "Clean and Jerk, Snatch",
        "Quads, Glutes, Shoulders, Triceps" to "Thruster",
        "Glutes, Hamstrings, Back" to "Kettlebell Swing",
    ).flatMap { (muscles, names) -> names.split(", ").map { it to muscles.split(", ") } }.toMap()

    /** How much of your body weight is lifted along with any weight added. */
    private val bodyShares = mapOf(
        "Pull-Up" to 1.0, "Chin-Up" to 1.0, "Assisted Pull-Up" to 1.0, "Chest Dip" to 1.0, "Triceps Dip" to 1.0,
        "Push-Up" to 0.65, "Inverted Row" to 0.6,
    )

    fun bodyShare(exercise: String): Double = bodyShares[exercise] ?: 0.0

    /** Its weight takes load off instead of adding it. */
    fun isAssisted(exercise: String) = exercise == "Assisted Pull-Up"

    val builtIn: List<Exercise> = listOf(
        "Chest" to "Bench Press, Incline Bench Press, Decline Bench Press, Close-Grip Bench Press, " +
            "Dumbbell Bench Press, Incline Dumbbell Press, Dumbbell Fly, Incline Dumbbell Fly, Cable Crossover, " +
            "Machine Chest Press, Smith Machine Bench Press, Pec Deck, Push-Up, Chest Dip",
        "Back" to "Deadlift, Barbell Row, Pendlay Row, Dumbbell Row, Chest-Supported Row, T-Bar Row, " +
            "Seated Cable Row, Machine Row, Lat Pulldown, Close-Grip Lat Pulldown, Pull-Up, Chin-Up, " +
            "Assisted Pull-Up, Straight-Arm Pulldown, Inverted Row, Rack Pull, Back Extension, Barbell Shrug, Dumbbell Shrug",
        "Shoulders" to "Overhead Press, Seated Barbell Press, Push Press, Dumbbell Shoulder Press, Arnold Press, " +
            "Machine Shoulder Press, Landmine Press, Lateral Raise, Cable Lateral Raise, Front Raise, " +
            "Rear Delt Fly, Reverse Pec Deck, Face Pull, Upright Row",
        "Biceps" to "Barbell Curl, EZ-Bar Curl, Dumbbell Curl, Incline Dumbbell Curl, Hammer Curl, Preacher Curl, " +
            "Concentration Curl, Cable Curl, Machine Curl, Reverse Curl",
        "Triceps" to "Triceps Pushdown, Rope Pushdown, Overhead Triceps Extension, Cable Overhead Extension, " +
            "Skull Crusher, Triceps Kickback, Triceps Dip, Bench Dip",
        "Quads" to "Back Squat, Front Squat, Goblet Squat, Hack Squat, Smith Machine Squat, Leg Press, " +
            "Leg Extension, Bulgarian Split Squat, Split Squat, Walking Lunge, Reverse Lunge, Step-Up, Box Squat",
        "Hamstrings" to "Romanian Deadlift, Dumbbell Romanian Deadlift, Stiff-Leg Deadlift, Lying Leg Curl, " +
            "Seated Leg Curl, Nordic Curl, Good Morning, Single-Leg Romanian Deadlift",
        "Glutes" to "Hip Thrust, Glute Bridge, Sumo Deadlift, Cable Pull-Through, Cable Kickback, Hip Abduction, Hip Adduction",
        "Calves" to "Standing Calf Raise, Seated Calf Raise, Leg Press Calf Raise, Single-Leg Calf Raise",
        "Tibialis" to "Tibialis Raise",
        "Core" to "Hanging Leg Raise, Hanging Knee Raise, Captain's Chair Leg Raise, Cable Crunch, Crunch, Sit-Up, Decline Sit-Up, " +
            "Russian Twist, Ab Wheel Rollout, Pallof Press, Cable Woodchop",
        "Full body" to "Trap Bar Deadlift, Power Clean, Clean and Jerk, Snatch, Thruster, Kettlebell Swing, Burpee",
    ).flatMap { (muscle, names) -> names.split(", ").map { Exercise(it, muscle, helpers = helpers[it].orEmpty()) } }

    /** Built-in and custom exercises, plus any name that only appears in history. */
    fun all(custom: List<CustomExercise>, used: Set<String>): List<Exercise> {
        val known = (builtIn + custom.map { Exercise(it.name, it.muscle, custom = true) }).distinctBy { it.name.lowercase() }
        val names = known.mapTo(HashSet()) { it.name.lowercase() }
        return (known + used.filter { it.lowercase() !in names }.map { Exercise(it, "Other", custom = true) })
            .sortedBy { it.name.lowercase() }
    }

    /** Every word typed must start a word in the name: "inc press" finds Incline Dumbbell Press. */
    fun matches(name: String, query: String): Boolean {
        val words = name.lowercase().split(' ', '-')
        return query.lowercase().split(' ', '-').filter { it.isNotBlank() }.all { q -> words.any { it.startsWith(q) } }
    }
}
