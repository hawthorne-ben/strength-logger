package com.strengthlogger.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.layout.onSizeChanged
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
private const val TOP_SETS = 5

/** "11.5", or "11" if it is whole. */
fun setCount(count: Double): String = "%.1f".format(count).removeSuffix(".0")

private fun IntRange.text() = "$first–$last"

private fun Goal.text() = if (heavy == null) "${hard.text()} hard sets" else "${hard.text()} hard sets, ${heavy.text()} of them heavy"

/**
 * What each muscle got that week of one figure, most first. All but the top few are folded away. Goals are
 * for hard sets, so they only show there. Each line is full at the goal then, and they go from the
 * emptiest to the fullest, with the muscles without a goal last.
 * [onFold] gets the height that is about to go. [own] is false for the one under the chart, which leaves the way to the goals to the other.
 */
@Composable
fun MuscleLedger(week: Week, measure: Measure, stats: Stats, exercises: List<Exercise>, goals: Map<String, Goal>, nav: Navigator, onFold: (Int) -> Unit, own: Boolean = true) {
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
    val aimed = sets && goals.isNotEmpty()
    fun filled(muscle: String) = goals[muscle]?.let { minOf(1.0, (amounts[muscle] ?: 0.0) / it.hard.first) } ?: 2.0
    val muscles = ExerciseLibrary.muscles.filter { it in amounts || sets && it in goals }
        .sortedWith(compareBy<String> { if (aimed) filled(it) else 0.0 }.thenByDescending { if (aimed) goals[it]?.hard?.first ?: 0 else 0 }.thenByDescending { amounts[it] ?: 0.0 })
    val most = amounts.values.maxOrNull() ?: 1.0
    var unfolded by rememberSaveable { mutableStateOf(false) }
    var rowsPx by remember { mutableIntStateOf(0) }
    var actionsPx by remember { mutableIntStateOf(0) }
    val top = if (sets) TOP_SETS else TOP
    @Composable
    fun rows(some: List<String>) = some.forEach { muscle ->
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
                if (!aimed) BarLine(amount / most, Modifier.weight(1f)) else if (goal == null) Spacer(Modifier.weight(1f)) else BarLine(filled(muscle), Modifier.weight(1f))
                Column(Modifier.width(84.dp), horizontalAlignment = Alignment.End) {
                    Row {
                        Text(setCount(amount), style = type.titleMedium, color = if (muscle in neglected) attention else colors.onSurface)
                        if (goal != null) Note(" / ${goal.hard.first}", style = type.titleMedium)
                    }
                    if (goal?.heavy != null) Note("${setCount(credit.heavy)} / ${goal.heavy.first} heavy", style = type.labelSmall)
                }
            } else {
                BarLine(amount / most, Modifier.weight(1f))
                Text(measure.text(amount), Modifier.width(84.dp), style = type.titleMedium, textAlign = TextAlign.End, maxLines = 1)
            }
        }
    }
    Column {
        if (muscles.isNotEmpty()) SectionLabel("${measure.label} by muscle")
        rows(muscles.take(top))
        if (unfolded) Column(Modifier.onSizeChanged { rowsPx = it.height }) { rows(muscles.drop(top)) }
        Spacer(Modifier.height(8.dp))
        Rule(Modifier.padding(horizontal = MARGIN))
        if (unfolded && sets && own) Column(Modifier.onSizeChanged { actionsPx = it.height }) {
            ActionRow(if (goals.isEmpty()) "Set goals" else "All muscles and goals") { nav.open("goals") }
            Rule(Modifier.padding(horizontal = MARGIN))
        }
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button) {
            if (unfolded) onFold(rowsPx + if (sets && own) actionsPx else 0)
            unfolded = !unfolded
        }.padding(horizontal = MARGIN, vertical = 16.dp)) {
            Text(if (unfolded) "Show less" else "Show more", Modifier.weight(1f), style = type.labelLarge)
        }
        Rule(Modifier.padding(horizontal = MARGIN))
    }
}

/** What each exercise added to each muscle, in what [measure] counts. */
private fun Week.shares(measure: Measure, exercises: List<Exercise>): Map<String, Map<String, Double>> = when (measure) {
    Measure.Sets -> sessions.credits(exercises).mapValues { (_, from) -> from.mapValues { it.value.hard } }
    Measure.Volume -> sessions.volumeByExercise().byMuscle(exercises)
    Measure.Load, Measure.Hours -> emptyMap()  // not all of it is from lifting
}

/** Filled up to [filled], where 1 is all of it, on a line that is thicker where the [goal] is. A [mark] is one place on it. */
@Composable
fun BarLine(filled: Double, modifier: Modifier, goal: ClosedFloatingPointRange<Double>? = null, mark: Double? = null) {
    val ink = colors.primary
    val rule = colors.outlineVariant
    val faint = colors.outline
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
        if (mark != null) drawLine(faint, Offset(x(mark), 0f), Offset(x(mark), size.height), 1.5.dp.toPx())
    }
}

@Composable
fun GoalsScreen(stats: Stats, exercises: List<Exercise>, goals: Map<String, Goal>, sports: Sports, nav: Navigator) {
    val credits = remember(stats, exercises) { stats.weeks(1).single().sessions.credits(exercises) }
    Page("Goals", nav::back) {
        items(SPORTS.entries.toList(), key = { it.key }) { (sport, name) ->
            LineItem(name, Modifier.clickable { nav.open("sport", "$sport") }) { Note(sports.goals[sport]?.text() ?: "No goal", style = type.bodyLarge) }
        }
        item { SectionLabel("Hard sets in the last 7 days") }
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
    // As on Week.
    val neglected = remember(stats, goal, exercises) { goal != null && muscle in stats.neglected(mapOf(muscle to goal), exercises) }
    Page(muscle, nav::back) {
        item {
            BigFigure(
                if (sets) setCount(total) else measure.text(total),
                when (measure) {
                    Measure.Sets -> "hard sets"
                    Measure.Hours -> "time"
                    Measure.Volume -> "volume"
                    Measure.Load -> "strain"
                } + if (week == weeks.last()) " $period" else ", $period",
                if (sets && week == weeks.last() && neglected) attention else colors.onSurface,
            )
            if (sets && total > 0) Note("${if (heavy > 0) setCount(heavy) else "None"} of them heavy", Modifier.padding(horizontal = MARGIN), type.bodyLarge)
        }
        if (from.isNotEmpty()) {
            item { SectionLabel("From") }
            items(from.entries.sortedByDescending { it.value }, key = { it.key }) { (exercise, amount) ->
                val share = exercises.find { it.name == exercise }?.shares?.get(muscle) ?: 1.0
                LineItem(exercise, Modifier.clickable { nav.open("exercise", exercise) }) {
                    if (sets && share < 1) Note("${shareText(share)} each")
                    Text(
                        if (sets) setCount(amount) + if (amount == 1.0) " set" else " sets" else measure.text(amount),
                        Modifier.padding(start = 12.dp), style = type.titleMedium,
                    )
                }
            }
            if (!sets) item {
                Note(
                    "Divided over the muscles each exercise works",
                    Modifier.padding(start = MARGIN, end = MARGIN, top = 12.dp),
                )
            }
        }
        if (!sets) return@Page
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
                    if (chosen) GlyphMark(Glyph.Check)
                }
                Rule(Modifier.padding(horizontal = MARGIN))
            }
        }
        item {
            val below = Modifier.padding(start = MARGIN, end = MARGIN, top = 12.dp)
            Note("Hard: 3 reps or fewer left. If you didn't say, every set but the lighter ones leading up to your best.", below)
            Note("Heavy: a hard set of 6 reps or fewer, with at least 80% of your best estimated one-rep max of the last six weeks.", below)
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
    Page("Body weight", nav::back) {
        item {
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
        if (body.entries.size >= 2) item(key = "trend") {
            ProgressChart(body.entries.map { entry ->
                ProgressPoint(LocalDate.parse(entry.day).atStartOfDay(ZoneId.systemDefault()).toEpochSecond(), entry.weightLb, "${WatchProtocol.formatWeight(entry.weightLb)} lb")
            }, null) { "${it.toInt()}" }
            Spacer(Modifier.height(16.dp))
        }
        items(body.entries.reversed(), key = { it.day }) { entry ->
            LineItem(dayText(entry)) {
                Text("${WatchProtocol.formatWeight(entry.weightLb)} lb", style = type.bodyLarge)
                ActionMenu("Options for ${dayText(entry)}", "Delete" to { write { repository.deleteBodyweight(entry.day) } })
            }
        }
    }
}

fun shareText(share: Double) = when (share) {
    0.0 -> "–"
    0.25 -> "¼"
    0.5 -> "½"
    else -> "1"
}

/** How much of a set counts for each muscle, to change it to how you do the exercise. */
@Composable
fun SharesScreen(exercise: Exercise?, changed: Boolean, nav: Navigator, onEachSide: (Boolean) -> Unit, onChange: (Map<String, Double>?) -> Unit) {
    val shares = exercise?.shares ?: return
    Page(exercise.name, nav::back) {
        item {
            Note("What one set counts for", Modifier.padding(start = MARGIN, end = MARGIN, bottom = 12.dp), type.bodyLarge)
        }
        items(ExerciseLibrary.countedMuscles) { muscle ->
            val now = shares[muscle] ?: 0.0
            LineItem(muscle) {
                Row(Modifier.selectableGroup()) {
                    listOf(0.0, 0.25, 0.5, 1.0).forEach { share ->
                        val chosen = share == now
                        Box(
                            Modifier.size(44.dp).clip(BoxShape).then(if (chosen && share > 0) Modifier.background(colors.primary) else Modifier)
                                .selectable(chosen, role = Role.RadioButton) { onChange(shares + (muscle to share)) }
                                .semantics { contentDescription = "$muscle ${if (share == 0.0) "none" else shareText(share)}" },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                shareText(share), style = type.titleMedium,
                                color = if (chosen && share > 0) colors.onPrimary else if (chosen) colors.onSurface else colors.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
        if (changed) item { ActionRow("Undo my changes") { onChange(null) } }
        if (exercise.name !in Climbing.exercises && exercise.name != Yoga.NAME) item {
            Spacer(Modifier.height(24.dp))
            LineItem("Reps are per side", Modifier.clickable { onEachSide(!exercise.eachSide) }) {
                Box(Modifier.offset(x = TICK_INSET)) {
                    Tick(exercise.eachSide, false, "Reps are per side, ${if (exercise.eachSide) "on" else "off"}") { onEachSide(!exercise.eachSide) }
                }
            }
        }
    }
}
