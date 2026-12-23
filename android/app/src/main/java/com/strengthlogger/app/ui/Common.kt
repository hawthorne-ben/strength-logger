package com.strengthlogger.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.strengthlogger.app.data.MAX_REPS_LEFT
import com.strengthlogger.app.data.MORE_REPS_LEFT
import com.strengthlogger.app.data.SessionSet
import com.strengthlogger.app.data.effortText
import com.strengthlogger.app.data.isClimb
import com.strengthlogger.app.data.isYoga
import com.strengthlogger.app.data.minutesLabel
import com.strengthlogger.app.watch.WatchProtocol
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

@Composable
fun Rule(modifier: Modifier = Modifier, color: Color = colors.outlineVariant) =
    HorizontalDivider(modifier, 1.dp, color)

@Composable
fun Note(text: String, modifier: Modifier = Modifier, style: TextStyle = type.bodyMedium) =
    Text(text, modifier, style = style, color = colors.onSurfaceVariant)

/** Line drawings on a 24-unit grid, as pairs of points. */
enum class Glyph(vararg val lines: Float) {
    Back(20f, 12f, 4f, 12f, 4f, 12f, 11f, 5f, 4f, 12f, 11f, 19f),
    Earlier(15f, 6f, 9f, 12f, 9f, 12f, 15f, 18f),
    Later(9f, 6f, 15f, 12f, 15f, 12f, 9f, 18f),
    Down(5f, 9f, 12f, 16f, 12f, 16f, 19f, 9f),
    Clear(6f, 6f, 18f, 18f, 18f, 6f, 6f, 18f),
    Check(4f, 13f, 9f, 18f, 9f, 18f, 20f, 6f),
    More(5f, 12f, 5f, 12f, 12f, 12f, 12f, 12f, 19f, 12f, 19f, 12f),
}

@Composable
fun GlyphMark(glyph: Glyph, modifier: Modifier = Modifier) {
    val ink = if (glyph == Glyph.More) colors.onSurfaceVariant else colors.onSurface
    Canvas(modifier.size(22.dp)) {
        val u = size.width / 24
        val width = if (glyph == Glyph.More) 2.5.dp.toPx() else 1.5.dp.toPx()
        for (i in glyph.lines.indices step 4) {
            val (x1, y1, x2, y2) = glyph.lines.slice(i until i + 4).map { it * u }
            drawLine(ink, Offset(x1, y1), Offset(x2, y2), width, StrokeCap.Round)
        }
    }
}

@Composable
fun GlyphButton(glyph: Glyph, description: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.size(48.dp).clip(BoxShape).clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { GlyphMark(glyph) }
}

/** [solid] is for the one main thing to do on a screen. */
@Composable
fun BoxButton(
    text: String, modifier: Modifier = Modifier, solid: Boolean = false, enabled: Boolean = true, height: Dp = 40.dp, shape: Shape = BoxShape,
    onClick: () -> Unit,
) {
    Box(
        modifier.alpha(if (enabled) 1f else 0.35f).height(height).clip(shape)
            .then(if (solid) Modifier.background(colors.primary) else Modifier.border(1.dp, colors.outline, shape))
            .clickable(enabled, role = Role.Button, onClick = onClick).padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = type.labelLarge, maxLines = 1, color = if (solid) colors.onPrimary else colors.onSurface)
    }
}

/** A line of its own for something to do: text at the end of another line doesn't look like it does anything. */
@Composable
fun RuledAction(text: String, above: Boolean = true, onClick: () -> Unit) {
    if (above) Rule(Modifier.padding(horizontal = MARGIN))
    ActionRow(text, onClick)
    Rule(Modifier.padding(horizontal = MARGIN))
}

/** A full-width line of text that does something. */
@Composable
fun ActionRow(text: String, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = MARGIN, vertical = 16.dp)) {
        Text(text, style = type.labelLarge)
    }
}

@Composable
fun SectionLabel(text: String) =
    Note(text, Modifier.padding(start = MARGIN, end = MARGIN, top = 28.dp, bottom = 8.dp))

@Composable
fun Menu(open: Boolean, onDismiss: () -> Unit, vararg actions: Pair<String, () -> Unit>, bold: String? = null) {
    DropdownMenu(
        open, onDismiss, Modifier.heightIn(max = 360.dp), shape = BoxShape, containerColor = colors.surfaceContainer,
        tonalElevation = 0.dp, shadowElevation = 0.dp, border = androidx.compose.foundation.BorderStroke(1.dp, colors.outline),
    ) {
        actions.forEach { (label, action) ->
            DropdownMenuItem(text = { Text(label, style = type.bodyLarge, fontWeight = if (label == bold) FontWeight.Bold else null) }, onClick = { onDismiss(); action() })
        }
    }
}

@Composable
fun ActionMenu(description: String, vararg actions: Pair<String, () -> Unit>, bold: String? = null) {
    var open by remember { mutableStateOf(false) }
    Box {
        GlyphButton(Glyph.More, description) { open = true }
        Menu(open, { open = false }, *actions, bold = bold)
    }
}

@Composable
fun Confirm(title: String, text: String, action: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    Dialog(onDismiss) {
        Column(
            Modifier.fillMaxWidth().clip(BoxShape).background(colors.surfaceContainer)
                .border(1.dp, colors.outline, BoxShape).padding(24.dp),
        ) {
            Text(title, style = type.headlineMedium)
            Note(text, Modifier.padding(top = 8.dp, bottom = 24.dp), type.bodyLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BoxButton("Cancel", Modifier.weight(1f), height = 48.dp, onClick = onDismiss)
                BoxButton(action, Modifier.weight(1f), solid = true, height = 48.dp) { onDismiss(); onConfirm() }
            }
        }
    }
}

/** Text typed straight onto a rule. */
@Composable
fun LineField(
    value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier,
    style: TextStyle = type.bodyLarge, capitals: KeyboardCapitalization = KeyboardCapitalization.Sentences,
    keyboard: KeyboardType = KeyboardType.Text, moving: MovingTitle? = null,
) {
    BasicTextField(
        value, onChange, modifier.semantics { contentDescription = placeholder }, singleLine = true,
        textStyle = style.copy(color = if (moving?.moving == true) Color.Transparent else colors.onSurface), cursorBrush = SolidColor(colors.onSurface),
        keyboardOptions = KeyboardOptions(capitalization = capitals, keyboardType = keyboard),
        onTextLayout = { moving?.onLarge(it) },
        decorationBox = { field ->
            Column {
                Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        if (value.isEmpty()) Note(placeholder, style = style)
                        Box(if (moving == null) Modifier else Modifier.onGloballyPositioned(moving::placeLarge)) { field() }
                    }
                    if (value.isNotEmpty()) GlyphButton(Glyph.Clear, "Clear") { onChange("") }
                }
                Rule(color = colors.onSurface)
            }
        },
    )
}

/** Figures side by side, such as time, sets and volume. */
@Composable
fun Figures(vararg figures: Pair<String, String>) {
    Row(Modifier.fillMaxWidth().padding(horizontal = MARGIN), horizontalArrangement = Arrangement.spacedBy(if (figures.size > 3) 20.dp else 28.dp)) {
        figures.forEach { (label, value) ->
            Column {
                Text(value, style = type.headlineMedium, maxLines = 1)
                Note(label, style = type.bodySmall)
            }
        }
    }
}

@Composable
fun Tag(text: String) = Text(
    text, Modifier.background(colors.primary, BoxShape).padding(horizontal = 6.dp, vertical = 2.dp),
    style = type.labelSmall, color = colors.onPrimary, maxLines = 1,
)

/** A name, with a [note] right after it if there is one, and one figure at the end of the line. */
@Composable
fun LineItem(name: String, modifier: Modifier = Modifier, note: String? = null, end: @Composable RowScope.() -> Unit) {
    Column(modifier) {
        Row(
            Modifier.padding(horizontal = MARGIN).heightIn(min = 54.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(name, Modifier.weight(1f, fill = false).alignByBaseline(), style = type.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                note?.let { Note(it, Modifier.alignByBaseline()) }
            }
            end()
        }
        Rule(Modifier.padding(horizontal = MARGIN))
    }
}

/** Epoch seconds, updated on the second while on screen. */
@Composable
fun rememberNow(): Long {
    val now by produceState(System.currentTimeMillis() / 1000) {
        while (true) {
            delay(1000 - System.currentTimeMillis() % 1000)
            value = System.currentTimeMillis() / 1000
        }
    }
    return now
}

fun clock(seconds: Long): String {
    val s = maxOf(0, seconds)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** Weight first, like the columns you log it in. */
fun setText(set: SessionSet) = set.grade ?: if (set.isYoga) set.minutesLabel else
    ((if (set.weightLb > 0) "${WatchProtocol.formatWeight(set.weightLb)} lb × ${set.reps}" else countText(set.reps, "rep")) + if (set.eachSide) "/side" else "")

/** "2", "3+", or null if it wasn't answered. */
fun leftNumber(set: SessionSet): String? = set.repsLeft?.let { if (it >= MORE_REPS_LEFT) "$MAX_REPS_LEFT+" else "$it" }

/** How many reps were left, or how the climb or yoga went. */
fun leftText(set: SessionSet): String? = if (set.isYoga) set.effort?.name?.lowercase() else if (set.isClimb) set.effortText() else leftNumber(set)?.let { "$it left" }

fun countText(count: Int, noun: String) = if (count == 1) "1 $noun" else "$count ${noun}s"

private val timeFormat = DateTimeFormatter.ofPattern("h:mm a")

fun timeText(epochSec: Long): String = Instant.ofEpochSecond(epochSec).atZone(ZoneId.systemDefault()).format(timeFormat)

private val dayFormat = DateTimeFormatter.ofPattern("EEE, MMM d")
private val yearFormat = DateTimeFormatter.ofPattern("MMM d, yyyy")

fun dayText(epochSec: Long, today: LocalDate = LocalDate.now()): String {
    val day = Instant.ofEpochSecond(epochSec).atZone(ZoneId.systemDefault()).toLocalDate()
    return when {
        ChronoUnit.DAYS.between(day, today) == 0L -> "Today"
        ChronoUnit.DAYS.between(day, today) == 1L -> "Yesterday"
        day.year == today.year -> day.format(dayFormat)
        else -> day.format(yearFormat)
    }
}
