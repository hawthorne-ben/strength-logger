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
    activities: List<Activity> = emptyList(), sports: Sports = Sports(),
) {
    var deleting by remember { mutableStateOf<Template?>(null) }
    val today = LocalDate.now()
    val plan = remember(stats, templates, exercises, goals, activities, sports, today) { stats.todayPlan(templates, exercises, goals, activities, sports, today) }
    val doneToday = remember(stats, today) { stats.sessions.filter { it.date() == today } }
    val loggedToday = remember(activities, today) { activities.filter { it.logged != null && it.date() == today } }
    val nothingYet = doneToday.isEmpty() && loggedToday.isEmpty()
    val tired = plan.strain?.let(::strainText)
    @Composable
    fun options(t: Template) = ActionMenu(
        "Options for ${t.name}",
        "Edit" to { nav.open("template", t.id) },
        "Delete" to { deleting = t },
    )

    Page("Today", moves = false, large = { Days(stats, activities, today) }) {
        items(doneToday, key = { it.session.id }) { past ->
            LineItem(past.session.name, Modifier.clickable { nav.open("past", past.session.id) }, note = timeText(past.session.startedAt)) {
                Note(countText(past.hardSets.size, "hard set"))
            }
        }
        items(loggedToday, key = { it.key }) { one ->
            LineItem(one.label, note = timeText(one.startedAt)) { Note(one.figures().joinToString("  ·  ")) }
        }
        if (templates.isEmpty()) {
            item {
                Text("No templates yet", Modifier.padding(horizontal = MARGIN, vertical = 12.dp), style = type.headlineLarge)
                Note(
                    "Save the workouts you repeat as templates, and the one to do next will be here. " +
                        "You can also turn any finished workout into one.",
                    Modifier.padding(start = MARGIN, end = MARGIN, bottom = 28.dp), type.bodyLarge,
                )
            }
        }
        val first = plan.first
        if (first != null) item(key = "next") {
            Column(Modifier.padding(top = if (nothingYet) 12.dp else 28.dp, bottom = 12.dp)) {
                if (!nothingYet) Note("Next", Modifier.padding(horizontal = MARGIN))
                val below = Modifier.padding(start = MARGIN, end = MARGIN, top = 8.dp)
                val wide = Modifier.fillMaxWidth().padding(start = MARGIN, end = MARGIN, top = 20.dp)
                val t = first.template
                Row(Modifier.padding(start = MARGIN, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        first.title, Modifier.weight(1f).then(if (t == null) Modifier else Modifier.clickable { nav.open("template", t.template.id) }),
                        style = type.displaySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    if (t != null) options(t.template)
                }
                when (first) {
                    is Proposal.Lift -> {
                        val next = first.next
                        Text(next.reason(tired), below, style = type.bodyLarge)
                        BoxButton("Start", wide, solid = true, enabled = !busy, height = 56.dp) { onStart(next.template.template.id) }
                    }
                    is Proposal.Sport -> {
                        Text(first.up.reason(plan.strain), below, style = type.bodyLarge)
                        if (first.up.goal.sport == Kind.Climb) BoxButton("Start", wide, solid = true, enabled = !busy, height = 56.dp) { onStart(t?.template?.id) }
                        else BoxButton("Log it", wide, height = 56.dp) { nav.open("cardio", "${first.up.goal.sport}") }
                    }
                    is Proposal.Rest -> Column(below) { Text(first.reason(), style = type.bodyLarge) }
                }
            }
        }
        if (first is Proposal.Lift) item(key = "changes") {
            Changes(first.next.template, stats, templates, nav) { set, ready -> write { repository.setTemplateNumbers(set.id, ready.weightLb, ready.reps) } }
        }
        val second = plan.second
        if (second != null || plan.others.isNotEmpty()) item { SectionLabel("Or") }
        if (second != null) item(key = "second") {
            Column {
                Rule(Modifier.padding(horizontal = MARGIN))
                Row(Modifier.padding(start = MARGIN, end = if (second.template == null) MARGIN else 8.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(second.title, style = type.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        when (second) {
                            is Proposal.Sport -> Note(second.up.reason(plan.strain))
                            is Proposal.Rest -> Note(second.reason())
                            is Proposal.Lift -> {}
                        }
                    }
                    if (second is Proposal.Sport) {
                        val sport = second.up.goal.sport
                        if (sport == Kind.Climb) BoxButton("Start", Modifier.padding(start = 12.dp), enabled = !busy) { onStart(second.template?.template?.id) }
                        else BoxButton("Log it", Modifier.padding(start = 12.dp)) { nav.open("cardio", "$sport") }
                    }
                    second.template?.let { options(it.template) }
                }
            }
        }
        items(plan.others, key = { it.template.template.id }) { one ->
            val t = one.template
            Column(Modifier.clickable { nav.open("template", t.template.id) }) {
                Rule(Modifier.padding(horizontal = MARGIN))
                Row(Modifier.padding(start = MARGIN, end = 8.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(t.template.name, style = type.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Note(if (one.strained && tired != null) tired else if (one.tired) "Mostly muscles you've just trained" else lastDone(one.lastUsed))
                    }
                    BoxButton("Start", Modifier.padding(start = 12.dp), enabled = !busy) { onStart(t.template.id) }
                    options(t.template)
                }
            }
        }
        item {
            if (first != null && second == null && plan.others.isEmpty()) Spacer(Modifier.height(28.dp))
            LogCardioRow(nav)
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

private val Proposal.template get() = when (this) {
    is Proposal.Lift -> next.template
    is Proposal.Sport -> up.template?.template
    is Proposal.Rest -> null
}

private val Proposal.title get() = when (this) {
    is Proposal.Lift -> next.template.template.name
    is Proposal.Sport -> template?.template?.name ?: if (up.easy != null) "Easy ride" else up.goal.sport.name
    is Proposal.Rest -> if (ride) "Easy ride or rest" else "Rest day"
}

private fun Proposal.Rest.reason() = if (heavy) "The last 3 days were heavy" else "What you train is still tired"

private fun easyText(why: EasyBecause, strain: Activity?) = when (why) {
    EasyBecause.Load -> "The last 3 days were heavy"
    EasyBecause.Legs -> strain?.let(::strainText) ?: "Your legs might be tired"
    EasyBecause.LastRide -> "Your last ride was hard"
    EasyBecause.LastRides -> "None of your last 3 rides were easy"
}

/** "Your legs might be tired from yesterday's ride" */
private fun strainText(one: Activity) = "Your legs might be tired from ${if (one.date() == LocalDate.now()) "today" else "yesterday"}'s ${one.kind.name.lowercase()}"

/** Why this one, in a line. [legs] is what may have tired them, which is also why it isn't a leg day. */
private fun NextUp.reason(legs: String?): String {
    val off = "so a day off is fine too"
    if (strained && legs != null) return "$legs, $off"
    if (tired) return "You've just trained most of these muscles, $off"
    val why = when {
        gaps.any { it.goal != null } -> "Targets muscles short of their goals"
        gaps.isNotEmpty() -> "Targets muscles you've trained least this week"
        else -> lastDone(lastUsed)
    }
    return if (legs == null) why else "$why. $legs."
}

/** Why it should be easy, else how long it has been if it is due, else how much there was this week. */
private fun SportUp.reason(strain: Activity?): String = easy?.let { easyText(it, strain) }
    ?: days?.takeIf { due }?.let { "Last ${goal.sport.name.lowercase()} " + if (it == 1L) "yesterday" else "$it days ago" }
    ?: "${setCount(done)} of ${goal.amountText()} in 7 days"

private fun lastDone(at: Long?) = if (at == null) "Not done yet" else "Last done ${dayText(at).replace("Today", "today").replace("Yesterday", "yesterday")}"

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
private fun Days(stats: Stats, activities: List<Activity>, today: LocalDate) {
    val trained = remember(stats, activities, today) {
        (stats.weeks(1, today).single().sessions.map { it.date() } + activities.filter { it.isTraining }.map { it.date() }).toSet()
    }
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
