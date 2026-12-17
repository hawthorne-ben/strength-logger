package com.strengthlogger.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.strengthlogger.app.Writer
import com.strengthlogger.app.data.*
import com.strengthlogger.app.watch.WatchLink
import com.strengthlogger.app.watch.WatchProtocol
import com.strengthlogger.app.watch.WatchStatus

@Composable
fun SessionScreen(
    workout: ActiveWorkout?, stats: Stats, exercises: List<Exercise>,
    repository: WorkoutRepository, watch: WatchLink, write: Writer, nav: Navigator,
    templates: List<TemplateWithSets>, addCustom: (CustomExercise) -> Unit,
) {
    var id by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(workout, stats) {
        if (workout != null) id = workout.session.id
        else if (stats.sessions.any { it.session.id == id }) nav.replace("done", id!!)  // finished on the watch
    }
    if (workout == null) return  // just started and still being saved
    val focus = LocalFocusManager.current
    val status by watch.status.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf<String?>(null) }  // a group to swap, or "" to add
    var climbing by remember { mutableStateOf(false) }  // whether the list starts at the climbs
    var ending by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    val sets = workout.sets
    val timings = remember(sets) { sets.timings() }
    var moved by remember { mutableStateOf<String?>(null) }  // what to do next, until the page has gone to it
    LaunchedEffect(sets, moved) {
        val groups = sets.groups()
        val at = groups.indexOfFirst { group -> group.any { it.id == moved } }
        if (at < 0 || groups.firstNotNullOfOrNull { group -> group.find { !it.done && it.startedAt == null } }?.id != moved) return@LaunchedEffect
        // The title comes before them, and each has a gap, a name and what is below its sets.
        list.animateScrollToItem(1 + groups.take(at).sumOf { it.size + 3 })
        moved = null
    }
    val edit: EditSets = { change -> write { repository.edit(change) } }
    // Yoga that is still going is what you finished, and it would be lost otherwise.
    val practice = sets.find { it.isYoga && !it.done && it.startedAt != null }

    picking?.let { group ->
        BackHandler { picking = null }
        val swapped = sets.find { it.groupId == group }?.exercise
        val similar = remember(swapped, stats, exercises) { swapped?.let { stats.alternatives(it, exercises) }.orEmpty() }
        ExerciseList(exercises, stats, if (group.isEmpty()) "Add exercise" else "Swap for", { picking = null }, addCustom, similar, if (climbing) "Climbing" else null, footer = { ActiveBar(workout) { picking = null } }) { name ->
            val new = newExercise(name, stats.last(name))
            edit { if (group.isEmpty()) it + new else it.withExerciseSwapped(group, new) }
            picking = null
        }
        return
    }

    Page(
        workout.session.name, nav::clear, list, Modifier.nextMarker(list, sets.current()?.id),
        note = "${sets.count { it.done }}/${sets.planned().size}", glyph = Glyph.Down, backText = "Minimize workout",
        action = { BoxButton("Finish", Modifier.padding(end = 12.dp)) { focus.clearFocus(); ending = true } },
        footer = {
            SetBar(
                workout,
                onStart = { focus.clearFocus(); write { repository.startSet(it.id) } },
                onCancel = { write { repository.cancelStart(it.id) } },
                onDone = { focus.clearFocus(); write { repository.complete(it.id) } },
                onFinish = { focus.clearFocus(); ending = true },
            )
        },
        large = { moving ->
            Column {
                LargeText(workout.session.name, moving, Modifier.padding(start = MARGIN, end = MARGIN, top = 8.dp), maxLines = 1)
                Note(
                    listOfNotNull(
                        clock(rememberNow() - workout.session.startedAt),
                        sets.lifting().takeIf { it.isNotEmpty() || sets.isEmpty() }?.let { lifts -> "${lifts.count { it.done }}/${lifts.size} sets  ·  " + WatchProtocol.formatVolume(lifts.volumeLb()) },
                        sets.climbText(), sets.yogaText(),
                    ).joinToString("  ·  "),
                    Modifier.padding(start = MARGIN, end = MARGIN, top = 4.dp),
                )
                WatchRow(status, watch::openWatchApp)
            }
        },
    ) {
        sets.groups().forEach { group ->
            exerciseSets(
                list, group, stats, sets.current()?.id, edit, timings,
                onSwap = { picking = group.first().groupId },
                onDetails = { nav.open("exercise", group.first().exercise) },
                onToggle = { set -> write { if (set.done) repository.uncomplete(set.id) else repository.complete(set.id) } },
                onNext = { set -> focus.clearFocus(); moved = set.id; edit { it.withNext(set.id) } },
                advice = { Advice(group, stats, templates, edit) { nav.open("exercise", group.first().exercise) } },
            )
        }
        item(key = "add") {
            if (sets.isEmpty()) {
                Note(
                    "Add your first exercise. If you've done it before, your last numbers are filled in.",
                    Modifier.padding(horizontal = MARGIN, vertical = 24.dp), type.bodyLarge,
                )
            }
            Row(Modifier.animateItem().padding(start = MARGIN, end = MARGIN, top = 24.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BoxButton("Add exercise", Modifier.weight(1f), solid = sets.isEmpty(), height = 52.dp) { climbing = false; picking = "" }
                // Whatever you climbed last, as that is mostly what it is again. From then on, the climbs have their own.
                if (sets.none { it.isClimb }) BoxButton("Add climb", Modifier.weight(1f), height = 52.dp) {
                    val last = stats.lastClimbing()
                    if (last == null) { climbing = true; picking = "" }
                    else edit { it + newExercise(last, stats.last(last)) }
                }
            }
        }
    }

    if (ending) {
        val done = sets.count { it.done || it == practice }
        val left = sets.planned().size - done
        if (done == 0) {
            Confirm("Discard workout?", "No sets are ticked off, so there is nothing to save.", "Discard", { ending = false }) {
                write { repository.discard() }
                nav.clear()
            }
        } else {
            Confirm(
                "Finish workout?",
                if (left > 0) "${countText(left, "set")} not ticked off will be left out." else if (sets.all { it.isYoga }) "The practice will be logged." else if (sets.none { !it.isClimb }) "${countText(done, "climb")} logged." else "Every set is done.",
                "Finish", { ending = false },
            ) {
                write {
                    practice?.let { repository.complete(it.id) }
                    repository.finish()
                }
                nav.replace("done", workout.session.id)
            }
        }
    }
}

/** One line at most: about the next set, or else about the top set, or else about the exercise. */
@Composable
private fun Advice(group: List<SessionSet>, stats: Stats, templates: List<TemplateWithSets>, edit: EditSets, onDetails: () -> Unit) {
    val exercise = group.first().exercise
    val suggestion = remember(group, stats) { stats.suggestion(group) }
    val ready = remember(exercise, stats, templates) { stats.ready(exercise, templates) }
    val forReady = ready?.let { group.setFor(it, stats.body.latest?.weightLb) }
    val plateau = remember(exercise, stats) { stats.plateau(exercise) }
    when {
        suggestion != null -> {
            val lb = WatchProtocol.formatWeight(suggestion.weightLb)
            AdviceLine(if (suggestion.lighter) "Nothing left, and the next set is heavier" else "Easier than last time", "Make it $lb") {
                edit { it.withNumbers(suggestion.setId, suggestion.weightLb, suggestion.reps) }
            }
        }
        forReady != null -> AdviceLine("Top set: ready for ${readyText(ready)}", "Use it") {
            edit { it.withNumbers(forReady.id, ready.weightLb, ready.reps) }
        }
        plateau != null && group.none { it.done } -> AdviceLine(flatText(plateau), "Details", attention, onDetails)
    }
}

@Composable
private fun AdviceLine(text: String, action: String, ink: Color = colors.onSurface, onClick: () -> Unit) {
    Row(Modifier.padding(start = MARGIN, end = MARGIN - 12.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = type.bodyMedium, color = ink)
        Text(
            action, Modifier.clickable(role = Role.Button, onClick = onClick).padding(12.dp),
            style = type.labelLarge.copy(textDecoration = TextDecoration.Underline),
        )
    }
}

@Composable
private fun WatchRow(status: WatchStatus, onOpen: () -> Unit) {
    val synced = status == WatchStatus.InSync
    Row(Modifier.clickable(!synced, role = Role.Button, onClick = onOpen).padding(start = MARGIN, end = 8.dp).height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            when (status) {
                WatchStatus.InSync -> "Watch in sync"
                WatchStatus.AppNotOpen -> "Caliber isn't open on the watch"
                WatchStatus.NotConnected -> "Watch not connected"
                WatchStatus.NoPebbleApp -> "Pebble app not found"
                WatchStatus.Failed, WatchStatus.Unknown -> "Watch not synced"
            },
            Modifier.weight(1f), style = type.bodyMedium,
            color = if (synced) colors.onSurfaceVariant else colors.onSurface,
        )
        if (!synced) {
            Text(
                "Open on watch", Modifier.padding(12.dp),
                style = type.bodyMedium.copy(textDecoration = TextDecoration.Underline),
            )
        }
    }
}
