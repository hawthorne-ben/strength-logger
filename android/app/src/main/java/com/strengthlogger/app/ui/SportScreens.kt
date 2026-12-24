package com.strengthlogger.app.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.strengthlogger.app.data.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/** "4 hours", "1 hour", or "2 times" */
fun SportGoal.amountText() = countText(amount, if (sport.byTimes) "time" else "hour")

private fun countText(amount: Double, noun: String) = "${setCount(amount)} $noun${if (amount == 1.0) "" else "s"}"

/** "4 hours, every 4 days" */
fun SportGoal.text() = "${amountText()}, every ${if (maxGapDays == 1) "day" else "$maxGapDays days"}"

/** What there was of lifting and each other sport with a goal. */
@Composable
fun SportRows(week: Week, activities: List<Activity>, exercises: List<Exercise>, goals: Map<String, Goal>, sports: Sports, nav: Navigator) {
    val rows = SPORTS.filter { it.key in sports.goals }
    val lifting = remember(week, exercises, goals) { goals.progress(week.sessions.credits(exercises)) }
    Column {
        if (lifting != null) BarRow("Lifting", lifting.first / lifting.second, null, { nav.open("goals") }) {
            Column(horizontalAlignment = Alignment.End) {
                Row {
                    Text("${lifting.first.toInt()}", style = type.titleMedium)  // not rounded up to a goal that isn't reached
                    Note(" / ${lifting.second}", style = type.titleMedium)
                }
                Note("sets for goals", style = type.labelSmall)  // fewer than all hard sets
            }
        }
        rows.forEach { (sport, name) ->
            val goal = sports.goals.getValue(sport)
            val done = amountOf(sport, week.sessions, activities, week.start, week.start.plusDays(6))
            BarRow(name, done / goal.amount, null, { nav.open("sport", "$sport") }) {
                Text(setCount(done), style = type.titleMedium)
                Note(" / ${setCount(goal.amount)}${if (sport.byTimes) "" else " h"}", style = type.titleMedium)
            }
        }
    }
}

/** What the strain page starts with: the number you tapped to get there. */
enum class StrainLead { Day, Week, Recent }

/** To the strain page, as it was at the end of [day] if that isn't today. */
fun Navigator.openStrain(lead: StrainLead, day: LocalDate? = null) = open("load", if (day == null || day >= LocalDate.now()) "$lead" else "$lead/$day")

/** Strain a day, always on the same scale, with a mark at what is usual. */
@Composable
fun StrainBar(amount: Double, usually: Double?, modifier: Modifier) = BarLine(amount / HUGE_DAY, modifier, mark = usually?.let { it / HUGE_DAY })

/** The average day of that week. */
@Composable
fun LoadRow(week: Week, stats: Stats, activities: List<Activity>, exercises: List<Exercise>, sports: Sports, current: Boolean, nav: Navigator) {
    val end = week.start.plusDays(6)
    val load = remember(week.start, stats, activities, exercises, sports.ftp) { stats.load(activities, exercises, sports.ftp, end, over = !current) }
    Row(
        Modifier.fillMaxWidth().clickable { nav.openStrain(StrainLead.Week, end) }.padding(horizontal = MARGIN).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Strain", Modifier.width(104.dp), style = type.bodyLarge)
        StrainBar(load.week, load.usually, Modifier.weight(1f))
        Row(Modifier.width(84.dp), horizontalArrangement = Arrangement.End) {
            Text("${load.week.roundToInt()}", style = type.titleMedium)
            Note(" a day", style = type.titleMedium)
        }
    }
}

/** Why the last days were a lot, in numbers. */
fun Load.why(): String {
    val usually = usually
    return when {
        overUsual && usually != null -> "${recentADay.roundToInt()} strain a day over the last 3 days, usually ${usually.roundToInt()}"
        huge != null -> "${huge.roundToInt()} strain in one day"
        else -> "${lastTwo.first.roundToInt()} and ${lastTwo.second.roundToInt()} strain in two days"
    }
}

@Composable
private fun BarRow(name: String, filled: Double, usual: ClosedFloatingPointRange<Double>?, onOpen: () -> Unit, end: @Composable RowScope.() -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = MARGIN).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Text(name, Modifier.width(104.dp), style = type.bodyLarge, maxLines = 1)
    BarLine(filled, Modifier.weight(1f), usual)
    Row(Modifier.width(84.dp), horizontalArrangement = Arrangement.End, content = end)
}

/** What each sport added to the strain or the time of that week, most first. */
@Composable
fun SportLedger(week: Week, measure: Measure, others: List<Activity>, exercises: List<Exercise>, sports: Sports, nav: Navigator) {
    val time = measure == Measure.Hours
    val amounts = remember(week, measure, others, exercises, sports.ftp) {
        val known = exercises.associateBy { it.name.lowercase() }
        (if (time) week.sessions.map { it.kind to it.minutes / 60.0 } + others.map { it.kind to it.movingSec / 3600.0 }
        else week.sessions.flatMap { it.loadByKind(known).toList() } + others.map { it.kind to it.load(sports.ftp) })
            .groupBy({ it.first }, { it.second }).mapValues { it.value.sum() }.toList().sortedByDescending { it.second }
    }
    if (amounts.isEmpty()) return
    Column(Modifier.padding(bottom = 8.dp)) {
        SectionLabel("${measure.label} by sport")
        amounts.forEach { (kind, amount) ->
            BarRow(kind.name, amount / amounts.first().second, null, { if (time) nav.open("consistency") else nav.openStrain(StrainLead.Week, week.start.plusDays(6)) }) { Text(measure.text(amount), style = type.titleMedium) }
        }
    }
}

const val LOG_CARDIO = "Log a ride, hike, run or yoga"

@Composable
fun LogCardioRow(nav: Navigator) {
    Rule(Modifier.padding(horizontal = MARGIN))
    ActionRow(LOG_CARDIO) { nav.open("cardio") }
    Rule(Modifier.padding(horizontal = MARGIN))
}

/** The goal for a sport, and for riding the watts to judge rides by. */
@Composable
fun SportScreen(sport: Kind, sports: Sports, nav: Navigator, onGoal: (SportGoal?) -> Unit, onFtp: (Int?) -> Unit) {
    val goal = sports.goals[sport]
    Page(SPORTS.getValue(sport), nav::back) {
        if (goal == null) {
            item {
                Rule(Modifier.padding(horizontal = MARGIN))
                ActionRow("Set a goal") { onGoal(usualGoal(sport)) }
                Rule(Modifier.padding(horizontal = MARGIN))
            }
        } else {
            item {
                val step = if (sport.byTimes) 1.0 else 0.5
                StepRow(if (sport.byTimes) "Times in 7 days" else "Hours in 7 days", setCount(goal.amount), { onGoal(goal.copy(amount = goal.amount - step)) }.takeIf { goal.amount > step }) {
                    onGoal(goal.copy(amount = goal.amount + step))
                }
                StepRow("Most days between", "${goal.maxGapDays}", { onGoal(goal.copy(maxGapDays = goal.maxGapDays - 1)) }.takeIf { goal.maxGapDays > 1 }) {
                    onGoal(goal.copy(maxGapDays = goal.maxGapDays + 1))
                }
                ActionRow("Remove goal") { onGoal(null) }
            }
        }
        if (sport == Kind.Ride) item { FtpField(sports.ftp, onFtp) }
    }
}

@Composable
private fun StepRow(name: String, value: String, onLess: (() -> Unit)?, onMore: () -> Unit) = LineItem(name) {
    Row(Modifier.offset(x = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        @Composable
        fun step(sign: String, what: String, go: (() -> Unit)?) = Box(
            Modifier.size(44.dp, 54.dp).clickable(go != null, role = Role.Button) { go?.invoke() }.semantics { contentDescription = "$name, $what" }, contentAlignment = Alignment.Center,
        ) { Text(sign, style = type.titleLarge, color = if (go != null) colors.onSurface else colors.outlineVariant) }
        step("−", "less", onLess)
        Text(value, Modifier.width(44.dp), style = type.titleLarge, textAlign = TextAlign.Center)
        step("+", "more", onMore)
    }
}

@Composable
private fun FtpField(ftp: Int?, onFtp: (Int?) -> Unit) {
    var typed by remember(ftp) { mutableStateOf(ftp?.toString().orEmpty()) }
    val watts = typed.trim().toIntOrNull()?.takeIf { it in 50..600 }
    Column(Modifier.padding(start = MARGIN, end = MARGIN, top = 28.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("FTP", style = type.bodyLarge)
            LineField(typed, { typed = it }, "Watts", Modifier.weight(1f), keyboard = KeyboardType.Number)
            BoxButton("Save", enabled = watts != ftp && (watts != null || typed.isBlank())) { onFtp(watts) }
        }
        Note("Tells easy rides from hard ones, if you ride with power.", Modifier.padding(top = 12.dp))
    }
}

private val monthDay = DateTimeFormatter.ofPattern("MMM d")

/** Something you typed in: what you said about it, what it came to, and whether it is on Strava. */
@Composable
fun LoggedScreen(id: String, sports: Sports, sleep: SleepLog, nav: Navigator, onDelete: (Cardio) -> Unit) {
    // One just deleted stays until the page is gone.
    var seen by remember { mutableStateOf<Cardio?>(null) }
    val found = sports.cardio.find { it.id == id }
    SideEffect { if (found != null) seen = found }
    val one = found ?: seen ?: return
    val activity = one.activity()
    val context = LocalContext.current
    var deleting by remember { mutableStateOf(false) }
    Page(
        one.label, nav::back,
        action = {
            val actions = listOfNotNull(if (one.activityId != null) ON_STRAVA to { context.showOnStrava(activity) } else null, "Delete" to { deleting = true })
            ActionMenu("Options for ${one.label}", *actions.toTypedArray(), bold = ON_STRAVA)
        },
    ) {
        item {
            Note("${dayText(one.startedAt)}, ${timeText(one.startedAt)}", Modifier.padding(start = MARGIN, end = MARGIN, bottom = 20.dp))
            Figures("Time" to minutesText(one.minutes), "Strain" to "${activity.load(sports.ftp).roundToInt()}", "Effort" to one.effort.name)
            val below = Modifier.padding(start = MARGIN, end = MARGIN, top = 12.dp)
            remember(sleep, one) { sleep.on(activity.date()) }?.line()?.let { Text(it, below, style = type.bodyLarge) }
            (one.error ?: if (one.toStrava) "Waiting to go to Strava" else if (one.activityId != null) "Sent to Strava" else null)?.let { Note(it, below, type.bodyLarge) }
        }
    }
    if (deleting) Confirm(
        "Delete this ${one.label.lowercase()}?",
        if (one.activityId != null) "Only you can delete it on Strava. Until you do, it comes back here from there." else "This can't be undone.",
        "Delete", { deleting = false },
    ) {
        nav.back()
        onDelete(one)
    }
}

/**
 * Strain a day, never a total, so that all of it is on one scale: it starts with [lead], then each of the last seven days,
 * the averages next to each other, and how that has been going. With [past] it is all as it was at the end of that day.
 * [active] is the workout under way.
 */
@Composable
fun LoadScreen(
    stats: Stats, activities: List<Activity>, exercises: List<Exercise>, sports: Sports, nav: Navigator, active: String? = null,
    lead: StrainLead = StrainLead.Day, past: LocalDate? = null,
) {
    val today = past ?: LocalDate.now()
    val over = past != null
    val load = remember(stats, activities, exercises, sports, today) { stats.load(activities, exercises, sports.ftp, today, over = over) }
    val byDay = remember(stats, activities, exercises, sports) { stats.loadByDay(activities, exercises, sports.ftp) }
    val history = remember(byDay, today) { loadDays(byDay, today, over = over) }
    val lifting = remember(stats) { stats.sessions.lastOrNull()?.date() }
    val usually = load.usually
    val high = load.state == LoadState.High
    var read by rememberSaveable { mutableStateOf(if (lead == StrainLead.Day) "$today" else null) }
    // Until something is done today, the averages go up to yesterday.
    fun over(days: Int) = "a day " + when {
        past != null -> "over ${if (days == 7) "" else "$days days, "}${past.minusDays(days - 1L).format(monthDay)} – ${past.format(monthDay)}"
        load.to == today -> "over the last $days days"
        else -> "over the $days days up to yesterday"
    }
    Page("Strain", nav::back) {
        item {
            val amount = when (lead) { StrainLead.Day -> byDay[today] ?: 0.0; StrainLead.Week -> load.week; StrainLead.Recent -> load.recentADay }
            BigFigure(
                "${amount.roundToInt()}", when (lead) { StrainLead.Day -> past?.format(monthDay) ?: "today"; StrainLead.Week -> over(7); StrainLead.Recent -> over(3) },
                if (lead == StrainLead.Recent && high) attention else colors.onSurface,
            )
            // High for another reason than the average.
            if (lead == StrainLead.Recent && high && !load.overUsual) Text(load.why(), Modifier.padding(horizontal = MARGIN), style = type.bodyLarge)
            if (usually != null) Note("Usually ${usually.roundToInt()}" + if (lead == StrainLead.Day) " a day" else "", Modifier.padding(horizontal = MARGIN), type.bodyLarge)
            StrainBar(amount, usually, Modifier.fillMaxWidth().padding(start = MARGIN - 4.dp, end = MARGIN - 4.dp, top = 16.dp))
        }
        item { SectionLabel(if (past == null) "Last 7 days" else "${past.minusDays(6).format(monthDay)} – ${past.format(monthDay)}") }
        items((0L..6L).map { today.minusDays(it) }, key = { "$it" }) { day ->
            val done = remember(stats, activities, day) { (stats.sessions.filter { it.date() == day }.map { it.session.startedAt to it } + activities.filter { it.date() == day }.map { it.startedAt to it }).sortedByDescending { it.first }.map { it.second } }
            StrainDay(day, byDay[day] ?: 0.0, usually, done, exercises, sports, nav, active, open = read == "$day") { read = if (read == "$day") null else "$day" }
        }
        item {
            SectionLabel("Average a day")
            @Composable
            fun line(name: String, amount: Double, ink: Color = colors.onSurface) = LineItem(name) { Text("${amount.roundToInt()}", style = type.titleMedium, color = ink) }
            line("3 days", load.recentADay, if (high) attention else colors.onSurface)
            line("7 days", load.week)
            if (usually != null) line("4 weeks", usually)
            else if (load.knownFrom != null) Note("Compares from ${load.knownFrom.format(monthDay)}", Modifier.padding(start = MARGIN, end = MARGIN, top = 12.dp))
        }
        if (history.any { it.average != null }) item(key = "trend") {
            SectionLabel("7-day average")
            LoadChart(history, lifting)
        }
        item { Note("100 is about three hours of riding in the hills.", Modifier.padding(start = MARGIN, end = MARGIN, top = 16.dp)) }
    }
}

private val dayName = DateTimeFormatter.ofPattern("EEE d")

/** One day on the same scale as the others. Tapping it shows what it came from. */
@Composable
private fun StrainDay(
    day: LocalDate, amount: Double, usually: Double?, done: List<Any>, exercises: List<Exercise>, sports: Sports, nav: Navigator, active: String?, open: Boolean, onClick: () -> Unit,
) = Column(Modifier.fillMaxWidth()) {
    val known = remember(exercises) { exercises.associateBy { it.name.lowercase() } }
    val today = day == LocalDate.now()
    val label = if (today) "Today" else day.format(dayName)
    Row(
        Modifier.fillMaxWidth().clickable(done.isNotEmpty(), onClickLabel = if (open) "Hide activities" else "Show activities", onClick = onClick)
            .clearAndSetSemantics { contentDescription = "$label: ${amount.roundToInt()} strain" }.padding(horizontal = MARGIN).heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.width(60.dp), style = type.bodyMedium, color = if (today) colors.onSurface else colors.onSurfaceVariant)
        StrainBar(amount, usually, Modifier.weight(1f))
        Text("${amount.roundToInt()}", Modifier.width(44.dp), style = type.titleMedium, textAlign = TextAlign.End, color = if (done.isEmpty()) colors.onSurfaceVariant else colors.onSurface)
    }
    AnimatedVisibility(open && done.isNotEmpty(), enter = expandVertically(tween(Motion.MOVE)) + fadeIn(tween(Motion.MOVE)), exit = shrinkVertically(tween(Motion.MOVE)) + fadeOut(tween(Motion.QUICK))) {
        Column(Modifier.padding(bottom = 8.dp)) {
            for (one in done) {
                val (name, part) = if (one is PastSession) one.session.name to one.load(known) else (one as Activity).let { (if (it.isCommute) "Commute" else it.label) to it.load(sports.ftp) }
                val to = if (one is PastSession) Modifier.clickable { if (one.session.id == active) nav.toSession() else nav.open("past", one.session.id) } else Modifier.opening(one as Activity, nav)
                Row(to.fillMaxWidth().padding(start = MARGIN + 60.dp, end = MARGIN).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(name, Modifier.weight(1f), style = type.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Note("${part.roundToInt()}", style = type.bodyLarge)
                }
            }
        }
    }
}

private val LOGGED = listOf(Kind.Ride to "Indoor ride", Kind.Hike to "Hike", Kind.Run to "Run", Kind.Yoga to "Yoga")

/** Something that wasn't recorded, right after doing it or the day after. */
@Composable
fun LogCardioScreen(start: Kind?, sports: Sports, toStrava: Boolean, nav: Navigator, onSave: (Cardio) -> Unit) {
    var kind by rememberSaveable { mutableStateOf(start ?: sports.cardio.firstOrNull()?.kind ?: Kind.Ride) }
    var typed by rememberSaveable { mutableStateOf("") }
    var effort by rememberSaveable { mutableStateOf(Effort.Easy) }
    var yesterday by rememberSaveable { mutableStateOf(false) }
    var send by rememberSaveable { mutableStateOf(toStrava) }
    val minutes = typed.trim().toIntOrNull()?.takeIf { it in 1..1440 }
    Page(
        "Log", nav::back,
        footer = {
            if (minutes != null) FooterButton("Save") {
                val ended = System.currentTimeMillis() / 1000 - if (yesterday) 86_400 else 0
                onSave(Cardio(kind = kind, indoor = kind == Kind.Ride, startedAt = ended - minutes * 60, minutes = minutes, effort = effort, toStrava = send))
                nav.back()
            }
        },
    ) {
        item {
            val row = Modifier.padding(start = MARGIN, end = MARGIN, bottom = 20.dp)
            Choices(LOGGED.map { it.second }, LOGGED.indexOfFirst { it.first == kind }, "What", row) { kind = LOGGED[it].first }
            Row(row, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                LineField(typed, { typed = it }, "How long", Modifier.weight(1f), keyboard = KeyboardType.Number)
                Text("minutes", style = type.bodyLarge)
            }
            Choices(Effort.entries.map { it.name }, effort.ordinal, "How hard", row) { effort = Effort.entries[it] }
            Choices(listOf("Today", "Yesterday"), if (yesterday) 1 else 0, "When", row) { yesterday = it == 1 }
            if (toStrava) LineItem("Send to Strava", Modifier.clickable { send = !send }) {
                Box(Modifier.offset(x = TICK_INSET)) { Tick(send, false, "Send to Strava, ${if (send) "on" else "off"}") { send = !send } }
            }
        }
    }
}
