package com.strengthlogger.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.strengthlogger.app.data.LoadDay
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

/** A tap picks, and so does dragging sideways. Scrolling past must not, so nothing happens until it's clear which it is. */
private suspend fun PointerInputScope.pickByTouch(pick: (Float) -> Unit) = awaitEachGesture {
    val down = awaitFirstDown()
    val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
    if (drag != null) {
        pick(drag.position.x)
        horizontalDrag(drag.id) { pick(it.position.x); it.consume() }
    } else if (currentEvent.changes.any { it.id == down.id && it.changedToUp() }) pick(down.position.x)
}

data class ProgressPoint(val at: Long, val value: Double, val detail: String)

/** One line over time. Tap or drag sideways to read a workout; the caption shows the latest otherwise. Without a [unit], the values themselves mean nothing and only the sets are named, unless [axis] says what they stand for. */
@Composable
fun ProgressChart(points: List<ProgressPoint>, unit: String?, axis: ((Double) -> String)? = unit?.let { { v -> "${v.toInt()}" } }) {
    var picked by remember(points) { mutableStateOf<Int?>(null) }
    val measurer = rememberTextMeasurer()
    val line = colors.primary
    val grid = colors.outlineVariant
    val ink = colors.onSurfaceVariant
    val surface = colors.surface
    val label = type.labelSmall.copy(color = ink)

    val step = niceStep(points.maxOf { it.value } - points.minOf { it.value })
    val low = floor(points.minOf { it.value } / step) * step
    val high = maxOf(ceil(points.maxOf { it.value } / step) * step, low + step)
    val first = points.first().at
    val span = maxOf(1L, points.last().at - first)
    val margin = if (axis == null) 4.dp else 40.dp
    val shown = points[picked ?: points.lastIndex]

    Column(Modifier.padding(horizontal = MARGIN)) {
        Text(
            "${dayText(shown.at)}: " + when (unit) {
                null -> shown.detail
                "lb" -> "${shown.value.toInt()} lb  (${shown.detail})"
                else -> "${shown.value.toInt()} $unit"
            },
            style = type.bodyMedium,
        )
        Canvas(
            Modifier.fillMaxWidth().height(190.dp).padding(top = 8.dp)
                .semantics { contentDescription =
                        if (unit == null) "Progress from ${points.first().detail} to ${points.last().detail}"
                        else "Progress from ${points.first().value.toInt()} to ${points.last().value.toInt()} $unit" }
                .pointerInput(points) {
                    val left = margin.toPx()
                    val right = 8.dp.toPx()
                    fun pick(x: Float) {
                        val at = first + (x - left) / (size.width - left - right) * span
                        picked = points.indices.minByOrNull { abs(points[it].at - at) }
                    }
                    pickByTouch(::pick)
                },
        ) {
            val left = margin.toPx()
            val right = size.width - 8.dp.toPx()
            val top = 8.dp.toPx()
            val bottom = size.height - 24.dp.toPx()
            fun x(p: ProgressPoint) = left + (p.at - first).toFloat() / span * (right - left)
            fun y(v: Double) = bottom - ((v - low) / (high - low)).toFloat() * (bottom - top)

            var v = low
            while (v <= high + step / 2) {
                drawLine(grid, Offset(left, y(v)), Offset(right, y(v)), 1.dp.toPx())
                if (axis != null) {
                    val text = measurer.measure(axis(v), label)
                    drawText(text, topLeft = Offset(left - text.size.width - 8.dp.toPx(), y(v) - text.size.height / 2))
                }
                v += step
            }
            val start = measurer.measure(dayText(first), label)
            drawText(start, topLeft = Offset(left, size.height - start.size.height))
            val end = measurer.measure(dayText(points.last().at), label)
            if (start.size.width + end.size.width + 16.dp.toPx() < right - left) {
                drawText(end, topLeft = Offset(right - end.size.width, size.height - end.size.height))
            }

            picked?.let { drawLine(ink, Offset(x(points[it]), top), Offset(x(points[it]), bottom), 1.dp.toPx()) }
            val path = Path()
            points.forEachIndexed { i, p -> if (i == 0) path.moveTo(x(p), y(p.value)) else path.lineTo(x(p), y(p.value)) }
            drawPath(path, line, style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            // With many workouts the dots would merge, so mark only the one being read.
            points.forEachIndexed { i, p ->
                if (points.size <= 20 || i == (picked ?: points.lastIndex)) {
                    drawCircle(surface, 5.dp.toPx(), Offset(x(p), y(p.value)))
                    drawCircle(line, 3.dp.toPx(), Offset(x(p), y(p.value)))
                }
            }
        }
    }
}

/** Bars from zero, evenly spaced. Tap or drag sideways to pick one. */
@Composable
fun BarChart(
    values: List<Double>, picked: Int, onPick: (Int) -> Unit, axis: (Double) -> String,
    start: String, end: String, description: String,
) {
    val measurer = rememberTextMeasurer()
    val strong = colors.primary
    val faint = colors.outline.copy(alpha = 0.7f)
    val grid = colors.outlineVariant
    val label = type.labelSmall.copy(color = colors.onSurfaceVariant)
    val pick by rememberUpdatedState(onPick)
    val step = niceStep(values.max())
    val high = maxOf(ceil(values.max() / step) * step, step)
    // As parts of the height, so that they also move when the scale changes.
    val heights = values.mapIndexed { i, value -> key(i) { animateFloatAsState((value / high).toFloat(), tween(Motion.MOVE, easing = Motion.ease), label = "bar") } }
    // Just wide enough for the labels.
    val labels = generateSequence(0.0) { it + step }.takeWhile { it <= high + step / 2 }.toList()
    val margin = with(LocalDensity.current) { labels.maxOf { measurer.measure(axis(it), label).size.width } + 8.dp.toPx() }

    Canvas(
        Modifier.padding(horizontal = MARGIN).fillMaxWidth().height(160.dp).padding(top = 8.dp)
            .semantics { contentDescription = "$description: " + values.joinToString(", ", transform = axis) }
            .pointerInput(values.size, margin) {
                val left = margin
                fun at(x: Float) = pick(((x - left) / (size.width - left) * values.size).toInt().coerceIn(values.indices))
                pickByTouch(::at)
            },
    ) {
        val left = margin
        val top = 8.dp.toPx()
        val bottom = size.height - 24.dp.toPx()
        fun y(v: Double) = bottom - (v / high).toFloat() * (bottom - top)

        labels.forEach { v ->
            drawLine(grid, Offset(left, y(v)), Offset(size.width, y(v)), 1.dp.toPx())
            val text = measurer.measure(axis(v), label)
            drawText(text, topLeft = Offset(left - text.size.width - 8.dp.toPx(), y(v) - text.size.height / 2))
        }
        val slot = (size.width - left) / values.size
        val bar = minOf(slot * 0.6f, 16.dp.toPx())
        values.forEachIndexed { i, value ->
            val x = left + slot * (i + 0.5f) - bar / 2
            val height = heights[i].value * (bottom - top)
            if (value > 0 || height > 0) drawRect(if (i == picked) strong else faint, Offset(x, bottom - height), Size(bar, height))
        }
        // A week without a workout has no bar, so this marks what is being read.
        val x = left + slot * picked
        drawLine(strong, Offset(x, bottom), Offset(x + slot, bottom), 2.dp.toPx())
        val from = measurer.measure(start, label)
        drawText(from, topLeft = Offset(left, size.height - from.size.height))
        val to = measurer.measure(end, label)
        drawText(to, topLeft = Offset(size.width - to.size.width, size.height - to.size.height))
    }
}

/**
 * Each day's load in faint bars and the average of seven days as a line over them. Tap or drag sideways to read a
 * day; the caption shows the latest otherwise. [lifting] is the first workout, as what came before lacks those.
 */
@Composable
fun LoadChart(days: List<LoadDay>, lifting: LocalDate?) {
    var picked by remember(days) { mutableStateOf<Int?>(null) }
    val measurer = rememberTextMeasurer()
    val line = colors.primary
    val grid = colors.outlineVariant
    val ink = colors.onSurfaceVariant
    val bars = colors.outline.copy(alpha = 0.45f)
    val surface = colors.surface
    val label = type.labelSmall.copy(color = ink)
    val most = days.maxOf { it.amount }
    val step = niceStep(most)
    val high = maxOf(ceil(most / step) * step, step)
    val labels = generateSequence(0.0) { it + step }.takeWhile { it <= high + step / 2 }.toList()
    val margin = with(LocalDensity.current) { labels.maxOf { measurer.measure("${it.toInt()}", label).size.width } + 8.dp.toPx() }
    val shown = days[picked ?: days.lastIndex]
    val average = shown.average?.let { "${it.roundToInt()} a day" }

    Column(Modifier.padding(horizontal = MARGIN)) {
        Text(
            if (picked == null) average ?: "" else listOfNotNull("${shown.date.format(chartDay)}: ${shown.amount.roundToInt()}", average?.let { "average $it" }).joinToString("  ·  "),
            style = type.bodyMedium,
        )
        Canvas(
            Modifier.fillMaxWidth().height(190.dp).padding(top = 8.dp)
                .semantics { contentDescription = "7-day average strain, from ${days.firstNotNullOf { it.average }.roundToInt()} to ${days.last().average?.roundToInt()} a day" }
                .pointerInput(days, margin) {
                    fun pick(x: Float) { picked = ((x - margin) / (size.width - margin) * days.size).toInt().coerceIn(days.indices) }
                    pickByTouch(::pick)
                },
        ) {
            val top = 8.dp.toPx()
            val bottom = size.height - 24.dp.toPx()
            val slot = (size.width - margin) / days.size
            fun x(i: Int) = margin + slot * (i + 0.5f)
            fun y(v: Double) = bottom - (v / high).toFloat() * (bottom - top)
            labels.forEach { v ->
                drawLine(grid, Offset(margin, y(v)), Offset(size.width, y(v)), 1.dp.toPx())
                val text = measurer.measure("${v.toInt()}", label)
                drawText(text, topLeft = Offset(margin - text.size.width - 8.dp.toPx(), y(v) - text.size.height / 2))
            }
            val bar = minOf(slot * 0.7f, 16.dp.toPx())
            days.forEachIndexed { i, day -> if (day.amount > 0) drawRect(if (i == picked) ink else bars, Offset(x(i) - bar / 2, y(day.amount)), Size(bar, bottom - y(day.amount))) }

            val start = measurer.measure(days.first().date.format(chartDay), label)
            drawText(start, topLeft = Offset(margin, size.height - start.size.height))
            val end = measurer.measure(days.last().date.format(chartDay), label)
            drawText(end, topLeft = Offset(size.width - end.size.width, size.height - end.size.height))
            val since = days.indexOfFirst { it.date == lifting }
            if (since > 0) {
                val at = margin + slot * since
                drawLine(ink, Offset(at, top), Offset(at, bottom), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())))
                val text = measurer.measure("First workout", label)
                val left = if (at + 4.dp.toPx() + text.size.width < size.width) at + 4.dp.toPx() else at - 4.dp.toPx() - text.size.width
                drawRect(surface, Offset(left, top), Size(text.size.width.toFloat(), text.size.height.toFloat()))
                drawText(text, topLeft = Offset(left, top))
            }
            val path = Path()
            val known = days.indices.filter { days[it].average != null }
            known.forEachIndexed { n, i -> if (n == 0) path.moveTo(x(i), y(days[i].average!!)) else path.lineTo(x(i), y(days[i].average!!)) }
            drawPath(path, line, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            (picked ?: days.lastIndex).takeIf { days[it].average != null }?.let {
                drawCircle(surface, 5.dp.toPx(), Offset(x(it), y(days[it].average!!)))
                drawCircle(line, 3.dp.toPx(), Offset(x(it), y(days[it].average!!)))
            }
        }
    }
}

/**
 * One value a night, in minutes, or minutes after 6 PM if it is a [clock]. With [average], the nights are faint dots and
 * the line is the average of 7 days. [enough] is shaded. Tap or drag sideways to read a night; it shows the latest otherwise.
 */
@Composable
fun SleepChart(name: String, days: List<Pair<LocalDate, Int?>>, say: (Int) -> String, average: Boolean, clock: Boolean, enough: IntRange?) {
    var picked by remember(days) { mutableStateOf<Int?>(null) }
    val measurer = rememberTextMeasurer()
    val line = colors.primary
    val grid = colors.outlineVariant
    val ink = colors.onSurfaceVariant
    val faint = colors.outline
    val shade = colors.outlineVariant.copy(alpha = 0.5f)
    val surface = colors.surface
    val label = type.labelSmall.copy(color = ink)
    val known = days.indices.filter { days[it].second != null }
    val values = known.map { days[it].second!! }
    val step = listOf(30, 60, 120, 240, 480).let { all -> all.firstOrNull { it * 4 >= values.max() - values.min() } ?: all.last() }
    val low = values.min().floorDiv(step) * step
    val high = maxOf(-(-values.max()).floorDiv(step) * step, low + step)
    val labels = (low..high step step).toList()
    fun axis(v: Int) = if (clock) say(v).replace(":00", "") else if (v == 0) "0h" else say(v)
    val margin = with(LocalDensity.current) { labels.maxOf { measurer.measure(axis(it), label).size.width } + 8.dp.toPx() }
    val course = if (!average) known.map { it to days[it].second!!.toDouble() } else known.mapNotNull { i ->
        (maxOf(0, i - 6)..i).mapNotNull { days[it].second }.takeIf { it.size >= 3 }?.let { i to it.average() }
    }
    val at = picked ?: known.last()

    Column(Modifier.padding(horizontal = MARGIN)) {
        Text(
            listOfNotNull("${days[at].first.format(chartDay)}: ${days[at].second!!.let(say)}", course.find { it.first == at }?.takeIf { average }?.let { "7-day average ${say(it.second.roundToInt())}" }).joinToString("  ·  "),
            style = type.bodyMedium,
        )
        Canvas(
            Modifier.fillMaxWidth().height(160.dp).padding(top = 8.dp)
                .semantics { contentDescription = "$name, from ${say(values.first())} to ${say(values.last())}" }
                .pointerInput(days, margin) {
                    pickByTouch { x -> picked = known.minByOrNull { abs(it - ((x - margin) / (size.width - margin) * days.size - 0.5f)) } }
                },
        ) {
            val top = 8.dp.toPx()
            val bottom = size.height - 24.dp.toPx()
            val slot = (size.width - margin) / days.size
            fun x(i: Int) = margin + slot * (i + 0.5f)
            fun y(v: Double) = bottom - ((v - low) / (high - low)).toFloat() * (bottom - top)
            if (enough != null) {
                val (from, to) = y(minOf(enough.last, high).toDouble()) to y(maxOf(enough.first, low).toDouble())
                if (to > from) drawRect(shade, Offset(margin, from), Size(size.width - margin, to - from))
            }
            labels.forEach { v ->
                drawLine(grid, Offset(margin, y(v.toDouble())), Offset(size.width, y(v.toDouble())), 1.dp.toPx())
                val text = measurer.measure(axis(v), label)
                drawText(text, topLeft = Offset(margin - text.size.width - 8.dp.toPx(), y(v.toDouble()) - text.size.height / 2))
            }
            val start = measurer.measure(days.first().first.format(chartDay), label)
            drawText(start, topLeft = Offset(margin, size.height - start.size.height))
            val end = measurer.measure(days.last().first.format(chartDay), label)
            drawText(end, topLeft = Offset(size.width - end.size.width, size.height - end.size.height))
            if (average) known.forEach { drawCircle(faint, 2.5.dp.toPx(), Offset(x(it), y(days[it].second!!.toDouble()))) }
            val path = Path()
            course.forEachIndexed { n, (i, v) -> if (n == 0) path.moveTo(x(i), y(v)) else path.lineTo(x(i), y(v)) }
            drawPath(path, line, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            val dot = Offset(x(at), y(days[at].second!!.toDouble()))
            drawCircle(surface, 5.dp.toPx(), dot)
            drawCircle(line, 3.dp.toPx(), dot)
        }
    }
}

private val chartDay = DateTimeFormatter.ofPattern("MMM d")

/** A round step (1, 2 or 5 times a power of ten) that gives two to five grid lines. */
private fun niceStep(range: Double): Double {
    val rough = maxOf(range / 3, 1.0)
    val power = 10.0.pow(floor(log10(rough)))
    return listOf(1.0, 2.0, 5.0, 10.0).first { it * power >= rough } * power
}
