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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.strengthlogger.app.Writer
import com.strengthlogger.app.data.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** What to do today: one workout, why that one, and what is different this time. The others are below it. */
@Composable
fun TodayScreen(
    templates: List<TemplateWithSets>, stats: Stats, exercises: List<Exercise>, goals: Map<String, Goal>, busy: Boolean,
    onStart: (String?) -> Unit, nav: Navigator, repository: WorkoutRepository, write: Writer,
) {
    var deleting by remember { mutableStateOf<Template?>(null) }
    val today = LocalDate.now()
    val ranked = remember(stats, templates, exercises, goals, today) { stats.nextUp(templates, exercises, goals, today) }
    val doneToday = remember(stats, today) { stats.sessions.filter { it.date() == today } }
    val next = ranked.firstOrNull()
    @Composable
    fun options(t: Template) = ActionMenu(
        "Options for ${t.name}",
        "Edit" to { nav.open("template", t.id) },
        "Delete" to { deleting = t },
    )

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { Days(stats, today) }
        items(doneToday, key = { it.session.id }) { past ->
            LineItem(past.session.name, Modifier.clickable { nav.open("past", past.session.id) }, note = timeText(past.session.startedAt)) {
                Note(countText(past.hardSets.size, "hard set"))
            }
        }
        if (next == null) {
            item {
                Text("No templates yet", Modifier.padding(horizontal = MARGIN, vertical = 12.dp), style = type.headlineLarge)
                Note(
                    "Save the workouts you repeat as templates, and the one to do next will be here. " +
                        "You can also turn any finished workout into one.",
                    Modifier.padding(start = MARGIN, end = MARGIN, bottom = 28.dp), type.bodyLarge,
                )
            }
        } else {
            item(key = "next") {
                val t = next.template
                Column(Modifier.padding(top = if (doneToday.isEmpty()) 12.dp else 28.dp, bottom = 12.dp)) {
                    if (doneToday.isNotEmpty()) Note("Next", Modifier.padding(horizontal = MARGIN))
                    Row(Modifier.padding(start = MARGIN, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            t.template.name, Modifier.weight(1f).clickable { nav.open("template", t.template.id) },
                            style = type.displaySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                        options(t.template)
                    }
                    Column(Modifier.padding(start = MARGIN, end = MARGIN, top = 8.dp)) {
                        if (next.tired) Text("You've just trained most of these muscles, so a day off is fine too.", style = type.bodyLarge)
                        else if (next.gaps.isNotEmpty()) Text("Hard sets in 7 days: ${next.gaps.joinToString(", ", transform = ::gapText)}", style = type.bodyLarge)
                        Note(lastDone(next.lastUsed), style = type.bodyLarge)
                    }
                    Note(t.sets.groups().joinToString(", ") { it.first().exercise }, Modifier.padding(start = MARGIN, end = MARGIN, top = 8.dp))
                    BoxButton(
                        "Start", Modifier.fillMaxWidth().padding(start = MARGIN, end = MARGIN, top = 20.dp), solid = true, enabled = !busy, height = 56.dp,
                    ) { onStart(t.template.id) }
                }
            }
            item(key = "changes") { Changes(next.template, stats, templates, nav) { set, ready -> write { repository.setTemplateNumbers(set.id, ready.weightLb, ready.reps) } } }
            if (ranked.size > 1) item { SectionLabel("Or") }
            items(ranked.drop(1), key = { it.template.template.id }) { (t, lastUsed, tired, gaps) ->
                Column(Modifier.clickable { nav.open("template", t.template.id) }) {
                    Rule(Modifier.padding(horizontal = MARGIN))
                    Row(Modifier.padding(start = MARGIN, end = 8.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(t.template.name, style = type.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Note(lastDone(lastUsed))
                            if (tired) Note("Mostly muscles you've just trained")
                            else if (gaps.isNotEmpty()) Note(gaps.joinToString(", ", transform = ::gapText))
                        }
                        BoxButton("Start", Modifier.padding(start = 12.dp), enabled = !busy) { onStart(t.template.id) }
                        options(t.template)
                    }
                }
            }
        }
        item {
            if (ranked.size == 1) Spacer(Modifier.height(28.dp))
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

private fun lastDone(at: Long?) = if (at == null) "Not done yet" else "Last done ${dayText(at).replace("Today", "today").replace("Yesterday", "yesterday")}"

/** "Back 2 of 10", or just "Back 2" if it has no goal. */
private fun gapText(gap: Gap) = "${gap.muscle} ${setCount(gap.done)}" + (gap.goal?.let { " of $it" } ?: "")

/** The exercises in it that are ready for more weight, or that have been standing still. */
@Composable
private fun Changes(t: TemplateWithSets, stats: Stats, templates: List<TemplateWithSets>, nav: Navigator, onUse: (SessionSet, Ready) -> Unit) {
    val bodyLb = stats.body.latest?.weightLb
    val (ready, flat) = remember(t, stats, templates) {
        val groups = t.sets.groups().distinctBy { it.first().exercise }
        val ready = groups.mapNotNull { group ->
            stats.ready(group.first().exercise, templates)?.let { ready -> group.setFor(ready, bodyLb)?.let { it to ready } }
        }
        val names = ready.map { it.first.exercise }
        ready to groups.map { it.first().exercise }.filter { it !in names }.mapNotNull { name -> stats.plateau(name)?.let { name to it } }
    }
    if (ready.isEmpty() && flat.isEmpty()) return
    Column {
        SectionLabel("This time")
        ready.forEach { (set, more) ->
            LineItem(set.exercise, Modifier.clickable { nav.open("exercise", set.exercise) }) {
                Text(readyText(more), style = type.bodyMedium)
                Text(
                    "Use it", Modifier.clickable(role = Role.Button) { onUse(set, more) }.padding(vertical = 12.dp),
                    style = type.labelLarge.copy(textDecoration = TextDecoration.Underline),
                )
            }
        }
        flat.forEach { (name, plateau) ->
            LineItem(name, Modifier.clickable { nav.open("exercise", name) }) { Text(flatText(plateau), style = type.bodyMedium, color = attention) }
        }
    }
}

private val longDay = DateTimeFormatter.ofPattern("EEEE, MMMM d")

fun PastSession.date(): LocalDate = Instant.ofEpochSecond(session.startedAt).atZone(ZoneId.systemDefault()).toLocalDate()

/** The date, and a square for each of the last seven days, filled in if you trained. */
@Composable
private fun Days(stats: Stats, today: LocalDate) {
    val trained = remember(stats, today) { stats.weeks(1, today).single().sessions.map { it.date() }.toSet() }
    Row(
        Modifier.fillMaxWidth().padding(start = MARGIN, end = MARGIN, top = 28.dp, bottom = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
    ) {
        Note(today.format(longDay))
        Row(
            Modifier.clearAndSetSemantics { }, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            (6L downTo 0L).map { today.minusDays(it) }.forEach { day ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier.size(12.dp).then(
                            if (day in trained) Modifier.background(colors.primary)
                            else Modifier.border(1.dp, if (day == today) colors.onSurface else colors.outlineVariant)
                        )
                    )
                    Text(
                        day.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault()), Modifier.padding(top = 2.dp),
                        style = type.labelSmall, color = if (day == today) colors.onSurface else colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
