package com.strengthlogger.app.ui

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.strengthlogger.app.Writer
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt
import com.strengthlogger.app.data.*
import com.strengthlogger.app.sync.ConnectionsState
import com.strengthlogger.app.sync.Sync
import com.strengthlogger.app.watch.WatchProtocol

@Composable
fun HistoryScreen(stats: Stats, nav: Navigator) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { Header("History") }
        if (stats.sessions.isEmpty()) {
            item { Note("Finished workouts show up here.", Modifier.padding(horizontal = MARGIN), type.bodyLarge) }
        } else {
            item { WeeklyStats(stats) }
        }
        stats.sessions.groupBy { YearMonth.from(it.day()) }.forEach { (month, sessions) ->
            item(key = "$month") {
                SectionLabel(month.format(if (month.year == LocalDate.now().year) thisYear else otherYears))
            }
            items(sessions, key = { it.session.id }) { past ->
                val records = remember(stats) { stats.records(past.session.id).size }
                PastRow(past, records) { nav.open("past", past.session.id) }
            }
        }
    }
}

private enum class Measure(val label: String, val of: (Week) -> Double, val text: (Double) -> String, val axis: (Double) -> String) {
    Volume("Volume", { it.volumeLb }, WatchProtocol::formatVolume, { if (it < 1000) "${it.toInt()}" else "%.1f".format(it / 1000).shorter() + "k" }),
    Sets("Sets", { it.workingSets.toDouble() }, { "${it.toInt()}" }, { "${it.toInt()}" }),
    Hours("Time", { it.minutes / 60.0 }, { minutesText((it * 60).roundToInt()) }, { "${"%.1f".format(it).shorter()}h" }),
}

private fun String.shorter() = if ('.' in this) trimEnd('0').trimEnd('.') else this

/** Twelve times seven days in bars, up to today. Touch one to read it, and a figure to chart it instead. */
@Composable
private fun WeeklyStats(stats: Stats) {
    val today = LocalDate.now()
    val weeks = remember(stats, today) { stats.weeks(12, today) }
    var measure by rememberSaveable { mutableStateOf(Measure.Volume) }
    var picked by remember(weeks) { mutableIntStateOf(weeks.lastIndex) }
    val week = weeks[picked]
    Column {
        Note(if (picked == weeks.lastIndex) "Last 7 days" else "${week.start.format(shortDay)} – ${week.start.plusDays(6).format(shortDay)}", Modifier.padding(horizontal = MARGIN))
        Row(Modifier.padding(horizontal = MARGIN).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            Measure.entries.forEach { m ->
                val chosen = m == measure
                val ink = if (chosen) colors.onSurface else colors.onSurfaceVariant
                Column(
                    Modifier.selectable(chosen, role = Role.Tab) { measure = m }.padding(vertical = 8.dp).width(IntrinsicSize.Max),
                ) {
                    Text(m.text(m.of(week)), style = type.headlineMedium, color = ink, maxLines = 1)
                    Text(m.label, Modifier.padding(bottom = 4.dp), style = type.bodySmall, color = ink)
                    Box(Modifier.fillMaxWidth().height(2.dp).background(if (chosen) colors.primary else Color.Transparent))
                }
            }
        }
        BarChart(
            weeks.map(measure.of), picked, { picked = it }, measure.axis,
            weeks.first().start.format(shortDay), "Today", "${measure.label} by week",
        )
    }
}

private val shortDay = DateTimeFormatter.ofPattern("MMM d")
private val thisYear = DateTimeFormatter.ofPattern("MMMM")
private val otherYears = DateTimeFormatter.ofPattern("MMMM yyyy")

private fun PastSession.day(): LocalDate = Instant.ofEpochSecond(session.startedAt).atZone(ZoneId.systemDefault()).toLocalDate()

@Composable
private fun PastRow(past: PastSession, records: Int, onClick: () -> Unit) {
    val day = past.day()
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
                Note(past.sets.filter { it.done }.groups().joinToString(", ") { it.first().exercise })
                Note("${minutesText(past.minutes)}  ·  ${WatchProtocol.formatVolume(past.volumeLb)}")
            }
        }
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
                "Time" to minutesText(past.minutes), (if (past.workingSets == 1) "Set" else "Sets") to "${past.workingSets}",
                "Volume" to WatchProtocol.formatVolume(past.volumeLb),
            )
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
        item { TemplateOffer(past, justFinished, templates, repository, write) }
        item { SectionLabel("Exercises") }
        items(past.sets.filter { it.done }.groups(), key = { it.first().groupId }) { group ->
            Column(Modifier.fillMaxWidth().clickable { nav.open("exercise", group.first().exercise) }.padding(horizontal = MARGIN)) {
                Rule()
                Text(group.first().exercise, Modifier.padding(top = 14.dp), style = type.headlineSmall)
                val below = Modifier.padding(bottom = 16.dp)
                if (group.any { timings[it.id]?.liftSec != null }) TimedSetLines(group, timings, below) else SetLines(group, below)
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
        } else if (justFinished && plan(past.sets) != plan(template.sets)) {
            Text("This workout was different from the ${template.template.name} template.", style = type.bodyLarge)
            BoxButton("Update template", Modifier.padding(top = 12.dp)) {
                write { repository.saveTemplate(template.template.id, template.template.name, past.sets) }
                message = "${template.template.name} now matches this workout."
            }
        }
    }
}
