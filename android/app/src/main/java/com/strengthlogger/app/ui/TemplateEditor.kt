package com.strengthlogger.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.Alignment
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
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
    var leaving by remember { mutableStateOf(false) }
    val edit: EditSets = { change -> sets = change(sets) }

    LaunchedEffect(id) {
        val t = repository.template(id)
        name = t?.template?.name.orEmpty()
        sets = t?.sets.orEmpty()
        saved = name to sets
    }
    val close = { if (saved != null && saved != name to sets) leaving = true else nav.back() }
    BackHandler(onBack = close)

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

    LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Row(Modifier.padding(start = 6.dp, end = MARGIN, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                GlyphButton(Glyph.Back, "Back", onClick = close)
                Spacer(Modifier.weight(1f))
                BoxButton("Save", solid = true, enabled = name.isNotBlank() && sets.isNotEmpty()) {
                    focus.clearFocus()  // takes in a number still being typed
                    val (title, rows) = name.trim() to sets
                    write { repository.saveTemplate(id, title, rows) }
                    nav.back()
                }
            }
            LineField(
                name, { name = it }, "Template name", Modifier.padding(horizontal = MARGIN, vertical = 8.dp), type.headlineLarge,
            )
        }
        items(sets.groups(), key = { it.first().groupId }) { group ->
            ExerciseSets(
                group, stats, null, edit, emptyMap(), onSwap = { picking = group.first().groupId },
                onDetails = null, onToggle = null,
            )
        }
        item {
            BoxButton(
                "Add exercise", Modifier.fillMaxWidth().padding(start = MARGIN, end = MARGIN, top = 24.dp), height = 52.dp,
            ) { picking = "" }
        }
    }
    if (leaving) {
        Confirm("Discard changes?", "This template has changes you haven't saved.", "Discard", { leaving = false }) { nav.back() }
    }
}
