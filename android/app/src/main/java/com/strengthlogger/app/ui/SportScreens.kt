package com.strengthlogger.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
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
            Text("${lifting.first.toInt()}", style = type.titleMedium)  // not rounded up to a goal that isn't reached
            Note(" / ${lifting.second}", style = type.titleMedium)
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

/** How the last three days compare to what is usual, or for an older week how it compares to the biggest one. */
@Composable
fun LoadRow(week: Week, most: Double, stats: Stats, activities: List<Activity>, exercises: List<Exercise>, sports: Sports, current: Boolean, nav: Navigator) {
    val load = remember(stats, activities, exercises, sports.ftp) { stats.load(activities, exercises, sports.ftp) }
    Column {
        if (!current) BarRow("7-day strain", if (most > 0) week.load / most else 0.0, null, { nav.open("load") }) { Text("${week.load.roundToInt()}", style = type.titleMedium) }
        else {
            val average = load.average
            // The middle of the line is what is usual.
            BarRow("3-day strain", if (load.recent > 0) load.recent / (2 * (average ?: load.recent)) else 0.0, average?.let { load.usual!!.start / (2 * it)..load.usual!!.endInclusive / (2 * it) }, { nav.open("load") }) {
                Text(load.state?.name ?: "${load.recent.roundToInt()}", style = type.titleMedium, color = if (load.state == LoadState.High) attention else colors.onSurface)
            }
        }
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

/** What each sport added to the load that week, most first. */
@Composable
fun SportLedger(week: Week, others: List<Activity>, exercises: List<Exercise>, sports: Sports, nav: Navigator) {
    val amounts = remember(week, others, exercises, sports.ftp) {
        val known = exercises.associateBy { it.name.lowercase() }
        (week.sessions.flatMap { it.loadByKind(known).toList() } + others.map { it.kind to it.load(sports.ftp) })
            .groupBy({ it.first }, { it.second }).mapValues { it.value.sum() }.toList().sortedByDescending { it.second }
    }
    if (amounts.isEmpty()) return
    Column(Modifier.padding(bottom = 8.dp)) {
        SectionLabel("Strain by sport")
        amounts.forEach { (kind, amount) ->
            BarRow(kind.name, amount / amounts.first().second, null, { nav.open("load") }) { Text("${amount.roundToInt()}", style = type.titleMedium) }
        }
    }
}

@Composable
fun LogCardioRow(nav: Navigator) {
    Rule(Modifier.padding(horizontal = MARGIN))
    ActionRow("Log a ride, hike, run or yoga") { nav.open("cardio") }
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

private val weekday = DateTimeFormatter.ofPattern("EEEE")
private val monthDay = DateTimeFormatter.ofPattern("MMM d")

/** How the last three days compare to what is usual, how that has been going, and what it is made of, day by day. */
@Composable
fun LoadScreen(stats: Stats, activities: List<Activity>, exercises: List<Exercise>, sports: Sports, nav: Navigator) {
    val load = remember(stats, activities, exercises, sports) { stats.load(activities, exercises, sports.ftp) }
    val known = remember(exercises) { exercises.associateBy { it.name.lowercase() } }
    val today = LocalDate.now()
    val days = remember(stats, activities, known, sports, today) {
        (0L..6L).map { today.minusDays(it) }.map { day ->
            day to stats.sessions.filter { it.date() == day }.map { Triple(it.session.name, it.load(known), it.session.id as String?) } +
                activities.filter { it.date() == day }.map { Triple(if (it.isCommute) "Commute" else it.label, it.load(sports.ftp), null) }
        }.filter { it.second.isNotEmpty() }
    }
    val history = remember(stats, activities, exercises, sports, today) { loadDays(stats.loadByDay(activities, exercises, sports.ftp), today) }
    val lifting = remember(stats) { stats.sessions.lastOrNull()?.date() }
    Page("Strain", nav::back) {
        item {
            val period = if (load.to == today) "in the last 3 days" else "in the 3 days up to yesterday"
            val usual = load.usual
            if (load.state != null) BigFigure(load.state.name, "${load.recent.roundToInt()} $period") else BigFigure("${load.recent.roundToInt()}", period)
            when {
                usual != null -> "Usually ${usual.start.roundToInt()} to ${usual.endInclusive.roundToInt()}"
                load.knownFrom != null -> "What is usual shows from ${load.knownFrom.format(monthDay)}"
                else -> null
            }?.let { Note(it, Modifier.padding(horizontal = MARGIN), type.bodyLarge) }
            // High for another reason than the total.
            if (load.state == LoadState.High && (usual == null || load.recent <= usual.endInclusive)) Note(
                load.huge?.let { "${it.roundToInt()} of it in one day" } ?: "Two big days in a row", Modifier.padding(horizontal = MARGIN), type.bodyLarge,
            )
            val average = load.average
            if (usual != null && average != null) BarLine(
                load.recent / (2 * average), Modifier.fillMaxWidth().padding(start = MARGIN - 4.dp, end = MARGIN - 4.dp, top = 16.dp), usual.start / (2 * average)..usual.endInclusive / (2 * average),
            )
        }
        if (history.any { it.average != null }) item(key = "trend") {
            SectionLabel("7-day average")
            LoadChart(history, lifting)
        }
        days.forEach { (day, rows) ->
            item(key = "$day") { SectionLabel(when (day) { today -> "Today"; today.minusDays(1) -> "Yesterday"; else -> day.format(weekday) }) }
            items(rows) { (name, amount, id) -> LineItem(name, if (id == null) Modifier else Modifier.clickable { nav.open("past", id) }) { Text("${amount.roundToInt()}", style = type.titleMedium) } }
        }
        item { Note("100 is about three hours of riding in the hills.", Modifier.padding(start = MARGIN, end = MARGIN, top = 16.dp)) }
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
