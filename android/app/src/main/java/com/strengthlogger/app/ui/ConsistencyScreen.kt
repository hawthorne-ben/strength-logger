package com.strengthlogger.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import com.strengthlogger.app.data.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private val monthDay = DateTimeFormatter.ofPattern("MMM d")
private val PERIODS = listOf(4, WEEKS)

/** Not rounded up to a goal that isn't reached. */
private fun percent(share: Double) = "${(share * 100 + 1e-6).toInt()}%"

/** Whether you keep to your goals over months, which a single week can't tell. */
@Composable
fun ConsistencyScreen(stats: Stats, exercises: List<Exercise>, goals: Map<String, Goal>, sports: Sports, activities: List<Activity>, nav: Navigator) {
    var period by rememberSaveable { mutableIntStateOf(0) }
    val today = LocalDate.now()
    val count = PERIODS[period]
    val all = remember(stats, exercises, goals, sports, activities, today, count) { stats.consistency(count, exercises, goals, sports, activities, today) }
    Page("Consistency", nav::back) {
        item(key = "period") {
            Choices(PERIODS.map { "$it weeks" }, period, "How far back", Modifier.padding(start = MARGIN, end = MARGIN, bottom = 20.dp)) { period = it }
        }
        val lifting = all.lifting
        if (lifting != null) item(key = "lifting") {
            val inset = Modifier.padding(horizontal = MARGIN)
            lifting.average?.let { BigFigure(percent(it), "of your muscle goals") }
            all.allFrom?.let { from ->
                if (lifting.known == 0) Note("Muscle goals show from ${from.minusDays((count - 1) * 7L).format(monthDay)}", inset, type.bodyLarge)
                else if (lifting.known < count) Note("${lifting.known} week${if (lifting.known == 1) "" else "s"} so far, all $count from ${from.format(monthDay)}", inset, type.bodyLarge)
            }
        }
        if (all.sports.isNotEmpty()) item(key = "sports") {
            SectionLabel("Share of each sport goal")
            all.sports.forEach { (sport, kept) -> KeptRow(SPORTS.getValue(sport), kept) { nav.open("sport", "$sport") } }
        }
        if (all.muscles.any { it.second.known > 0 }) {
            item(key = "muscles") { SectionLabel("Share of each muscle goal") }
            items(all.muscles, key = { it.first }) { (muscle, kept) -> KeptRow(muscle, kept) { nav.open("muscle", muscle) } }
        }
        if (goals.isEmpty() || sports.goals.isEmpty()) item(key = "goals") { ActionRow("Set goals") { nav.open("goals") } }
        if (all.times.isNotEmpty()) item(key = "times") {
            val compared = all.times.any { it.before != null }
            SectionLabel(if (compared) "Time a week, and in the $count weeks before" else "Time a week")
            val most = all.times.maxOf { maxOf(it.hours, it.before ?: 0.0) }
            all.times.forEach { one ->
                Row(Modifier.fillMaxWidth().padding(horizontal = MARGIN).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(one.kind.name, Modifier.width(NAME), style = type.bodyLarge, maxLines = 1)
                    BarLine(one.hours / most, Modifier.weight(1f))
                    Column(Modifier.width(84.dp), horizontalAlignment = Alignment.End) {
                        Text(hours(one.hours), style = type.titleMedium)
                        if (compared) Note(one.before?.let(::hours) ?: "–", style = type.labelSmall)
                    }
                }
            }
        }
    }
}

private fun hours(hours: Double) = slept((hours * 60).roundToInt())

private val NAME = 104.dp

@Composable
private fun KeptRow(name: String, kept: Kept, onOpen: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = MARGIN).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Text(name, Modifier.width(NAME), style = type.bodyLarge, maxLines = 1)
    WeekCells(kept, Modifier.weight(1f))
    Row(Modifier.width(64.dp), horizontalArrangement = Arrangement.End) { Text(kept.average?.let(::percent) ?: "–", style = type.titleMedium, maxLines = 1) }
}

/** A cell for each week, the last one ending today, filled as far as the goal was reached. One that isn't known is only a line. */
@Composable
private fun WeekCells(kept: Kept, modifier: Modifier) {
    val ink = colors.primary
    val rule = colors.outlineVariant
    Canvas(modifier.height(20.dp).padding(horizontal = 4.dp)) {
        val gap = 3.dp.toPx()
        val wide = (size.width - gap * (kept.weeks.size - 1)) / kept.weeks.size
        kept.weeks.forEachIndexed { i, share ->
            val x = i * (wide + gap)
            if (share == null) drawRect(rule, Offset(x, size.height - 1.dp.toPx()), Size(wide, 1.dp.toPx()))
            else {
                drawRect(rule, Offset(x, 0f), Size(wide, size.height))
                val high = share.toFloat() * size.height
                drawRect(ink, Offset(x, size.height - high), Size(wide, high))
            }
        }
    }
}
