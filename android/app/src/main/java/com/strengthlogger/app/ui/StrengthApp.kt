package com.strengthlogger.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.strengthlogger.app.Writer
import com.strengthlogger.app.data.ActiveWorkout
import com.strengthlogger.app.data.CustomExercise
import com.strengthlogger.app.data.ExerciseLibrary
import com.strengthlogger.app.data.Phase
import com.strengthlogger.app.data.phase
import com.strengthlogger.app.data.Stats
import com.strengthlogger.app.data.TemplateFile
import com.strengthlogger.app.data.WorkoutRepository
import com.strengthlogger.app.sync.Sync
import com.strengthlogger.app.watch.WatchLink
import kotlinx.coroutines.flow.first
import java.time.LocalDate

private enum class Tab { Today, Week, Lifts }

/** Screens stacked over the tabs, kept as plain strings so they survive the app being restarted. */
class Navigator(private val stack: SnapshotStateList<String>) {
    val top get() = stack.lastOrNull()
    fun back() { stack.removeLastOrNull() }
    fun open(kind: String, arg: String = "") { stack += "$kind/$arg" }
    fun replace(kind: String, arg: String = "") { stack.clear(); open(kind, arg) }
    fun clear() = stack.clear()
}

@Composable
fun StrengthApp(repository: WorkoutRepository, watch: WatchLink, write: Writer, sync: Sync) {
    StrengthTheme {
        Surface(Modifier.fillMaxSize()) {
            val active by repository.active.collectAsStateWithLifecycle(null)
            val stats by repository.stats.collectAsStateWithLifecycle(Stats())
            val templates by repository.templates.collectAsStateWithLifecycle(emptyList())
            val custom by repository.customExercises.collectAsStateWithLifecycle(emptyList())
            val ownShares by repository.ownShares.collectAsStateWithLifecycle(emptyMap())
            val ownSides by repository.ownSides.collectAsStateWithLifecycle(emptyMap())
            val goals by repository.goals.collectAsStateWithLifecycle(emptyMap())
            val connections by sync.state.collectAsStateWithLifecycle()
            val exercises = remember(custom, stats, ownShares, ownSides) { ExerciseLibrary.all(custom, stats.exercises, ownShares, ownSides) }

            val stack = rememberSaveable(
                saver = listSaver<SnapshotStateList<String>, String>({ it.toList() }, { it.toMutableStateList() })
            ) { mutableStateListOf() }
            val nav = remember(stack) { Navigator(stack) }
            var tab by rememberSaveable { mutableStateOf(Tab.Today) }
            val tabs = rememberSaveableStateHolder()  // so that coming back from a page finds them as they were
            val addCustom = { exercise: CustomExercise -> write { repository.addCustomExercise(exercise) } }

            // During a workout, that is what the app opens to.
            var opened by rememberSaveable { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                if (!opened && repository.active.first() != null && nav.top == null) nav.open("session")
                opened = true
            }

            BackHandler(nav.top != null) { nav.back() }
            BackHandler(nav.top == null && tab != Tab.Today) { tab = Tab.Today }

            val start = { templateId: String? ->
                write {
                    repository.start(templateId)
                    watch.openWatchApp()
                }
                nav.replace("session")
            }

            val kind = nav.top?.substringBefore('/')
            val arg = nav.top?.substringAfter('/').orEmpty()
            Box(Modifier.safeDrawingPadding()) {
                key(nav.top) {
                    when (kind) {
                        "session" -> SessionScreen(active, stats, exercises, repository, watch, write, nav, templates, addCustom)
                        "template" -> TemplateEditor(arg, stats, exercises, repository, write, nav, addCustom)
                        "done" -> WorkoutDetail(arg, true, stats, templates, connections, sync, repository, write, nav)
                        "past" -> WorkoutDetail(arg, false, stats, templates, connections, sync, repository, write, nav)
                        "exercise" -> ExerciseDetail(arg, stats, exercises, templates, active, nav, repository, write)
                        "exercises" -> ExerciseList(exercises, stats, "Exercises", nav::back, addCustom) { nav.open("exercise", it) }
                        "shares" -> SharesScreen(exercises.find { it.name == arg }, changed = arg in ownShares, nav, { write { repository.setEachSide(arg, it) } }) {
                            write { repository.setShares(arg, it) }
                        }
                        "log" -> LogScreen(stats, nav)
                        "goals" -> GoalsScreen(stats, exercises, goals, nav)
                        "muscle" -> {
                            // The muscle, then what to show of it and for which week, if it was opened from there.
                            val parts = arg.split('/')
                            val measure = parts.getOrNull(1)?.let(Measure::valueOf) ?: Measure.Sets
                            MuscleScreen(parts[0], measure, parts.getOrNull(2)?.let(LocalDate::parse), stats, exercises, goals[parts[0]], nav) {
                                write { repository.setGoal(parts[0], it) }
                            }
                        }
                        "bodyweight" -> BodyweightScreen(stats.body, nav, repository, write)
                        "connections" -> ConnectionsScreen(connections, sync, { TemplateFile.write(templates, custom) }, nav)
                        else -> tabs.SaveableStateProvider("tabs") { Scaffold(
                            contentWindowInsets = WindowInsets(0),
                            bottomBar = {
                                Column {
                                    active?.let { ActiveBar(it) { nav.open("session") } }
                                    Rule()
                                    Row {
                                        Tab.entries.forEach {
                                            Text(
                                                it.name,
                                                Modifier.weight(1f).selectable(tab == it, role = Role.Tab) { tab = it }
                                                    .padding(vertical = 19.dp),
                                                textAlign = TextAlign.Center, style = type.labelLarge,
                                                color = if (tab == it) colors.onSurface else colors.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            },
                        ) { padding ->
                            Box(Modifier.padding(padding)) {
                                when (tab) {
                                    Tab.Today -> TodayScreen(templates, stats, exercises, goals, active != null, start, nav, repository, write)
                                    Tab.Week -> WeekScreen(stats, exercises, goals, nav)
                                    Tab.Lifts -> LiftsScreen(stats, exercises, templates, nav)
                                }
                            }
                        } }
                    }
                }
            }
        }
    }
}

/** The workout in progress, while looking at something else. */
@Composable
private fun ActiveBar(workout: ActiveWorkout, onOpen: () -> Unit) {
    val now = rememberNow()
    val phase = workout.phase(now)
    val late = phase.isLate(now)
    val ink = if (late) Color.White else colors.onPrimary
    Row(
        Modifier.fillMaxWidth().background(if (late) Late else colors.primary).clickable(onClick = onOpen)
            .padding(horizontal = MARGIN, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(workout.session.name, style = type.titleMedium, color = ink, maxLines = 1)
            val doing = when (phase) {
                is Phase.Lifting -> ", lifting"
                is Phase.Resting -> ", resting"
                is Phase.WarmingUp -> ", warming up"
                is Phase.CoolingDown -> ", cooling down"
                else -> ""
            }
            Text("${workout.sets.count { it.done }} of ${countText(workout.sets.size, "set")}$doing", style = type.bodySmall, color = ink)
        }
        Text(phase.clockText(now) ?: clock(now - workout.session.startedAt), style = type.headlineMedium, color = ink)
    }
}
