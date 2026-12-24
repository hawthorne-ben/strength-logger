package com.strengthlogger.app.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.strengthlogger.app.data.*
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/** "7h 20m", or "45m" */
internal fun slept(minutes: Int) = if (minutes > 0 && minutes % 60 == 0) "${minutes / 60}h" else minutesText(minutes)

/** The worse of last night and the debt, in a few words. How long last night was is at the top of Today. */
fun SleepState.text(): String = when {
    byDebt -> "You're ${slept(debt)} short on sleep"
    else -> "You slept ${slept(under)} less than usual"
}

/** For a finished workout, if it was bad enough for Today to go by it: otherwise it explains nothing. */
fun SleepState.line(): String? = if (level < SleepLevel.Short) null else listOfNotNull(
    night?.takeIf { nightIsShort }?.let { "Slept ${slept(it)}, ${slept(under)} less than usual" },
    if (debtIsHigh) "${slept(debt)} of sleep debt" else null,
).joinToString(", ")

/** What the sleep page starts with: the number you tapped to get there. */
enum class SleepLead { Night, Average, Debt }

/** To the sleep page, as it was at the end of [day] if that isn't today. */
fun Navigator.openSleep(lead: SleepLead, day: LocalDate? = null) = open("sleep", if (day == null || day >= LocalDate.now()) "$lead" else "$lead/$day")

/** The average of the week, and what was still to make up for at the end of it. */
@Composable
fun SleepRows(week: Week, sleep: SleepLog, nav: Navigator) {
    val average = sleep.average(week.start, week.start.plusDays(6))
    val state = sleep.on(week.start.plusDays(6))
    if (average == null && state == null) return
    Column(Modifier.fillMaxWidth()) {
        @Composable
        fun line(name: String, value: String, after: String, high: Boolean, lead: SleepLead) = Row(Modifier.clickable { nav.openSleep(lead, week.start.plusDays(6)) }.padding(horizontal = MARGIN).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f), style = type.bodyLarge)
            Text(value, style = type.titleMedium, color = if (high) attention else colors.onSurface)
            if (after.isNotEmpty()) Note(after, style = type.titleMedium)
        }
        if (average != null) line("Sleep", slept(average), " a night", false, SleepLead.Average)
        if (state != null) line("Sleep debt", if (state.debt == 0) "None" else slept(state.debt), "", state.debtIsHigh, SleepLead.Debt)
    }
}

private val clockFormat = DateTimeFormatter.ofPattern("h:mm a")
private val hourFormat = DateTimeFormatter.ofPattern("h a")
private val nightFormat = DateTimeFormatter.ofPattern("EEE d")

/** Minutes after 6 PM, as a time. */
private fun time(minutes: Int): LocalTime = LocalTime.of(18, 0).plusMinutes(minutes.toLong())

private val hourMinute = DateTimeFormatter.ofPattern("h:mm")

/** "11:30 PM – 12:00 AM", or "11:05 – 11:35 PM", or "Around 11:30 PM" */
private fun Tonight.text(): String {
    val (first, last) = time(from) to time(to)
    return if (from == to) "Around ${first.format(clockFormat)}" else "${first.format(if (first.hour / 12 == last.hour / 12) hourMinute else clockFormat)} – ${last.format(clockFormat)}"
}

/** Why it isn't the usual. */
private fun Tonight.why(): String? = listOfNotNull(
    "After a big day".takeIf { bigDay }, "${slept(earlier)} earlier for the debt".takeIf { earlier > 0 },
).joinToString(", ").ifEmpty { null }

/**
 * How much, when, and how regularly: the last 7 nights, or four weeks of them. It starts with [lead]. [bigDay] is whether
 * today was one. With [past] it is all as it was at the end of that day.
 */
@Composable
fun SleepScreen(sleep: SleepLog, nav: Navigator, bigDay: Boolean = false, lead: SleepLead = SleepLead.Debt, past: LocalDate? = null, onNap: (Nap, Boolean) -> Unit = { _, _ -> }) {
    val today = past ?: LocalDate.now()
    val state = remember(sleep, today) { sleep.on(today) }
    val every = remember(sleep, today) { (0L until SLEEP_ALL).map { today.minusDays(it) }.map { it to sleep[it] }.dropLastWhile { it.second == null } }
    var all by rememberSaveable { mutableStateOf(false) }
    var read by rememberSaveable { mutableStateOf<String?>(null) }
    val shown = if (all) every else every.take(SLEEP_SHOWN)
    val weeks = remember(sleep, today) { sleep.weeks(today) }
    val beds = shown.mapNotNull { it.second?.bedClock }
    val wakes = shown.mapNotNull { it.second?.wakeClock }
    // Whole hours around all of them.
    val from = (beds.minOrNull() ?: 0).floorDiv(60) * 60
    val to = maxOf(from + 60, -(-(wakes.maxOrNull() ?: 0)).floorDiv(60) * 60)
    Page("Sleep", nav::back) {
        val night = sleep[today]?.takeIf { it.minutes != null }
        val average = sleep.average(today.minusDays(6), today)
        // Without the one that was asked for, there is still the debt.
        val first = if (lead == SleepLead.Night && night != null || lead == SleepLead.Average && average != null) lead else SleepLead.Debt
        when (first) {
            SleepLead.Night -> item { LastNight(night!!, sleep.naps(night).count { it.counts }, state) }
            SleepLead.Average -> item {
                OverTime(sleep, today, average!!) {
                    Column(Modifier.weight(1f)) {
                        Text(slept(average), style = type.displayLarge)
                        Text(if (past == null) "a night in the last 7 days" else "a night, ${past.minusDays(6).format(weekFormat)} – ${past.format(weekFormat)}", style = type.bodyLarge)
                        if (all) sleep.usually(today, SLEEP_ALL)?.let { Note("${slept(it)} over 4 weeks", style = type.bodyLarge) }
                    }
                }
            }
            SleepLead.Debt -> if (state != null) item {
                DebtOverTime(sleep, today) {
                    Column(Modifier.weight(1f)) {
                        Text(if (state.debt == 0) "0h" else slept(state.debt), style = type.displayLarge, color = if (state.debtIsHigh) attention else colors.onSurface)
                        Text("of sleep debt" + if (past == null) "" else " on ${past.format(weekFormat)}", style = type.bodyLarge)
                    }
                }
            }
        }
        val tonight = if (past == null) sleep.tonight(today, bigDay) else null
        if (tonight != null) item {
            SectionLabel("Bedtime tonight")
            Text(tonight.text(), Modifier.padding(horizontal = MARGIN), style = type.headlineMedium)
            tonight.why()?.let { Note(it, Modifier.padding(horizontal = MARGIN), type.bodyLarge) }
        }
        if (first != SleepLead.Debt && state != null) item {
            SectionLabel("Sleep debt")
            DebtOverTime(sleep, today, least = 36.dp) {
                Text(if (state.debt == 0) "None" else slept(state.debt), Modifier.weight(1f), style = type.headlineMedium, color = if (state.debtIsHigh) attention else colors.onSurface)
            }
        }
        if (every.any { it.second?.minutes != null }) item { Averages(sleep, today, all, withSleep = first != SleepLead.Average) }
        if (beds.isNotEmpty()) item {
            Row(Modifier.padding(start = MARGIN, end = MARGIN, top = 28.dp, bottom = 4.dp)) {
                Spacer(Modifier.width(DAY))
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween) {
                    listOf(from, to).forEach { Note(time(it).format(hourFormat), style = type.labelSmall) }
                }
                Spacer(Modifier.width(LENGTH))
            }
        }
        shown.chunked(7).forEachIndexed { i, nights ->
            if (all) item(key = "week$i") { WeekOfSleep(weeks[i], first = i == 0) }
            items(nights.size, key = { "${nights[it].first}" }) { n ->
                val (day, night) = nights[n]
                Night(day, night, night?.let(sleep::naps).orEmpty(), from, to, weeks[i], open = read == "$day", onNap) { read = if (read == "$day") null else "$day" }
            }
        }
        if (every.size > SLEEP_SHOWN) item(key = "more") {
            Column(Modifier.padding(top = 12.dp)) { RuledAction(if (all) "Show 7 nights" else "Show 4 weeks") { all = !all } }
        }
    }
}

/** When it was, and how it compares if it was short. */
@Composable
private fun LastNight(night: SleepNight, naps: Int, state: SleepState?) = Column(Modifier.padding(horizontal = MARGIN)) {
    // Of the night alone, whatever the debt is.
    val short = state != null && state.nightIsShort
    Text(slept(night.minutes!!), style = type.displayLarge, color = if (short && state!!.copy(debt = 0).level >= SleepLevel.Short) attention else colors.onSurface)
    Text("last night", style = type.bodyLarge)
    night.times()?.let { Note(it, style = type.bodyLarge) }
    if (night.napMinutes > 0) Note(if (naps > 1) "and ${slept(night.napMinutes)} of naps" else "and a ${slept(night.napMinutes)} nap", style = type.bodyLarge)
    if (short) Text("${slept(state!!.under)} less than usual", style = type.bodyLarge)
}

/** "11:05 PM – 6:57 AM  ·  14m awake" */
private fun SleepNight.times(): String? {
    val (bed, wake) = (bedClock ?: return null) to (wakeClock ?: return null)
    val awake = wake - bed - (minutes ?: return null)
    return listOfNotNull("${time(bed).format(clockFormat)} – ${time(wake).format(clockFormat)}", "${slept(awake)} awake".takeIf { awake > 0 }).joinToString("  ·  ")
}

@Composable
private fun DebtOverTime(sleep: SleepLog, today: LocalDate, least: Dp = 54.dp, figure: @Composable RowScope.() -> Unit) {
    val trend = sleep.debtTrend(today)
    Unfolding(
        "Sleep debt over time", sleep.course(today) { day -> sleep.on(day)?.debt }, ::slept, average = false,
        trend = trend?.let { "${slept(abs(it))} ${if (it > 0) "more" else "less"} than a week ago" }, bad = trend != null && trend > 0, least = least, figure = figure,
    )
}

@Composable
private fun OverTime(sleep: SleepLog, today: LocalDate, average: Int, figure: @Composable RowScope.() -> Unit) {
    val change = sleep.trend(today) { it.minutes }
    Unfolding(
        "Sleep over time", sleep.course(today) { sleep[it]?.minutes }, ::slept, enough = ENOUGH,
        trend = change?.let { "${slept(abs(it))} ${if (it > 0) "more" else "less"} than the 3 weeks before" }, bad = change != null && change < 0 && average < ENOUGH.first, figure = figure,
    )
}

/** Of the last 7 days, and with [all] of four weeks below that. How much sleep it was is left out if the page starts with it. */
@Composable
private fun Averages(sleep: SleepLog, today: LocalDate, all: Boolean, withSleep: Boolean) = Column {
    SectionLabel("7-day average")
    val average = sleep.usually(today)
    val bedtime = sleep.bedtime(today)
    val waking = sleep.waking(today)
    if (average == null || bedtime == null || waking == null) {
        val left = sleep.untilAverage(today)
        Note("Shows after $left more night${if (left == 1) "" else "s"}", Modifier.padding(horizontal = MARGIN), type.bodyLarge)
        return@Column
    }
    @Composable
    fun Name(name: String, note: String?, longer: String?, modifier: Modifier) = Column(modifier.padding(vertical = 8.dp)) {
        Text(name, style = type.bodyLarge)
        if (note != null) Note(note)
        if (longer != null) Note("$longer over 4 weeks")
    }
    if (withSleep) {
        OverTime(sleep, today, average) {
            Name("Sleep", null, if (all) sleep.usually(today, SLEEP_ALL)?.let(::slept) else null, Modifier.weight(1f))
            Text(slept(average), style = type.titleMedium)
        }
        Rule(Modifier.padding(horizontal = MARGIN))
    }
    for ((name, steady, clock) in listOf(Triple("Bedtime", bedtime, SleepNight::bedClock), Triple("Wake up", waking, SleepNight::wakeClock))) {
        val trend = sleep.trend(today) { clock(it) }
        val longer = if (!all) null else if (name == "Bedtime") sleep.bedtime(today, SLEEP_ALL) else sleep.waking(today, SLEEP_ALL)
        Unfolding(
            "$name over time", sleep.course(today) { sleep[it]?.let(clock) }, { time(it).format(clockFormat) }, clock = true,
            trend = trend?.let { "${slept(abs(it))} ${if (it > 0) "later" else "earlier"} than the 3 weeks before" },
        ) {
            Name(name, if (steady.isSteady) null else "aim for ± ${slept(STEADY_WITHIN)}", longer?.let { time(it.at).format(clockFormat) }, Modifier.weight(1f))
            Text(time(steady.at).format(clockFormat), style = type.titleMedium)
            Text("± ${slept(steady.give)}", Modifier.width(84.dp), style = type.titleMedium.copy(textAlign = TextAlign.End),
                color = if (steady.isIrregular) attention else colors.onSurfaceVariant)
        }
        Rule(Modifier.padding(horizontal = MARGIN))
    }
}

private val weekFormat = DateTimeFormatter.ofPattern("MMM d")

/** Its average night, and how much longer or shorter that is than the week before. */
@Composable
private fun WeekOfSleep(week: SleepWeek, first: Boolean) = Row(
    Modifier.fillMaxWidth().padding(start = MARGIN, end = MARGIN, top = if (first) 8.dp else 24.dp, bottom = 6.dp).semantics(mergeDescendants = true) {},
) {
    Column(Modifier.weight(1f)) {
        Text("${week.from.format(weekFormat)} – ${week.to.format(weekFormat)}", style = type.titleMedium)
        if (week.bed != null && week.wake != null) Note("${time(week.bed).format(clockFormat)} – ${time(week.wake).format(clockFormat)}")
    }
    Column(horizontalAlignment = Alignment.End) {
        if (week.minutes != null) Text(slept(week.minutes), style = type.titleMedium)
        week.change?.let { Note(if (it == 0) "No change" else "${slept(abs(it))} ${if (it > 0) "more" else "less"}") }
    }
}

/** A figure with its chart behind it. A [trend] shows either way. [name] is for reading out loud. */
@Composable
private fun Unfolding(
    name: String, days: List<Pair<LocalDate, Int?>>, say: (Int) -> String, average: Boolean = true, clock: Boolean = false, enough: IntRange? = null,
    trend: String? = null, bad: Boolean = false, least: Dp = 54.dp, figure: @Composable RowScope.() -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val charted = days.count { it.second != null } >= 3
    Column(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().clickable(charted, onClickLabel = if (open) "Hide $name" else "Show $name") { open = !open }.padding(horizontal = MARGIN)) {
            Row(Modifier.heightIn(min = least), verticalAlignment = Alignment.CenterVertically) {
                figure()
            }
            if (trend != null) Text(trend, Modifier.padding(bottom = 14.dp), style = type.bodyMedium, color = if (bad) attention else colors.onSurface)
        }
        AnimatedVisibility(charted && open, enter = expandVertically(tween(Motion.MOVE)) + fadeIn(tween(Motion.MOVE)), exit = shrinkVertically(tween(Motion.MOVE)) + fadeOut(tween(Motion.QUICK))) {
            Box(Modifier.padding(bottom = 16.dp)) { SleepChart(name, days, say, average, clock, enough) }
        }
    }
}

private val DAY = 60.dp
private val LENGTH = 76.dp

/**
 * From going to bed until waking up, on the same clock as the others, and how much of that was sleep. The two dashed lines
 * behind it are when that is on average in its [week]. Tapping it shows the times, also of [naps], where one can be left out.
 */
@Composable
private fun Night(day: LocalDate, night: SleepNight?, naps: List<Nap>, from: Int, to: Int, week: SleepWeek, open: Boolean, onNap: (Nap, Boolean) -> Unit, onClick: () -> Unit) {
    val ink = colors.primary
    val rule = colors.outlineVariant
    val usual = colors.outline.copy(alpha = 0.6f)
    val today = LocalDate.now()
    val bed = night?.bedClock
    val wake = night?.wakeClock
    val label = if (day == today) "Today" else day.format(nightFormat)
    val times = if (bed != null && wake != null) "${time(bed).format(clockFormat)} – ${time(wake).format(clockFormat)}" else null
    val spoken = label + ": " + (if (times != null) "${slept(night!!.minutes!!)}, ${times.replace("–", "to")}" else "not known") +
        if ((night?.napMinutes ?: 0) > 0) ", nap ${slept(night!!.napMinutes)}" else ""
    val more = times != null || naps.isNotEmpty()
    Column(Modifier.fillMaxWidth().clickable(more, onClickLabel = if (open) "Hide times" else "Show times", onClick = onClick).padding(horizontal = MARGIN)) {
        Row(Modifier.height(IntrinsicSize.Min).heightIn(min = 40.dp).clearAndSetSemantics { contentDescription = spoken }, verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.width(DAY), style = type.bodyMedium, color = if (day == today) colors.onSurface else colors.onSurfaceVariant)
            Canvas(Modifier.weight(1f).fillMaxHeight()) {
                val middle = size.height / 2
                val half = 6.dp.toPx()
                fun x(at: Int) = (at - from) / (to - from).toFloat() * size.width
                drawLine(rule, Offset(0f, middle), Offset(size.width, middle), 1.dp.toPx())
                // Goes a whole number of times into a row, so that it carries on into the next.
                val dashes = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 3.dp.toPx()))
                listOfNotNull(week.bed, week.wake).map(::x).forEach { drawLine(usual, Offset(it, 0f), Offset(it, size.height), 1.dp.toPx(), pathEffect = dashes) }
                if (bed != null && wake != null) drawRect(ink, Offset(x(bed), middle - half), Size(x(wake) - x(bed), 2 * half))
            }
            Column(Modifier.width(LENGTH), horizontalAlignment = Alignment.End) {
                Text(night?.minutes?.let(::slept) ?: "–", style = type.bodyMedium)
                night?.napMinutes?.takeIf { it > 0 }?.let { Note("+ ${slept(it)} nap", style = type.labelSmall) }
            }
        }
        AnimatedVisibility(open && more, enter = expandVertically(tween(Motion.MOVE)) + fadeIn(tween(Motion.MOVE)), exit = shrinkVertically(tween(Motion.MOVE)) + fadeOut(tween(Motion.QUICK))) {
            Column(Modifier.padding(start = DAY, top = 2.dp, bottom = 10.dp)) {
                night?.times()?.let { Note(it) }
                for (nap in naps) Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    val at = "${time(night!!.clock(nap.from)).format(clockFormat)} – ${time(night.clock(nap.to)).format(clockFormat)}"
                    Note("Nap, $at  ·  ${if (nap.counts) slept(nap.minutes) else "not counted"}", Modifier.weight(1f))
                    Box(Modifier.padding(start = 12.dp).tucked()) { ActionMenu("Options for the nap at ${at.substringBefore(" –")}", (if (nap.counts) "Not a nap" else "Count this nap") to { onNap(nap, !nap.counts) }) }
                }
            }
        }
    }
}
