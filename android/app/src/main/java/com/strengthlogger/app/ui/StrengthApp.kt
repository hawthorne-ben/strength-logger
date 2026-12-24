package com.strengthlogger.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.strengthlogger.app.Writer
import com.strengthlogger.app.data.isBigDay
import com.strengthlogger.app.data.ActiveWorkout
import com.strengthlogger.app.data.CustomExercise
import com.strengthlogger.app.data.ExerciseLibrary
import com.strengthlogger.app.data.Phase
import com.strengthlogger.app.data.Kind
import com.strengthlogger.app.data.Sports
import com.strengthlogger.app.data.besides
import com.strengthlogger.app.data.with
import com.strengthlogger.app.data.withOwn
import com.strengthlogger.app.data.climbText
import com.strengthlogger.app.data.isClimb
import com.strengthlogger.app.data.isLift
import com.strengthlogger.app.data.isYoga
import com.strengthlogger.app.data.yogaText
import com.strengthlogger.app.data.SleepLog
import com.strengthlogger.app.sync.HealthSleep
import com.strengthlogger.app.data.planned
import com.strengthlogger.app.data.strainedOn
import com.strengthlogger.app.data.suggestWorkout
import com.strengthlogger.app.data.phase
import com.strengthlogger.app.data.Stats
import com.strengthlogger.app.data.TemplateFile
import com.strengthlogger.app.data.WorkoutRepository
import com.strengthlogger.app.sync.Sync
import com.strengthlogger.app.watch.WatchLink
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import java.time.LocalDate

private enum class Tab { Today, Week, Lifts }

internal data class Place(val depth: Int, val route: String?) {
    val key get() = "$depth/$route"
    val kind get() = route?.substringBefore('/')
    val arg get() = route?.substringAfter('/').orEmpty()
}

/** Screens stacked over the tabs, kept as plain strings so they survive the app being restarted. */
class Navigator(private val stack: SnapshotStateList<String>) {
    val top get() = stack.lastOrNull()
    fun back() { stack.removeLastOrNull() }
    fun open(kind: String, arg: String = "") { stack += "$kind/$arg" }
    fun replace(kind: String, arg: String = "") { stack.clear(); open(kind, arg) }
    fun clear() = stack.clear()

    /** From the top page to what it was about, which may be the one it was opened from. */
    fun backTo(kind: String, arg: String) {
        stack.removeLastOrNull()
        if (top != "$kind/$arg") open(kind, arg)
    }

    /** Set by a page with something to lose, to ask before leaving it for the workout. */
    var guard: ((() -> Unit) -> Unit)? = null

    /** Back to the workout under way, or on to it. */
    fun toSession() {
        val go = {
            val at = stack.indexOfLast { it.startsWith("session/") }
            if (at < 0) open("session") else while (stack.lastIndex > at) stack.removeAt(stack.lastIndex)
        }
        guard?.invoke(go) ?: go()
    }

    /** Where you are, and how deep that is. */
    internal val place get() = Place(stack.size, stack.lastOrNull())
    internal val places get() = stack.mapIndexed { i, route -> Place(i + 1, route) }
}

@Composable
fun StrengthApp(repository: WorkoutRepository, watch: WatchLink, write: Writer, sync: Sync, health: HealthSleep? = null) {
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
            val strava by sync.activitiesState.collectAsStateWithLifecycle()
            val sports by repository.sports.collectAsStateWithLifecycle(Sports())
            val resting = health?.state?.collectAsStateWithLifecycle()?.value
            val scope = rememberCoroutineScope()
            val sleep by repository.sleep.collectAsStateWithLifecycle(SleepLog())
            val activities = remember(strava.all, stats, connections.uploads, sports) { strava.all.besides(stats.sessions, connections.uploads.values).withOwn(sports) }
            val exercises = remember(custom, stats, ownShares, ownSides) { ExerciseLibrary.all(custom, stats.exercises, ownShares, ownSides) }

            // Also with the workout under way, for what counts as you go.
            val soFar = remember(stats, active) { stats.with(active) }

            val stack = rememberSaveable(
                saver = listSaver<SnapshotStateList<String>, String>({ it.toList() }, { it.toMutableStateList() })
            ) { mutableStateListOf() }
            val nav = remember(stack) { Navigator(stack) }
            var tab by rememberSaveable { mutableStateOf(Tab.Today) }
            // So that coming back to a page finds it as it was, until it is closed.
            val pages = rememberSaveableStateHolder()
            val open = nav.places
            val known = remember { mutableSetOf<Place>() }
            LaunchedEffect(open) {
                (known - open.toSet()).forEach { pages.removeState(it.key) }
                known.clear()
                known += open
            }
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

            AnimatedContent(
                nav.place, Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)).imePadding(), transitionSpec = { turn() }, label = "page",
            ) { place ->
                val arg = place.arg
                val bars: @Composable ColumnScope.() -> Unit = {
                    Column(Modifier.windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))) {
                        if (place.kind != "session") active?.let { ActiveBar(it, nav::toSession) }
                        if (place.route == null) Tabs(tab) { tab = it }
                    }
                }
                pages.SaveableStateProvider(place.key) { Floats(bars, Modifier.fillMaxSize().background(colors.surface)) {
                    Box(Modifier.fillMaxSize()) { when (place.kind) {
                        "session" -> SessionScreen(active, stats, exercises, repository, watch, write, nav, templates, addCustom)
                        "workout" -> WorkoutPage(arg, templates, stats, active != null, start, nav, repository, write)
                        "template" -> TemplateEditor(arg, stats, exercises, repository, write, nav, addCustom)
                        "templates" -> TemplatesScreen(templates, stats, active != null, start, nav)
                        "suggest" -> TemplateEditor(arg, stats, exercises, repository, write, nav, addCustom, suggest = {
                            // Read here, as what is on screen may not be there yet after a restart.
                            val (past, own) = repository.stats.first() to repository.customExercises.first()
                            past.suggestWorkout(
                                repository.templatesNow(), ExerciseLibrary.all(own, past.exercises, repository.ownShares.first(), repository.ownSides.first()), repository.goals.first(),
                                strained = activities.strainedOn(LocalDate.now()),
                            )
                        }, onStart = if (active != null) null else { name, sets ->
                            write {
                                repository.startWith(name, sets)
                                watch.openWatchApp()
                            }
                            nav.replace("session")
                        })
                        "done" -> WorkoutDetail(arg, true, stats, templates, exercises, connections, sync, repository, write, nav, sleep)
                        "past" -> WorkoutDetail(arg, false, stats, templates, exercises, connections, sync, repository, write, nav, sleep)
                        "exercise" -> ExerciseDetail(arg, stats, exercises, templates, active, nav, repository, write)
                        "exercises" -> ExerciseList(exercises, stats, "Exercises", nav::back, addCustom) { nav.open("exercise", it) }
                        "shares" -> SharesScreen(exercises.find { it.name == arg }, changed = arg in ownShares, nav, { write { repository.setEachSide(arg, it) } }) {
                            write { repository.setShares(arg, it) }
                        }
                        "log" -> LogScreen(stats, nav, activities) { ride, commute -> write { repository.setCommute(ride.id, commute) } }
                        "logged" -> LoggedScreen(arg, sports, sleep, nav) { write { repository.deleteCardio(it.id) } }
                        "goals" -> GoalsScreen(stats, exercises, goals, sports, nav)
                        "sport" -> Kind.valueOf(arg).let { sport -> SportScreen(sport, sports, nav, { write { repository.setSportGoal(sport, it) } }) { write { repository.setFtp(it) } } }
                        "sleep" -> {
                            // What to start with, then the day it is about, if it was opened from an earlier week.
                            val parts = arg.split('/')
                            SleepScreen(
                                sleep, nav, remember(stats, activities, exercises, sports.ftp) { stats.isBigDay(LocalDate.now(), activities, exercises, sports.ftp) },
                                SleepLead.entries.find { it.name == parts[0] } ?: SleepLead.Debt, parts.getOrNull(1)?.let(LocalDate::parse),
                                { nap, was -> write { repository.setNap(nap, was) } },
                            )
                        }
                        "consistency" -> ConsistencyScreen(stats, exercises, goals, sports, activities, nav)
                        "load" -> {
                            // Like for sleep.
                            val parts = arg.split('/')
                            LoadScreen(soFar, activities, exercises, sports, nav, active?.session?.id, StrainLead.entries.find { it.name == parts[0] } ?: StrainLead.Day, parts.getOrNull(1)?.let(LocalDate::parse))
                        }
                        "cardio" -> LogCardioScreen(Kind.entries.find { it.name == arg }, sports, connections.strava.connected, nav) { write { repository.addCardio(it) } }
                        "muscle" -> {
                            // The muscle, then what to show of it and for which week, if it was opened from there.
                            val parts = arg.split('/')
                            val measure = parts.getOrNull(1)?.let(Measure::valueOf) ?: Measure.Sets
                            MuscleScreen(parts[0], measure, parts.getOrNull(2)?.let(LocalDate::parse), stats, exercises, goals[parts[0]], nav) {
                                write { repository.setGoal(parts[0], it) }
                            }
                        }
                        "bodyweight" -> BodyweightScreen(stats.body, nav, repository, write)
                        "connections" -> ConnectionsScreen(connections, sync, health, { TemplateFile.write(templates, custom) }, nav)
                        else -> {
                            // Nothing keeps the place in a tab you leave for another, so each opens at its top.
                            AnimatedContent(
                                tab, transitionSpec = { (fadeIn(tween(Motion.QUICK)) togetherWith ExitTransition.KeepUntilTransitionsFinished) using null }, label = "tab",
                            ) { shown ->
                                Box(Modifier.fillMaxSize().background(colors.surface)) {
                                    when (shown) {
                                        Tab.Today -> TodayScreen(templates, stats, exercises, goals, active != null, start, nav, activities, sports, sleep,
                                            strava.busy, strava.problem, if (connections.strava.connected || resting?.connected == true) ({ sync.refreshNow(); scope.launch { health?.refresh() }; Unit }) else null, soFar, connections.drive.isStuck())
                                        Tab.Week -> WeekScreen(stats, exercises, goals, nav, activities, strava.busy, strava.problem, if (connections.strava.connected) ({ sync.refreshNow(); Unit }) else null, sports, sleep,
                                            { ride, commute -> write { repository.setCommute(ride.id, commute) } }, soFar)
                                        Tab.Lifts -> LiftsScreen(stats, exercises, templates, nav)
                                    }
                                }
                            }
                        }
                    } }
                } }
            }
        }
    }
}

/**
 * Pages come in over the one you were on, and leave the same way. The workout comes up from the
 * bar at the bottom and goes back down into it.
 */
private fun AnimatedContentTransitionScope<Place>.turn(): ContentTransform {
    val deeper = targetState.depth >= initialState.depth
    val shift = { width: Int -> width / 14 }
    val fade = tween<Float>(if (deeper) Motion.MOVE else Motion.LEAVE, easing = Motion.ease)
    val slide = tween<IntOffset>(if (deeper) Motion.MOVE else Motion.LEAVE, easing = Motion.ease)
    val change = when {
        deeper && targetState.kind == "session" -> slideInVertically(tween(Motion.MOVE + 60, easing = Motion.ease)) { it } togetherWith ExitTransition.KeepUntilTransitionsFinished
        deeper -> fadeIn(fade) + slideInHorizontally(slide, shift) togetherWith ExitTransition.KeepUntilTransitionsFinished
        initialState.kind == "session" && targetState.route == null -> EnterTransition.None togetherWith slideOutVertically(tween(Motion.MOVE, easing = Motion.ease)) { it }
        else -> EnterTransition.None togetherWith fadeOut(fade) + slideOutHorizontally(slide, shift)
    }
    // Deeper is on top, and so is what takes the place of something as deep.
    return ContentTransform(change.targetContentEnter, change.initialContentExit, targetState.depth * 2f + if (targetState.depth == initialState.depth) 1 else 0, null)
}

@Composable
private fun Tabs(tab: Tab, onPick: (Tab) -> Unit) {
    val at by animateFloatAsState(tab.ordinal.toFloat(), tween(Motion.MOVE, easing = Motion.ease), label = "at")
    val mark = colors.outlineVariant
    Row(
        Modifier.floating().drawBehind {
            val inset = 5.dp.toPx()
            val each = (size.width - 2 * inset) / Tab.entries.size
            val high = size.height - 2 * inset
            drawRoundRect(mark, Offset(inset + at * each, inset), Size(each, high), CornerRadius(high / 2))
        }.padding(horizontal = 5.dp),
    ) {
        Tab.entries.forEach {
            val ink by animateColorAsState(if (tab == it) colors.onSurface else colors.onSurfaceVariant, tween(Motion.QUICK), label = "tab")
            Box(Modifier.weight(1f).height(56.dp).clip(FloatShape).selectable(tab == it, role = Role.Tab) { onPick(it) }, contentAlignment = Alignment.Center) {
                Text(it.name, style = type.labelLarge, color = ink)
            }
        }
    }
}

/** The workout in progress, while looking at something else. */
@Composable
fun ActiveBar(workout: ActiveWorkout, onOpen: () -> Unit) {
    val now = rememberNow()
    val phase = workout.phase(now)
    val late = phase.isLate(now)
    val ink = if (late) Color.White else colors.onPrimary
    val ground by animateColorAsState(if (late) Late else colors.primary, tween(Motion.COLOR), label = "ground")
    Row(
        Modifier.floating(ground).clickable(onClick = onOpen).padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(workout.session.name, style = type.titleMedium, color = ink, maxLines = 1)
            val doing = when (phase) {
                is Phase.Lifting -> if (phase.set.isYoga) "" else if (phase.set.isClimb) ", climbing" else ", lifting"
                is Phase.Resting -> ", resting"
                is Phase.WarmingUp -> ", warming up"
                is Phase.CoolingDown -> ", cooling down"
                else -> ""
            }
            Text(
                (if (workout.sets.any { it.isLift }) "${workout.sets.count { it.done }} of ${countText(workout.sets.planned().size, "set")}"
                else workout.sets.climbText() ?: workout.sets.yogaText() ?: if (workout.sets.any { it.isClimb }) "No climbs yet" else "In progress") + doing, style = type.bodySmall, color = ink)
        }
        Text(phase.clockText(now) ?: clock(now - workout.session.startedAt), style = type.headlineMedium, color = ink)
    }
}
