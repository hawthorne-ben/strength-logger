package com.strengthlogger.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.strengthlogger.app.data.*

/** The clock for a phase, and whether it has run past its target. */
fun Phase.clockText(now: Long): String? = when (this) {
    is Phase.WarmingUp -> clock(now - since)
    is Phase.Lifting -> clock(now - since)
    is Phase.CoolingDown -> clock(now - since)
    is Phase.Resting -> if (isLate(now)) "−${clock(now - targetAt)}" else clock(targetAt - now)
    else -> null
}

fun Phase.isLate(now: Long) = this is Phase.Resting && now >= targetAt

/**
 * Starts and stops sets. Counts up while lifting. While resting, counts down to the suggested
 * target, then turns red and keeps going below zero until the next set is started. The warm-up
 * and the cooldown count up too.
 */
@Composable
fun SetBar(
    workout: ActiveWorkout, onStart: (SessionSet) -> Unit, onCancel: (SessionSet) -> Unit, onDone: (SessionSet) -> Unit,
    onFinish: () -> Unit,
) {
    val now = rememberNow()
    val phase = workout.phase(now)
    if (phase == Phase.Idle) return
    val late = phase.isLate(now)
    val ready = phase is Phase.Ready
    // One bar that changes color, rather than one bar replacing another.
    val live by animateColorAsState(if (ready) colors.surface else if (late) Late else colors.primary, tween(Motion.COLOR), label = "live")
    val spent by animateColorAsState(
        if (ready) colors.surface else if (late) Late else lerp(colors.primary, colors.surface, 0.22f), tween(Motion.COLOR), label = "spent",
    )
    if (phase is Phase.Ready) {
        Column(Modifier.drawBehind { drawRect(live) }) {
            Rule()
            Row(Modifier.padding(horizontal = MARGIN).height(75.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    workout.describe(phase.next), Modifier.weight(1f).padding(end = 12.dp), style = type.bodyLarge,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                BoxButton(phase.next.called("Start"), solid = true, height = 48.dp) { onStart(phase.next) }
            }
        }
        return
    }

    val share by animateFloatAsState(
        if (phase is Phase.Resting && !late) (phase.targetAt - now).toFloat() / phase.targetSec else 1f,
        tween(if (phase is Phase.Resting && !late) 1000 else 0, easing = LinearEasing), label = "rest",
    )
    val ink = if (late) Color.White else colors.onPrimary
    Row(
        Modifier.fillMaxWidth().drawBehind {
            drawRect(spent)
            drawRect(live, size = Size(size.width * share, size.height))
        }.padding(start = MARGIN, end = 8.dp).height(76.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val about = when (phase) {
            is Phase.WarmingUp -> listOfNotNull("Warm-up", phase.usualSec?.let { "usually ${clock(it.toLong())}" })
            is Phase.CoolingDown -> listOfNotNull("Cooldown", summary(workout.sets), workout.lastSummary())
            else -> emptyList()
        }
        Text(
            phase.clockText(now).orEmpty(), if (about.isEmpty()) Modifier.weight(1f) else Modifier.padding(end = 14.dp),
            style = type.displaySmall, color = ink, maxLines = 1,
        )
        if (about.isNotEmpty()) {
            Column(Modifier.weight(1f)) {
                about.forEach { Text(it, style = type.bodySmall, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        when (phase) {
            is Phase.WarmingUp -> BarAction(phase.next.called("Start"), ink) { onStart(phase.next) }
            is Phase.CoolingDown -> BarAction("Finish", ink, onFinish)
            is Phase.Lifting -> {
                BarAction("Cancel", ink) { onCancel(phase.set) }
                BarAction(phase.set.called("Finish"), ink) { onDone(phase.set) }
            }
            is Phase.Resting -> BarAction(phase.next.called("Start"), ink) { onStart(phase.next) }
            else -> {}
        }
    }
}

private fun SessionSet.called(action: String) = if (isYoga) "$action yoga" else if (isClimb) "$action climb" else "$action set"

private fun ActiveWorkout.describe(set: SessionSet): String {
    val group = sets.filter { it.groupId == set.groupId }
    return "${set.exercise}, " + if (set.isYoga) set.minutesLabel else if (set.isClimb) set.grade else if (set.warmup) "warm-up" else "set ${group.setLabel(set)}"
}

@Composable
private fun BarAction(text: String, ink: Color, onClick: () -> Unit) = Box(
    Modifier.height(60.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp),
    contentAlignment = Alignment.Center,
) { Text(text, style = type.labelLarge, color = ink) }
