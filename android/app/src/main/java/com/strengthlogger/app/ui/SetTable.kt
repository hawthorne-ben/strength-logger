package com.strengthlogger.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.border
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.delay
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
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

internal val LABEL_WIDTH = 36.dp
private val WEIGHT_WIDTH = 72.dp
private val REPS_WIDTH = 52.dp
private val LEFT_WIDTH = 48.dp
private val TICK_WIDTH = 48.dp
val TICK_INSET = 11.dp  // lines the square up with the margin, not its touch area

internal val ROW = 54.dp
private const val DO_NEXT = "Do next"

/** One exercise with its sets, under a name that sticks. [onToggle] is null in a template, where nothing can be ticked off. */
fun LazyListScope.exerciseSets(
    state: LazyListState, group: List<SessionSet>, stats: Stats, next: String?, edit: EditSets, timings: Map<String, Timing>,
    onSwap: () -> Unit, onDetails: (() -> Unit)?, onToggle: ((SessionSet) -> Unit)?, onNext: (SessionSet) -> Unit = {}, advice: @Composable () -> Unit = {},
) {
    val id = group.first().groupId
    val name = group.first().exercise
    val climbs = group.first().isClimb
    val yoga = group.first().isYoga

    item(key = "gap-$id") { Spacer(Modifier.height(20.dp)) }
    stickyHeader(key = "head-$id") {
        // A line once the sets are going under it.
        val over by remember(state, id) {
            derivedStateOf {
                val items = state.layoutInfo.visibleItemsInfo
                items.find { it.key == "head-$id" }?.let { head -> head.offset <= 0 && items.none { it.key == "gap-$id" && it.offset + it.size > 0 } } == true
            }
        }
        val line by animateFloatAsState(if (over) 1f else 0f, tween(Motion.QUICK), label = "line")
        Column(Modifier.animateItem().background(colors.surface)) {
            Row(Modifier.padding(start = MARGIN, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    name, Modifier.weight(1f).clickable(enabled = onDetails != null) { onDetails?.invoke() }.padding(vertical = 8.dp),
                    style = type.headlineSmall,
                )
                val todo = group.firstOrNull { !it.done }.takeIf { onToggle != null && group.none { it.id == next } }
                ActionMenu(
                    "Options for $name",
                    *listOfNotNull(todo?.let { DO_NEXT to { onNext(it) } }).toTypedArray(),
                    "Move up" to { edit { it.withExerciseMoved(id, -1) } },
                    "Move down" to { edit { it.withExerciseMoved(id, 1) } },
                    "Swap exercise" to onSwap,
                    (if (group.any { it.done }) (if (climbs) "No more climbs" else if (yoga) "Skip what's left" else "Skip remaining sets") else "Remove exercise") to
                        { edit { it.withoutExercise(id) } },
                )
            }
            if (!climbs && !yoga) Row(Modifier.padding(start = MARGIN, end = MARGIN - TICK_INSET, bottom = 6.dp)) {
                ColumnLabel("Set", Modifier.width(LABEL_WIDTH), TextAlign.Start)
                ColumnLabel("Last time", Modifier.weight(1f), TextAlign.Start)
                ColumnLabel("lb", Modifier.width(WEIGHT_WIDTH))
                ColumnLabel(if (group.first().eachSide) "Per side" else "Reps", Modifier.width(REPS_WIDTH))
                if (onToggle != null) ColumnLabel("Left", Modifier.width(LEFT_WIDTH))
                Spacer(Modifier.width(if (onToggle != null) TICK_WIDTH else TICK_INSET))
            }
            Rule(Modifier.alpha(line))
        }
    }
    items(group, key = { it.id }) { set ->
        Column(Modifier.animateItem()) {
            // The rest is written across the line, and would otherwise go under the heading.
            if (set.id == group.first().id && timings[set.id]?.restSec != null) Spacer(Modifier.height(8.dp))
            RestRule(timings[set.id]?.restSec)
            if (climbs) ClimbRow(set, group, set.id == next, { set.guessEffort((group + stats.days(set.exercise).flatMap { it.sets }).limit(set.exercise)) }, edit, onToggle)
            else if (yoga) YogaRow(set, set.id == next, edit, onToggle)
            else SetRow(set, group, stats, set.id == next, edit, onToggle, onNext)
        }
    }
    item(key = "add-$id") {
        Column(Modifier.animateItem().background(colors.surface)) {  // covers a new set until it has made room for it
            Rule(Modifier.padding(horizontal = MARGIN))
            advice()
            if (!yoga) Row(Modifier.padding(end = MARGIN), verticalAlignment = Alignment.CenterVertically) {
                Note(if (climbs) "Add climb" else "Add set", Modifier.clickable(role = Role.Button) { edit { it.withSetAdded(id) } }.weight(1f).padding(horizontal = MARGIN, vertical = 14.dp))
                if (onToggle != null) remember(stats, group) { stats.target(group) }?.let { TargetText(it) }
            }
        }
    }
}

/** Marks the next set with a bar at the edge of the list, which slides along when that changes. */
@Composable
fun Modifier.nextMarker(state: LazyListState, next: String?): Modifier {
    val ink = colors.onSurface
    val seen = remember { arrayOfNulls<String>(1) }
    // How far the bar still is from its set.
    val off = remember(next) {
        val items = Snapshot.withoutReadObservation { state.layoutInfo.visibleItemsInfo }
        val from = items.find { it.key == seen[0] }
        val to = items.find { it.key == next }
        seen[0] = next
        Animatable(if (from != null && to != null) (from.offset + from.size - to.offset - to.size).toFloat() else 0f)
    }
    LaunchedEffect(off) { off.animateTo(0f, tween(Motion.MOVE, easing = Motion.ease)) }
    return drawBehind {
        val set = state.layoutInfo.visibleItemsInfo.find { it.key == next } ?: return@drawBehind
        // A climb has its answers below the line it is on, and a set at most a gap above it.
        val line = if (set.size > ROW.toPx() * 1.5f) set.offset + 1.dp.toPx() else set.offset + set.size - ROW.toPx()
        drawRect(ink, Offset(0f, line + off.value), Size(4.dp.toPx(), ROW.toPx()))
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

/** What it would take to set a record today, filled in from left to right once you have. */
@Composable
private fun TargetText(target: RecordTarget) {
    val set = if (target.weightLb > 0) "${WatchProtocol.formatWeight(target.weightLb)} × ${target.reps}" else countText(target.reps, "rep")
    val fill = remember { Animatable(if (target.reached) 1f else 0f) }
    LaunchedEffect(target.reached) { if (target.reached) fill.animateTo(1f, tween(300, easing = Motion.ease)) else fill.snapTo(0f) }
    if (target.reached) Box(Modifier.drawWithContent { clipRect(right = size.width * fill.value) { this@drawWithContent.drawContent() } }) { Tag("New best: $set") }
    else Note("$set beats your best")
}

@Composable
private fun ColumnLabel(text: String, modifier: Modifier, align: TextAlign = TextAlign.Center) =
    Text(text, modifier, textAlign = align, style = type.labelSmall, color = colors.onSurfaceVariant)

@Composable
private fun SetRow(
    set: SessionSet, group: List<SessionSet>, stats: Stats, isNext: Boolean,
    edit: EditSets, onToggle: ((SessionSet) -> Unit)?, onNext: (SessionSet) -> Unit,
) {
    val focus = LocalFocusManager.current
    val previous = stats.previous(set, group)
    val label = group.setLabel(set)
    val spoken = "${set.exercise} set $label"
    var menu by remember { mutableStateOf(false) }
    // Planned sets are in pencil. The next one, and the ones you've done, are in ink.
    val ink by animateColorAsState(
        if (set.done || isNext || onToggle == null) colors.onSurface else colors.onSurfaceVariant, label = "ink",
    )
    Row(
        Modifier.fillMaxWidth().padding(start = MARGIN, end = MARGIN - TICK_INSET).height(ROW),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(LABEL_WIDTH)) {
            Box(
                Modifier.fillMaxSize().clickable { menu = true }.semantics { contentDescription = "Options for $spoken" },
                contentAlignment = Alignment.CenterStart,
            ) { Text(label, style = type.bodyLarge, color = ink) }
            Menu(
                menu, { menu = false },
                *listOfNotNull((DO_NEXT to { onNext(set) }).takeIf { onToggle != null && !set.done && !isNext }).toTypedArray(),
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
            stepped = { text, planned, up -> WatchProtocol.formatWeight(weightStepped(text.toLb() ?: 0.0, up, planned.toLb() ?: 0.0)) },
        ) { text ->
            val lb = if (text.isBlank()) 0.0 else text.toLb()
            if (lb != null && lb in 0.0..9999.0) edit { it.withNumbers(set.id, weightLb = lb) }
        }
        NumberCell("${set.reps}", "$spoken reps", KeyboardType.Number, REPS_WIDTH, ink, !set.done, stepped = byOne) { text ->
            text.toIntOrNull()?.takeIf { it in 0..999 }?.let { reps -> edit { it.withNumbers(set.id, reps = reps) } }
        }
        if (onToggle != null) {
            // How many more there could have been. There is no plan for it, so it starts empty.
            LeftCell(set, "$spoken reps left", ink, { stats.guessLeft(set, group) }) { left -> edit { it.withRepsLeft(set.id, left) } }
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

private fun String.toLb() = replace(',', '.').toDoubleOrNull()

/** For whole numbers: one at a time. */
private val byOne = { text: String, _: String, up: Boolean -> "${((text.toIntOrNull() ?: 0) + if (up) 1 else -1).coerceIn(0, 999)}" }

/**
 * How many reps were left: opens a list over the sets around it, which is the answer in one tap. The same one again
 * takes it back. Without an answer yet, the likely one is the one under your finger.
 */
@Composable
private fun LeftCell(set: SessionSet, description: String, ink: Color, guess: () -> Int?, onPick: (Int?) -> Unit) {
    val focus = LocalFocusManager.current
    var open by remember { mutableStateOf(false) }
    val now = leftNumber(set)
    val faint = colors.outline
    Box(
        Modifier.size(LEFT_WIDTH, ROW).clickable(role = Role.DropdownList) { focus.clearFocus(); open = true }
            .semantics { contentDescription = description }.drawBehind { if (!set.done) dotted(faint) },
        contentAlignment = Alignment.Center,
    ) {
        if (now == null) Note("–") else Text(now, style = type.titleLarge, color = ink)
        if (open) Popup(remember(set) { Over((set.repsLeft ?: guess() ?: 2).coerceAtMost(MORE_REPS_LEFT)) }, { open = false }, PopupProperties(focusable = true)) {
            Column(Modifier.raised().width(LEFT_WIDTH + 8.dp)) {
                (0..MORE_REPS_LEFT).forEach { left ->
                    val text = if (left == MORE_REPS_LEFT) "$MAX_REPS_LEFT+" else "$left"
                    val chosen = text == now
                    Box(
                        Modifier.fillMaxWidth().height(ROW).background(if (chosen) colors.onSurface.copy(alpha = 0.14f) else Color.Transparent)
                            .selectable(chosen, role = Role.RadioButton) { open = false; onPick(left.takeIf { !chosen }) }
                            .semantics { contentDescription = "$text left" },
                        contentAlignment = Alignment.Center,
                    ) { Text(text, style = type.titleLarge, color = colors.onSurface) }
                }
            }
        }
    }
}

/** A list with rows as high as the sets, with its row [at] right over what it is for. */
private class Over(private val at: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize) = IntOffset(
        anchorBounds.center.x - popupContentSize.width / 2,
        (anchorBounds.top - at * anchorBounds.height).coerceIn(0, maxOf(0, windowSize.height - popupContentSize.height)),
    )
}

private class Beside(private val above: Boolean) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize) =
        IntOffset(anchorBounds.center.x - popupContentSize.width / 2, if (above) anchorBounds.top - popupContentSize.height else anchorBounds.bottom)
}

/** Something small that lies over the page for a moment. */
@Composable
private fun Modifier.raised() = clip(BoxShape).background(colors.surface).border(1.dp, colors.onSurface, BoxShape)

/** More above the number and less below it, over the sets next to it. Holding one goes on, as on the watch. */
@Composable
private fun Steppers(description: String, onStep: (up: Boolean) -> Unit) {
    val step by rememberUpdatedState(onStep)
    for (up in listOf(true, false)) Popup(remember { Beside(up) }, properties = PopupProperties(focusable = false, dismissOnClickOutside = false)) {
        val touch = remember { MutableInteractionSource() }
        val held by touch.collectIsPressedAsState()
        var repeated by remember { mutableStateOf(false) }
        LaunchedEffect(held) {
            if (!held) return@LaunchedEffect
            repeated = false
            delay(400)
            repeated = true
            while (true) { step(up); delay(120) }
        }
        Box(
            // Easier to hit than it looks, and it hides the number it lies over.
            Modifier.size(64.dp, 48.dp).clickable(touch, null, role = Role.Button) { if (!repeated) step(up) }
                .semantics { contentDescription = "$description, ${if (up) "more" else "less"}" }.padding(vertical = 2.dp).background(colors.surface),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.raised().size(44.dp, 34.dp).indication(touch, LocalIndication.current), contentAlignment = Alignment.Center) {
                Text(if (up) "+" else "−", style = type.titleMedium)
            }
        }
    }
}

/** A dotted line to write on, until it's done. */
private fun DrawScope.dotted(ink: Color) {
    val y = size.height - 13.dp.toPx()
    val inset = 10.dp.toPx()
    drawLine(ink, Offset(inset, y), Offset(size.width - inset, y), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(1.dp.toPx(), 3.dp.toPx())))
}

/**
 * Selects everything on tap, so typing replaces the number. Saves when you leave it. With [stepped] there is also
 * a plus and a minus meanwhile, which save at once. It gets what is there, what was there at first, and whether to go up.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NumberCell(
    value: String, description: String, keyboard: KeyboardType, width: Dp, ink: Color, underlined: Boolean,
    stepped: ((String, String, Boolean) -> String)? = null, onSave: (String) -> Unit,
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
    val planned = remember(focused) { value }
    val asking = remember { FocusRequester() }
    val keys = LocalSoftwareKeyboardController.current
    DisposableEffect(Unit) { onDispose { if (focused) commit() } }
    if (focused) {
        // Putting the keyboard away is being done too.
        val typing = WindowInsets.isImeVisible
        var typed by remember { mutableStateOf(false) }
        LaunchedEffect(typing) { if (typing) typed = true else if (typed) focus.clearFocus() }
    }
    Box {
        BasicTextField(
            text, { new -> if (new.text.length <= 6 && new.text.all { it.isDigit() || it in ".,+" }) text = new },
            Modifier.width(width).focusRequester(asking)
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
                        if (focused) {
                            val y = size.height - 13.dp.toPx()
                            drawLine(strong, Offset(10.dp.toPx(), y), Offset(size.width - 10.dp.toPx(), y), 2.dp.toPx())
                        } else if (underlined) dotted(faint)
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    if (text.text.isEmpty()) Note("–")
                    field()
                    if (focused && stepped != null) Steppers(description) { up ->
                        val next = stepped(text.text, planned, up)
                        text = TextFieldValue(next, TextRange(0, next.length))
                        save(next)
                    }
                }
            },
        )
        // Takes the taps, as Android would put the handles of the selection over the minus.
        Box(Modifier.matchParentSize().focusProperties { canFocus = false }.clickable(remember { MutableInteractionSource() }, null) {
            asking.requestFocus()
            keys?.show()
            text = text.copy(selection = TextRange(0, text.text.length))
        }.clearAndSetSemantics {})
    }
}
