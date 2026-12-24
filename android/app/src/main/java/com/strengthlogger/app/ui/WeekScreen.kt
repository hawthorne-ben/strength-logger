package com.strengthlogger.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.strengthlogger.app.Writer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import com.strengthlogger.app.data.*
import com.strengthlogger.app.sync.ConnectionsState
import com.strengthlogger.app.sync.Sync
import com.strengthlogger.app.watch.WatchProtocol

/** How many times seven days to look back. */
const val WEEKS = 12

/**
 * Whether you are doing enough. First what there was of each sport and muscle in a week next to its goal, then what it
 * took out of you, and everything you did that week, here and on Strava. Looking back over twelve weeks comes last. Pulling down runs [onRefresh], if there is something to ask.
 */
@Composable
fun WeekScreen(
    stats: Stats, exercises: List<Exercise>, goals: Map<String, Goal>, nav: Navigator,
    activities: List<Activity> = emptyList(), busy: Boolean = false, problem: String? = null, onRefresh: (() -> Unit)? = null,
    sports: Sports = Sports(), sleep: SleepLog = SleepLog(), onCommute: (Activity, Boolean) -> Unit = { _, _ -> }, soFar: Stats = stats,
) {
    val page = @Composable { trouble: String? -> WeekPage(stats, exercises, goals, nav, activities, trouble, sports, sleep, onCommute, soFar) }
    Refreshable(busy, onRefresh) { page(problem.takeIf { onRefresh != null }) }
}

@Composable
private fun WeekPage(
    stats: Stats, exercises: List<Exercise>, goals: Map<String, Goal>, nav: Navigator, activities: List<Activity>, problem: String?,
    sports: Sports, sleep: SleepLog, onCommute: (Activity, Boolean) -> Unit, soFar: Stats,
) {
    val today = LocalDate.now()
    val weeks = remember(stats, activities, exercises, sports.ftp, today) {
        val loads = stats.loadByDay(activities, exercises, sports.ftp)
        stats.weeks(WEEKS, today).map { week -> week.copy(
            load = (0L..6L).sumOf { loads[week.start.plusDays(it)] ?: 0.0 },
            otherMinutes = activities.filter { it.date() in week.start..week.start.plusDays(6) }.sumOf { it.movingSec } / 60,
        ) }
    }
    // The week the page is about, and the one read in the chart, which changes nothing above it.
    var picked by rememberSaveable(stats, today) { mutableIntStateOf(weeks.lastIndex) }
    var read by rememberSaveable(stats, today) { mutableIntStateOf(weeks.lastIndex) }
    var measure by rememberSaveable { mutableStateOf(Measure.Load) }
    val list = rememberLazyListState()
    // What was above comes down into the place of what folds, so that "Show less" stays under your finger.
    val onFold = { height: Int -> list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset - height) }
    val scope = rememberCoroutineScope()
    val show = { one: Int -> picked = one; read = one }
    val bar = with(LocalDensity.current) { BAR.roundToPx() }
    val week = weeks[picked]
    val current = picked == weeks.lastIndex
    fun during(one: Week) = activities.filter { it.date() in one.start..one.start.plusDays(6) }
    Page("Week", state = list) {
        if (problem != null) item { Text(problem, Modifier.padding(start = MARGIN, end = MARGIN, bottom = 16.dp), style = type.bodyLarge) }
        if (stats.sessions.isEmpty() && activities.isEmpty()) {
            item { Note("Finished workouts show up here.", Modifier.padding(horizontal = MARGIN), type.bodyLarge) }
            item {
                LogCardioRow(nav)
                ActionRow("Connections") { nav.open("connections") }
            }
            return@Page
        }
        val others = during(week)
        item(key = "days") {
            val kinds = remember(week, others) { week.kinds(others) }
            Row(Modifier.padding(horizontal = MARGIN), verticalAlignment = Alignment.CenterVertically) {
                WeekPicker(if (current) "Last 7 days" else week.text(), { show(picked - 1) }.takeIf { picked > 0 }, { show(picked + 1) }.takeIf { !current })
                Legend(kinds.values.flatten().distinct().sorted(), Modifier.weight(1f))
            }
            // Down to what it was: after the title, the days, the muscles if there are any, and the load.
            val below = 3 + (if (problem != null) 1 else 0) + if (stats.sessions.isNotEmpty()) 1 else 0
            val toList: () -> Unit = { scope.launch { list.animateScrollToItem(below, -bar) } }
            DayStrip(week, kinds, toList.takeIf { week.sessions.isNotEmpty() || others.isNotEmpty() })
            SportRows(week, activities, exercises, goals, sports, nav)
        }
        if (stats.sessions.isNotEmpty()) item(key = "muscles") { MuscleLedger(week, Measure.Sets, stats, exercises, goals, nav, onFold) }
        item(key = "load") {
            if (sleep.average(week.start, week.start.plusDays(6)) == null) Spacer(Modifier.height(16.dp)) else SectionLabel("Strain and sleep")
            LoadRow(week, soFar, activities, exercises, sports, current, nav)
            SleepRows(week, sleep, nav)
        }
        item { SectionLabel(if (activities.isEmpty()) "Workouts" else "Activities") }
        if (week.sessions.isEmpty() && others.isEmpty()) {
            item { Note("None in these 7 days.", Modifier.padding(start = MARGIN, end = MARGIN, bottom = 16.dp), type.bodyLarge) }
        }
        val rows = week.sessions.map { it.session.startedAt to it } + others.map { it.startedAt to it }
        items(rows.sortedByDescending { it.first }.map { it.second }, key = { if (it is PastSession) it.session.id else (it as Activity).key }) { one ->
            if (one is PastSession) {
                val records = remember(stats) { stats.records(one.session.id).size }
                PastRow(one, records) { nav.open("past", one.session.id) }
            } else ActivityRow(one as Activity, nav, onCommute)
        }
        item {
            LogCardioRow(nav)
            val all = stats.sessions.size + activities.count { !it.isCommute }
            if (all > 0) {
                ActionRow("All ${if (all == 1) "" else "$all "}${if (activities.isEmpty()) "workouts" else "activities"}") { nav.open("log") }
                Rule(Modifier.padding(horizontal = MARGIN))
            }
        }
        if (stats.sessions.isNotEmpty()) item(key = "stats") {
            val one = weeks[read]
            WeeklyStats(weeks, read, measure, { measure = it }, { read = it }, { nav.open("consistency") }, if (read == picked) null else ({ show(read); scope.launch { list.animateScrollToItem(0) } }))
            when (measure) {
                Measure.Load, Measure.Hours -> SportLedger(one, measure, during(one), exercises, sports, nav)
                else -> MuscleLedger(one, measure, stats, exercises, goals, nav, onFold, own = false)
            }
        }
        item {
            // The muscles end in a line of their own.
            val open = stats.sessions.isNotEmpty() && (measure == Measure.Load || measure == Measure.Hours)
            if (open) Spacer(Modifier.height(8.dp))
            RuledAction("Connections", above = open) { nav.open("connections") }
        }
    }
}

/** A workout, with the [sets] that were searched for, or something done elsewhere. */
private class Found(val past: PastSession? = null, val sets: List<SessionSet> = emptyList(), val activity: Activity? = null) {
    val at get() = activity?.startedAt ?: past!!.session.startedAt
}

/** Everything there is but commutes, by month. Searching for an exercise also shows what you did of it. */
@Composable
fun LogScreen(stats: Stats, nav: Navigator, activities: List<Activity> = emptyList(), onCommute: (Activity, Boolean) -> Unit = { _, _ -> }) {
    var query by rememberSaveable { mutableStateOf("") }
    val found = remember(stats, query) {
        if (query.isBlank()) stats.sessions.map { Found(it) }
        else stats.sessions.mapNotNull { past ->
            val sets = past.sets.filter { it.done && ExerciseLibrary.matches(it.exercise, query) }
            if (sets.isNotEmpty() || ExerciseLibrary.matches(past.session.name, query)) Found(past, sets) else null
        }
    }
    val others = remember(activities, query) { activities.filter { !it.isCommute && (query.isBlank() || ExerciseLibrary.matches(it.label, query) || it.title?.let { title -> ExerciseLibrary.matches(title, query) } == true) } }
    val rows = remember(found, others) { (found + others.map { Found(activity = it) }).sortedByDescending { it.at } }
    SearchPage(
        if (activities.isEmpty()) "Workouts" else "Activities", nav::back,
        search = { LineField(query, { query = it }, "Search by name or exercise", Modifier.padding(horizontal = MARGIN), capitals = KeyboardCapitalization.Words) },
    ) {
            if (rows.isEmpty()) item { Note("Nothing with that.", Modifier.padding(horizontal = MARGIN, vertical = 20.dp), type.bodyLarge) }
            rows.groupBy { YearMonth.from(Instant.ofEpochSecond(it.at).atZone(ZoneId.systemDefault())) }.forEach { (month, rows) ->
                stickyLabel(month.format(if (month.year == LocalDate.now().year) thisYear else otherYears))
                items(rows, key = { it.activity?.key ?: it.past!!.session.id }) { one ->
                    one.activity?.let { ActivityRow(it, nav, onCommute) }
                    one.past?.let { past ->
                        val records = remember(stats, past) { stats.records(past.session.id).size }
                        PastRow(past, records, one.sets) { nav.open("past", past.session.id) }
                    }
                }
            }
    }
}

enum class Measure(val label: String, val of: (Week) -> Double, val text: (Double) -> String, val axis: (Double) -> String) {
    Load("Strain", { it.load }, { "${it.roundToInt()}" }, { "${it.roundToInt()}" }),
    Sets("Hard sets", { it.hardSets.toDouble() }, { "${it.toInt()}" }, { "${it.toInt()}" }),
    Hours("Time", { it.minutes / 60.0 }, { minutesText((it * 60).roundToInt()) }, { "${"%.1f".format(it).shorter()}h" }),
    Volume("Volume", { it.volumeLb }, WatchProtocol::formatVolume, { if (it < 1000) "${it.toInt()}" else "%.1f".format(it / 1000).shorter() + "k" }),
}

private fun String.shorter() = if ('.' in this) trimEnd('0').trimEnd('.') else this

/** "205 × 8", "12" without weight, or "V4". */
private fun shortSet(set: SessionSet) = if (set.isYoga) listOf(set).yogaText() ?: set.minutesLabel else if (set.isClimb) listOfNotNull(set.grade, set.effortText()).joinToString(" ") else if (set.weightLb > 0) "${WatchProtocol.formatWeight(set.weightLb)} × ${set.reps}" else "${set.reps}"

/** Which seven days the page is about. The arrows stay where they are whatever it says. */
@Composable
private fun WeekPicker(text: String, onEarlier: (() -> Unit)?, onLater: (() -> Unit)?) {
    @Composable
    fun arrow(glyph: Glyph, what: String, go: (() -> Unit)?) = Box(
        Modifier.size(44.dp, 48.dp).clickable(go != null, role = Role.Button) { go?.invoke() }.semantics { contentDescription = what }.alpha(if (go == null) 0.25f else 1f),
        contentAlignment = Alignment.Center,
    ) { GlyphMark(glyph) }
    Text(text, Modifier.width(122.dp), style = type.bodyLarge, maxLines = 1)
    arrow(Glyph.Earlier, "Week before", onEarlier)
    arrow(Glyph.Later, "Week after", onLater)
}

/** Twelve times seven days in bars, up to today. Tap one to read it, and a figure to chart it instead. [onShow] turns the page to the one being read, if that is another. */
@Composable
private fun WeeklyStats(weeks: List<Week>, picked: Int, measure: Measure, onMeasure: (Measure) -> Unit, onPick: (Int) -> Unit, onConsistency: () -> Unit, onShow: (() -> Unit)?) {
    val week = weeks[picked]
    Column {
        // Of the bar being read. How far back the bars go is under them.
        SectionLabel("Total, ${if (picked == weeks.lastIndex) "last 7 days" else week.text()}")
        Row(Modifier.fillMaxWidth().padding(horizontal = MARGIN).selectableGroup(), horizontalArrangement = Arrangement.SpaceBetween) {
            Measure.entries.forEach { m ->
                val chosen = m == measure
                val ink = if (chosen) colors.onSurface else colors.onSurfaceVariant
                Column(
                    Modifier.selectable(chosen, role = Role.Tab) { onMeasure(m) }.padding(vertical = 8.dp).width(IntrinsicSize.Max),
                ) {
                    Text(m.text(m.of(week)), style = type.headlineSmall, color = ink, maxLines = 1)
                    Text(m.label, Modifier.padding(bottom = 4.dp), style = type.bodySmall, color = ink)
                    Box(Modifier.fillMaxWidth().height(2.dp).background(if (chosen) colors.primary else Color.Transparent))
                }
            }
        }
        BarChart(
            weeks.map(measure.of), picked, onPick, measure.axis,
            weeks.first().start.format(shortDay), "Today", "${measure.label} by week",
        )
        Spacer(Modifier.height(16.dp))
        RuledAction("Consistency", onClick = onConsistency)
        if (onShow != null) RuledAction("Show ${if (picked == weeks.lastIndex) "last 7 days" else week.text()}", above = false, onClick = onShow)
    }
}

private val shortDay = DateTimeFormatter.ofPattern("MMM d")

fun Week.text() = "${start.format(shortDay)} – ${start.plusDays(6).format(shortDay)}"

private val thisYear = DateTimeFormatter.ofPattern("MMMM")
private val otherYears = DateTimeFormatter.ofPattern("MMMM yyyy")

/** What was done on each day. */
private fun Week.kinds(others: List<Activity>): Map<LocalDate, List<Kind>> {
    val here = sessions.flatMap { past -> past.sets.filter { it.done }.map { past.date() to if (it.isYoga) Kind.Yoga else if (it.isClimb) Kind.Climb else Kind.Lift } }
    return (here + others.filter { !it.isCommute }.map { it.date() to it.kind }).groupBy({ it.first }, { it.second }).mapValues { it.value.distinct().sorted() }
}

/** What the marks below it mean, at the end of the line. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Legend(kinds: List<Kind>, modifier: Modifier) = FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
    kinds.forEach { kind ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Mark(kind, 9.dp)
            Note(kind.name, style = type.bodyMedium)
        }
    }
}

/** A mark for everything but commutes that was done on each of the seven days, from margin to margin. The list below has the rest. */
@Composable
private fun DayStrip(week: Week, kinds: Map<LocalDate, List<Kind>>, onClick: (() -> Unit)?) {
    Row((if (onClick == null) Modifier else Modifier.clickable(onClickLabel = "Show activities", onClick = onClick)).fillMaxWidth().padding(start = MARGIN, end = MARGIN, top = 16.dp, bottom = 16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        for (day in (0L..6L).map { week.start.plusDays(it) }) {
            val done = kinds[day].orEmpty()
            val spoken = day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault()) + ": " + done.joinToString(", ") { it.name }.ifEmpty { "nothing" }
            Column(
                Modifier.width(14.dp).clearAndSetSemantics { contentDescription = spoken },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val today = day == LocalDate.now()
                Text(day.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault()), style = type.labelSmall, color = if (today) colors.onSurface else colors.onSurfaceVariant)
                if (done.isEmpty()) Box(Modifier.height(14.dp), contentAlignment = Alignment.Center) { Box(Modifier.size(4.dp, 1.dp).background(colors.outlineVariant)) }
                done.forEach { Mark(it, 14.dp) }
            }
        }
    }
}

/** A square for what was done here and an outline for the rest. */
@Composable
private fun Mark(kind: Kind, side: Dp) {
    val ink = colors.primary
    Canvas(Modifier.size(side)) {
        val line = Stroke(1.5.dp.toPx())
        val inset = line.width / 2
        fun shape(vararg at: Pair<Float, Float>) = Path().apply {
            at.forEachIndexed { i, (x, y) ->
                val (px, py) = inset + x * (size.width - line.width) to inset + y * (size.height - line.width)
                if (i == 0) moveTo(px, py) else lineTo(px, py)
            }
            close()
        }
        when (kind) {
            Kind.Lift -> drawRect(ink)
            Kind.Ride -> drawCircle(ink, size.minDimension / 2 - inset, style = line)
            Kind.Run -> drawCircle(ink)
            Kind.Hike, Kind.Walk -> drawPath(shape(0.5f to 0.05f, 1f to 0.95f, 0f to 0.95f), ink, style = line)
            Kind.Climb -> drawPath(shape(0.5f to 0f, 1f to 0.5f, 0.5f to 1f, 0f to 0.5f), ink, style = line)
            Kind.Yoga -> drawPath(shape(0f to 0f, 1f to 0f, 0.5f to 0.95f), ink, style = line)
            Kind.Other -> drawPath(shape(0f to 0f, 1f to 0f, 1f to 1f, 0f to 1f), ink, style = line)
        }
    }
}

/** Something from Strava, which also has the rest of it, or something you typed in. */
@Composable
private fun ActivityRow(activity: Activity, nav: Navigator, onCommute: (Activity, Boolean) -> Unit) {
    val mine = activity.logged
    val context = LocalContext.current
    @Composable
    fun Options() {
        val commute = (if (activity.isCommute) "Not a commute" else "Mark as commute") to { onCommute(activity, !activity.isCommute) }
        val canBe = activity.isCommute || activity.canBeCommute && (activity.ownCommute != null || activity.meters < COMMUTE_MAYBE && activity.movingSec < 3600)
        val actions = listOfNotNull(ON_STRAVA to { context.showOnStrava(activity) }, commute.takeIf { canBe })
        // What you typed in has them on its own page.
        if (mine == null) Box(Modifier.padding(start = 12.dp).tucked()) { ActionMenu("Options for ${activity.label}", *actions.toTypedArray(), bold = ON_STRAVA) }
    }
    // Getting somewhere is worth a line, not a heading.
    if (activity.isCommute) return Column(Modifier.opening(activity, nav).padding(horizontal = MARGIN)) {
        Rule()
        Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Note(activity.date().format(commuteDay), Modifier.width(52.dp), type.bodySmall)
            Note("Commute", Modifier.padding(end = 12.dp))
            Note(activity.figures().joinToString("  ·  "), Modifier.weight(1f))
            Options()
        }
    }
    DayRow(activity.date(), Modifier.opening(activity, nav)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(activity.label, Modifier.weight(1f), style = type.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Options()
        }
        activity.title?.let { Note(it) }
        Note(activity.figures().joinToString("  ·  "))
        mine?.error?.let { Note(it) }
    }
}

/** A tap shows it on Strava, or its own page if you typed it in. */
@Composable
internal fun Modifier.opening(activity: Activity, nav: Navigator): Modifier {
    val context = LocalContext.current
    activity.logged?.let { return clickable { nav.open("logged", it.id) } }
    return clickable(onClickLabel = ON_STRAVA) { context.showOnStrava(activity) }
}

/** Worded as Strava asks for, which also wants it bold, underlined or orange. */
internal const val ON_STRAVA = "View on Strava"

internal fun Context.showOnStrava(activity: Activity) {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.strava.com/activities/${activity.id}")))
    } catch (_: ActivityNotFoundException) {
        // No browser and no Strava app.
    }
}

private val commuteDay = DateTimeFormatter.ofPattern("EEE d")

/** A three dot button that takes up no more than its dots, so that it fits a line of text and ends where the line does. It can still be tapped all around them. */
internal fun Modifier.tucked() = layout { measurable, constraints ->
    val all = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0, maxHeight = Constraints.Infinity))
    val around = 13.dp.roundToPx()
    layout(all.width - around - 16.dp.roundToPx(), all.height - 2 * around) { all.place(-around, -around) }
}

/** A ride this long in meters, or an hour, is hardly one. */
private const val COMMUTE_MAYBE = 24_000

/** With [found], the sets that were searched for, it shows those instead of everything that was done. */
@Composable
private fun PastRow(past: PastSession, records: Int, found: List<SessionSet> = emptyList(), onClick: () -> Unit) {
    DayRow(past.date(), Modifier.clickable(onClick = onClick)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(past.session.name, Modifier.weight(1f), style = type.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (records > 0) Tag(countText(records, "record"))
        }
        val names = past.sets.filter { it.done }.groups().map { it.first().exercise }.distinct()
        if (found.isEmpty() && names != listOf(past.session.name)) Note(names.joinToString(", "))
        found.groupBy { it.exercise }.forEach { (exercise, sets) ->
            Text("$exercise  ${sets.joinToString(", ", transform = ::shortSet)}", style = type.bodyMedium)
        }
        if (found.isEmpty()) Note(
            listOfNotNull(
                past.sets.climbText(), past.sets.yogaText(), if (past.onlyYoga) null else countText(past.hardSets.size, "hard set"),
                minutesText(past.minutes).takeIf { !past.onlyYoga }, if (past.volumeLb > 0 || past.sets.none { !it.isLift }) WatchProtocol.formatVolume(past.volumeLb) else null,
                past.session.condition?.name?.lowercase(),
            ).joinToString("  ·  "),
        )
    }
}

private val PastSession.onlyYoga get() = isYoga && sets.none { it.done && !it.isYoga }

/** A row of the log: the day, and next to it what was done. */
@Composable
private fun DayRow(day: LocalDate, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.padding(horizontal = MARGIN)) {
        Rule()
        Row(Modifier.padding(vertical = 14.dp)) {
            Column(Modifier.width(52.dp)) {
                Text("${day.dayOfMonth}", style = type.headlineMedium)
                Note(day.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()), style = type.bodySmall)
            }
            Column(Modifier.weight(1f).padding(top = 3.dp), content = content)
        }
    }
}

/** Asked so that bad days can be left out when judging progress. */
@Composable
private fun ConditionPicker(condition: Condition?, onPick: (Condition?) -> Unit) {
    Column(Modifier.padding(horizontal = MARGIN)) {
        Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (listOf(null) + Condition.entries).forEach { one ->
                val chosen = one == condition
                Box(
                    Modifier.height(44.dp).clip(BoxShape)
                        .then(if (chosen) Modifier.background(colors.primary) else Modifier.border(1.dp, colors.outlineVariant, BoxShape))
                        .selectable(chosen, role = Role.RadioButton) { onPick(one) }.padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(one?.name ?: "Normal", style = type.labelLarge, color = if (chosen) colors.onPrimary else colors.onSurfaceVariant)
                }
            }
        }
    }
}

/** A finished workout. Straight after finishing it also offers to keep the template up to date. */
@Composable
fun WorkoutDetail(
    id: String, justFinished: Boolean, stats: Stats, templates: List<TemplateWithSets>, exercises: List<Exercise>,
    connections: ConnectionsState, sync: Sync, repository: WorkoutRepository, write: Writer, nav: Navigator, sleep: SleepLog = SleepLog(),
) {
    val past = stats.sessions.find { it.session.id == id } ?: return
    val records = remember(stats, id) { stats.records(id) }
    val timings = remember(past) { past.sets.timings() }
    val easy = remember(past) { past.sets.filter { it.done }.map { it.id }.toSet() - past.hardSets.map { it.id }.toSet() - past.sets.filter { it.climbCredit > 0 || it.isYoga }.map { it.id }.toSet() }
    val form = remember(stats, id) { stats.form(past) }
    val next = remember(stats, templates, id) {
        past.sets.filter { it.done }.map { it.exercise }.distinct().filter { stats.days(it).first().session.id == id }
            .map { Triple(it, stats.ready(it, templates), stats.plateau(it)) }.filter { it.second != null || it.third != null }
    }
    val upload = connections.uploads[id]
    var deleting by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // Straight after finishing it is offered on the page.
    val canSave = !justFinished && !naming && templates.none { it.template.id == past.session.templateId } && past.sets.any { it.done }
    Page(
        past.session.name, if (justFinished) null else nav::back,
        action = {
            val delete = "Delete workout" to { deleting = true }
            val send = "Send to Strava" to { sync.send(id); Unit }
            val save = "Save as template" to { naming = true; scope.launch { list.animateScrollToItem(0) }; Unit }
            val canSend = connections.strava.connected && (upload == null || upload.error != null)
            ActionMenu("Workout options", *listOfNotNull(send.takeIf { canSend }, save.takeIf { canSave }, delete).toTypedArray())
        },
        footer = { if (justFinished) FooterButton("Close") { nav.clear() } }, state = list,
    ) {
        item {
            if (!justFinished) Note(dayText(past.session.startedAt), Modifier.padding(start = MARGIN, bottom = 20.dp))
            // How it went, before what it was made of.
            form.text()?.let { Text(it, Modifier.padding(start = MARGIN, end = MARGIN, bottom = 16.dp), style = type.headlineSmall) }
            val load = "Strain" to "${past.load(remember(exercises) { exercises.associateBy { it.name.lowercase() } }).roundToInt()}"
            if (past.onlyYoga) Figures("Time" to minutesText(past.minutes), load, "Effort" to (past.sets.yoga().mapNotNull { it.effort }.maxOrNull() ?: Yoga.usual).name)
            else Figures(
                "Time" to minutesText(past.minutes), load, (if (past.hardSets.size == 1) "Hard set" else "Hard sets") to "${past.hardSets.size}",
                if (past.volumeLb > 0 || past.sets.none { it.isClimb && it.done }) "Volume" to WatchProtocol.formatVolume(past.volumeLb)
                else countText(past.sets.count { it.isClimb && it.done }, "climb").split(" ").let { (count, noun) -> noun.replaceFirstChar { it.uppercase() } to count },
            )
            remember(sleep, past) { sleep.on(past.date()) }?.line()?.let { Text(it, Modifier.padding(start = MARGIN, end = MARGIN, top = 12.dp), style = type.bodyLarge) }
            fun took(some: List<SessionSet>) = some.sumOf { timings[it.id]?.liftSec ?: 0 }.takeIf { it > 0 }
            val stretched = took(past.sets.yoga())
            val lifted = took(past.sets.filter { !it.isYoga })
            if (lifted != null) {
                val parts = listOf(
                    "warm-up" to past.warmupSec, (if (past.sets.any { it.isLift && it.done }) "lifting" else "climbing") to lifted, "yoga" to stretched, "resting" to timings.values.sumOf { it.restSec ?: 0 },
                    "cooldown" to past.cooldownSec,
                )
                Note(
                    parts.mapNotNull { (what, sec) -> sec?.let { "${clock(it)} $what" } }.joinToString(", "),
                    Modifier.padding(start = MARGIN, end = MARGIN, top = 12.dp), type.bodyLarge,
                )
            }
        }
        if (upload != null) {
            item {
                Note(
                    when {
                        upload.error != null -> upload.error
                        upload.finished -> "Sent to Strava"
                        else -> "Waiting to go to Strava"
                    },
                    Modifier.padding(start = MARGIN, end = MARGIN, top = 12.dp), type.bodyLarge,
                )
            }
        }
        if (records.isNotEmpty()) {
            item { SectionLabel(if (records.size == 1) "New record" else "New records") }
            items(records, key = { "record-${it.exercise}" }) { LineItem(it.exercise, Modifier.clickable { nav.open("exercise", it.exercise) }) { Tag(setText(it.set)) } }
        }
        if (next.isNotEmpty()) {
            item { SectionLabel("Next time") }
            items(next, key = { "next-${it.first}" }) { (exercise, ready, plateau) ->
                LineItem(exercise, Modifier.clickable { nav.open("exercise", exercise) }) {
                    if (ready != null) Text("Ready for ${readyText(ready)}", style = type.bodyMedium)
                    else Text(flatText(plateau!!), style = type.bodyMedium, color = attention)
                }
            }
        }
        if (justFinished || naming) item(key = "template") { TemplateOffer(past, templates, repository, write) }
        item {
            Row(Modifier.fillMaxWidth().padding(end = MARGIN), verticalAlignment = Alignment.CenterVertically) {
                SectionLabel("Exercises")
                if (easy.isNotEmpty()) {
                    Spacer(Modifier.weight(1f))
                    val below = Modifier.padding(start = 16.dp, top = 28.dp, bottom = 8.dp)
                    Text("Hard set", below, style = type.bodyMedium)
                    Note("Easy set", below)
                }
            }
        }
        items(past.sets.filter { it.done }.groups(), key = { it.first().groupId }) { group ->
            Column(Modifier.fillMaxWidth().clickable { nav.open("exercise", group.first().exercise) }.padding(horizontal = MARGIN)) {
                Rule()
                Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(group.first().exercise, Modifier.weight(1f), style = type.headlineSmall)
                    form.byExercise[group.first().exercise]?.let { change ->
                        val percent = (change * 100).roundToInt()
                        Note(if (percent == 0) "as usual" else "%+d%%".format(percent).replace('-', '−'), Modifier.padding(start = 12.dp))
                    }
                }
                val below = Modifier.padding(bottom = 16.dp)
                if (!group.first().isYoga && group.any { timings[it.id]?.liftSec != null }) TimedSetLines(group, timings, below, easy) else SetLines(group, below, easy)
            }
        }
        item {
            SectionLabel("How you felt")
            ConditionPicker(past.session.condition) { write { repository.setCondition(id, it) } }
        }
    }
    if (deleting) {
        Confirm("Delete this workout?", "It will be removed from your history and records. This can't be undone.", "Delete", { deleting = false }) {
            nav.back()
            write { repository.deleteSession(id) }
        }
    }
}

/** To save a workout as a template, or straight after it, to keep the one it came from up to date. */
@Composable
private fun TemplateOffer(
    past: PastSession, templates: List<TemplateWithSets>,
    repository: WorkoutRepository, write: Writer,
) {
    val done = past.sets.filter { it.done }
    val template = templates.find { it.template.id == past.session.templateId }
    // Not the order, as that may only be about which machine was free.
    fun plan(sets: List<SessionSet>) = sets.lifting().groupingBy { listOf(it.exercise, it.reps, it.weightLb) }.eachCount() to (sets.climbing() + sets.yoga()).map { it.exercise }.toSet()
    var message by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf("") }
    val differs = template != null && plan(past.sets) != plan(template.sets)
    if (message == null && template != null && !differs) return
    Column(Modifier.padding(start = MARGIN, end = MARGIN, top = 24.dp)) {
        if (message != null) {
            Text(message!!, style = type.bodyLarge)
        } else if (template == null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                LineField(name, { name = it }, "Name it to save as a template", Modifier.weight(1f))
                BoxButton("Save", enabled = name.isNotBlank()) {
                    val title = name.trim()
                    write { repository.saveTemplate(newId(), title, done.forTemplate()) }
                    message = "Saved as $title."
                }
            }
        } else {
            Text("This workout was different from the ${template.template.name} template.", style = type.bodyLarge)
            BoxButton("Update template", Modifier.padding(top = 12.dp)) {
                write { repository.saveTemplate(template.template.id, template.template.name, past.sets.forTemplate(template.sets)) }
                message = "${template.template.name} now matches this workout."
            }
        }
    }
}
