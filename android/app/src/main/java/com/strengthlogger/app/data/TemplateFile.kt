package com.strengthlogger.app.data

import android.content.SharedPreferences
import androidx.core.content.edit
import java.util.UUID

/**
 * Templates as text, to keep, edit by hand, or build into the app:
 *
 *     # Push day
 *     Bench Press: 45 x 10 warm-up, 3 sets of 135 x 8
 *     Push-Up: 2 sets of 15
 *     Sled Drag [Quads]: 90 x 20
 *     Bouldering: V4
 *
 * Weights are in pounds. The muscle in brackets is only needed for exercises the app doesn't know.
 */
object TemplateFile {
    class Planned(val name: String, val sets: List<SessionSet>, val exercises: List<CustomExercise>)

    private val set = Regex("""(?:(\d+) sets? of )?(?:(\d+(?:\.\d+)?) ?(?:lb )?[x×] ?)?(\d+)( warm-up)?""", RegexOption.IGNORE_CASE)
    private val climb = Regex("""(?:(\d+) sets? of )?(\S+)""", RegexOption.IGNORE_CASE)
    private val minutes = Regex("""(\d+)(?: ?min(?:utes)?)?""", RegexOption.IGNORE_CASE)
    private val exercise = Regex("""(.+?)(?: *\[(.+)])?""")

    /** Throws an [IllegalArgumentException] naming the line it can't read. */
    fun read(text: String): List<Planned> {
        val known = ExerciseLibrary.builtIn.associate { it.name.lowercase() to it.name }
        val found = ArrayList<Planned>()
        text.lines().forEachIndexed { i, raw ->
            val line = raw.trim()
            fun check(ok: Boolean, problem: String) = require(ok) { "Line ${i + 1}: $problem" }
            if (line.isEmpty() || line.startsWith("//")) return@forEachIndexed
            if (line.startsWith("#")) {
                val name = line.trimStart('#').trim()
                check(name.isNotEmpty(), "the template needs a name")
                check(found.none { it.name.equals(name, ignoreCase = true) }, "there are two templates called $name")
                found += Planned(name, emptyList(), emptyList())
                return@forEachIndexed
            }
            check(found.isNotEmpty(), "start with a template's name, like “# Push day”")
            check(':' in line, "expected an exercise and its sets, like “Bench Press: 3 sets of 135 x 8”")
            val (typed, inBrackets) = exercise.matchEntire(line.substringBeforeLast(':').trim())?.destructured ?: run { check(false, "the exercise needs a name"); error("") }
            val muscle = when (inBrackets.lowercase()) {  // from before they were split
                "shoulders" -> "Side delts"
                "back" -> "Upper back"
                else -> inBrackets
            }
            check(muscle.isEmpty() || ExerciseLibrary.muscles.any { it.equals(muscle, ignoreCase = true) }, "$muscle isn't one of ${ExerciseLibrary.muscles.joinToString()}")
            val name = known[typed.lowercase()] ?: typed
            val group = newId()
            val sets = if (name in Climbing.exercises) line.substringAfterLast(':').split(',').flatMap { part ->
                val (count, typedGrade) = climb.matchEntire(part.trim())?.destructured ?: run { check(false, "can't read “${part.trim()}” as a grade"); error("") }
                val grade = Climbing.scale(name).grades.find { it.equals(typedGrade, ignoreCase = true) }
                val times = if (count.isEmpty()) 1 else count.toIntOrNull() ?: 0
                check(grade != null && times in 1..50, "“${part.trim()}” isn't a grade from ${Climbing.scale(name).grades.first()} to ${Climbing.scale(name).grades.last()}")
                List(times) { SessionSet(groupId = group, exercise = name, reps = 1, weightLb = 0.0, grade = grade) }
            } else if (name == Yoga.NAME) {
                val typedMinutes = line.substringAfterLast(':').trim()
                val long = minutes.matchEntire(typedMinutes)?.groupValues?.get(1)?.toIntOrNull()
                check(long != null && long in 1..Yoga.MOST_MINUTES, "can't read “$typedMinutes” as minutes, like “45 min”")
                listOf(Yoga.set(long!!, group))
            } else line.substringAfterLast(':').split(',').flatMap { part ->
                val match = set.matchEntire(part.trim())
                check(match != null, "can't read “${part.trim()}” as a set")
                val (count, weight, reps, warmup) = match!!.destructured
                val planned = SessionSet(
                    groupId = group, exercise = name, reps = reps.toIntOrNull() ?: 0,
                    weightLb = weight.toDoubleOrNull() ?: 0.0, warmup = warmup.isNotEmpty(),
                )
                val times = if (count.isEmpty()) 1 else count.toIntOrNull() ?: 0
                check(planned.reps in 1..999 && planned.weightLb < 10_000 && times in 1..50, "“${part.trim()}” is out of range")
                List(times) { planned.copy(id = newId()) }
            }
            val new = if (name.lowercase() in known) emptyList()
            else listOf(CustomExercise(name, ExerciseLibrary.muscles.find { it.equals(muscle, ignoreCase = true) } ?: "Other"))
            val last = found.removeAt(found.lastIndex)
            found += Planned(last.name, last.sets + sets, last.exercises + new)
        }
        return found
    }

    fun write(templates: List<TemplateWithSets>, custom: List<CustomExercise>): String =
        templates.joinToString("\n") { write(it.template.name, it.sets, custom) }

    fun write(name: String, sets: List<SessionSet>, custom: List<CustomExercise> = emptyList()): String = buildString {
        appendLine("# $name")
        for (group in sets.groups()) {
            val exercise = group.first().exercise
            append(exercise)
            custom.find { it.name.equals(exercise, ignoreCase = true) }?.let { append(" [${it.muscle}]") }
            append(": ")
            val runs = ArrayList<Pair<String, Int>>()
            for (one in group.map(::text)) {
                if (runs.lastOrNull()?.first == one) runs[runs.lastIndex] = one to runs.last().second + 1 else runs += one to 1
            }
            appendLine(runs.joinToString(", ") { (one, times) -> if (times == 1) one else "$times sets of $one" })
        }
    }

    private fun text(set: SessionSet): String {
        set.grade?.let { return it }
        if (set.isYoga) return set.minutesLabel
        val weight = if (set.weightLb % 1 == 0.0) "${set.weightLb.toLong()}" else "${set.weightLb}"
        return (if (set.weightLb > 0) "$weight x " else "") + set.reps + if (set.warmup) " warm-up" else ""
    }
}

/**
 * Puts the templates the app was built with on the phone. Changes made on the phone win:
 * a template is only replaced if it is still the way it was built in, and one that was
 * deleted only returns if the file has changed.
 */
class BuiltInTemplates(private val repository: WorkoutRepository, private val prefs: SharedPreferences) {
    suspend fun load(text: String) {
        val onPhone = repository.templatesNow()
        for (planned in TemplateFile.read(text)) {
            val key = planned.name.lowercase()
            val now = TemplateFile.write(planned.name, planned.sets)
            val before = prefs.getString(key, null)
            if (now == before) continue
            val mine = onPhone.find { it.template.name.equals(planned.name, ignoreCase = true) }
            val mineText = mine?.let { TemplateFile.write(it.template.name, it.sets) }
            if (mineText != null && mineText != before && mineText != now) continue
            if (mineText != now) {
                planned.exercises.forEach { repository.addMissingExercise(it) }
                // The same id on every phone, so a restored backup finds it.
                repository.saveTemplate(mine?.template?.id ?: UUID.nameUUIDFromBytes(key.toByteArray()).toString(), planned.name, planned.sets)
            }
            prefs.edit { putString(key, now) }
        }
    }

    /** Whether it is just as it was built in, so a backup of it is worth more. */
    fun untouched(template: TemplateWithSets) =
        prefs.getString(template.template.name.lowercase(), null) == TemplateFile.write(template.template.name, template.sets)
}
