package com.strengthlogger.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp

/** Pulling [page] down runs [onRefresh], if there is something to ask. The page is told whether that was done. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Refreshable(busy: Boolean, onRefresh: (() -> Unit)?, page: @Composable (asked: Boolean) -> Unit) {
    if (onRefresh == null) return page(false)
    val pull = rememberPullToRefreshState()
    // Only for a pull: what is read on opening the app needs no announcement.
    var asked by remember { mutableStateOf(false) }
    var ever by remember { mutableStateOf(false) }
    LaunchedEffect(busy) { if (!busy) asked = false }
    PullToRefreshBox(
        busy && asked, { asked = true; ever = true; onRefresh() }, state = pull,
        indicator = { PullLine({ pull.distanceFraction }, busy && asked) },
    ) { page(ever) }
}

/** Grows over the width of the page as you pull, and stays until it is done. */
@Composable
private fun BoxScope.PullLine(pulled: () -> Float, busy: Boolean) {
    val ink = colors.primary
    val shown by animateFloatAsState(if (busy) 1f else 0f, tween(Motion.COLOR), label = "busy")
    Canvas(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(2.dp)) {
        val share = pulled().coerceIn(0f, 1f)
        if (shown > 0) drawRect(ink, alpha = shown) else drawRect(ink, size = Size(size.width * share, size.height))
    }
}
