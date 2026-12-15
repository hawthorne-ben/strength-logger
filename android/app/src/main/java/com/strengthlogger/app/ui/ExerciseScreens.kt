package com.strengthlogger.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.strengthlogger.app.Writer
import com.strengthlogger.app.data.*
import com.strengthlogger.app.watch.WatchProtocol
import kotlin.math.abs

/** The exercise tab, and also the picker. */
@Composable
fun ExerciseList(
    exercises: List<Exercise>, stats: Stats, title: String, onBack: (() -> Unit)?,
    addCustom: (String, String) -> Unit, onPick: (String) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var muscle by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    val found = remember(exercises, query, muscle) {
        exercises.filter { (muscle == null || it.muscle == muscle) && ExerciseLibrary.matches(it.name, query) }
    }
    val recent = remember(exercises, stats) {
        stats.exercises.sortedByDescending { stats.days(it).first().session.startedAt }.take(6)
    }
    val typed = query.trim()

    Column(Modifier.fillMaxSize().imePadding()) {
        Header(title, onBack)
        LineField(
            query, { query = it; creating = false }, "Search, or add your own", Modifier.padding(horizontal = MARGIN),
            capitals = KeyboardCapitalization.Words,
        )
        if (creating) {
            Text("Which muscle does $typed work?", Modifier.padding(horizontal = MARGIN, vertical = 20.dp), style = type.headlineSmall)
            LazyColumn {
                items(ExerciseLibrary.muscles) { m ->
                    LineItem(m, Modifier.clickable {
                        addCustom(typed, m)
                        creating = false
                        query = ""
                        onPick(typed)
                    }) {}
                }
            }
        } else {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = MARGIN - 10.dp, vertical = 4.dp)) {
                ExerciseLibrary.muscles.forEach { m ->
                    val on = muscle == m
                    Text(
                        m,
                        Modifier.selectable(on, role = Role.Tab) { muscle = if (on) null else m }
                            .padding(horizontal = 10.dp, vertical = 14.dp),
                        style = type.bodyMedium.copy(textDecoration = if (on) TextDecoration.Underline else null),
                        color = if (on) colors.onSurface else colors.onSurfaceVariant,
                    )
                }
            }
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 24.dp)) {
                if (query.isBlank() && muscle == null && recent.isNotEmpty()) {
                    item { SectionLabel("Recent") }
                    items(recent, key = { "recent-$it" }) { name ->
                        ExerciseRow(name, exercises.find { it.name == name }?.muscle.orEmpty(), stats, onPick)
                    }
                    item { SectionLabel("All exercises") }
                }
                items(found, key = { it.name }) { ExerciseRow(it.name, it.muscle, stats, onPick) }
                if (typed.isNotEmpty() && exercises.none { it.name.equals(typed, ignoreCase = true) }) {
                    item {
                        ActionRow("Add “$typed”") { creating = true }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExerciseRow(name: String, muscle: String, stats: Stats, onPick: (String) -> Unit) {
    val best = stats.days(name).firstOrNull()?.best
    LineItem(name, Modifier.clickable { onPick(name) }) {
        if (best != null) Text(setText(best), style = type.bodyMedium) else Note(muscle)
    }
}

@Composable
fun ExerciseDetail(
    name: String, stats: Stats, active: ActiveWorkout?, nav: Navigator, repository: WorkoutRepository, write: Writer,
) {
    val upNext = active?.sets?.firstOrNull { it.exercise == name && !it.done && !it.warmup }
    val days = stats.days(name)
    val working = days.flatMap { it.sets.working() }
    val bodyLb = stats.body.latest?.weightLb
    val share = ExerciseLibrary.bodyShare(name)
    val weighted = working.any { it.load(bodyLb) > 0 }
    val points = days.reversed().mapNotNull { d ->
        val best = if (weighted) d.sets.working().maxByOrNull { it.estimatedMax(d.bodyLb) } else d.best
        best?.let {
            val text = listOfNotNull(setText(it), leftText(it)).joinToString(", ")
            ProgressPoint(d.session.startedAt, if (weighted) it.estimatedMax(d.bodyLb) else it.reps.toDouble(), text)
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { Header(name, nav::back) }
        if (working.isEmpty()) {
            item {
                Note(
                    "Your records and progress will show up here once you finish a workout with this exercise.",
                    Modifier.padding(horizontal = MARGIN), type.bodyLarge,
                )
            }
        } else {
            item {
                if (weighted) {
                    val heaviest = working.maxWith(compareBy({ it.load(bodyLb) }, { it.reps }))
                    val top = working.maxBy { it.estimatedMax(bodyLb) }
                    BigFigure("${top.estimatedMax(bodyLb).toInt()}", "lb, estimated one-rep max")
                    if (share > 0 && bodyLb != null) {
                        val part = if (share == 1.0) "your body weight" else "${(share * 100).toInt()}% of your body weight"
                        Note("Includes $part, now ${WatchProtocol.formatWeight(bodyLb)} lb", Modifier.padding(horizontal = MARGIN), type.bodyLarge)
                    }
                    if (top.estimatedMax(bodyLb) > top.oneRepMax(bodyLb)) {
                        Note("From ${setText(top)} with ${top.repsLeft} left", Modifier.padding(horizontal = MARGIN), type.bodyLarge)
                    }
                    Note("Heaviest set: ${setText(heaviest)}", Modifier.padding(horizontal = MARGIN), type.bodyLarge)
                } else {
                    BigFigure("${working.maxOf { it.reps }}", "reps, best set")
                }
            }
            if (share > 0 && bodyLb == null) {
                item {
                    Spacer(Modifier.height(12.dp))
                    ActionRow("Add your body weight to estimate a one-rep max") { nav.open("bodyweight") }
                }
            }
            if (points.size >= 2) {
                item {
                    Spacer(Modifier.height(32.dp))
                    ProgressChart(points, if (weighted) "lb" else "reps")
                }
            }
            if (weighted && share == 0.0) {
                item {
                    RepMaxes(working.maxOf { it.estimatedMax() }, upNext?.let { set ->
                        { max: RepMax ->
                            write { repository.edit { it.withNumbers(set.id, max.weightLb, max.reps) } }
                            nav.replace("session")
                        }
                    })
                }
            }
            stats.restEffect(name)?.let { effect -> item { RestBetweenSets(effect) } }
        }
        if (days.isNotEmpty()) item { SectionLabel("History") }
        items(days, key = { it.session.id }) { day ->
            Column(Modifier.fillMaxWidth().clickable { nav.open("past", day.session.id) }.padding(horizontal = MARGIN)) {
                Rule()
                Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(dayText(day.session.startedAt), Modifier.weight(1f), style = type.titleMedium)
                    Note(day.session.name)
                }
                SetLines(day.sets, Modifier.padding(bottom = 14.dp))
            }
        }
    }
}

@Composable
private fun RepMaxes(oneRepMax: Double, onUse: ((RepMax) -> Unit)?) {
    SectionLabel("What you could probably lift")
    Row(Modifier.padding(horizontal = MARGIN)) {
        repMaxes(oneRepMax).forEach { max ->
            Column(
                Modifier.weight(1f).clickable(enabled = onUse != null, onClickLabel = "Use for the next set") { onUse?.invoke(max) }
                    .padding(vertical = 6.dp),
            ) {
                Text(WatchProtocol.formatWeight(max.weightLb), style = type.headlineMedium)
                Note("lb × ${max.reps}", style = type.bodySmall)
            }
        }
    }
    if (onUse != null) Note("Tap one to use it for your next set.", Modifier.padding(start = MARGIN, end = MARGIN, top = 6.dp))
}

@Composable
private fun RestBetweenSets(effect: RestEffect) {
    Column {
        SectionLabel("Rest between sets")
        val said = Modifier.padding(start = MARGIN, end = MARGIN, bottom = 10.dp)
        when (effect) {
            is RestEffect.NotEnough -> Note(
                "After ${countText(effect.setsToGo, "more set")} at a steady weight, this will show how your rest affects your reps.", said,
            )
            is RestEffect.TooAlike -> Note(
                "Your rests are nearly all about ${clock(effect.typicalSec.toLong())}. " +
                    "Vary them and this will show how it affects your reps.", said,
            )
            is RestEffect.Found -> {
                Text(
                    when {
                        !effect.clear -> "Resting longer hasn't made a clear difference."
                        effect.shortLoss > effect.longLoss -> "Longer rests save you reps."
                        else -> "You've done just as well on shorter rests."
                    },
                    said, style = type.headlineSmall,
                )
                val split = clock(effect.splitSec.toLong())
                Rule(Modifier.padding(horizontal = MARGIN))
                LineItem("Under $split") { Text(changeText(effect.shortLoss), style = type.bodyLarge) }
                LineItem("$split or more") { Text(changeText(effect.longLoss), style = type.bodyLarge) }
                Note(
                    "Average change from one set to the next at the same weight.",
                    Modifier.padding(start = MARGIN, end = MARGIN, top = 10.dp), type.bodySmall,
                )
            }
        }
    }
}

private fun changeText(loss: Double): String {
    val change = "%.1f".format(abs(loss))
    return when {
        change.all { !it.isDigit() || it == '0' } -> "No change"
        loss > 0 -> "−$change reps"
        else -> "+$change reps"
    }
}

/** The one figure a screen is about. */
@Composable
fun BigFigure(value: String, meaning: String) {
    Text(value, Modifier.padding(horizontal = MARGIN), style = type.displayLarge)
    Text(meaning, Modifier.padding(horizontal = MARGIN), style = type.bodyLarge)
}

/** One line per set, with how long it took and the rest before it. */
@Composable
fun TimedSetLines(sets: List<SessionSet>, timings: Map<String, Timing>, modifier: Modifier = Modifier, grey: Set<String> = emptySet()) {
    Column(modifier) {
        Row(Modifier.padding(top = 4.dp)) {
            Spacer(Modifier.weight(1f))
            listOf("Rested", "Lifted").forEach { Note(it, Modifier.width(72.dp), type.labelSmall.copy(textAlign = TextAlign.End)) }
        }
        sets.forEach { set ->
            Row(Modifier.padding(top = 4.dp)) {
                Text(setText(set), style = type.bodyLarge, color = if (set.id in grey) colors.onSurfaceVariant else colors.onSurface)
                Note(if (set.warmup) "warm-up" else leftText(set).orEmpty(), Modifier.weight(1f).padding(start = 12.dp), type.bodyLarge)
                val timing = timings[set.id]
                listOf(timing?.restSec, timing?.liftSec).forEach {
                    Note(it?.let(::clock) ?: "–", Modifier.width(72.dp), type.bodyLarge.copy(textAlign = TextAlign.End))
                }
            }
        }
    }
}

/** Sets of the same weight and reps share a line. */
@Composable
fun SetLines(sets: List<SessionSet>, modifier: Modifier = Modifier, grey: Set<String> = emptySet()) {
    Column(modifier) {
        sets.runs(grey).forEach { run ->
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(setText(run.first()), style = type.bodyLarge, color = if (run.first().id in grey) colors.onSurfaceVariant else colors.onSurface)
                val count = if (run.size > 1) countText(run.size, "set") else ""
                val warmup = if (run.first().warmup) "warm-up" else ""
                Note(listOf(count, warmup, leftText(run.first()).orEmpty()).filter { it.isNotEmpty() }.joinToString(", "), style = type.bodyLarge)
            }
        }
    }
}

private fun List<SessionSet>.runs(grey: Set<String>): List<List<SessionSet>> = fold(emptyList()) { runs, set ->
    val last = runs.lastOrNull()
    val same = last != null && last.first().let { it.reps == set.reps && it.weightLb == set.weightLb && it.warmup == set.warmup && it.repsLeft == set.repsLeft && (it.id in grey) == (set.id in grey) }
    if (same) runs.dropLast(1) + listOf(last!! + set) else runs + listOf(listOf(set))
}
