package com.strengthlogger.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
    var ending by remember { mutableStateOf(false) }
    val sets = workout.sets
    val timings = remember(sets) { sets.timings() }
    val edit: EditSets = { change -> write { repository.edit(change) } }

    picking?.let { group ->
        BackHandler { picking = null }
        val swapped = sets.find { it.groupId == group }?.exercise
        val similar = remember(swapped, stats, exercises) { swapped?.let { stats.alternatives(it, exercises) }.orEmpty() }
        ExerciseList(exercises, stats, if (group.isEmpty()) "Add exercise" else "Swap for", { picking = null }, addCustom, similar) { name ->
            val new = newExercise(name, stats.last(name))
            edit { if (group.isEmpty()) it + new else it.withExerciseSwapped(group, new) }
            picking = null
        }
        return
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(start = 6.dp, end = MARGIN, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            GlyphButton(Glyph.Down, "Minimize workout") { nav.clear() }
            Spacer(Modifier.weight(1f))
            BoxButton("Finish") { focus.clearFocus(); ending = true }
        }
        Text(
            workout.session.name, Modifier.padding(start = MARGIN, end = MARGIN, top = 8.dp), maxLines = 1,
            overflow = TextOverflow.Ellipsis, style = type.headlineLarge,
        )
        Note(
            "${clock(rememberNow() - workout.session.startedAt)}  ·  ${sets.count { it.done }}/${sets.size} sets  ·  " +
                WatchProtocol.formatVolume(sets.volumeLb()),
            Modifier.padding(start = MARGIN, end = MARGIN, top = 4.dp),
        )
        WatchRow(status, watch::openWatchApp)
        Rule()

        LazyColumn(Modifier.weight(1f).imePadding(), contentPadding = PaddingValues(bottom = 24.dp)) {
            items(sets.groups(), key = { it.first().groupId }) { group ->
                ExerciseSets(
                    group, stats, sets.current()?.id, edit, timings,
                    onSwap = { picking = group.first().groupId },
                    onDetails = { nav.open("exercise", group.first().exercise) },
                    onToggle = { set ->
                        write { if (set.done) repository.uncomplete(set.id) else repository.complete(set.id) }
                    },
                    advice = { Advice(group, stats, templates, edit) { nav.open("exercise", group.first().exercise) } },
                )
            }
            item {
                if (sets.isEmpty()) {
                    Note(
                        "Add your first exercise. If you've done it before, your last numbers are filled in.",
                        Modifier.padding(horizontal = MARGIN, vertical = 24.dp), type.bodyLarge,
                    )
                }
                BoxButton(
                    "Add exercise", Modifier.fillMaxWidth().padding(start = MARGIN, end = MARGIN, top = 24.dp),
                    solid = sets.isEmpty(), height = 52.dp,
                ) { picking = "" }
            }
        }
        SetBar(
            workout,
            onStart = { focus.clearFocus(); write { repository.startSet(it.id) } },
            onCancel = { write { repository.cancelStart(it.id) } },
            onDone = { focus.clearFocus(); write { repository.complete(it.id) } },
            onFinish = { focus.clearFocus(); ending = true },
        )
    }

    if (ending) {
        val done = sets.count { it.done }
        val left = sets.size - done
        if (done == 0) {
            Confirm("Discard workout?", "No sets are ticked off, so there is nothing to save.", "Discard", { ending = false }) {
                write { repository.discard() }
                nav.clear()
            }
        } else {
            Confirm(
                "Finish workout?",
                if (left > 0) "${countText(left, "set")} not ticked off will be left out." else "Every set is done.",
                "Finish", { ending = false },
            ) {
                write { repository.finish() }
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
    Row(Modifier.padding(start = MARGIN, end = MARGIN - 12.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = type.bodyMedium, color = ink)
        Text(
            action, Modifier.clickable(role = Role.Button, onClick = onClick).padding(12.dp),
            style = type.labelLarge.copy(textDecoration = TextDecoration.Underline),
        )
    }
}

@Composable
private fun WatchRow(status: WatchStatus, onOpen: () -> Unit) {
    Row(Modifier.padding(start = MARGIN, end = 8.dp).height(44.dp), verticalAlignment = Alignment.CenterVertically) {
        val synced = status == WatchStatus.InSync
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
                "Open on watch", Modifier.clickable(role = Role.Button, onClick = onOpen).padding(12.dp),
                style = type.bodyMedium.copy(textDecoration = TextDecoration.Underline),
            )
        }
    }
}
