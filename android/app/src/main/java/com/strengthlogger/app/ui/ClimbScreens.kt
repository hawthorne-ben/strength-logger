package com.strengthlogger.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.strengthlogger.app.data.*

/** One climb: its grade and how it went. The next one is open, and the others once you touch them. [onToggle] is null in a template, where there is only a grade. */
@Composable
fun ClimbRow(set: SessionSet, group: List<SessionSet>, isNext: Boolean, edit: EditSets, onToggle: ((SessionSet) -> Unit)?) {
    val scale = Climbing.scale(set.exercise)
    val number = group.setLabel(set)
    val spoken = "${set.exercise} climb $number"
    var touched by rememberSaveable(set.id, set.done) { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val open = onToggle == null || touched || (isNext && !set.done)
    val ink = if (set.done || isNext || onToggle == null) colors.onSurface else colors.onSurfaceVariant
    Column {
        Row(
            Modifier.fillMaxWidth().padding(start = MARGIN, end = MARGIN - TICK_INSET).height(ROW), verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(LABEL_WIDTH)) {
                Box(
                    Modifier.fillMaxSize().clickable { menu = true }.semantics { contentDescription = "Options for $spoken" },
                    contentAlignment = Alignment.CenterStart,
                ) { Text(number, style = type.bodyLarge, color = ink) }
                Menu(menu, { menu = false }, "Remove climb" to { edit { it.withoutSet(set.id) } })
            }
            if (open) GradeStepper(set.grade!!, scale, spoken) { grade -> edit { it.withGrade(set.id, grade) } }
            Row(
                Modifier.weight(1f).fillMaxHeight().clickable(enabled = onToggle != null && (set.done || !isNext), onClickLabel = "Change") { touched = !touched },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!open) {
                    Text(set.grade!!, style = type.titleLarge, color = ink)
                    if (set.done) Note(set.effortText().orEmpty(), Modifier.padding(start = 12.dp), type.bodyLarge)
                }
            }
            if (onToggle != null) Tick(set.done, isNext, "$spoken ${if (set.done) "done" else "not done"}") { onToggle(set) }
        }
        if (open && onToggle != null) {
            val effort = set.climbEffort ?: ClimbEffort.Hard
            Choices(ClimbEffort.entries.map { it.name }, effort.ordinal, spoken) { i -> edit { it.withEffort(set.id, ClimbEffort.entries[i]) } }
            if (effort == ClimbEffort.Fell) {
                Choices(FALLS.map { "$it%" }, FALLS.indices.minBy { kotlin.math.abs(FALLS[it] - (set.climbProgressPct ?: 0)) }, "$spoken, fell at") { i ->
                    edit { it.withEffort(set.id, ClimbEffort.Fell, FALLS[i]) }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

/** How far up you were. From 30% it counts as half a set, from 70% as a whole one. */
private val FALLS = listOf(25, 50, 75, 90)

/** Easier, the grade itself to pick any other from a list, and harder. */
@Composable
private fun GradeStepper(grade: String, scale: GradeScale, spoken: String, onPick: (String) -> Unit) {
    val rank = scale.rank(grade)
    var listed by remember { mutableStateOf(false) }
    @Composable
    fun step(by: Int, sign: String, what: String) {
        val there = rank + by in scale.grades.indices
        Box(
            Modifier.size(44.dp, ROW).clickable(there, role = Role.Button) { onPick(scale.grade(rank + by)) }.semantics { contentDescription = "$spoken, $what" },
            contentAlignment = Alignment.Center,
        ) { Text(sign, style = type.titleLarge, color = if (there) colors.onSurface else colors.outlineVariant) }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        step(-1, "−", "easier")
        Box {
            Box(
                Modifier.width(72.dp).height(ROW).clickable(role = Role.Button, onClickLabel = "Pick a grade") { listed = true }, contentAlignment = Alignment.Center,
            ) { Text(grade, style = type.titleLarge, textAlign = TextAlign.Center, maxLines = 1) }
            // The ones around it come first, as a list can't be opened halfway.
            Menu(listed, { listed = false }, *scale.grades.drop(maxOf(0, rank - 3)).plus(scale.grades.take(maxOf(0, rank - 3)).reversed()).map { it to { onPick(it) } }.toTypedArray())
        }
        step(1, "+", "harder")
    }
}

@Composable
fun Choices(
    names: List<String>, chosen: Int, spoken: String, modifier: Modifier = Modifier.padding(start = MARGIN + LABEL_WIDTH, end = MARGIN, bottom = 8.dp), onPick: (Int) -> Unit,
) {
    Row(
        modifier.fillMaxWidth().selectableGroup().semantics { contentDescription = spoken },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        names.forEachIndexed { i, name ->
            val on = i == chosen
            Box(
                Modifier.weight(1f).height(44.dp).clip(BoxShape)
                    .then(if (on) Modifier.background(colors.primary) else Modifier.border(1.dp, colors.outlineVariant, BoxShape))
                    .selectable(on, role = Role.RadioButton) { onPick(i) },
                contentAlignment = Alignment.Center,
            ) { Text(name, style = type.labelLarge, color = if (on) colors.onPrimary else colors.onSurfaceVariant, maxLines = 1) }
        }
    }
}

/** What there is to say about a discipline: your highest send, the sends under it, and how the highest one moved. */
@Composable
fun ClimbProgress(exercise: String, stats: Stats) {
    val scale = Climbing.scale(exercise)
    val sends = remember(stats, exercise) { stats.sends(exercise) }
    val tops = remember(stats, exercise) { stats.topSends(exercise) }
    Column {
        if (sends.isNotEmpty()) {
            BigFigure(sends.first().first, "highest send in $SEND_DAYS days")
            SectionLabel("Sends")
            val most = sends.maxOf { it.second }
            sends.forEach { (grade, count) ->
                Row(Modifier.padding(horizontal = MARGIN).height(36.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(grade, Modifier.width(64.dp), style = type.titleMedium)
                    Box(Modifier.weight(1f)) { Box(Modifier.fillMaxWidth(count / most.toFloat()).height(12.dp).background(colors.primary)) }
                    Text("$count", Modifier.width(40.dp), style = type.bodyLarge, textAlign = TextAlign.End)
                }
            }
        } else {
            val best = tops.maxByOrNull { it.second.gradeRank }?.second?.grade
            if (best != null) BigFigure(best, "highest send") else Note("No sends yet.", Modifier.padding(horizontal = MARGIN), type.bodyLarge)
        }
        if (tops.size >= 2) {
            Spacer(Modifier.height(32.dp))
            ProgressChart(tops.map { (at, top) -> ProgressPoint(at, top.gradeRank.toDouble(), top.grade!!) }, null) { scale.grades.getOrNull(it.toInt()).orEmpty() }
        }
    }
}
