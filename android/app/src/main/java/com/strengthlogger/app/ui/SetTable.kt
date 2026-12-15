package com.strengthlogger.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.strengthlogger.app.data.*
import com.strengthlogger.app.watch.WatchProtocol

typealias EditSets = ((List<SessionSet>) -> List<SessionSet>) -> Unit

private val LABEL_WIDTH = 36.dp
private val WEIGHT_WIDTH = 72.dp
private val REPS_WIDTH = 52.dp
private val LEFT_WIDTH = 48.dp
private val TICK_WIDTH = 48.dp
val TICK_INSET = 11.dp  // lines the square up with the margin, not its touch area

/** One exercise with its sets. [onToggle] is null in a template, where nothing can be ticked off. */
@Composable
fun ExerciseSets(
    group: List<SessionSet>, stats: Stats, next: String?, edit: EditSets, timings: Map<String, Timing>,
    onSwap: () -> Unit, onDetails: (() -> Unit)?, onToggle: ((SessionSet) -> Unit)?, advice: @Composable () -> Unit = {},
) {
    val id = group.first().groupId
    val name = group.first().exercise

    Column(Modifier.padding(top = 20.dp)) {
        Row(Modifier.padding(start = MARGIN, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                name, Modifier.weight(1f).clickable(enabled = onDetails != null) { onDetails?.invoke() }.padding(vertical = 8.dp),
                style = type.headlineSmall,
            )
            ActionMenu(
                "Options for $name",
                "Move up" to { edit { it.withExerciseMoved(id, -1) } },
                "Move down" to { edit { it.withExerciseMoved(id, 1) } },
                "Swap exercise" to onSwap,
                (if (group.any { it.done }) "Skip remaining sets" else "Remove exercise") to
                    { edit { it.withoutExercise(id) } },
            )
        }
        if (onToggle != null) {
            val target = remember(stats, group) { stats.target(group) }
            if (target != null) TargetLine(target)
        }
        advice()
        Row(Modifier.padding(start = MARGIN, end = MARGIN - TICK_INSET, bottom = 6.dp)) {
            ColumnLabel("Set", Modifier.width(LABEL_WIDTH), TextAlign.Start)
            ColumnLabel("Last time", Modifier.weight(1f), TextAlign.Start)
            ColumnLabel("lb", Modifier.width(WEIGHT_WIDTH))
            ColumnLabel(if (group.first().eachSide) "Per side" else "Reps", Modifier.width(REPS_WIDTH))
            if (onToggle != null) ColumnLabel("Left", Modifier.width(LEFT_WIDTH))
            Spacer(Modifier.width(if (onToggle != null) TICK_WIDTH else TICK_INSET))
        }
        group.forEach { set ->
            key(set.id) {
                RestRule(timings[set.id]?.restSec)
                SetRow(set, group, stats.previous(set, group), set.id == next, edit, onToggle)
            }
        }
        Rule(Modifier.padding(horizontal = MARGIN))
        Note(
            "Add set",
            Modifier.clickable(role = Role.Button) { edit { it.withSetAdded(id) } }.fillMaxWidth()
                .padding(horizontal = MARGIN, vertical = 14.dp),
        )
    }
}

/** The rule above a set, with the rest taken before it written on the line. */
@Composable
private fun RestRule(restSec: Long?) {
    Box(Modifier.padding(horizontal = MARGIN).height(1.dp).zIndex(1f), contentAlignment = Alignment.CenterStart) {
        Rule()
        if (restSec != null) {
            Note(
                "${clock(restSec)} rest",
                Modifier.padding(start = LABEL_WIDTH - 6.dp).wrapContentHeight(unbounded = true)
                    .background(colors.surface).padding(horizontal = 6.dp),
                type.labelSmall,
            )
        }
    }
}

/** What it would take to set a record today. */
@Composable
private fun TargetLine(target: RecordTarget) {
    val set = if (target.weightLb > 0) "${WatchProtocol.formatWeight(target.weightLb)} × ${target.reps}" else countText(target.reps, "rep")
    Box(Modifier.padding(start = MARGIN, end = MARGIN, bottom = 14.dp).heightIn(min = 20.dp), contentAlignment = Alignment.CenterStart) {
        if (target.reached) Tag("New best: $set") else Text("$set beats your best", style = type.bodyMedium)
    }
}

@Composable
private fun ColumnLabel(text: String, modifier: Modifier, align: TextAlign = TextAlign.Center) =
    Text(text, modifier, textAlign = align, style = type.labelSmall, color = colors.onSurfaceVariant)

@Composable
private fun SetRow(
    set: SessionSet, group: List<SessionSet>, previous: SessionSet?, isNext: Boolean,
    edit: EditSets, onToggle: ((SessionSet) -> Unit)?,
) {
    val focus = LocalFocusManager.current
    val label = group.setLabel(set)
    val spoken = "${set.exercise} ${if (set.warmup) "warm-up" else "set $label"}"
    var menu by remember { mutableStateOf(false) }
    // Planned sets are in pencil. The next one, and the ones you've done, are in ink.
    val ink by animateColorAsState(
        if (set.done || isNext || onToggle == null) colors.onSurface else colors.onSurfaceVariant, label = "ink",
    )
    val marker = colors.onSurface
    Row(
        Modifier.fillMaxWidth()
            .drawBehind { if (isNext) drawRect(marker, size = Size(4.dp.toPx(), size.height)) }
            .padding(start = MARGIN, end = MARGIN - TICK_INSET).height(54.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(LABEL_WIDTH)) {
            Box(
                Modifier.fillMaxSize().clickable { menu = true }.semantics { contentDescription = "Options for $spoken" },
                contentAlignment = Alignment.CenterStart,
            ) { Text(label, style = type.bodyLarge, color = ink) }
            Menu(
                menu, { menu = false },
                (if (set.warmup) "Make it a working set" else "Make it a warm-up") to
                    { edit { it.withWarmup(set.id, !set.warmup) } },
                "Remove set" to { edit { it.withoutSet(set.id) } },
            )
        }
        Box(
            Modifier.weight(1f).fillMaxHeight()
                .clickable(enabled = previous != null && !set.done, onClickLabel = "Use these numbers") {
                    focus.clearFocus()
                    edit { it.withNumbers(set.id, previous!!.weightLb, previous.reps) }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Column {
                Note(
                    previous?.let {
                        if (it.weightLb > 0) "${WatchProtocol.formatWeight(it.weightLb)} × ${it.reps}" else "${it.reps} reps"
                    } ?: "–",
                )
                previous?.let(::leftText)?.let { Note(it, style = type.labelSmall) }
            }
        }
        NumberCell(
            if (set.weightLb > 0) WatchProtocol.formatWeight(set.weightLb) else "", "$spoken weight",
            KeyboardType.Decimal, WEIGHT_WIDTH, ink, !set.done,
        ) { text ->
            val lb = if (text.isBlank()) 0.0 else text.replace(',', '.').toDoubleOrNull()
            if (lb != null && lb in 0.0..9999.0) edit { it.withNumbers(set.id, weightLb = lb) }
        }
        NumberCell("${set.reps}", "$spoken reps", KeyboardType.Number, REPS_WIDTH, ink, !set.done) { text ->
            text.toIntOrNull()?.takeIf { it in 0..999 }?.let { reps -> edit { it.withNumbers(set.id, reps = reps) } }
        }
        if (onToggle != null) {
            // How many more there could have been. There is no plan for it, so it starts empty.
            if (set.warmup) {
                Spacer(Modifier.width(LEFT_WIDTH))
            } else {
                NumberCell(leftNumber(set).orEmpty(), "$spoken reps left", KeyboardType.Number, LEFT_WIDTH, ink, !set.done) { text ->
                    val left = text.removeSuffix("+").toIntOrNull()
                    if (text.isBlank() || left != null) edit {
                        it.withRepsLeft(set.id, if (text.endsWith("+")) MORE_REPS_LEFT else left?.coerceIn(0, MORE_REPS_LEFT))
                    }
                }
            }
            Tick(set.done, isNext, "$spoken ${if (set.done) "done" else "not done"}") {
                focus.clearFocus()  // saves what was being typed first
                onToggle(set)
            }
        } else {
            Spacer(Modifier.width(TICK_INSET))
        }
    }
}

/** An empty square that fills in, then gets its tick drawn. */
@Composable
fun Tick(done: Boolean, isNext: Boolean, description: String, onClick: () -> Unit) {
    val progress by animateFloatAsState(if (done) 1f else 0f, tween(260), label = "tick")
    val ink = colors.onSurface
    val ground = colors.surface
    val edge = if (isNext) ink else colors.outline
    Box(
        Modifier.size(TICK_WIDTH, 54.dp).clickable(role = Role.Checkbox, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(26.dp)) {
            val line = (if (isNext) 2.dp else 1.dp).toPx()
            drawRect(edge, Offset(line / 2, line / 2), Size(size.width - line, size.height - line), style = Stroke(line))
            drawRect(ink, alpha = (progress * 2).coerceAtMost(1f))
            val drawn = (progress * 2 - 1).coerceAtLeast(0f)
            if (drawn > 0) {
                val (a, b, c) = listOf(Offset(.25f, .52f), Offset(.43f, .69f), Offset(.76f, .33f))
                    .map { Offset(it.x * size.width, it.y * size.height) }
                drawLine(ground, a, lerp(a, b, (drawn * 3).coerceAtMost(1f)), 2.dp.toPx(), StrokeCap.Square)
                if (drawn > 1 / 3f) drawLine(ground, b, lerp(b, c, (drawn * 3 - 1) / 2), 2.dp.toPx(), StrokeCap.Square)
            }
        }
    }
}

/** Selects everything on tap, so typing replaces the number. Saves when you leave it. */
@Composable
private fun NumberCell(
    value: String, description: String, keyboard: KeyboardType, width: Dp, ink: Color, underlined: Boolean,
    onSave: (String) -> Unit,
) {
    val focus = LocalFocusManager.current
    val strong = colors.onSurface
    val faint = colors.outline
    var focused by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf(TextFieldValue(value)) }
    val shown by rememberUpdatedState(value)
    val save by rememberUpdatedState(onSave)
    LaunchedEffect(value, focused) {
        text = if (focused) text.copy(selection = TextRange(0, text.text.length)) else TextFieldValue(value)
    }
    fun commit() { if (text.text != shown) save(text.text) }
    DisposableEffect(Unit) { onDispose { if (focused) commit() } }
    BasicTextField(
        text, { new -> if (new.text.length <= 6 && new.text.all { it.isDigit() || it in ".,+" }) text = new },
        Modifier.width(width)
            .semantics { contentDescription = description }
            .onFocusChanged {
                if (focused && !it.isFocused) commit()
                focused = it.isFocused
            },
        singleLine = true,
        textStyle = type.titleLarge.copy(color = ink, textAlign = TextAlign.Center),
        cursorBrush = SolidColor(colors.onSurface),
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = ImeAction.Next),
        keyboardActions = KeyboardActions(onNext = { if (!focus.moveFocus(FocusDirection.Next)) focus.clearFocus() }),
        decorationBox = { field ->
            Box(
                Modifier.height(54.dp).drawBehind {
                    // A dotted line to write on, until it's done.
                    val y = size.height - 13.dp.toPx()
                    val inset = 10.dp.toPx()
                    val dots = PathEffect.dashPathEffect(floatArrayOf(1.dp.toPx(), 3.dp.toPx()))
                    if (focused) {
                        drawLine(strong, Offset(inset, y), Offset(size.width - inset, y), 2.dp.toPx())
                    } else if (underlined) {
                        drawLine(faint, Offset(inset, y), Offset(size.width - inset, y), 1.dp.toPx(), pathEffect = dots)
                    }
                },
                contentAlignment = Alignment.Center,
            ) {
                if (text.text.isEmpty()) Note("–")
                field()
            }
        },
    )
}
