package com.strengthlogger.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.strengthlogger.app.Writer
import com.strengthlogger.app.data.*
import com.strengthlogger.app.watch.WatchProtocol
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

private const val TOP = 3

/** "11.5", or "11" if it is whole. */
private fun setCount(count: Double): String = if (count % 1 == 0.0) "${count.toInt()}" else "%.1f".format(count)

private fun IntRange.text() = "$first–$last"

private fun Goal.text() = if (heavy == null) "${hard.text()} hard sets" else "${hard.text()} hard sets, ${heavy.text()} of them heavy"

/**
 * What each muscle got that week of the figure chosen above, most first. All but the top few are
 * folded away, with the goals and body weight. Goals are for hard sets, so they only show there.
 */
@Composable
fun MuscleLedger(week: Week, measure: Measure, stats: Stats, exercises: List<Exercise>, goals: Map<String, Goal>, nav: Navigator) {
    val credits = remember(week, exercises) { week.sessions.credits(exercises) }
    val amounts = remember(week, measure, exercises) {
        when (measure) {
            Measure.Sets -> credits.mapValues { it.value.total().hard }
            else -> week.shares(measure, exercises).mapValues { it.value.values.sum() }
        }
    }
    val neglected = remember(week, stats, goals, exercises) {
        if (week.start.plusDays(6) == LocalDate.now()) stats.neglected(goals, exercises) else emptySet()
    }
    val sets = measure == Measure.Sets
    val muscles = ExerciseLibrary.muscles.filter { it in amounts || sets && it in goals }.sortedByDescending { amounts[it] ?: 0.0 }
    val most = amounts.values.maxOrNull() ?: 1.0
    var unfolded by rememberSaveable { mutableStateOf(false) }
    Column {
        if (muscles.isNotEmpty()) SectionLabel("${measure.label} by muscle")
        (if (unfolded) muscles else muscles.take(TOP)).forEach { muscle ->
            val amount = amounts[muscle] ?: 0.0
            Row(
                Modifier.fillMaxWidth().clickable { nav.open("muscle", "$muscle/$measure/${week.start}") }
                    .padding(horizontal = MARGIN).heightIn(min = 44.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(muscle, Modifier.width(104.dp), style = type.bodyLarge, maxLines = 1)
                if (sets) {
                    val credit = credits[muscle].total()
                    val goal = goals[muscle]
                    val late = muscle in neglected
                    BarLine(amount / MOST_SETS, Modifier.weight(1f), goal?.let { it.hard.first / MOST_SETS..it.hard.last / MOST_SETS })
                    Column(Modifier.width(84.dp), horizontalAlignment = Alignment.End) {
                        Row {
                            Text(setCount(amount), style = type.titleMedium, color = if (late) attention else colors.onSurface)
                            if (goal != null) Note(" / ${goal.hard.first}", style = type.titleMedium)
                        }
                        if (goal?.heavy != null) Note("${setCount(credit.heavy)} / ${goal.heavy.first} heavy", style = type.labelSmall)
                        if (late) Text("2 weeks low", style = type.labelSmall, color = attention)
                    }
                } else {
                    BarLine(amount / most, Modifier.weight(1f))
                    Text(measure.text(amount), Modifier.width(84.dp), style = type.titleMedium, textAlign = TextAlign.End, maxLines = 1)
                }
            }
        }
        if (unfolded && !sets && muscles.isNotEmpty()) {
            Note(
                (if (measure == Measure.Hours) "Lifting and rest, without the warm-up and cooldown. " else "") +
                    "Each exercise is divided over its muscles, with half a share for those that help.",
                Modifier.padding(start = MARGIN, end = MARGIN, top = 8.dp, bottom = 4.dp), type.bodySmall,
            )
        }
        Spacer(Modifier.height(8.dp))
        Rule(Modifier.padding(horizontal = MARGIN))
        if (unfolded) {
            ActionRow(if (goals.isEmpty()) "Set goals by muscle" else "All muscles and goals") { nav.open("goals") }
            Rule(Modifier.padding(horizontal = MARGIN))
            BodyweightRow(stats.body) { nav.open("bodyweight") }
        }
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { unfolded = !unfolded }.padding(horizontal = MARGIN, vertical = 16.dp)) {
            Text(if (unfolded) "Show less" else "Show more", Modifier.weight(1f), style = type.labelLarge)
            // What needs attention shows even while it is folded away.
            val low = if (sets) muscles.drop(TOP).count { it in neglected } else 0
            val due = listOfNotNull("$low low for 2 weeks".takeIf { low > 0 }, "weigh-in due".takeIf { stats.body.isStale() })
            if (!unfolded && due.isNotEmpty()) Text(due.joinToString(", "), style = type.bodyMedium, color = attention)
        }
        Rule(Modifier.padding(horizontal = MARGIN))
    }
}

/** What each exercise added to each muscle, in what [measure] counts. */
private fun Week.shares(measure: Measure, exercises: List<Exercise>): Map<String, Map<String, Double>> = when (measure) {
    Measure.Sets -> sessions.credits(exercises).mapValues { (_, from) -> from.mapValues { it.value.hard } }
    Measure.Hours -> sessions.timeByExercise().mapValues { it.value / 3600 }.byMuscle(exercises)
    Measure.Volume -> sessions.volumeByExercise().byMuscle(exercises)
}

/** Where the line for hard sets ends. */
private const val MOST_SETS = 20.0

/** Filled up to [filled], where 1 is all of it, on a line that is thicker where the [goal] is. */
@Composable
private fun BarLine(filled: Double, modifier: Modifier, goal: ClosedFloatingPointRange<Double>? = null) {
    val ink = colors.primary
    val rule = colors.outlineVariant
    Canvas(modifier.height(14.dp).padding(horizontal = 4.dp)) {
        fun x(part: Double) = part.coerceIn(0.0, 1.0).toFloat() * size.width
        val middle = size.height / 2
        drawLine(rule, Offset(0f, middle), Offset(size.width, middle), 1.dp.toPx())
        if (goal != null) {
            val band = 10.dp.toPx()
            drawRect(rule, Offset(x(goal.start), middle - band / 2), Size(x(goal.endInclusive) - x(goal.start), band))
        }
        val bar = 4.dp.toPx()
        drawRect(ink, Offset(0f, middle - bar / 2), Size(x(filled), bar))
    }
}

@Composable
fun GoalsScreen(stats: Stats, exercises: List<Exercise>, goals: Map<String, Goal>, nav: Navigator) {
    val credits = remember(stats, exercises) { stats.weeks(1).single().sessions.credits(exercises) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Header("Muscles", nav::back)
            Note(
                "Hard sets in the last 7 days. An exercise counts in full for its main muscle, and half for those that help.",
                Modifier.padding(start = MARGIN, end = MARGIN, bottom = 16.dp), type.bodyLarge,
            )
        }
        items(ExerciseLibrary.countedMuscles) { muscle ->
            LineItem(muscle, Modifier.clickable { nav.open("muscle", muscle) }) {
                Note(goals[muscle]?.label ?: "No goal", style = type.bodyLarge)
                Text(setCount(credits[muscle].total().hard), Modifier.width(44.dp), style = type.titleMedium, textAlign = TextAlign.End)
            }
        }
    }
}

/** Goals are for hard sets, so they are left out when it shows something else. [start] is the week to show, or null for the last 7 days. */
@Composable
fun MuscleScreen(
    muscle: String, measure: Measure, start: LocalDate?, stats: Stats, exercises: List<Exercise>, goal: Goal?, nav: Navigator,
    onGoal: (Goal?) -> Unit,
) {
    val weeks = remember(stats) { stats.weeks(WEEKS) }
    val week = weeks.find { it.start == start } ?: weeks.last()
    val period = if (week == weeks.last()) "in the last 7 days" else week.text()
    val sets = measure == Measure.Sets
    val from = remember(week, measure, exercises) { week.shares(measure, exercises)[muscle].orEmpty() }
    val heavy = remember(week, exercises) { week.sessions.credits(exercises)[muscle].total().heavy }
    val total = from.values.sum()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Header(muscle, nav::back)
            BigFigure(
                if (sets) setCount(total) else measure.text(total),
                when (measure) {
                    Measure.Sets -> "hard sets"
                    Measure.Hours -> "lifting and rest"
                    Measure.Volume -> "volume"
                } + if (week == weeks.last()) " $period" else ", $period",
            )
            if (sets && total > 0) Note("${if (heavy > 0) setCount(heavy) else "None"} of them heavy", Modifier.padding(horizontal = MARGIN), type.bodyLarge)
        }
        if (from.isNotEmpty()) {
            item { SectionLabel("From") }
            items(from.entries.sortedByDescending { it.value }, key = { it.key }) { (exercise, amount) ->
                val helps = exercises.find { it.name == exercise }?.muscle != muscle
                LineItem(exercise, Modifier.clickable { nav.open("exercise", exercise) }) {
                    if (helps) Note(if (sets) "helps, counts half" else "helps")
                    Text(
                        if (sets) setCount(amount) + if (amount == 1.0) " set" else " sets" else measure.text(amount),
                        Modifier.padding(start = 12.dp), style = type.titleMedium,
                    )
                }
            }
            if (!sets) item {
                Note(
                    "An exercise is divided over its muscles, with half a share for those that help.",
                    Modifier.padding(start = MARGIN, end = MARGIN, top = 12.dp),
                )
            }
        }
        if (!sets) return@LazyColumn
        item { SectionLabel("Goal for 7 days") }
        items(listOf(null) + Goal.entries) { one ->
            val chosen = one == goal
            Column(Modifier.selectable(chosen, role = Role.RadioButton) { onGoal(one) }) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = MARGIN).heightIn(min = 60.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(one?.label ?: "None", style = type.bodyLarge)
                        if (one != null) Note(one.text())
                    }
                    if (chosen) Tag("Chosen")
                }
                Rule(Modifier.padding(horizontal = MARGIN))
            }
        }
        item {
            val below = Modifier.padding(start = MARGIN, end = MARGIN, top = 12.dp)
            Note("Hard: 3 reps or fewer left. If you didn't say, every set but the lighter ones leading up to your best.", below)
            Note("Heavy: a hard set of 6 reps or fewer, with at least 80% of that day's estimated one-rep max.", below)
        }
    }
}

private fun dayText(entry: Bodyweight) =
    dayText(LocalDate.parse(entry.day).atStartOfDay(ZoneId.systemDefault()).toEpochSecond())

@Composable
fun BodyweightRow(body: BodyweightLog, onOpen: () -> Unit) {
    val latest = body.latest
    Column(Modifier.clickable(onClick = onOpen)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = MARGIN, vertical = 16.dp)) {
            Text("Body weight", Modifier.weight(1f), style = type.labelLarge)
            val text = latest?.let { "${WatchProtocol.formatWeight(it.weightLb)} lb, ${dayText(it).replace("Today", "today").replace("Yesterday", "yesterday")}" }
            Text(text ?: "Add", style = type.bodyMedium, color = if (body.isStale()) attention else colors.onSurfaceVariant)
        }
        Rule(Modifier.padding(horizontal = MARGIN))
    }
}

@Composable
fun BodyweightScreen(body: BodyweightLog, nav: Navigator, repository: WorkoutRepository, write: Writer) {
    var typed by remember { mutableStateOf("") }
    val lb = typed.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it in 50.0..999.0 }?.let { (it * 10).roundToInt() / 10.0 }
    LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Header("Body weight", nav::back)
            Note(
                "Counts as part of the weight in pull-ups, dips, push-ups and inverted rows. Once a month is enough.",
                Modifier.padding(horizontal = MARGIN), type.bodyLarge,
            )
            Row(
                Modifier.padding(horizontal = MARGIN, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                LineField(typed, { typed = it }, "Weight today, in lb", Modifier.weight(1f), keyboard = KeyboardType.Decimal)
                BoxButton("Save", enabled = lb != null) {
                    val entry = Bodyweight("${LocalDate.now()}", lb!!)
                    write { repository.saveBodyweight(entry) }
                    typed = ""
                }
            }
        }
        items(body.entries.reversed(), key = { it.day }) { entry ->
            LineItem(dayText(entry)) {
                Text("${WatchProtocol.formatWeight(entry.weightLb)} lb", style = type.bodyLarge)
                ActionMenu("Options for ${dayText(entry)}", "Delete" to { write { repository.deleteBodyweight(entry.day) } })
            }
        }
    }
}
