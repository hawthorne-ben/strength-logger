package com.strengthlogger.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.strengthlogger.app.Writer
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt
import com.strengthlogger.app.data.*
import com.strengthlogger.app.sync.ConnectionsState
import com.strengthlogger.app.sync.Sync
import com.strengthlogger.app.watch.WatchProtocol

/** How many times seven days to look back. */
const val WEEKS = 12

/** Whether you are doing enough: the last twelve weeks, what each muscle got, what is missing, and that week's workouts. */
@Composable
fun WeekScreen(stats: Stats, exercises: List<Exercise>, goals: Map<String, Goal>, nav: Navigator) {
    val today = LocalDate.now()
    val weeks = remember(stats, today) { stats.weeks(WEEKS, today) }
    var picked by rememberSaveable(weeks) { mutableIntStateOf(weeks.lastIndex) }
    var measure by rememberSaveable { mutableStateOf(Measure.Sets) }
    val week = weeks[picked]
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { Header("Week") }
        if (stats.sessions.isEmpty()) {
            item { Note("Finished workouts show up here.", Modifier.padding(horizontal = MARGIN), type.bodyLarge) }
            return@LazyColumn
        }
        // Keys, so that a section keeps its place and stays unfolded when another one appears.
        item(key = "stats") { WeeklyStats(weeks, picked, measure, { measure = it }) { picked = it } }
        if (measure == Measure.Sets && picked == weeks.lastIndex && goals.isNotEmpty()) {
            item(key = "missing") { Missing(remember(week, goals, exercises) { goals.missing(week.sessions.credits(exercises)) }) }
        }
        item(key = "muscles") { MuscleLedger(week, measure, stats, exercises, goals, nav) }
        item { SectionLabel("Workouts") }
        if (week.sessions.isEmpty()) {
            item { Note("None in these 7 days.", Modifier.padding(start = MARGIN, end = MARGIN, bottom = 16.dp), type.bodyLarge) }
        }
        items(week.sessions, key = { it.session.id }) { past ->
            val records = remember(stats) { stats.records(past.session.id).size }
            PastRow(past, records) { nav.open("past", past.session.id) }
        }
        item {
            Rule(Modifier.padding(horizontal = MARGIN))
            ActionRow(if (stats.sessions.size == 1) "All workouts" else "All ${stats.sessions.size} workouts") { nav.open("log") }
            Rule(Modifier.padding(horizontal = MARGIN))
        }
    }
}

/** The muscles furthest from their goal. The rest is in the list below it. */
@Composable
private fun Missing(missing: List<Missing>) {
    val named = missing.take(3).joinToString(", ") { "${it.muscle} ${it.sets}${if (it.heavy) " heavy" else ""}" }
    val more = if (missing.size > 3) " and ${missing.size - 3} more" else ""
    Column(Modifier.padding(start = MARGIN, end = MARGIN, top = 24.dp)) {
        if (missing.isEmpty()) {
            Text("Every goal reached", style = type.headlineSmall)
        } else {
            Note("Hard sets to go")
            Text(named + more, Modifier.padding(top = 2.dp), style = type.headlineSmall)
        }
    }
}

/** Every workout there is, by month. Searching for an exercise also shows what you did of it. */
@Composable
fun LogScreen(stats: Stats, nav: Navigator) {
    var query by rememberSaveable { mutableStateOf("") }
    val found = remember(stats, query) {
        if (query.isBlank()) stats.sessions.map { it to emptyList<SessionSet>() }
        else stats.sessions.mapNotNull { past ->
            val sets = past.sets.filter { it.done && ExerciseLibrary.matches(it.exercise, query) }
            if (sets.isNotEmpty() || ExerciseLibrary.matches(past.session.name, query)) past to sets else null
        }
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        Header("Workouts", nav::back)
        LineField(query, { query = it }, "Search by name or exercise", Modifier.padding(horizontal = MARGIN), capitals = KeyboardCapitalization.Words)
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 24.dp)) {
            if (found.isEmpty()) item { Note("No workouts with that.", Modifier.padding(horizontal = MARGIN, vertical = 20.dp), type.bodyLarge) }
            found.groupBy { YearMonth.from(it.first.date()) }.forEach { (month, rows) ->
                item(key = "$month") { SectionLabel(month.format(if (month.year == LocalDate.now().year) thisYear else otherYears)) }
                items(rows, key = { it.first.session.id }) { (past, sets) ->
                    val records = remember(stats, past) { stats.records(past.session.id).size }
                    PastRow(past, records, sets) { nav.open("past", past.session.id) }
                }
            }
        }
    }
}

enum class Measure(val label: String, val of: (Week) -> Double, val text: (Double) -> String, val axis: (Double) -> String) {
    Sets("Hard sets", { it.hardSets.toDouble() }, { "${it.toInt()}" }, { "${it.toInt()}" }),
    Hours("Time", { it.minutes / 60.0 }, { minutesText((it * 60).roundToInt()) }, { "${"%.1f".format(it).shorter()}h" }),
    Volume("Volume", { it.volumeLb }, WatchProtocol::formatVolume, { if (it < 1000) "${it.toInt()}" else "%.1f".format(it / 1000).shorter() + "k" }),
}

private fun String.shorter() = if ('.' in this) trimEnd('0').trimEnd('.') else this

/** "205 × 8", or "12" without weight. */
private fun shortSet(set: SessionSet) = if (set.weightLb > 0) "${WatchProtocol.formatWeight(set.weightLb)} × ${set.reps}" else "${set.reps}"

/** Twelve times seven days in bars, up to today. Touch one to read it, and a figure to chart it instead. */
@Composable
private fun WeeklyStats(weeks: List<Week>, picked: Int, measure: Measure, onMeasure: (Measure) -> Unit, onPick: (Int) -> Unit) {
    val week = weeks[picked]
    Column {
        Note(if (picked == weeks.lastIndex) "Last 7 days" else week.text(), Modifier.padding(horizontal = MARGIN))
        Row(Modifier.padding(horizontal = MARGIN).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            Measure.entries.forEach { m ->
                val chosen = m == measure
                val ink = if (chosen) colors.onSurface else colors.onSurfaceVariant
                Column(
                    Modifier.selectable(chosen, role = Role.Tab) { onMeasure(m) }.padding(vertical = 8.dp).width(IntrinsicSize.Max),
                ) {
                    Text(m.text(m.of(week)), style = type.headlineMedium, color = ink, maxLines = 1)
                    Text(m.label, Modifier.padding(bottom = 4.dp), style = type.bodySmall, color = ink)
                    Box(Modifier.fillMaxWidth().height(2.dp).background(if (chosen) colors.primary else Color.Transparent))
                }
            }
        }
        BarChart(
            weeks.map(measure.of), picked, onPick, measure.axis,
            weeks.first().start.format(shortDay), "Today", "${measure.label} by week",
        )
    }
}

private val shortDay = DateTimeFormatter.ofPattern("MMM d")

fun Week.text() = "${start.format(shortDay)} – ${start.plusDays(6).format(shortDay)}"

private val thisYear = DateTimeFormatter.ofPattern("MMMM")
private val otherYears = DateTimeFormatter.ofPattern("MMMM yyyy")

/** With [found], the sets that were searched for, it shows those instead of everything that was done. */
@Composable
private fun PastRow(past: PastSession, records: Int, found: List<SessionSet> = emptyList(), onClick: () -> Unit) {
    val day = past.date()
    Column(Modifier.clickable(onClick = onClick).padding(horizontal = MARGIN)) {
        Rule()
        Row(Modifier.padding(vertical = 14.dp)) {
            Column(Modifier.width(52.dp)) {
                Text("${day.dayOfMonth}", style = type.headlineMedium)
                Note(day.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()), style = type.bodySmall)
            }
            Column(Modifier.weight(1f).padding(top = 3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(past.session.name, Modifier.weight(1f), style = type.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (records > 0) Tag(countText(records, "record"))
                }
                if (found.isEmpty()) Note(past.sets.filter { it.done }.groups().joinToString(", ") { it.first().exercise })
                found.groupBy { it.exercise }.forEach { (exercise, sets) ->
                    Text("$exercise  ${sets.joinToString(", ", transform = ::shortSet)}", style = type.bodyMedium)
                }
                if (found.isEmpty()) Note(
                    listOfNotNull(
                        countText(past.hardSets.size, "hard set"), minutesText(past.minutes), WatchProtocol.formatVolume(past.volumeLb),
                        past.session.condition?.name?.lowercase(),
                    ).joinToString("  ·  "),
                )
            }
        }
    }
}

/** Asked so that bad days can be left out when judging progress. */
@Composable
private fun ConditionPicker(condition: Condition?, onPick: (Condition?) -> Unit) {
    Column(Modifier.padding(start = MARGIN, end = MARGIN, top = 24.dp)) {
        Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (listOf(null) + Condition.entries).forEach { one ->
                val chosen = one == condition
                Box(
                    Modifier.height(40.dp).clip(BoxShape)
                        .then(if (chosen) Modifier.background(colors.primary) else Modifier.border(1.dp, colors.outlineVariant, BoxShape))
                        .selectable(chosen, role = Role.RadioButton) { onPick(one) }.padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(one?.name ?: "Normal", style = type.labelLarge, color = if (chosen) colors.onPrimary else colors.onSurfaceVariant)
                }
            }
        }
        val meaning = when (condition) {
            null -> null
            Condition.Fatigued -> "Tired, sore or short of sleep."
            Condition.Limited -> "Rushed, hurting, or missing equipment."
        }
        if (meaning != null) Note(meaning, Modifier.padding(top = 8.dp))
    }
}

/** A finished workout. Straight after finishing it also offers to keep the template up to date. */
@Composable
fun WorkoutDetail(
    id: String, justFinished: Boolean, stats: Stats, templates: List<TemplateWithSets>,
    connections: ConnectionsState, sync: Sync, repository: WorkoutRepository, write: Writer, nav: Navigator,
) {
    val past = stats.sessions.find { it.session.id == id } ?: return
    val records = remember(stats, id) { stats.records(id) }
    val timings = remember(past) { past.sets.timings() }
    val easy = remember(past) { past.sets.filter { it.done }.map { it.id }.toSet() - past.hardSets.map { it.id }.toSet() }
    val form = remember(stats, id) { stats.form(past) }
    val next = remember(stats, templates, id) {
        past.sets.filter { it.done }.map { it.exercise }.distinct().filter { stats.days(it).first().session.id == id }
            .map { Triple(it, stats.ready(it, templates), stats.plateau(it)) }.filter { it.second != null || it.third != null }
    }
    val upload = connections.uploads[id]
    var deleting by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            if (justFinished) {
                Header(past.session.name)
            } else {
                Header(past.session.name, nav::back) { 
                    val delete = "Delete workout" to { deleting = true }
                    val send = "Send to Strava" to { sync.send(id); Unit }
                    if (connections.strava.connected && (upload == null || upload.error != null)) ActionMenu("Workout options", send, delete)
                    else ActionMenu("Workout options", delete)
                 }
                Note(dayText(past.session.startedAt), Modifier.padding(start = MARGIN, bottom = 20.dp))
            }
            Figures(
                "Time" to minutesText(past.minutes), (if (past.hardSets.size == 1) "Hard set" else "Hard sets") to "${past.hardSets.size}",
                "Volume" to WatchProtocol.formatVolume(past.volumeLb),
            )
            form.text()?.let { Text(it, Modifier.padding(start = MARGIN, end = MARGIN, top = 12.dp), style = type.bodyLarge) }
            val lifted = timings.values.sumOf { it.liftSec ?: 0 }
            if (lifted > 0) {
                val parts = listOf(
                    "warm-up" to past.warmupSec, "lifting" to lifted, "resting" to timings.values.sumOf { it.restSec ?: 0 },
                    "cooldown" to past.cooldownSec,
                )
                Note(
                    parts.mapNotNull { (what, sec) -> sec?.let { "${clock(it)} $what" } }.joinToString(", "),
                    Modifier.padding(start = MARGIN, end = MARGIN, top = 12.dp), type.bodyLarge,
                )
            }
        }
        if (upload != null) {
            item {
                Note(
                    when {
                        upload.error != null -> upload.error
                        upload.finished -> "Sent to Strava"
                        else -> "Waiting to go to Strava"
                    },
                    Modifier.padding(start = MARGIN, end = MARGIN, top = 12.dp), type.bodyLarge,
                )
            }
        }
        if (records.isNotEmpty()) {
            item { SectionLabel(if (records.size == 1) "New record" else "New records") }
            items(records, key = { "record-${it.exercise}" }) { LineItem(it.exercise) { Tag(setText(it.set)) } }
        }
        if (next.isNotEmpty()) {
            item { SectionLabel("Next time") }
            items(next, key = { "next-${it.first}" }) { (exercise, ready, plateau) ->
                LineItem(exercise, Modifier.clickable { nav.open("exercise", exercise) }) {
                    if (ready != null) Text("Ready for ${readyText(ready)}", style = type.bodyMedium)
                    else Text(flatText(plateau!!), style = type.bodyMedium, color = attention)
                }
            }
        }
        item { ConditionPicker(past.session.condition) { write { repository.setCondition(id, it) } } }
        item { TemplateOffer(past, justFinished, templates, repository, write) }
        item {
            SectionLabel("Exercises")
            if (easy.isNotEmpty()) Note("Sets in grey were too light to count as hard sets.", Modifier.padding(start = MARGIN, end = MARGIN, bottom = 10.dp))
        }
        items(past.sets.filter { it.done }.groups(), key = { it.first().groupId }) { group ->
            Column(Modifier.fillMaxWidth().clickable { nav.open("exercise", group.first().exercise) }.padding(horizontal = MARGIN)) {
                Rule()
                Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(group.first().exercise, Modifier.weight(1f), style = type.headlineSmall)
                    form.byExercise[group.first().exercise]?.let { change ->
                        val percent = (change * 100).roundToInt()
                        Note(if (percent == 0) "as usual" else "%+d%%".format(percent).replace('-', '−'), Modifier.padding(start = 12.dp))
                    }
                }
                val below = Modifier.padding(bottom = 16.dp)
                if (group.any { timings[it.id]?.liftSec != null }) TimedSetLines(group, timings, below, easy) else SetLines(group, below, easy)
            }
        }
        if (justFinished) {
            item {
                BoxButton(
                    "Close", Modifier.fillMaxWidth().padding(start = MARGIN, end = MARGIN, top = 16.dp), solid = true, height = 52.dp,
                ) { nav.clear() }
            }
        }
    }
    if (deleting) {
        Confirm("Delete this workout?", "It will be removed from your history and records. This can't be undone.", "Delete", { deleting = false }) {
            nav.back()
            write { repository.deleteSession(id) }
        }
    }
}

@Composable
private fun TemplateOffer(
    past: PastSession, justFinished: Boolean, templates: List<TemplateWithSets>,
    repository: WorkoutRepository, write: Writer,
) {
    val done = past.sets.filter { it.done }
    val template = templates.find { it.template.id == past.session.templateId }
    fun plan(sets: List<SessionSet>) = sets.map { listOf(it.exercise, it.reps, it.weightLb, it.warmup) }
    var message by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf("") }
    val differs = template != null && justFinished && plan(past.sets) != plan(template.sets)
    if (message == null && template != null && !differs) return
    Column(Modifier.padding(start = MARGIN, end = MARGIN, top = 24.dp)) {
        if (message != null) {
            Text(message!!, style = type.bodyLarge)
        } else if (template == null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                LineField(name, { name = it }, "Name it to save as a template", Modifier.weight(1f))
                BoxButton("Save", enabled = name.isNotBlank()) {
                    val title = name.trim()
                    write { repository.saveTemplate(newId(), title, done) }
                    message = "Saved as $title."
                }
            }
        } else {
            Text("This workout was different from the ${template.template.name} template.", style = type.bodyLarge)
            BoxButton("Update template", Modifier.padding(top = 12.dp)) {
                write { repository.saveTemplate(template.template.id, template.template.name, past.sets) }
                message = "${template.template.name} now matches this workout."
            }
        }
    }
}
