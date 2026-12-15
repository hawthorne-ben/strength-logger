package com.strengthlogger.app.data

/**
 * [helpers] are muscles that work along, and get half the credit for a set. [similarTo] is the
 * built-in exercise it counts as when looking for a replacement, which is itself if it is built in.
 */
data class Exercise(
    val name: String, val muscle: String, val custom: Boolean = false, val helpers: List<String> = emptyList(),
    val similarTo: String? = null,
)

enum class Equipment { Barbell, Dumbbell, Cable, Machine, Body, Kettlebell }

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

    /** Exercises that can stand in for each other, the most typical one first. */
    private val families: List<List<String>> = listOf(
        "Bench Press, Incline Bench Press, Decline Bench Press, Dumbbell Bench Press, Incline Dumbbell Press, Machine Chest Press, " +
            "Smith Machine Bench Press, Push-Up, Chest Dip",
        "Dumbbell Fly, Incline Dumbbell Fly, Cable Crossover, Pec Deck",
        "Barbell Row, Pendlay Row, Dumbbell Row, Chest-Supported Row, T-Bar Row, Seated Cable Row, Machine Row, Inverted Row",
        "Lat Pulldown, Close-Grip Lat Pulldown, Pull-Up, Chin-Up, Assisted Pull-Up",
        "Deadlift, Rack Pull, Sumo Deadlift, Trap Bar Deadlift",
        "Barbell Shrug, Dumbbell Shrug",
        "Overhead Press, Seated Barbell Press, Push Press, Dumbbell Shoulder Press, Arnold Press, Machine Shoulder Press, Landmine Press",
        "Lateral Raise, Cable Lateral Raise, Upright Row",
        "Rear Delt Fly, Reverse Pec Deck, Face Pull",
        "Barbell Curl, EZ-Bar Curl, Dumbbell Curl, Incline Dumbbell Curl, Hammer Curl, Preacher Curl, Concentration Curl, " +
            "Cable Curl, Machine Curl, Reverse Curl",
        "Triceps Pushdown, Rope Pushdown, Overhead Triceps Extension, Cable Overhead Extension, Skull Crusher, Triceps Kickback",
        "Triceps Dip, Bench Dip, Close-Grip Bench Press",
        "Back Squat, Front Squat, Goblet Squat, Hack Squat, Smith Machine Squat, Leg Press, Box Squat",
        "Split Squat, Bulgarian Split Squat, Walking Lunge, Reverse Lunge, Step-Up",
        "Romanian Deadlift, Dumbbell Romanian Deadlift, Stiff-Leg Deadlift, Good Morning, Single-Leg Romanian Deadlift, Back Extension",
        "Lying Leg Curl, Seated Leg Curl, Nordic Curl",
        "Hip Thrust, Glute Bridge, Cable Pull-Through, Cable Kickback",
        "Standing Calf Raise, Seated Calf Raise, Leg Press Calf Raise, Single-Leg Calf Raise",
        "Hanging Leg Raise, Hanging Knee Raise, Captain's Chair Leg Raise",
        "Cable Crunch, Crunch, Sit-Up, Decline Sit-Up, Ab Wheel Rollout",
        "Russian Twist, Cable Woodchop, Pallof Press",
    ).map { it.split(", ") }

    /** The other exercises that could stand in for [exercise], those with other equipment first. */
    fun similar(exercise: Exercise, all: List<Exercise>): List<Exercise> {
        val family = families.find { exercise.similarTo in it } ?: return emptyList()
        return all.filter { it.name != exercise.name && it.similarTo in family }
            .sortedWith(compareBy({ equipment(it.name) == equipment(exercise.name) }, { family.indexOf(it.similarTo) }))
    }

    /** One of each kind for [muscle], to pick what a new exercise is most like. */
    fun kinds(muscle: String): List<String> =
        if (muscle !in countedMuscles) emptyList()
        else families.mapNotNull { family -> family.firstOrNull { name -> builtIn.any { it.name == name && it.muscle == muscle } } }

    private val equipment: Map<String, Equipment> = listOf(
        Equipment.Dumbbell to "Arnold Press, Lateral Raise, Front Raise, Rear Delt Fly, Hammer Curl, Concentration Curl, Chest-Supported Row, " +
            "Overhead Triceps Extension, Triceps Kickback, Goblet Squat, Bulgarian Split Squat, Split Squat, Walking Lunge, " +
            "Reverse Lunge, Step-Up, Single-Leg Romanian Deadlift",
        Equipment.Cable to "Lat Pulldown, Close-Grip Lat Pulldown, Straight-Arm Pulldown, Face Pull, Triceps Pushdown, Rope Pushdown, Pallof Press",
        Equipment.Machine to "Pec Deck, Reverse Pec Deck, Hack Squat, Leg Press, Leg Extension, Lying Leg Curl, Seated Leg Curl, Hip Abduction, " +
            "Hip Adduction, Standing Calf Raise, Seated Calf Raise, Leg Press Calf Raise, T-Bar Row, Assisted Pull-Up",
        Equipment.Body to "Push-Up, Chest Dip, Pull-Up, Chin-Up, Inverted Row, Triceps Dip, Bench Dip, Nordic Curl, Back Extension, Glute Bridge, " +
            "Single-Leg Calf Raise, Tibialis Raise, Hanging Leg Raise, Hanging Knee Raise, Captain's Chair Leg Raise, Crunch, Sit-Up, " +
            "Decline Sit-Up, Russian Twist, Ab Wheel Rollout, Burpee",
        Equipment.Kettlebell to "Kettlebell Swing",
    ).flatMap { (kind, names) -> names.split(", ").map { it to kind } }.toMap()

    fun equipment(exercise: String): Equipment = equipment[exercise] ?: when {
        "Dumbbell" in exercise -> Equipment.Dumbbell
        "Cable" in exercise -> Equipment.Cable
        "Machine" in exercise -> Equipment.Machine
        else -> Equipment.Barbell
    }

    private val oneDumbbell = setOf("Dumbbell Row", "Concentration Curl", "Overhead Triceps Extension", "Triceps Kickback", "Goblet Squat")

    /** Its weight is two dumbbells together, so it goes up by twice as much. */
    fun isPair(exercise: String) = equipment(exercise) == Equipment.Dumbbell && exercise !in oneDumbbell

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
    ).flatMap { (muscle, names) -> names.split(", ").map { Exercise(it, muscle, helpers = helpers[it].orEmpty(), similarTo = it) } }

    /** Built-in and custom exercises, plus any name that only appears in history. */
    fun all(custom: List<CustomExercise>, used: Set<String>): List<Exercise> {
        val known = (builtIn + custom.map {
            Exercise(it.name, it.muscle, custom = true, helpers = helpers[it.similarTo].orEmpty() - it.muscle, similarTo = it.similarTo)
        }).distinctBy { it.name.lowercase() }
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
