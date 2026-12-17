package com.strengthlogger.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.unit.dp
import com.strengthlogger.app.Writer
import com.strengthlogger.app.data.*

@Composable
fun TemplateEditor(
    id: String, stats: Stats, exercises: List<Exercise>, repository: WorkoutRepository,
    write: Writer, nav: Navigator, addCustom: (CustomExercise) -> Unit,
) {
    val focus = LocalFocusManager.current
    var name by remember { mutableStateOf("") }
    var sets by remember { mutableStateOf(emptyList<SessionSet>()) }
    var saved by remember { mutableStateOf<Pair<String, List<SessionSet>>?>(null) }
    var picking by remember { mutableStateOf<String?>(null) }
    var leaving by remember { mutableStateOf<(() -> Unit)?>(null) }  // what to do once the changes are dropped
    val list = rememberLazyListState()
    val edit: EditSets = { change -> sets = change(sets) }

    LaunchedEffect(id) {
        val t = repository.template(id)
        name = t?.template?.name.orEmpty()
        sets = t?.sets.orEmpty()
        saved = name to sets
    }
    val leave = { go: () -> Unit -> if (saved != null && saved != name to sets) leaving = go else go() }
    val close = { leave(nav::back) }
    BackHandler(onBack = close)
    val latest by rememberUpdatedState(leave)
    DisposableEffect(nav) {
        val guard = { go: () -> Unit -> latest(go) }
        nav.guard = guard
        onDispose { if (nav.guard === guard) nav.guard = null }
    }

    picking?.let { group ->
        BackHandler { picking = null }
        val swapped = sets.find { it.groupId == group }?.exercise
        val similar = remember(swapped, stats, exercises) { swapped?.let { stats.alternatives(it, exercises) }.orEmpty() }
        ExerciseList(exercises, stats, if (group.isEmpty()) "Add exercise" else "Swap for", { picking = null }, addCustom, similar) { picked ->
            val new = newExercise(picked, stats.last(picked), exercises.any { it.name == picked && it.eachSide })
            edit { if (group.isEmpty()) it + new else it.withExerciseSwapped(group, new) }
            picking = null
        }
        return
    }

    Page(
        name, close, list,
        action = {
            BoxButton("Save", Modifier.padding(end = 12.dp), solid = true, enabled = name.isNotBlank() && sets.isNotEmpty()) {
                focus.clearFocus()  // takes in a number still being typed
                val (title, rows) = name.trim() to sets
                write { repository.saveTemplate(id, title, rows) }
                nav.backTo("workout", id)
            }
        },
        large = { moving ->
            LineField(
                name, { name = it }, "Template name", Modifier.padding(horizontal = MARGIN, vertical = 8.dp),
                type.headlineLarge.copy(textMotion = TextMotion.Animated), moving = moving,
            )
        },
    ) {
        sets.groups().forEach { group ->
            exerciseSets(
                list, group, stats, null, edit, emptyMap(), onSwap = { picking = group.first().groupId },
                onDetails = null, onToggle = null,
            )
        }
        item(key = "add") {
            BoxButton(
                "Add exercise", Modifier.animateItem().fillMaxWidth().padding(start = MARGIN, end = MARGIN, top = 24.dp), height = 52.dp,
            ) { picking = "" }
        }
    }
    leaving?.let { go ->
        Confirm("Discard changes?", "This template has changes you haven't saved.", "Discard", { leaving = null }, go)
    }
}
