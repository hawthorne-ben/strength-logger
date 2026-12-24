package com.strengthlogger.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.strengthlogger.app.Writer
import com.strengthlogger.app.data.*
import com.strengthlogger.app.watch.WatchProtocol

/** Every exercise there is, to look one up, pick one or add your own. */
@Composable
fun ExerciseList(
    exercises: List<Exercise>, stats: Stats, title: String, onBack: (() -> Unit)?,
    addCustom: (CustomExercise) -> Unit, similar: List<Exercise> = emptyList(), startAt: String? = null, footer: @Composable () -> Unit = {}, onPick: (String) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var muscle by remember { mutableStateOf(startAt) }
    var creating by remember { mutableStateOf(false) }
    var muscleOfNew by remember { mutableStateOf<String?>(null) }
    val found = remember(exercises, query, muscle) {
        exercises.filter { (muscle == null || it.muscle == muscle) && ExerciseLibrary.matches(it.name, query) }
    }
    val recent = remember(exercises, stats) {
        stats.exercises.sortedByDescending { stats.days(it).first().session.startedAt }.take(6)
    }
    val typed = query.trim()

    SearchPage(
        title, onBack, key(creating) { rememberLazyListState() },
        search = {
            LineField(
                query, { query = it; creating = false; muscleOfNew = null }, "Search, or add your own", Modifier.padding(horizontal = MARGIN),
                capitals = KeyboardCapitalization.Words,
            )
        },
        filters = if (creating) null else {
            {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = MARGIN - 10.dp, vertical = 4.dp)) {
                    ExerciseLibrary.muscles.forEach { m ->
                        val on = muscle == m
                        Text(
                            m,
                            Modifier.selectable(on, role = Role.Tab) { muscle = if (on) null else m }
                                .padding(horizontal = 10.dp, vertical = 14.dp),
                            style = type.bodyMedium.copy(fontWeight = if (on) FontWeight.Medium else null),
                            color = if (on) colors.onSurface else colors.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        footer = footer,
    ) {
        if (creating) {
            fun create(muscle: String, similarTo: String?) {
                addCustom(CustomExercise(typed, muscle, similarTo))
                creating = false
                muscleOfNew = null
                query = ""
                onPick(typed)
            }
            val chosen = muscleOfNew
            item {
                Text(
                    if (chosen == null) "Which muscle does $typed work?" else "What is $typed most like?",
                    Modifier.padding(horizontal = MARGIN, vertical = 20.dp), style = type.headlineSmall,
                )
            }
            if (chosen == null) {
                items(ExerciseLibrary.muscles - "Climbing" - Yoga.NAME) { m ->
                    LineItem(m, Modifier.clickable {
                        val kinds = ExerciseLibrary.kinds(m)
                        if (kinds.size > 1) muscleOfNew = m else create(m, kinds.firstOrNull())
                    }) {}
                }
            } else {
                items(ExerciseLibrary.kinds(chosen)) { kind -> LineItem(kind, Modifier.clickable { create(chosen, kind) }) {} }
                item { LineItem("None of these", Modifier.clickable { create(chosen, null) }) {} }
            }
            return@SearchPage
        }
        if (query.isBlank() && muscle == null && similar.isNotEmpty()) {
            item { SectionLabel("Similar, and not done lately") }
            items(similar, key = { "similar-${it.name}" }) { ExerciseRow(it.name, it.muscle, stats, onPick) }
        }
        if (query.isBlank() && muscle == null && recent.isNotEmpty()) {
            item { SectionLabel("Recent") }
            items(recent, key = { "recent-$it" }) { name ->
                ExerciseRow(name, exercises.find { it.name == name }?.muscle.orEmpty(), stats, onPick)
            }
            item { SectionLabel("All exercises") }
        }
        items(found, key = { it.name }) { ExerciseRow(it.name, it.muscle, stats, onPick) }
        if (typed.isNotEmpty() && exercises.none { it.name.equals(typed, ignoreCase = true) }) {
            item { ActionRow("Add “$typed”") { creating = true } }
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
    name: String, stats: Stats, exercises: List<Exercise>, templates: List<TemplateWithSets>, active: ActiveWorkout?, nav: Navigator, repository: WorkoutRepository, write: Writer,
) {
    val upNext = active?.sets?.firstOrNull { it.exercise == name && !it.done }
    val days = stats.days(name)
    val climb = name in Climbing.exercises
    val working = days.flatMap { it.sets.working() }
    val bodyLb = stats.body.latest?.weightLb
    val telling = days.flatMap { it.sets.telling(bodyLb) }
    val share = ExerciseLibrary.bodyShare(name)
    val weighted = working.any { it.load(bodyLb) > 0 }
    val ready = remember(stats, templates) { stats.ready(name, templates) }
    val plateau = remember(stats) { stats.plateau(name) }
    val course = remember(stats) { stats.course(name) }
    val long = course?.gauge == Gauge.LongSets
    val points = course?.points.orEmpty().map { (at, set, value) ->
        ProgressPoint(at, value, listOfNotNull(setText(set), leftText(set)).joinToString(", "))
    }
    // The most there is on a machine, which it can't know by itself.
    val most = stats.most(name)
    val heaviest = days.firstOrNull()?.sets?.top(bodyLb)?.weightLb ?: 0.0
    val limit = when {
        most != null -> "It goes heavier than ${WatchProtocol.formatWeight(most)} lb" to { write { repository.setMost(name, null) } }
        ready != null && heaviest > 0 && !ExerciseLibrary.isAssisted(name) -> "It doesn't go heavier than ${WatchProtocol.formatWeight(heaviest)} lb" to { write { repository.setMost(name, heaviest) } }
        else -> null
    }
    var all by rememberSaveable { mutableStateOf(false) }
    // What you did last time, before what follows from all of them.
    fun LazyListScope.history() {
        if (days.isEmpty()) return
        item { SectionLabel("History") }
        items(if (all) days else days.take(TIMES), key = { it.session.id }) { day ->
            Column(Modifier.fillMaxWidth().clickable { nav.open("past", day.session.id) }.padding(horizontal = MARGIN)) {
                Rule()
                Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(dayText(day.session.startedAt), Modifier.weight(1f), style = type.titleMedium)
                    Note(day.session.name)
                }
                SetLines(day.sets, Modifier.padding(bottom = 14.dp))
            }
        }
        if (days.size > TIMES) item(key = "times") { RuledAction(if (all) "Show less" else "Show all ${days.size}") { all = !all } }
    }
    Page(name, nav::back, action = { if (limit != null) ActionMenu("Options for $name", limit) }) {
        if (climb && days.isNotEmpty()) {
            item { ClimbProgress(name, stats) }
            history()
        } else if (name == Yoga.NAME) {
            item { YogaProgress(stats) }
            history()
        } else if (working.isEmpty()) {
            ExerciseLibrary.about(name)?.let { item { Text(it, Modifier.padding(start = MARGIN, end = MARGIN, bottom = 12.dp), style = type.bodyLarge) } }
            item {
                Note(
                    "Your records and progress will show up here once you finish a workout with this exercise.",
                    Modifier.padding(horizontal = MARGIN), type.bodyLarge,
                )
            }
            history()
        } else {
            item {
                if (long) {
                    val best = working.maxBy { it.strength(bodyLb, countLeft = false) }
                    val reps = if (best.eachSide) "reps per side" else "reps"
                    BigFigure("${best.reps}", if (best.weightLb > 0) "$reps with ${WatchProtocol.formatWeight(best.weightLb)} lb, best set" else "$reps, best set")
                } else if (weighted) {
                    val heaviest = working.maxWith(compareBy({ it.load(bodyLb) }, { it.reps }))
                    val top = telling.maxBy { it.estimatedMax(bodyLb) }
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
                    BigFigure("${working.maxOf { it.reps }}", if (working.first().eachSide) "reps per side, best set" else "reps, best set")
                }
            }
            if (share > 0 && bodyLb == null) {
                item {
                    Spacer(Modifier.height(12.dp))
                    ActionRow("Add your body weight to estimate a one-rep max") { nav.open("bodyweight") }
                }
            }
            if (ready != null || plateau != null) {
                item {
                    NextStep(
                        ready, plateau, remember(stats, exercises, ready) {
                            if (ready?.maxedOut == true) exercises.find { it.name == name }?.let { ExerciseLibrary.closest(it, exercises) }.orEmpty() else stats.alternatives(name, exercises)
                        },
                        onUse = { r -> write { repository.setTemplateNumbers(r.setId!!, r.weightLb, r.reps) } },
                        onOpen = { nav.open("exercise", it) },
                    )
                }
            }
            if (most != null) {
                item {
                    Spacer(Modifier.height(12.dp))
                    LineItem("Heaviest it goes") {
                        Text("${WatchProtocol.formatWeight(most)} lb", style = type.titleMedium)
                    }
                }
            }
            if (points.size >= 2) {
                item {
                    Spacer(Modifier.height(32.dp))
                    ProgressChart(points, when (course?.gauge) { Gauge.LongSets -> null; Gauge.Reps -> "reps"; else -> "lb" })
                }
            }
            history()
            if (weighted && share == 0.0 && !long) {
                item {
                    RepMaxes(telling.maxOf { it.estimatedMax() }, upNext?.let { set ->
                        { max: RepMax ->
                            write { repository.edit { it.withNumbers(set.id, max.weightLb, max.reps) } }
                            nav.replace("session")
                        }
                    })
                }
            }
            stats.usualRest(name)?.let { (now, before) ->
                item {
                    SectionLabel("Rest between sets")
                    Text("Usually ${clock(now.toLong())}", Modifier.padding(horizontal = MARGIN), style = type.headlineSmall)
                    if (before != null) {
                        Note("Over the last 30 days. Before that, ${clock(before.toLong())}.", Modifier.padding(start = MARGIN, end = MARGIN, top = 4.dp))
                    }
                }
            }
        }
        exercises.find { it.name == name && name != Yoga.NAME }?.let { exercise ->
            item {
                SectionLabel("Muscles")
                Text(
                    exercise.shares.entries.sortedByDescending { it.value }
                        .joinToString(", ") { (muscle, share) -> if (share < 1) "${shareText(share)} ${muscle.lowercase()}" else muscle }
                        .ifEmpty { exercise.muscle },
                    Modifier.fillMaxWidth().clickable(onClickLabel = "Change") { nav.open("shares", name) }.padding(horizontal = MARGIN, vertical = 12.dp),
                    style = type.bodyLarge,
                )
            }
        }
    }
}

/** How many of the last times show without asking. */
private const val TIMES = 3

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

/** What to do next time, if there is anything to say. */
@Composable
private fun NextStep(ready: Ready?, plateau: Plateau?, similar: List<Exercise>, onUse: (Ready) -> Unit, onOpen: (String) -> Unit) {
    val inset = Modifier.padding(horizontal = MARGIN)
    SectionLabel("Next time")
    if (ready != null) {
        Text("Ready for ${readyText(ready)}", inset, style = type.headlineSmall)
        Note("Your top set had reps to spare.", inset.padding(top = 4.dp), type.bodyLarge)
        if (ready.setId != null && ready.template != null) {
            BoxButton("Update ${ready.template.name}", inset.padding(top = 12.dp)) { onUse(ready) }
        }
        if (ready.maxedOut && similar.isNotEmpty()) {
            Note("Or a similar exercise", inset.padding(top = 16.dp), type.bodyLarge)
            similar.forEach { LineItem(it.name, Modifier.clickable { onOpen(it.name) }) {} }
        }
    } else if (plateau != null) {
        Text(flatText(plateau), inset, style = type.headlineSmall, color = attention)
        Note(
            if (plateau.easy) "You usually stop with two or more left. Push for another rep or more weight before changing it."
            else "You already go close to your limit. A similar exercise might get you going again.",
            inset.padding(top = 4.dp, bottom = 8.dp), type.bodyLarge,
        )
        if (!plateau.easy) similar.forEach { LineItem(it.name, Modifier.clickable { onOpen(it.name) }) {} }
    }
}

fun readyText(ready: Ready) =
    if (ready.weightLb > 0) "${WatchProtocol.formatWeight(ready.weightLb)} lb × ${ready.reps}" else countText(ready.reps, "rep")

fun flatText(plateau: Plateau) = "No progress in ${countText(plateau.weeks, "week")}"

/** The one figure a screen is about. */
@Composable
fun BigFigure(value: String, meaning: String, color: Color = Color.Unspecified) {
    Text(value, Modifier.padding(horizontal = MARGIN), style = type.displayLarge, color = color)
    Text(meaning, Modifier.padding(horizontal = MARGIN), style = type.bodyLarge)
}

/** One line per set, with how long it took and the rest before it. */
@Composable
fun TimedSetLines(sets: List<SessionSet>, timings: Map<String, Timing>, modifier: Modifier = Modifier, grey: Set<String> = emptySet()) {
    Column(modifier) {
        Row(Modifier.padding(top = 4.dp)) {
            Spacer(Modifier.weight(1f))
            listOf("Rested", if (sets.first().isClimb) "Climbed" else "Lifted").forEach { Note(it, Modifier.width(72.dp), type.labelSmall.copy(textAlign = TextAlign.End)) }
        }
        sets.forEach { set ->
            Row(Modifier.padding(top = 4.dp)) {
                Text(setText(set), style = type.bodyLarge, color = if (set.id in grey) colors.onSurfaceVariant else colors.onSurface)
                Note(leftText(set).orEmpty(), Modifier.weight(1f).padding(start = 12.dp), type.bodyLarge)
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
                val count = if (run.size > 1) countText(run.size, if (run.first().isClimb) "climb" else "set") else ""
                Note(listOf(count, leftText(run.first()).orEmpty()).filter { it.isNotEmpty() }.joinToString(", "), style = type.bodyLarge)
            }
        }
    }
}

private fun List<SessionSet>.runs(grey: Set<String>): List<List<SessionSet>> = fold(emptyList()) { runs, set ->
    val last = runs.lastOrNull()
    val same = last != null && last.first().let { it.reps == set.reps && it.weightLb == set.weightLb && it.repsLeft == set.repsLeft && it.grade == set.grade && it.effortText() == set.effortText() && it.effort == set.effort && (it.id in grey) == (set.id in grey) }
    if (same) runs.dropLast(1) + listOf(last!! + set) else runs + listOf(listOf(set))
}
