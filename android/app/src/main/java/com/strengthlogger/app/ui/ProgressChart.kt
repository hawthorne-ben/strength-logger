package com.strengthlogger.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

data class ProgressPoint(val at: Long, val value: Double, val detail: String)

/** One line over time. Touch or drag to read a workout; the caption shows the latest otherwise. Without a [unit], the values themselves mean nothing and only the sets are named, unless [axis] says what they stand for. */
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
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        pick(down.position.x)
                        horizontalDrag(down.id) { pick(it.position.x); it.consume() }
                    }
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

/** Bars from zero, evenly spaced. Touch or drag to pick one. */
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
                awaitEachGesture {
                    val down = awaitFirstDown()
                    at(down.position.x)
                    horizontalDrag(down.id) { at(it.position.x); it.consume() }
                }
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

/** A round step (1, 2 or 5 times a power of ten) that gives two to five grid lines. */
private fun niceStep(range: Double): Double {
    val rough = maxOf(range / 3, 1.0)
    val power = 10.0.pow(floor(log10(rough)))
    return listOf(1.0, 2.0, 5.0, 10.0).first { it * power >= rough } * power
}
