package com.strengthlogger.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.strengthlogger.app.data.*
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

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

/** The average of the week, and what was still to make up for at the end of it. */
@Composable
fun SleepRows(week: Week, sleep: SleepLog, nav: Navigator) {
    val average = sleep.average(week.start, week.start.plusDays(6))
    val state = sleep.on(week.start.plusDays(6))
    if (average == null && state == null) return
    Column(Modifier.fillMaxWidth().clickable { nav.open("sleep") }.padding(horizontal = MARGIN)) {
        @Composable
        fun line(name: String, value: String, after: String, high: Boolean) = Row(Modifier.heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f), style = type.bodyLarge)
            Text(value, style = type.titleMedium, color = if (high) attention else colors.onSurface)
            if (after.isNotEmpty()) Note(after, style = type.titleMedium)
        }
        if (average != null) line("Sleep", slept(average), " a night", false)
        if (state != null) line("Sleep debt", if (state.debt == 0) "None" else slept(state.debt), "", state.debtIsHigh)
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

/** How much, when, and how regularly. [bigDay] is whether today was one. */
@Composable
fun SleepScreen(sleep: SleepLog, nav: Navigator, bigDay: Boolean = false) {
    val today = LocalDate.now()
    val state = remember(sleep, today) { sleep.on(today) }
    val days = (0L until SLEEP_SHOWN).map { today.minusDays(it) }
    val shown = days.map { it to sleep[it] }.dropLastWhile { it.second == null }
    val beds = shown.mapNotNull { it.second?.bedClock }
    val wakes = shown.mapNotNull { it.second?.wakeClock }
    // Whole hours around all of them.
    val from = (beds.minOrNull() ?: 0).floorDiv(60) * 60
    val to = maxOf(from + 60, -(-(wakes.maxOrNull() ?: 0)).floorDiv(60) * 60)
    Page("Sleep", nav::back) {
        if (state != null) item {
            BigFigure(if (state.debt == 0) "0h" else slept(state.debt), "of sleep debt")
            Note("${slept(ENOUGH.first)} to ${slept(ENOUGH.last)} a night is enough", Modifier.padding(horizontal = MARGIN), type.bodyLarge)
        }
        val tonight = sleep.tonight(today, bigDay)
        if (tonight != null) item {
            SectionLabel("Bedtime tonight")
            Text(tonight.text(), Modifier.padding(horizontal = MARGIN), style = type.headlineMedium)
            tonight.why()?.let { Note(it, Modifier.padding(horizontal = MARGIN), type.bodyLarge) }
        }
        if (beds.isNotEmpty()) item {
            Row(Modifier.padding(start = MARGIN, end = MARGIN, top = 28.dp, bottom = 4.dp)) {
                Spacer(Modifier.width(DAY))
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween) {
                    listOf(from, to).forEach { Note(time(it).format(hourFormat), style = type.labelSmall) }
                }
                Spacer(Modifier.width(LENGTH))
            }
        }
        items(shown.size) { i -> shown[i].let { (day, night) -> Night(day, night, today, from, to) } }
        val bedtime = sleep.bedtime(today)
        val waking = sleep.waking(today)
        if (bedtime != null && waking != null) item {
            SectionLabel("Usually")
            for ((name, steady) in listOf("Bedtime" to bedtime, "Waking up" to waking)) LineItem(name, note = if (steady.isSteady) null else "aim for ± ${slept(STEADY_WITHIN)}") {
                Text(time(steady.at).format(clockFormat), style = type.titleMedium)
                Text("± ${slept(steady.give)}", Modifier.width(72.dp), style = type.titleMedium.copy(textAlign = TextAlign.End),
                    color = if (steady.isIrregular) attention else colors.onSurfaceVariant)
            }
        } else if (beds.isNotEmpty()) item {
            SectionLabel("Usually")
            val left = sleep.untilSteady(today)
            Note("Shows after $left more night${if (left == 1) "" else "s"}", Modifier.padding(horizontal = MARGIN), type.bodyLarge)
        }
    }
}

private val DAY = 60.dp
private val LENGTH = 76.dp

/** From going to bed until waking up, on the same clock as the others, and how much of that was sleep. */
@Composable
private fun Night(day: LocalDate, night: SleepNight?, today: LocalDate, from: Int, to: Int) {
    val ink = colors.primary
    val rule = colors.outlineVariant
    val bed = night?.bedClock
    val wake = night?.wakeClock
    val label = if (day == today) "Today" else day.format(nightFormat)
    val spoken = label + ": " + (if (bed != null && wake != null) "${slept(night.minutes!!)}, ${time(bed).format(clockFormat)} to ${time(wake).format(clockFormat)}" else "not known") +
        if ((night?.napMinutes ?: 0) > 0) ", nap ${slept(night!!.napMinutes)}" else ""
    Row(Modifier.padding(horizontal = MARGIN).heightIn(min = 34.dp).clearAndSetSemantics { contentDescription = spoken }, verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(DAY), style = type.bodyMedium, color = if (day == today) colors.onSurface else colors.onSurfaceVariant)
        Canvas(Modifier.weight(1f).height(12.dp)) {
            val middle = size.height / 2
            drawLine(rule, Offset(0f, middle), Offset(size.width, middle), 1.dp.toPx())
            if (bed != null && wake != null) {
                fun x(at: Int) = (at - from) / (to - from).toFloat() * size.width
                drawRect(ink, Offset(x(bed), 0f), Size(x(wake) - x(bed), size.height))
            }
        }
        Column(Modifier.width(LENGTH), horizontalAlignment = Alignment.End) {
            Text(night?.minutes?.let(::slept) ?: "–", style = type.bodyMedium)
            night?.napMinutes?.takeIf { it > 0 }?.let { Note("+ ${slept(it)} nap", style = type.labelSmall) }
        }
    }
}
