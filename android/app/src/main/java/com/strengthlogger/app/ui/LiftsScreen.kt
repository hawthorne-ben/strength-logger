package com.strengthlogger.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.strengthlogger.app.data.*

/** Every exercise you have done and how it is going: what needs something first, then the rest, the latest first. Body weight counts in some of them, so it is here too, and first if it is due. */
@Composable
fun LiftsScreen(stats: Stats, exercises: List<Exercise>, templates: List<TemplateWithSets>, nav: Navigator) {
    var query by rememberSaveable { mutableStateOf("") }
    val done = remember(stats) { stats.exercises.sortedByDescending { stats.days(it).first().session.startedAt } }
    val ready = remember(stats, templates) { done.mapNotNull { name -> stats.ready(name, templates)?.let { name to it } }.toMap() }
    val flat = remember(stats, ready) { done.filter { it !in ready }.mapNotNull { name -> stats.plateau(name)?.let { name to it } }.toMap() }
    val open = { name: String -> nav.open("exercise", name) }

    SearchPage(
        "Lifts",
        search = { LineField(query, { query = it }, "Search", Modifier.padding(horizontal = MARGIN), capitals = KeyboardCapitalization.Words) },
    ) {
            if (query.isNotBlank()) {
                val found = done.filter { ExerciseLibrary.matches(it, query) }
                val others = exercises.filter { it.name !in stats.exercises && ExerciseLibrary.matches(it.name, query) }
                items(found, key = { it }) { LiftRow(it, stats, ready[it], flat[it], open) }
                if (others.isNotEmpty()) {
                    item { SectionLabel("Not done yet") }
                    items(others, key = { "other-${it.name}" }) { LineItem(it.name, Modifier.clickable { open(it.name) }) { Note(it.muscle) } }
                }
                if (found.isEmpty() && others.isEmpty()) {
                    item { Note("Nothing by that name.", Modifier.padding(horizontal = MARGIN, vertical = 20.dp), type.bodyLarge) }
                }
            } else {
                if (done.isEmpty()) {
                    item { Note("Exercises show up here once you finish a workout with them.", Modifier.padding(horizontal = MARGIN, vertical = 20.dp), type.bodyLarge) }
                }
                val rest = done.filter { it !in ready && it !in flat }
                if (stats.body.isStale()) item(key = "body") { BodyweightRow(stats.body) { nav.open("bodyweight") } }
                for ((title, names) in listOf("Ready for more" to ready.keys, "No progress" to flat.keys, (if (ready.isEmpty() && flat.isEmpty()) "" else "The rest") to rest)) {
                    if (names.isEmpty()) continue
                    if (title.isNotEmpty()) stickyLabel(title)
                    items(names.toList(), key = { it }) { LiftRow(it, stats, ready[it], flat[it], open) }
                }
            }
            if (query.isBlank() && !stats.body.isStale()) item(key = "body") {
                if (done.isEmpty()) Rule(Modifier.padding(horizontal = MARGIN))
                BodyweightRow(stats.body) { nav.open("bodyweight") }
            }
            item(key = "all") { ActionRow("All exercises, or add your own") { nav.open("exercises") } }
    }
}

@Composable
private fun LiftRow(name: String, stats: Stats, ready: Ready?, flat: Plateau?, onOpen: (String) -> Unit) {
    val day = stats.days(name).first()
    val climb = name in Climbing.exercises
    val yoga = name == Yoga.NAME
    val top = if (climb) day.sets.topSend() else if (yoga) day.sets.lastOrNull() else day.sets.top(stats.body.latest?.weightLb)
    val trend = remember(stats, name) { if (climb) stats.topSends(name).takeLast(12).map { it.second.gradeRank + 1.0 } else if (yoga) emptyList() else stats.course(name)?.points.orEmpty().takeLast(12).map { it.value } }
    Column(Modifier.clickable { onOpen(name) }) {
        Row(Modifier.padding(horizontal = MARGIN).heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                Text(name, style = type.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                when {
                    ready != null -> Text("Next: ${readyText(ready)}", style = type.bodyMedium)
                    flat != null -> Text(flatText(flat), style = type.bodyMedium, color = attention)
                    else -> Note(dayText(day.session.startedAt))
                }
            }
            Trend(trend, Modifier.padding(horizontal = 12.dp).size(56.dp, 22.dp))
            Text(top?.let(::setText) ?: "–", Modifier.widthIn(min = 88.dp), style = type.bodyMedium, textAlign = TextAlign.End, maxLines = 1)
        }
        Rule(Modifier.padding(horizontal = MARGIN))
    }
}

/** The shape of the last workouts, with a dot for the latest. Changes under 5% stay small, so noise doesn't look like news. */
@Composable
private fun Trend(values: List<Double>, modifier: Modifier) {
    val ink = colors.primary
    Canvas(modifier) {
        if (values.size < 2) return@Canvas
        val middle = (values.max() + values.min()) / 2
        val span = maxOf(values.max() - values.min(), middle * 0.05)
        val dot = 2.5.dp.toPx()
        fun point(i: Int) = Offset(
            dot + i * (size.width - 2 * dot) / values.lastIndex,
            (size.height / 2 - (values[i] - middle) / span * (size.height - 2 * dot)).toFloat(),
        )
        val path = Path().apply {
            values.indices.forEach { i -> point(i).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } }
        }
        drawPath(path, ink, style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(ink, dot, point(values.lastIndex))
    }
}
