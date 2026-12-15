package com.strengthlogger.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Text
import androidx.compose.runtime.*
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

/** "11.5", or "11" if it is whole. */
private fun setCount(count: Double): String = if (count % 1 == 0.0) "${count.toInt()}" else "%.1f".format(count)

private fun IntRange.text() = "$first–$last"

private fun Goal.text() = if (heavy == null) "${hard.text()} hard sets" else "${hard.text()} hard sets, ${heavy.text()} of them heavy"

/** The muscles with a goal, or else those trained that week, with the sets they got. */
@Composable
fun MuscleLedger(week: Week, stats: Stats, exercises: List<Exercise>, goals: Map<String, Goal>, nav: Navigator) {
    val credits = remember(week, exercises) { week.sessions.credits(exercises) }
    val neglected = remember(week, stats, goals, exercises) {
        if (week.start.plusDays(6) == LocalDate.now()) stats.neglected(goals, exercises) else emptySet()
    }
    val shown = ExerciseLibrary.countedMuscles.filter { if (goals.isEmpty()) it in credits else it in goals }
    Column {
        if (shown.isNotEmpty()) SectionLabel("Hard sets by muscle")
        shown.forEach { muscle ->
            val credit = credits[muscle].total()
            val goal = goals[muscle]
            val late = muscle in neglected
            Row(
                Modifier.fillMaxWidth().clickable { nav.open("muscle", muscle) }.padding(horizontal = MARGIN).heightIn(min = 44.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(muscle, Modifier.width(104.dp), style = type.bodyLarge, maxLines = 1)
                SetBarLine(credit, goal, Modifier.weight(1f))
                Column(Modifier.width(84.dp), horizontalAlignment = Alignment.End) {
                    Row {
                        Text(setCount(credit.hard), style = type.titleMedium, color = if (late) attention else colors.onSurface)
                        if (goal != null) Note(" / ${goal.hard.first}", style = type.titleMedium)
                    }
                    if (goal?.heavy != null) Note("${setCount(credit.heavy)} / ${goal.heavy.first} heavy", style = type.labelSmall)
                    if (late) Text("2 weeks low", style = type.labelSmall, color = attention)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Rule(Modifier.padding(horizontal = MARGIN))
        ActionRow(if (goals.isEmpty()) "Set goals by muscle" else "All muscles and goals") { nav.open("goals") }
        Rule(Modifier.padding(horizontal = MARGIN))
    }
}

/** Filled up to the sets done, on a line that is thicker where the goal is. */
@Composable
private fun SetBarLine(credit: Credit, goal: Goal?, modifier: Modifier) {
    val ink = colors.primary
    val rule = colors.outlineVariant
    Canvas(modifier.height(14.dp).padding(horizontal = 4.dp)) {
        val most = 20f
        fun x(sets: Number) = minOf(sets.toFloat() / most, 1f) * size.width
        val middle = size.height / 2
        drawLine(rule, Offset(0f, middle), Offset(size.width, middle), 1.dp.toPx())
        if (goal != null) {
            val band = 10.dp.toPx()
            drawRect(rule, Offset(x(goal.hard.first), middle - band / 2), Size(x(goal.hard.last) - x(goal.hard.first), band))
        }
        val bar = 4.dp.toPx()
        drawRect(ink, Offset(0f, middle - bar / 2), Size(x(credit.hard), bar))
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

@Composable
fun MuscleScreen(muscle: String, stats: Stats, exercises: List<Exercise>, goal: Goal?, nav: Navigator, onGoal: (Goal?) -> Unit) {
    val credits = remember(stats, exercises) { stats.weeks(1).single().sessions.credits(exercises)[muscle].orEmpty() }
    val total = credits.total()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Header(muscle, nav::back)
            BigFigure(setCount(total.hard), "hard sets in the last 7 days")
            if (total.hard > 0) Note("${if (total.heavy > 0) setCount(total.heavy) else "None"} of them heavy", Modifier.padding(horizontal = MARGIN), type.bodyLarge)
        }
        if (credits.isNotEmpty()) {
            item { SectionLabel("From") }
            items(credits.entries.sortedByDescending { it.value.hard }, key = { it.key }) { (exercise, credit) ->
                val helps = exercises.find { it.name == exercise }?.muscle != muscle
                LineItem(exercise, Modifier.clickable { nav.open("exercise", exercise) }) {
                    if (helps) Note("helps, counts half")
                    Text(setCount(credit.hard), Modifier.width(36.dp), style = type.titleMedium, textAlign = TextAlign.End)
                }
            }
        }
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
