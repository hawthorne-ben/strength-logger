package com.strengthlogger.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.strengthlogger.app.data.*
import java.time.LocalDate

/** A practice: its minutes, and how hard it was. [onToggle] is null in a template, where there are only the minutes. */
@Composable
fun YogaRow(set: SessionSet, isNext: Boolean, edit: EditSets, onToggle: ((SessionSet) -> Unit)?) {
    var touched by rememberSaveable(set.id, set.done) { mutableStateOf(false) }
    val open = onToggle != null && (touched || isNext && !set.done)
    val ink = if (set.done || isNext || onToggle == null) colors.onSurface else colors.onSurfaceVariant
    Column {
        Row(Modifier.fillMaxWidth().padding(start = MARGIN, end = MARGIN - TICK_INSET).height(ROW), verticalAlignment = Alignment.CenterVertically) {
            val running = !set.done && set.startedAt != null
            if (running) Note("${set.reps} min planned", style = type.bodyLarge)  // the clock has the last word
            else Box(Modifier.offset(x = (-10).dp)) {  // lines the number up with the margin, not the line under it
                NumberCell("${set.reps}", "Yoga minutes", KeyboardType.Number, 56.dp, ink, !set.done,
                    stepped = { text, _, up -> "${((text.toIntOrNull() ?: 0) + if (up) 5 else -5).coerceIn(0, 995)}" },
                ) { text ->
                    text.toIntOrNull()?.takeIf { it in 1..Yoga.MOST_MINUTES }?.let { minutes -> edit { it.withNumbers(set.id, reps = minutes) } }
                }
            }
            if (!running) Text("min", style = type.bodyLarge, color = ink)
            Row(
                Modifier.weight(1f).fillMaxHeight().clickable(enabled = onToggle != null && (set.done || !isNext), onClickLabel = "Change") { touched = !touched },
                verticalAlignment = Alignment.CenterVertically,
            ) { if (!open && set.done) Note((set.effort ?: Yoga.usual).name.lowercase(), Modifier.padding(start = 12.dp), type.bodyLarge) }
            if (onToggle != null) Tick(set.done, isNext, "Yoga ${if (set.done) "done" else "not done"}") { onToggle(set) } else Spacer(Modifier.width(TICK_INSET))
        }
        if (open) {
            Choices(Effort.entries.map { it.name }, (set.effort ?: Yoga.usual).ordinal, "Yoga effort", Modifier.padding(start = MARGIN, end = MARGIN, bottom = 8.dp)) { i ->
                edit { it.withEffort(set.id, Effort.entries[i]) }
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

/** How much of it there was lately. */
@Composable
fun YogaProgress(stats: Stats, today: LocalDate = LocalDate.now()) {
    val lately = stats.sessions.filter { it.isYoga && it.date() > today.minusDays(30) }
    val minutes = lately.sumOf { past -> past.sets.yoga().filter { it.done }.sumOf { it.reps } }
    BigFigure("${lately.size}", "${if (lately.size == 1) "time" else "times"} in 30 days")
    if (minutes > 0) Note("${minutesText(minutes)} in all", Modifier.padding(horizontal = MARGIN), type.bodyLarge)
}
