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
import java.time.DayOfWeek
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
        item { Week(stats.thisWeek()) }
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
            ActionRow("Strava and Google Drive") { nav.open("connections") }
        }
    }
    deleting?.let { t ->
        Confirm("Delete ${t.name}?", "Workouts you did with it stay in your history.", "Delete", { deleting = null }) {
            write { repository.deleteTemplate(t.id) }
        }
    }
}

private val longDay = DateTimeFormatter.ofPattern("EEEE, MMMM d")
private val numbers = listOf("", "One", "Two", "Three", "Four", "Five", "Six", "Seven", "Eight", "Nine")

/** The week in a sentence, with a square for each day filled in once you've trained. */
@Composable
private fun Week(week: List<PastSession>) {
    val today = LocalDate.now()
    val trained = week.map { Instant.ofEpochSecond(it.session.startedAt).atZone(ZoneId.systemDefault()).dayOfWeek }.toSet()
    Column(Modifier.padding(start = MARGIN, end = MARGIN, top = 28.dp, bottom = 32.dp)) {
        Note(today.format(longDay))
        Text(
            when (week.size) {
                0 -> "No workouts this week."
                1 -> "One workout this week."
                else -> "${numbers.getOrNull(week.size) ?: week.size} workouts this week."
            },
            Modifier.padding(top = 6.dp, bottom = 24.dp), style = type.headlineLarge,
        )
        Row(verticalAlignment = Alignment.Bottom) {
            Row(Modifier.weight(1f).clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DayOfWeek.entries.forEach { day ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            Modifier.size(18.dp).then(
                                if (day in trained) Modifier.background(colors.primary)
                                else Modifier.border(1.dp, if (day == today.dayOfWeek) colors.onSurface else colors.outlineVariant)
                            )
                        )
                        Text(
                            day.getDisplayName(TextStyle.NARROW, Locale.getDefault()), Modifier.padding(top = 6.dp),
                            style = type.labelSmall,
                            color = if (day == today.dayOfWeek) colors.onSurface else colors.onSurfaceVariant,
                        )
                    }
                }
            }
            if (week.isNotEmpty()) Note("${WatchProtocol.formatVolume(week.sumOf { it.volumeLb })} lifted", style = type.bodySmall)
        }
    }
}
