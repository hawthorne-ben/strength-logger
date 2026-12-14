package com.strengthlogger.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.strengthlogger.app.Writer
import com.strengthlogger.app.data.*
import com.strengthlogger.app.watch.WatchProtocol
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

@Composable
fun HomeScreen(
    templates: List<TemplateWithSets>, stats: Stats, busy: Boolean,
    onStart: (String?) -> Unit, nav: Navigator, repository: WorkoutRepository, write: Writer,
) {
    var deleting by remember { mutableStateOf<Template?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { Opening(stats) }
        if (templates.isEmpty()) {
            item {
                Rule(Modifier.padding(horizontal = MARGIN))
                Note(
                    "Save the workouts you repeat as templates and they'll be listed here. " +
                        "You can also turn any finished workout into one.",
                    Modifier.padding(horizontal = MARGIN, vertical = 20.dp), type.bodyLarge,
                )
            }
        }
        items(templates, key = { it.template.id }) { t ->
            Column(Modifier.clickable { nav.open("template", t.template.id) }) {
                Rule(Modifier.padding(horizontal = MARGIN))
                Row(Modifier.padding(start = MARGIN, end = 8.dp, top = 16.dp, bottom = 18.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(t.template.name, style = type.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Note(t.sets.groups().joinToString(", ") { it.first().exercise }, Modifier.padding(top = 2.dp))
                        stats.lastUsed(t.template.id)?.let { Note("Last done ${dayText(it).replace("Today", "today").replace("Yesterday", "yesterday")}") }
                    }
                    Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        BoxButton("Start", enabled = !busy) { onStart(t.template.id) }
                        ActionMenu(
                            "Options for ${t.template.name}",
                            "Edit" to { nav.open("template", t.template.id) },
                            "Delete" to { deleting = t.template },
                        )
                    }
                }
            }
        }
        item {
            Rule(Modifier.padding(horizontal = MARGIN))
            if (!busy) {
                ActionRow("Start an empty workout") { onStart(null) }
                Rule(Modifier.padding(horizontal = MARGIN))
            }
            ActionRow("New template") { nav.open("template", newId()) }
            Rule(Modifier.padding(horizontal = MARGIN))
            ActionRow("Backup and Strava") { nav.open("connections") }
        }
    }
    deleting?.let { t ->
        Confirm("Delete ${t.name}?", "Workouts you did with it stay in your history.", "Delete", { deleting = null }) {
            write { repository.deleteTemplate(t.id) }
        }
    }
}

private val longDay = DateTimeFormatter.ofPattern("EEEE, MMMM d")

/** The weight lifted in the last seven days, and a square for each of them, filled in if you trained. */
@Composable
private fun Opening(stats: Stats) {
    val today = LocalDate.now()
    val (last, week) = remember(stats, today) { stats.weeks(2, today) }
    val trained = week.sessions.map { Instant.ofEpochSecond(it.session.startedAt).atZone(ZoneId.systemDefault()).toLocalDate() }.toSet()
    Column(Modifier.padding(top = 28.dp, bottom = 32.dp)) {
        if (week.volumeLb > 0) {
            Note(today.format(longDay), Modifier.padding(start = MARGIN, end = MARGIN, bottom = 8.dp))
            BigFigure(WatchProtocol.formatVolume(week.volumeLb).removeSuffix(" lb"), "lb lifted in the last 7 days")
            if (last.volumeLb > 0) {
                Note("7 days before: ${WatchProtocol.formatVolume(last.volumeLb)}", Modifier.padding(horizontal = MARGIN), type.bodyLarge)
            }
        } else {
            Text(today.format(longDay), Modifier.padding(horizontal = MARGIN), style = type.headlineLarge)
        }
        Row(
            Modifier.padding(start = MARGIN, end = MARGIN, top = 24.dp).clearAndSetSemantics {},
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            (0L..6).map(week.start::plusDays).forEach { day ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier.size(18.dp).then(
                            if (day in trained) Modifier.background(colors.primary)
                            else Modifier.border(1.dp, if (day == today) colors.onSurface else colors.outlineVariant)
                        )
                    )
                    Text(
                        day.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault()), Modifier.padding(top = 6.dp),
                        style = type.labelSmall,
                        color = if (day == today) colors.onSurface else colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
