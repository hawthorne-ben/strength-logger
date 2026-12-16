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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.strengthlogger.app.Writer
import com.strengthlogger.app.data.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/** What to do today: one workout, why that one, and what is different this time. The others are below it. */
@Composable
fun TodayScreen(
    templates: List<TemplateWithSets>, stats: Stats, exercises: List<Exercise>, goals: Map<String, Goal>, busy: Boolean,
    onStart: (String?) -> Unit, nav: Navigator, repository: WorkoutRepository, write: Writer,
    activities: List<Activity> = emptyList(), sports: Sports = Sports(), sleep: SleepLog = SleepLog(),
    refreshing: Boolean = false, problem: String? = null, onRefresh: (() -> Unit)? = null,
) = Refreshable(refreshing, onRefresh) { asked ->
    var deleting by remember { mutableStateOf<Template?>(null) }
    val today = LocalDate.now()
    val plan = remember(stats, templates, exercises, goals, activities, sports, sleep, today) { stats.todayPlan(templates, exercises, goals, activities, sports, today, sleep = sleep) }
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

    Page("Today", moves = false, large = { Days(stats, activities, exercises, sports, sleep, today, nav) }) {
        if (asked && problem != null) item { Text(problem, Modifier.padding(start = MARGIN, end = MARGIN, bottom = 16.dp), style = type.bodyLarge) }
        items(doneToday, key = { it.session.id }) { past ->
            LineItem(past.session.name, Modifier.clickable { nav.open("past", past.session.id) }, note = timeText(past.session.startedAt)) {
                Note(if (past.sets.lifting().none { it.done } && past.isYoga) past.sets.yogaText().orEmpty() else countText(past.hardSets.size, "hard set"))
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
                        Text(next.reason(tired, plan.sleep), below, style = type.bodyLarge)
                        BoxButton("Start", wide, solid = true, enabled = !busy, height = 56.dp) { onStart(next.template.template.id) }
                    }
                    is Proposal.Sport -> {
                        Text(first.up.reason(plan.strain, plan.sleep), below, style = type.bodyLarge)
                        if (first.up.goal.sport.startsHere) BoxButton("Start", wide, solid = true, enabled = !busy, height = 56.dp) { onStart(t?.template?.id ?: first.up.goal.sport.start) }
                        else BoxButton("Log it", wide, height = 56.dp) { nav.open("cardio", "${first.up.goal.sport}") }
                    }
                    is Proposal.Rest -> {
                        val severe = plan.sleep?.level == SleepLevel.Severe
                        Text(first.reason(plan.sleep), below, style = type.bodyLarge, color = if (severe) attention else colors.onSurface)
                        if (first.yoga) BoxButton("Start yoga", wide, enabled = !busy, height = 56.dp) { onStart(yogaStart(templates)) }
                    }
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
                            is Proposal.Sport -> Note(second.up.reason(plan.strain, plan.sleep))
                            is Proposal.Rest -> Note(second.reason(plan.sleep))
                            is Proposal.Lift -> {}
                        }
                    }
                    if (second is Proposal.Sport) {
                        val sport = second.up.goal.sport
                        if (sport.startsHere) BoxButton("Start", Modifier.padding(start = 12.dp), enabled = !busy) { onStart(second.template?.template?.id ?: sport.start) }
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
                if ((first as? Proposal.Rest)?.yoga != true) {
                    ActionRow("Start yoga") { onStart(yogaStart(templates)) }
                    Rule(Modifier.padding(horizontal = MARGIN))
                }
                ActionRow("Start an empty workout") { onStart(null) }
                Rule(Modifier.padding(horizontal = MARGIN))
            }
            ActionRow("New template") { nav.open("template", newId()) }
            Rule(Modifier.padding(horizontal = MARGIN))
            ActionRow("Connections") { nav.open("connections") }
        }
    }
    deleting?.let { t ->
        Confirm("Delete ${t.name}?", "Workouts you did with it stay in your history.", "Delete", { deleting = null }) {
            write { repository.deleteTemplate(t.id) }
        }
    }
}

/** The sports that are done in here. The others are recorded elsewhere, or logged afterwards. */
private val Kind.startsHere get() = this == Kind.Climb || this == Kind.Yoga
private val Kind.start get() = if (this == Kind.Yoga) YOGA else null
private fun yogaStart(templates: List<TemplateWithSets>) = templates.forYoga()?.template?.id ?: YOGA

private val Proposal.template get() = when (this) {
    is Proposal.Lift -> next.template
    is Proposal.Sport -> up.template?.template
    is Proposal.Rest -> null
}

private val Proposal.title get() = when (this) {
    is Proposal.Lift -> next.template.template.name
    is Proposal.Sport -> template?.template?.name ?: if (up.easy != null) "Easy ride" else up.goal.sport.name
    is Proposal.Rest -> if (ride) (if (yoga) "Easy ride or yoga" else "Easy ride or rest") else if (yoga) "Yoga or rest" else "Rest day"
}

private fun Proposal.Rest.reason(sleep: SleepState?) = when (why) {
    RestBecause.Load -> "The last 3 days were heavy"
    RestBecause.Sleep -> sleep?.text().orEmpty()
    RestBecause.Tired -> "What you train is still tired"
}

private fun easyText(why: EasyBecause, strain: Activity?, sleep: SleepState?) = when (why) {
    EasyBecause.Sleep -> sleep?.text().orEmpty()
    EasyBecause.Load -> "The last 3 days were heavy"
    EasyBecause.Legs -> strain?.let(::strainText) ?: "Your legs might be tired"
    EasyBecause.LastRide -> "Your last ride was hard"
    EasyBecause.BigRide -> "Your last ride was a big one"
    EasyBecause.LastRides -> "None of your last 3 rides were easy"
}

/** "Your legs might be tired from yesterday's ride" */
private fun strainText(one: Activity) = "Your legs might be tired from ${if (one.date() == LocalDate.now()) "today" else "yesterday"}'s ${one.kind.name.lowercase()}"

/** Why this one, in a line. After a short night that says more than the legs. [legs] is what may have tired them, which is also why it isn't a leg day. */
private fun NextUp.reason(legs: String?, sleep: SleepState?): String {
    val off = "so a day off is fine too"
    if (strained && legs != null) return "$legs, $off"
    if (tired) return "You've just trained most of these muscles, $off"
    val why = when {
        missed != null -> "No ${missed.move} in ${missed.days} days"
        gaps.any { it.goal != null } -> "Targets muscles short of their goals"
        gaps.isNotEmpty() -> "Targets muscles you've trained least this week"
        else -> lastDone(lastUsed)
    }
    val but = sleep?.text() ?: legs
    return if (but == null) why else "$why. $but."
}

/** Why it should be easy, else how long it has been if it is due, else how much there was this week. */
private fun SportUp.reason(strain: Activity?, sleep: SleepState?): String = easy?.let { easyText(it, strain, sleep) }
    ?: days?.takeIf { due }?.let { "Last ${goal.sport.name.lowercase()} " + if (it == 1L) "yesterday" else "$it days ago" }
    ?: sleep?.takeIf { goal.sport == Kind.Yoga }?.text()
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

fun PastSession.date(): LocalDate = Instant.ofEpochSecond(session.startedAt).atZone(ZoneId.systemDefault()).toLocalDate()

/** The least that something done is shaded, so that it doesn't look like a day off. */
private const val FAINTEST = 0.15f

/**
 * How you slept, or how the last days compare if that isn't known. Next to it a square for each of
 * the last seven days, shaded by its load: the most of them is solid.
 */
@Composable
private fun Days(stats: Stats, activities: List<Activity>, exercises: List<Exercise>, sports: Sports, sleep: SleepLog, today: LocalDate, nav: Navigator) {
    val days = (6L downTo 0L).map { today.minusDays(it) }
    val loads = remember(stats, activities, exercises, sports.ftp, today) { stats.loadByDay(activities, exercises, sports.ftp).filterKeys { it in days } }
    val most = loads.values.maxOrNull()?.takeIf { it > 0 } ?: 1.0
    val night = sleep[today]?.minutes
    val state = remember(stats, activities, exercises, sports.ftp, today) { stats.load(activities, exercises, sports.ftp, today).state }
    Row(
        Modifier.fillMaxWidth().padding(start = MARGIN, end = MARGIN, top = 24.dp, bottom = 16.dp).heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        @Composable
        fun figure(value: String, meaning: String, route: String) = Row(Modifier.clickable { nav.open(route) }.padding(vertical = 12.dp)) {
            Text(value, Modifier.alignByBaseline(), style = type.titleLarge, maxLines = 1)
            Note(meaning, Modifier.alignByBaseline().padding(start = 6.dp))
        }
        if (night != null) figure("%d:%02d".format(night / 60, night % 60), "sleep", "sleep") else if (state != null) figure(state.name, "3-day load", "load")
        Spacer(Modifier.weight(1f))
        Row(
            Modifier.clickable { nav.open("load") }.clearAndSetSemantics { contentDescription = "Load of the last 7 days" }, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            days.forEach { day ->
                val load = loads[day]
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier.size(16.dp)
                            .then(if (load == null) Modifier else Modifier.background(colors.primary.copy(alpha = maxOf(FAINTEST, (load / most).toFloat()))))
                            .then(if (load != null && day != today) Modifier else Modifier.border(1.dp, if (day == today) colors.onSurface else colors.outlineVariant))
                    )
                    Text(
                        day.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault()), Modifier.padding(top = 4.dp),
                        style = type.labelSmall, color = if (day == today) colors.onSurface else colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
