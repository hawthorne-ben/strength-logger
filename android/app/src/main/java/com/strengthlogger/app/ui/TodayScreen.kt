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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import com.strengthlogger.app.data.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/** What to do today: one workout and why that one. The others are below it. Each opens to a page with what is in it. */
@Composable
fun TodayScreen(
    templates: List<TemplateWithSets>, stats: Stats, exercises: List<Exercise>, goals: Map<String, Goal>, busy: Boolean,
    onStart: (String?) -> Unit, nav: Navigator,
    activities: List<Activity> = emptyList(), sports: Sports = Sports(), sleep: SleepLog = SleepLog(),
    refreshing: Boolean = false, problem: String? = null, onRefresh: (() -> Unit)? = null,
) = Refreshable(refreshing, onRefresh) { asked ->
    val today = LocalDate.now()
    val plan = remember(stats, templates, exercises, goals, activities, sports, sleep, today) { stats.todayPlan(templates, exercises, goals, activities, sports, today, sleep = sleep) }
    // Here, on Strava or typed in, but getting somewhere isn't one.
    val doneToday = remember(stats, activities, today) {
        (stats.sessions.filter { it.date() == today }.map { it.session.startedAt to it } + activities.filter { !it.isCommute && it.date() == today }.map { it.startedAt to it })
            .sortedByDescending { it.first }.map { it.second }
    }
    val nothingYet = doneToday.isEmpty()
    val tired = plan.strain?.let(::strainText)

    // All of a proposal leads to what it is about, around its own button.
    fun open(one: Proposal) = when {
        one.template != null -> nav.open("workout", one.template!!.template.id)
        one is Proposal.Sport -> nav.open("sport", "${one.up.goal.sport}")
        one is Proposal.Rest && one.why == RestBecause.Sleep -> nav.openSleep(if (plan.sleep?.byDebt == true) SleepLead.Debt else SleepLead.Night)
        else -> nav.open("load")
    }

    Page("Today", moves = false, large = { Days(stats, activities, exercises, sports, sleep, today, nav) }) {
        if (asked && problem != null) item { Text(problem, Modifier.padding(start = MARGIN, end = MARGIN, bottom = 16.dp), style = type.bodyLarge) }
        if (!nothingYet) item(key = "done") { Rule(Modifier.padding(horizontal = MARGIN)) }
        items(doneToday, key = { if (it is PastSession) it.session.id else (it as Activity).key }) { one ->
            if (one is PastSession) LineItem(one.session.name, Modifier.clickable { nav.open("past", one.session.id) }, note = timeText(one.session.startedAt)) {
                Note(if (one.sets.lifting().none { it.done } && one.isYoga) one.sets.yogaText().orEmpty() else countText(one.hardSets.size, "hard set"))
            } else (one as Activity).let { LineItem(it.label, Modifier.opening(it), note = timeText(it.startedAt)) { Note(it.shortFigures().joinToString("  ·  ")) } }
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
            Column(Modifier.clickable { open(first) }.padding(top = if (nothingYet) 12.dp else 28.dp, bottom = 12.dp)) {
                if (!nothingYet) Note("Next", Modifier.padding(horizontal = MARGIN))
                val below = Modifier.padding(start = MARGIN, end = MARGIN, top = 8.dp)
                val wide = Modifier.fillMaxWidth().padding(start = MARGIN, end = MARGIN, top = 20.dp)
                val t = first.template
                val holds: @Composable () -> Unit = { if (t != null) Note(t.sets.summary(), Modifier.padding(start = MARGIN, end = MARGIN, top = 4.dp), type.bodyLarge) }
                Text(first.title, Modifier.padding(horizontal = MARGIN), style = type.displaySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                when (first) {
                    is Proposal.Lift -> {
                        val next = first.next
                        Text(next.reason(tired, plan.sleep), below, style = type.bodyLarge)
                        holds()
                        BoxButton("Start", wide, solid = true, enabled = !busy, height = 56.dp) { onStart(next.template.template.id) }
                    }
                    is Proposal.Sport -> {
                        Text(first.up.reason(plan), below, style = type.bodyLarge)
                        holds()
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
        val second = plan.second
        val others = plan.others.take(if (second == null) ALTERNATIVES else ALTERNATIVES - 1)
        if (second != null || others.isNotEmpty()) item { SectionLabel("Or") }
        if (second != null) item(key = "second") {
            Column(Modifier.clickable { open(second) }) {
                Rule(Modifier.padding(horizontal = MARGIN))
                Row(Modifier.padding(horizontal = MARGIN, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(second.title, style = type.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        when (second) {
                            is Proposal.Sport -> Note(second.up.reason(plan))
                            is Proposal.Rest -> Note(second.reason(plan.sleep))
                            is Proposal.Lift -> {}
                        }
                    }
                    if (second is Proposal.Sport) {
                        val sport = second.up.goal.sport
                        if (sport.startsHere) BoxButton("Start", Modifier.padding(start = 12.dp), enabled = !busy) { onStart(second.template?.template?.id ?: sport.start) }
                        else BoxButton("Log it", Modifier.padding(start = 12.dp)) { nav.open("cardio", "$sport") }
                    }
                }
            }
        }
        items(others, key = { it.template.template.id }) { one ->
            TemplateRow(one.template, if (one.strained && tired != null) tired else if (one.tired) "Mostly muscles you've just trained" else lastDone(one.lastUsed), busy, onStart, nav)
        }
        item {
            if (first != null && second == null && others.isEmpty()) Spacer(Modifier.height(28.dp))
            Rule(Modifier.padding(horizontal = MARGIN))
            ActionRow("Suggest a workout") { nav.open("suggest", newId()) }
            Rule(Modifier.padding(horizontal = MARGIN))
            ActionRow(if (templates.isEmpty()) "New template, or start from scratch" else "All templates, or start from scratch") { nav.open("templates") }
        }
    }
}

@Composable
private fun TemplateRow(t: TemplateWithSets, note: String, busy: Boolean, onStart: (String?) -> Unit, nav: Navigator) {
    Column(Modifier.clickable { nav.open("workout", t.template.id) }) {
        Rule(Modifier.padding(horizontal = MARGIN))
        Row(Modifier.padding(horizontal = MARGIN, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(t.template.name, style = type.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Note(note)
            }
            BoxButton("Start", Modifier.padding(start = 12.dp), enabled = !busy) { onStart(t.template.id) }
        }
    }
}

/** All of them by name, and what to start without one. */
@Composable
fun TemplatesScreen(templates: List<TemplateWithSets>, stats: Stats, busy: Boolean, onStart: (String?) -> Unit, nav: Navigator) = Page("Templates", nav::back) {
    items(templates.sortedBy { it.template.name.lowercase() }, key = { it.template.id }) { TemplateRow(it, lastDone(stats.lastUsed(it.template.id)), busy, onStart, nav) }
    item {
        Rule(Modifier.padding(horizontal = MARGIN))
        ActionRow("New template") { nav.open("template", newId()) }
        if (!busy) {
            Rule(Modifier.padding(horizontal = MARGIN))
            ActionRow("Start an empty workout") { onStart(null) }
            Rule(Modifier.padding(horizontal = MARGIN))
            ActionRow("Start yoga") { onStart(yogaStart(templates)) }
        }
    }
}

/** What there is on Today besides what comes first. */
private const val ALTERNATIVES = 2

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
    RestBecause.Load -> "The last 3 days were hard"
    RestBecause.Sleep -> sleep?.text().orEmpty()
    RestBecause.Tired -> "What you train is still tired"
}

private fun easyText(why: EasyBecause, plan: TodayPlan) = when (why) {
    EasyBecause.Sleep -> plan.sleep?.text().orEmpty()
    EasyBecause.Load -> "The last 3 days were hard"
    EasyBecause.Legs -> plan.strain?.let(::strainText) ?: "Your legs might be tired" + plan.legDay?.let { " from ${if (it == LocalDate.now()) "today" else "yesterday"}'s lifting" }.orEmpty()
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

/** How long it has been if it is due, and why it should be easy. Without either, how much there was this week. */
private fun SportUp.reason(plan: TodayPlan): String {
    val last = days?.takeIf { due }?.let { "Last ${goal.sport.name.lowercase()} " + if (it == 1L) "yesterday" else "$it days ago" }
    val gentle = easy?.let { easyText(it, plan) }
    return if (last != null && gentle != null) "$last. $gentle." else last ?: gentle
        ?: plan.sleep?.takeIf { goal.sport == Kind.Yoga }?.text()
        ?: "${setCount(done)} of ${goal.amountText()} in 7 days"
}

internal fun lastDone(at: Long?) = if (at == null) "Not done yet" else "Last done ${dayText(at).replace("Today", "today").replace("Yesterday", "yesterday")}"

fun PastSession.date(): LocalDate = Instant.ofEpochSecond(session.startedAt).atZone(ZoneId.systemDefault()).toLocalDate()

private val SQUARE = 16.dp
private val SQUARES_MIDDLE = 26.dp
private val SQUARES_BELOW = 18.dp
private val dateFormat = java.time.format.DateTimeFormatter.ofPattern("EEEE, MMMM d")

/** Puts a line of text, as tall as it is given, with the middle of its capitals at [middle] from the top, which the letters under the squares don't move. */
private fun Modifier.capsOn(middle: Dp, size: TextUnit) = layout { measurable, constraints ->
    val line = measurable.measure(constraints.copy(minHeight = 0))
    val y = middle.roundToPx() + (size.toPx() * CAPS / 2).roundToInt() - line[FirstBaseline]
    layout(line.width, if (constraints.hasBoundedHeight) constraints.maxHeight else maxOf(0, y + line.height)) { line.place(0, y) }
}

/** How tall capitals are, for the size of a font. */
private const val CAPS = 0.7f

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
        Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp).height(IntrinsicSize.Min),
    ) {
        // The date is on the line of the letters under the squares.
        @Composable
        fun RowScope.figure(value: String?, meaning: String, open: () -> Unit) = Box(
            Modifier.weight(1f).fillMaxHeight().then(if (value == null) Modifier else Modifier.clickable(onClick = open)).padding(start = MARGIN),
        ) {
            if (value != null) Row(Modifier.fillMaxHeight().capsOn(SQUARES_MIDDLE, type.titleLarge.fontSize)) {
                Text(value, Modifier.alignByBaseline(), style = type.titleLarge, maxLines = 1)
                Note(meaning, Modifier.alignByBaseline().padding(start = 6.dp))
            }
            Note(today.format(dateFormat), Modifier.align(Alignment.BottomStart).padding(bottom = SQUARES_BELOW), type.labelSmall)
        }
        if (night != null) figure("%d:%02d".format(night / 60, night % 60), "sleep") { nav.openSleep(SleepLead.Night) } else figure(state?.name, "3-day strain") { nav.open("load") }
        Row(
            Modifier.clickable { nav.open("load") }.clearAndSetSemantics { contentDescription = "Strain of the last 7 days" }.padding(start = 16.dp, end = MARGIN, top = SQUARES_MIDDLE - SQUARE / 2, bottom = SQUARES_BELOW), horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            days.forEach { day ->
                val load = loads[day]
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier.size(SQUARE)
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
