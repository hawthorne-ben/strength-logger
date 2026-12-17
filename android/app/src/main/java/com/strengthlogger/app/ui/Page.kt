package com.strengthlogger.app.ui

import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import kotlin.math.roundToInt

// What stays on screen, the same on every page:
//   top bar    Back, the title once the large one has scrolled away, and what finishes the page
//   heading    sticks only in lists long enough to lose track of it
//   footer     the live workout, the one thing to do next, or the tabs, floating over the end of the page

/**
 * Motion shows where something went, and nothing else moves. In milliseconds. Android's setting
 * to remove animations turns all of it off.
 */
object Motion {
    const val QUICK = 120  // something appears where it is
    const val COLOR = 200
    const val LEAVE = 160
    const val MOVE = 220   // something goes to another place
    val ease = CubicBezierEasing(0.2f, 0f, 0f, 1f)
}

val BAR = 52.dp

/** How much of the bottom of a page is under something that floats over it. */
val LocalBelow = compositionLocalOf { 0.dp }

/** A page that goes on under what floats over the bottom of it, down to the edge of the screen, where it is a little fainter. */
@Composable
fun Floats(bar: @Composable ColumnScope.() -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val under = LocalBelow.current
    val ground = colors.surface
    var height by remember { mutableIntStateOf(0) }
    val below = under + with(LocalDensity.current) { height.toDp() }
    Box(modifier) {
        CompositionLocalProvider(LocalBelow provides below) { content() }
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().drawBehind {
                if (size.height > 0) drawRect(Brush.verticalGradient(0.4f to ground.copy(alpha = 0f), 1f to ground.copy(alpha = 0.6f)))
            }.padding(bottom = under).onSizeChanged { height = it.height },
            content = bar,
        )
    }
}

/** Keeps what is being typed in clear of what floats below it and sticks above it, with room for the plus and minus next to it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun InSight(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val below = LocalBelow.current
    val spec = remember(density, below) {
        val top = with(density) { 132.dp.toPx() }
        val bottom = with(density) { (below + 56.dp).toPx() }
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = when {
                offset + size > containerSize - bottom -> minOf(offset + size - containerSize + bottom, maxOf(0f, offset - top))
                offset < top -> offset - top
                else -> 0f
            }
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = content)
}

/** The title in the bar. Spaced like the large one, so that one can shrink into the other. */
private val barTitle @Composable get() =
    type.headlineSmall.copy(fontSize = 20.sp, lineHeight = 26.sp, letterSpacing = type.headlineLarge.letterSpacing, textMotion = TextMotion.Animated)

/**
 * The large title on its way into the bar. Both titles are laid out where they belong, and this
 * draws the one seen in between, following the scroll.
 */
@Stable
class MovingTitle(
    /** From 0, all the way down, to 1, in the bar. */
    private val progress: () -> Float,
    /** How far the page scrolls for all of it, and has scrolled so far. */
    private val distance: () -> Float, private val scrolled: () -> Float,
) {
    var page: LayoutCoordinates? = null
    var bar: LayoutCoordinates? = null
    private var large by mutableStateOf<TextLayoutResult?>(null)
    private var largeAt by mutableStateOf<Offset?>(null)
    private var small by mutableStateOf<TextLayoutResult?>(null)
    private var smallAt by mutableStateOf<Offset?>(null)

    val moving by derivedStateOf { progress() > 0f }
    val landed by derivedStateOf { progress() > 0.85f }

    fun onLarge(layout: TextLayoutResult) { large = layout }
    fun onSmall(layout: TextLayoutResult) { small = layout }

    /** Where the large title is when nothing has scrolled. */
    fun placeLarge(at: LayoutCoordinates) {
        val page = page ?: return
        if (progress() < 1f) largeAt = page.localPositionOf(at, Offset.Zero) + Offset(0f, scrolled())
    }
    fun placeSmall(at: LayoutCoordinates) { bar?.let { smallAt = it.localPositionOf(at, Offset.Zero) } }

    fun DrawScope.draw(color: Color, margin: Float) {
        val f = progress()
        val small = small ?: return
        val end = smallAt ?: return
        if (f <= 0f) return  // the large title draws itself
        val large = large
        val start = largeAt
        if (f >= 1f || large == null || start == null) return drawText(small, color, end)

        val from = start.y + large.firstBaseline
        val to = end.y + small.firstBaseline
        // Leaves at the speed of the finger and slows down into its place.
        val m = (distance() / (from - to)).coerceIn(1f, 3f)
        val s = m * f + (3 - 2 * m) * f * f + (m - 2) * f * f * f
        val lead = 1 - (1 - s) * (1 - s)  // sideways and smaller first, clear of the buttons
        val x = lerp(start.x, end.x, lead)
        val y = lerp(from, to, s)
        val ratio = small.layoutInput.style.fontSize.value / large.layoutInput.style.fontSize.value
        val scale = lerp(1f, ratio, lead)

        fun text(layout: TextLayoutResult, scale: Float, alpha: Float) = withTransform({
            translate(x, y - layout.firstBaseline * scale)
            scale(scale, scale, Offset.Zero)
        }) { drawText(layout, color, alpha = alpha) }

        val same = large.lineCount == 1 && !large.hasVisualOverflow && !small.hasVisualOverflow
        // A name that is cut short in the bar: what both have in common stays solid.
        val cut = if (same) 0f else ((f - 0.3f) / 0.6f).coerceIn(0f, 1f)
        clipRect(right = size.width - margin) { if (cut < 1) text(large, scale, (2 * (1 - cut)).coerceAtMost(1f)) }
        if (cut > 0) text(small, scale / ratio, (2 * cut).coerceAtMost(1f))
    }
}

/** Off with Android's "remove animations": the title then just appears. */
@Composable
private fun rememberMovingTitle(progress: () -> Float, distance: () -> Float, scrolled: () -> Float, vararg keys: Any): MovingTitle? =
    remember(*keys) { if (ValueAnimator.areAnimatorsEnabled()) MovingTitle(progress, distance, scrolled) else null }

/** A page with its [title] drawn over it. A tap on nothing in particular ends what was being typed. */
@Composable
private fun Under(title: MovingTitle?, content: @Composable ColumnScope.() -> Unit) {
    val color = colors.onSurface
    val focus = LocalFocusManager.current
    Box(Modifier.fillMaxSize().onPlaced { title?.page = it }.pointerInput(focus) { detectTapGestures { focus.clearFocus() } }) {
        Column(Modifier.fillMaxSize(), content = content)
        if (title != null) Spacer(Modifier.matchParentSize().graphicsLayer().drawBehind { with(title) { draw(color, MARGIN.toPx()) } })
    }
}

@Composable
fun TopBar(
    title: String, scrolled: Boolean, onBack: (() -> Unit)?, modifier: Modifier = Modifier, note: String? = null,
    glyph: Glyph = Glyph.Back, backText: String = "Back", moving: MovingTitle? = null, action: @Composable RowScope.() -> Unit = {},
) {
    val line by animateFloatAsState(if (scrolled) 1f else 0f, tween(Motion.QUICK), label = "line")
    Box(modifier.fillMaxWidth().height(BAR).onPlaced { moving?.bar = it }.background(if (moving?.moving == false) Color.Transparent else colors.surface)) {
        Row(
            Modifier.fillMaxSize().padding(start = if (onBack == null) MARGIN else 6.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) GlyphButton(glyph, backText, onClick = onBack)
            Box(Modifier.weight(1f).padding(end = 12.dp)) {
                if (moving == null) Appearing(scrolled) { BarTitle(title, note) }
                else BarTitle(
                    title, note,
                    Modifier.onGloballyPositioned(moving::placeSmall).drawWithContent {}.then(if (scrolled) Modifier else Modifier.clearAndSetSemantics {}),
                    Modifier.alpha(line).then(if (scrolled) Modifier else Modifier.clearAndSetSemantics {}), moving::onSmall,
                )
            }
            action()
        }
        Rule(Modifier.align(Alignment.BottomCenter).alpha(line))
    }
}

@Composable
private fun BarTitle(
    title: String, note: String?, titleModifier: Modifier = Modifier, noteModifier: Modifier = Modifier, onLayout: (TextLayoutResult) -> Unit = {},
) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(
        title, Modifier.weight(1f, fill = false).alignByBaseline().then(titleModifier), style = barTitle, maxLines = 1,
        overflow = TextOverflow.Ellipsis, onTextLayout = onLayout,
    )
    if (note != null) Note(note, Modifier.alignByBaseline().then(noteModifier), type.bodyLarge)
}

@Composable
private fun Appearing(shown: Boolean, content: @Composable () -> Unit) =
    AnimatedVisibility(shown, enter = fadeIn(tween(Motion.QUICK)), exit = fadeOut(tween(Motion.QUICK))) { content() }

/** Goes at the top of what scrolls. [below] is under a bar, so it needs less space. */
@Composable
fun LargeTitle(title: String, below: Boolean, moving: MovingTitle?) =
    LargeText(title, moving, Modifier.padding(start = MARGIN, end = MARGIN, top = if (below) 8.dp else 28.dp, bottom = 16.dp))

@Composable
fun LargeText(title: String, moving: MovingTitle?, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) = Text(
    title, if (moving == null) modifier else modifier.onGloballyPositioned(moving::placeLarge).drawWithContent { if (!moving.moving) drawContent() },
    style = type.headlineLarge.copy(textMotion = TextMotion.Animated), maxLines = maxLines, overflow = TextOverflow.Ellipsis,
    onTextLayout = { moving?.onLarge(it) },
)

/**
 * A page that scrolls under its top bar. Its title moves into the bar, unless [large] is something
 * else ([moves] is false): then the bar's title appears once that is gone.
 */
@Composable
fun Page(
    title: String, onBack: (() -> Unit)? = null, state: LazyListState = rememberLazyListState(), listModifier: Modifier = Modifier,
    note: String? = null, glyph: Glyph = Glyph.Back, backText: String = "Back", action: @Composable RowScope.() -> Unit = {},
    footer: @Composable () -> Unit = {}, moves: Boolean = true,
    large: @Composable (MovingTitle?) -> Unit = { LargeTitle(title, onBack != null, it) }, content: LazyListScope.() -> Unit,
) {
    val edge = with(LocalDensity.current) { (if (onBack == null) 48.dp else 36.dp).roundToPx() }
    val distance = with(LocalDensity.current) { (if (onBack == null) 44.dp else 72.dp).toPx() }
    val moved = { if (state.firstVisibleItemIndex > 0) distance else state.firstVisibleItemScrollOffset.toFloat().coerceAtMost(distance) }
    val moving = if (moves) rememberMovingTitle({ moved() / distance }, { distance }, moved, state, distance) else null
    val past by remember(state, edge) { derivedStateOf { state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > edge } }
    val scrolled = moving?.landed ?: past
    val settle = remember(state, distance) { Settle(state, distance) }
    Under(moving) {
        if (onBack != null) TopBar(title, scrolled, onBack, note = note, glyph = glyph, backText = backText, moving = moving, action = action)
        Floats({ footer() }, Modifier.weight(1f).then(if (moving == null) Modifier else Modifier.nestedScroll(settle))) {
            InSight {
                LazyColumn(Modifier.fillMaxSize().then(listModifier), state, contentPadding = PaddingValues(bottom = LocalBelow.current + 24.dp)) {
                    item(key = "title") { large(moving) }
                    content()
                }
            }
            if (onBack == null) {
                if (moving != null) TopBar(title, scrolled, null, moving = moving) else Appearing(scrolled) { TopBar(title, true, null) }
            }
        }
    }
}

/** A title never stops halfway to the bar. */
private class Settle(private val state: LazyListState, private val distance: Float) : NestedScrollConnection {
    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        val at = state.firstVisibleItemScrollOffset
        if (state.firstVisibleItemIndex == 0 && at > 0 && at < distance && state.canScrollForward) {
            state.animateScrollBy((if (at < distance / 2) 0f else distance) - at, tween(Motion.MOVE, easing = Motion.ease))
        }
        return Velocity.Zero
    }
}

/** A page to search: the title makes way for the list, [search] stays, and [filters] are back as soon as you scroll up. */
@Composable
fun SearchPage(
    title: String, onBack: (() -> Unit)? = null, state: LazyListState = rememberLazyListState(), search: @Composable () -> Unit,
    filters: (@Composable () -> Unit)? = null, footer: @Composable () -> Unit = {}, content: LazyListScope.() -> Unit,
) {
    val away = rememberSaveable(saver = Away.Saver) { Away() }
    val bar = with(LocalDensity.current) { BAR.toPx() }
    val past by remember(away) { derivedStateOf { away.title > 0.7f } }
    val moving = rememberMovingTitle({ away.title }, { away.titlePx }, { away.title * away.titlePx }, away)
    val scrolled = moving?.landed ?: past
    Under(moving) { Column(Modifier.fillMaxSize().nestedScroll(away)) {
        if (onBack != null) TopBar(title, scrolled, onBack, moving = moving)
        else TopBar(title, scrolled, null, Modifier.shrunk({ 1 - away.title }), moving = moving)  // takes the place of the title
        Box((if (moving == null) Modifier.graphicsLayer { alpha = 1 - away.title } else Modifier).shrunk({ away.title }) { away.titlePx = if (onBack == null) it - bar else it.toFloat() }) {
            LargeTitle(title, onBack != null, moving)
        }
        search()
        if (filters != null) Box(Modifier.shrunk({ away.filters }) { away.filtersPx = it.toFloat() }) { filters() }
        else SideEffect { away.filtersPx = 0f }
        Floats({ footer() }, Modifier.weight(1f)) {
            LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(bottom = LocalBelow.current + 24.dp), content = content)
        }
    } }
}

/** Takes up less height, down to nothing when [share] is 1. What is left is its lower end. */
private fun Modifier.shrunk(share: () -> Float, onHeight: (Int) -> Unit = {}) = clipToBounds().layout { measurable, constraints ->
    val full = measurable.measure(constraints)
    onHeight(full.height)
    val height = (full.height * (1 - share())).roundToInt()
    layout(full.width, height) { if (height > 0) full.place(0, height - full.height) }  // gone for screen readers too
}

/** How much of the title and the filters has been scrolled away, from 0 to 1. */
private class Away(title: Float = 0f, filters: Float = 0f) : NestedScrollConnection {
    var title by mutableFloatStateOf(title)
    var filters by mutableFloatStateOf(filters)
    var titlePx = 0f
    var filtersPx = 0f

    /** These return how much of [dy] they used. */
    private fun moveTitle(dy: Float): Float {
        if (titlePx <= 0) return 0f
        val before = title
        title = (title - dy / titlePx).coerceIn(0f, 1f)
        return (before - title) * titlePx
    }
    private fun moveFilters(dy: Float): Float {
        if (filtersPx <= 0) return 0f
        val before = filters
        filters = (filters - dy / filtersPx).coerceIn(0f, 1f)
        return (before - filters) * filtersPx
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        val title = if (available.y < 0) moveTitle(available.y) else 0f
        return Offset(0f, title + moveFilters(available.y - title))
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) =
        if (available.y > 0) Offset(0f, moveTitle(available.y)) else Offset.Zero

    /** Never stops halfway. */
    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        if (title > 0 && title < 1) animate(title, title.roundToInt().toFloat(), animationSpec = tween(Motion.QUICK)) { v, _ -> title = v }
        if (filters > 0 && filters < 1) animate(filters, filters.roundToInt().toFloat(), animationSpec = tween(Motion.QUICK)) { v, _ -> filters = v }
        return Velocity.Zero
    }

    companion object {
        val Saver = listSaver<Away, Float>({ listOf(it.title, it.filters) }, { Away(it[0], it[1]) })
    }
}

/** A section's name that stays until the next one pushes it out. Only for long lists. */
fun LazyListScope.stickyLabel(text: String) {
    item(key = "gap-$text") { Spacer(Modifier.height(16.dp)) }
    stickyHeader(key = "label-$text") {
        Note(text, Modifier.fillMaxWidth().background(colors.surface).padding(start = MARGIN, end = MARGIN, top = 12.dp, bottom = 8.dp))
    }
}

/** The one thing to do next on a page, always in reach. */
@Composable
fun FooterButton(text: String, height: Dp = 56.dp, onClick: () -> Unit) {
    Box(
        Modifier.floating(colors.primary).clickable(role = Role.Button, onClick = onClick).height(height), contentAlignment = Alignment.Center,
    ) { Text(text, style = type.labelLarge, color = colors.onPrimary) }
}

/** Where the bars at the bottom are, and their shape. Without a [ground] of its own, one is raised a little off the page. */
@Composable
fun Modifier.floating(ground: Color? = null) = padding(horizontal = 12.dp).padding(top = 4.dp, bottom = 8.dp).fillMaxWidth().clip(FloatShape)
    .then(if (ground != null) Modifier.background(ground) else Modifier.background(colors.surfaceContainer).border(1.dp, colors.outlineVariant, FloatShape))
