package com.strengthlogger.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.strengthlogger.app.Writer
import com.strengthlogger.app.data.*

/** A template to look at before doing it: what is in it, what is different this time, and Start. Changing it is a page further. */
@Composable
fun WorkoutPage(
    id: String, templates: List<TemplateWithSets>, stats: Stats, busy: Boolean, onStart: (String) -> Unit,
    nav: Navigator, repository: WorkoutRepository, write: Writer,
) {
    // A new one is still being saved, and one just deleted stays until the page is gone.
    var seen by remember { mutableStateOf<TemplateWithSets?>(null) }
    val found = templates.find { it.template.id == id }
    SideEffect { if (found != null) seen = found }
    val shown = found ?: seen ?: return
    val template = shown.template
    val sets = shown.sets
    var deleting by remember { mutableStateOf(false) }
    val bodyLb = stats.body.latest?.weightLb
    val last = remember(stats, id) { stats.sessions.firstOrNull { it.session.templateId == id }?.session?.startedAt }

    Page(
        template.name, nav::back,
        action = {
            BoxButton("Edit") { nav.open("template", id) }
            ActionMenu("Options for ${template.name}", "Delete" to { deleting = true })
        },
        footer = { if (!busy) FooterButton("Start") { onStart(id) } },
    ) {
        item { Note("${sets.summary()}  ·  ${lastDone(last)}", Modifier.padding(start = MARGIN, end = MARGIN, bottom = 20.dp), type.bodyLarge) }
        items(sets.groups(), key = { it.first().groupId }) { group ->
            val exercise = group.first().exercise
            val (change, plateau) = remember(group, stats, templates) {
                stats.ready(exercise, templates)?.let { ready -> group.setFor(ready, bodyLb)?.let { it to ready } } to stats.plateau(exercise)
            }
            Column(Modifier.fillMaxWidth().clickable { nav.open("exercise", exercise) }) {
                Rule(Modifier.padding(horizontal = MARGIN))
                Text(exercise, Modifier.padding(start = MARGIN, end = MARGIN, top = 14.dp), style = type.headlineSmall)
                Note(group.planText(), Modifier.padding(start = MARGIN, end = MARGIN, top = 2.dp, bottom = if (change != null) 0.dp else if (plateau != null) 4.dp else 16.dp), type.bodyLarge)
                if (change != null) Row(Modifier.padding(start = MARGIN, end = MARGIN - 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    val (set, ready) = change
                    Text("Ready for ${readyText(ready)}", Modifier.weight(1f), style = type.bodyMedium)
                    Text(
                        "Use it", Modifier.clickable(role = Role.Button) { write { repository.setTemplateNumbers(set.id, ready.weightLb, ready.reps) } }.padding(horizontal = 12.dp, vertical = 14.dp),
                        style = type.labelLarge.copy(textDecoration = TextDecoration.Underline),
                    )
                } else if (plateau != null) Text(flatText(plateau), Modifier.padding(start = MARGIN, end = MARGIN, bottom = 16.dp), style = type.bodyMedium, color = attention)
            }
        }
    }
    if (deleting) Confirm("Delete ${template.name}?", "Workouts you did with it stay in your history.", "Delete", { deleting = false }) {
        nav.back()
        write { repository.deleteTemplate(id) }
    }
}

/** "5 exercises, 19 sets" */
fun List<SessionSet>.summary(): String {
    if (all { it.isYoga }) return joinToString(", ") { it.minutesLabel }
    val climbs = count { it.isClimb }
    val lifts = count { it.isLift }
    return listOfNotNull(
        countText(groups().size, "exercise"), countText(lifts, "set").takeIf { lifts > 0 }, countText(climbs, "climb").takeIf { climbs > 0 },
    ).joinToString(", ")
}

/** "90 × 8, 2 sets of 120 × 8" */
private fun List<SessionSet>.planText(): String {
    if (first().isClimb) return joinToString(", ") { setText(it) }
    val runs = ArrayList<Pair<String, Int>>()
    for (one in map { setText(it).replace(" lb ×", " ×") }) {
        if (runs.lastOrNull()?.first == one) runs[runs.lastIndex] = one to runs.last().second + 1 else runs += one to 1
    }
    return runs.joinToString(", ") { (one, times) -> if (times == 1) one else "$times sets of $one" }
}
