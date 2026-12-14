package com.hakai.music.presentation.screens.wrapped

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import android.app.Activity
import android.content.ContextWrapper
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.wrapped.Wrapped
import com.hakai.music.domain.wrapped.WrappedPeriod
import com.hakai.music.domain.wrapped.WrappedStats
import com.hakai.music.presentation.components.squareCover
import com.hakai.music.presentation.theme.rememberMotionScale
import com.hakai.music.presentation.theme.scaledDuration
import java.text.NumberFormat
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle as DayTextStyle
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * Wrapped on the phone: the period's listening told as a story, one full-screen card at a time, each
 * on its own flat field of colour. Cards advance on their own, a held finger pauses, a tap on the left
 * third goes back. The last card is the one to keep: it saves to the gallery or goes to any app.
 */

private val Ink = Color(0xFF0B0B0B)
private val Paper = Color(0xFFF7F7F2)
private val Lime = Color(0xFFC6F24E)
private val Blue = Color(0xFF2347F0)
private val Pink = Color(0xFFFF5CA8)
private val Orange = Color(0xFFFF6A1F)

private enum class Slide(val ground: Color, val ink: Color, val advances: Boolean = true) {
    INTRO(Ink, Paper, advances = false),
    MINUTES(Lime, Ink),
    ARTIST(Blue, Paper),
    ARTISTS(Pink, Ink),
    SONGS(Orange, Ink),
    CLOCK(Ink, Paper),
    MORE(Lime, Ink),
    SUMMARY(Ink, Paper, advances = false),
}

private const val SLIDE_MS = 7_000
private const val TAP_BACK_FRACTION = 0.3f

@Composable
fun WrappedScreen(
    onClose: () -> Unit,
    onPlay: (List<Track>, Int) -> Unit,
    viewModel: WrappedViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val photos by viewModel.photos.collectAsStateWithLifecycle()
    val stats = state.stats
    val motion = rememberMotionScale()

    val slides = remember(stats) { slidesFor(stats) }
    var index by remember { mutableIntStateOf(0) }
    var forward by remember { mutableStateOf(true) }
    var paused by remember { mutableStateOf(false) }
    val progress = remember { Animatable(0f) }

    // A new period starts its story over.
    LaunchedEffect(state.selection) {
        index = 0
        progress.snapTo(0f)
    }
    if (index > slides.lastIndex) index = slides.lastIndex

    fun go(to: Int) {
        if (to !in slides.indices || to == index) return
        forward = to > index
        index = to
    }

    LaunchedEffect(index) { progress.snapTo(0f) }
    LaunchedEffect(index, paused, slides) {
        if (paused || !slides[index].advances || index == slides.lastIndex) return@LaunchedEffect
        val left = ((1f - progress.value) * SLIDE_MS).roundToInt()
        progress.animateTo(1f, tween(left, easing = LinearEasing))
        go(index + 1)
    }

    val slide = slides[index]
    SystemBarsFor(darkIcons = slide.ink == Ink)
    val ground by animateColorAsState(slide.ground, tween(scaledDuration(500, motion)), label = "ground")
    val ink by animateColorAsState(slide.ink, tween(scaledDuration(500, motion)), label = "ink")

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(ground)
            .pointerInput(slides) {
                detectTapGestures(
                    onPress = {
                        paused = true
                        tryAwaitRelease()
                        paused = false
                    },
                    onTap = { at -> if (at.x < size.width * TAP_BACK_FRACTION) go(index - 1) else go(index + 1) },
                )
            },
    ) {
        AnimatedContent(
            targetState = index,
            transitionSpec = {
                val enter = scaledDuration(520, motion)
                val exit = scaledDuration(260, motion)
                val dir = if (forward) 1 else -1
                (slideInHorizontally(tween(enter, easing = FastOutSlowInEasing)) { it / 4 * dir } +
                    fadeIn(tween(enter)) +
                    scaleIn(tween(enter, easing = FastOutSlowInEasing), initialScale = 0.94f)) togetherWith
                    (fadeOut(tween(exit)) + scaleOut(tween(exit), targetScale = 1.04f))
            },
            label = "slide",
            modifier = Modifier.fillMaxSize(),
        ) { shown ->
            val content = slides.getOrNull(shown) ?: return@AnimatedContent
            Box(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(top = 56.dp),
            ) {
                when (content) {
                    Slide.INTRO -> IntroSlide(state.selection, stats, motion, viewModel::select, viewModel::step)
                    Slide.MINUTES -> MinutesSlide(stats!!, motion)
                    Slide.ARTIST -> ArtistSlide(stats!!, photos, motion)
                    Slide.ARTISTS -> ArtistsSlide(stats!!, photos, motion)
                    Slide.SONGS -> SongsSlide(stats!!, motion, onPlay)
                    Slide.CLOCK -> ClockSlide(stats!!, motion)
                    Slide.MORE -> MoreSlide(stats!!, motion)
                    Slide.SUMMARY -> SummarySlide(stats!!, state.selection, photos, motion)
                }
            }
        }

        // The story's chrome: one segment per card, and the way out.
        Column(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                slides.indices.forEach { i ->
                    val filled = when {
                        i < index -> 1f
                        i == index -> progress.value
                        else -> 0f
                    }
                    Box(
                        Modifier
                            .weight(1f)
                            .height(3.dp)
                            .clip(CircleShape)
                            .background(ink.copy(alpha = 0.25f)),
                    ) {
                        Box(
                            Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(if (i == index && !slides[i].advances) 1f else filled)
                                .background(ink),
                        )
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "HAKAI WRAPPED",
                    color = ink,
                    style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Black, letterSpacing = 0.2.em),
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onClose) {
                    Icon(Icons.Outlined.Close, contentDescription = "Close Wrapped", tint = ink)
                }
            }
        }
    }
}

/** Dark status and navigation icons over the light cards, light ones over the dark; restored on leaving. */
@Composable
private fun SystemBarsFor(darkIcons: Boolean) {
    val view = LocalView.current
    val controller = remember(view) {
        generateSequence(view.context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<Activity>()
            .firstOrNull()
            ?.window
            ?.let { WindowCompat.getInsetsController(it, view) }
    }
    DisposableEffect(controller) {
        val status = controller?.isAppearanceLightStatusBars
        val navigation = controller?.isAppearanceLightNavigationBars
        onDispose {
            if (controller != null && status != null && navigation != null) {
                controller.isAppearanceLightStatusBars = status
                controller.isAppearanceLightNavigationBars = navigation
            }
        }
    }
    SideEffect {
        controller?.isAppearanceLightStatusBars = darkIcons
        controller?.isAppearanceLightNavigationBars = darkIcons
    }
}

private fun slidesFor(stats: WrappedStats?): List<Slide> {
    if (stats == null || stats.plays == 0) return listOf(Slide.INTRO)
    return buildList {
        add(Slide.INTRO)
        add(Slide.MINUTES)
        if (stats.topArtists.isNotEmpty()) add(Slide.ARTIST)
        if (stats.topArtists.size > 1) add(Slide.ARTISTS)
        if (stats.topSongs.isNotEmpty()) add(Slide.SONGS)
        add(Slide.CLOCK)
        if (stats.period != WrappedPeriod.DAY || stats.newArtists != null) add(Slide.MORE)
        add(Slide.SUMMARY)
    }
}

// ---- Motion helpers -------------------------------------------------------------------------------

/** 0 → 1 once, after [delayMs], scaled by the device's animation setting. */
@Composable
private fun entrance(delayMs: Int, motion: Float, durationMs: Int = 650): State<Float> {
    val value = remember { Animatable(if (motion == 0f) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (motion == 0f) return@LaunchedEffect
        delay(scaledDuration(delayMs, motion).toLong())
        value.animateTo(1f, tween(scaledDuration(durationMs, motion), easing = FastOutSlowInEasing))
    }
    return value.asState()
}

/** Rises [distance] into place while fading in. */
private fun Modifier.rise(progress: State<Float>, distance: Dp = 36.dp): Modifier = graphicsLayer {
    val p = progress.value
    alpha = p
    translationY = (1f - p) * distance.toPx()
}

/** Counts from zero to [target] once. */
@Composable
private fun countUp(target: Double, motion: Float, delayMs: Int = 250, durationMs: Int = 1_600): State<Float> {
    val value = remember(target) { Animatable(if (motion == 0f) target.toFloat() else 0f) }
    LaunchedEffect(target) {
        if (motion == 0f) return@LaunchedEffect
        delay(scaledDuration(delayMs, motion).toLong())
        value.animateTo(target.toFloat(), tween(scaledDuration(durationMs, motion), easing = FastOutSlowInEasing))
    }
    return value.asState()
}

private val wholeNumber: NumberFormat = NumberFormat.getIntegerInstance(Locale.US)

private fun minutesText(minutes: Double): String = when {
    minutes > 0 && minutes < 1 -> "<1"
    else -> wholeNumber.format(minutes.roundToInt())
}

private fun display(size: TextUnit, color: Color) = TextStyle(
    fontSize = size,
    lineHeight = size * 0.95f,
    fontWeight = FontWeight.Black,
    letterSpacing = (-0.04).em,
    color = color,
)

private fun body(color: Color, size: TextUnit = 17.sp) = TextStyle(
    fontSize = size,
    lineHeight = size * 1.35f,
    fontWeight = FontWeight.SemiBold,
    color = color,
)

// ---- Words for a period ---------------------------------------------------------------------------

private val dayFormat = DateTimeFormatter.ofPattern("EEE d MMM", Locale.US)
private val shortDay = DateTimeFormatter.ofPattern("d MMM", Locale.US)

internal fun rangeLabel(selection: WrappedSelection, now: Long = System.currentTimeMillis()): String {
    val range = Wrapped.rangeOf(selection.period, now, selection.offset)
    val first = range.firstDay
    return when (selection.period) {
        WrappedPeriod.DAY -> when (selection.offset) {
            0 -> "Today"
            -1 -> "Yesterday"
            else -> first.format(dayFormat)
        }
        WrappedPeriod.WEEK -> when (selection.offset) {
            0 -> "This week"
            -1 -> "Last week"
            else -> "${first.dayOfMonth}–${first.plusDays(6).format(shortDay)}"
        }
        WrappedPeriod.MONTH -> if (selection.offset == 0) {
            "This month"
        } else {
            "${first.month.getDisplayName(DayTextStyle.FULL, Locale.US)} ${first.year}"
        }
        WrappedPeriod.YEAR -> if (selection.offset == 0) "This year" else first.year.toString()
    }
}

private fun noun(period: WrappedPeriod) = when (period) {
    WrappedPeriod.DAY -> "day"
    WrappedPeriod.WEEK -> "week"
    WrappedPeriod.MONTH -> "month"
    WrappedPeriod.YEAR -> "year"
}

private fun hourText(hour: Int): String = when {
    hour == 0 -> "12 AM"
    hour < 12 -> "$hour AM"
    hour == 12 -> "12 PM"
    else -> "${hour - 12} PM"
}

// ---- The cards ------------------------------------------------------------------------------------

@Composable
private fun IntroSlide(
    selection: WrappedSelection,
    stats: WrappedStats?,
    motion: Float,
    onSelect: (WrappedPeriod) -> Unit,
    onStep: (Int) -> Unit,
) {
    val first = entrance(100, motion)
    val second = entrance(260, motion)
    val third = entrance(420, motion)
    val disc = entrance(200, motion, durationMs = 900)
    val spin = rememberInfiniteTransition(label = "disc")
    val turn by spin.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(if (motion == 0f) Int.MAX_VALUE else 9_000, easing = LinearEasing)),
        label = "turn",
    )
    val cover = stats?.topSongs?.firstOrNull()?.track

    Box(Modifier.fillMaxSize()) {
        // A record of the period's top song, turning, half off the edge of the screen.
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .offset(x = 110.dp, y = 40.dp)
                .size(340.dp)
                .graphicsLayer {
                    val p = disc.value
                    alpha = p
                    translationX = (1f - p) * 160.dp.toPx()
                    rotationZ = turn
                }
                .clip(CircleShape)
                .background(Color(0xFF161616)),
            contentAlignment = Alignment.Center,
        ) {
            listOf(300.dp, 250.dp, 200.dp).forEach { groove ->
                Box(Modifier.size(groove).clip(CircleShape).background(Color(0xFF1E1E1E)))
                Box(Modifier.size(groove - 6.dp).clip(CircleShape).background(Color(0xFF161616)))
            }
            Box(Modifier.size(130.dp).clip(CircleShape).background(Lime)) {
                if (cover != null) {
                    val art = squareCover(cover.thumbnailUrl ?: thumbOf(cover), large = true)
                    Picture(art.url, Modifier.fillMaxSize().graphicsLayer {
                        if (art.letterboxed) {
                            scaleX = 1.34f
                            scaleY = 1.34f
                        }
                    })
                }
            }
            Box(Modifier.size(14.dp).clip(CircleShape).background(Ink))
        }

        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
            Spacer(Modifier.height(24.dp))
            Text("Your ${noun(selection.period)}", style = display(64.sp, Paper), modifier = Modifier.rise(first))
            Text("in music", style = display(64.sp, Lime), modifier = Modifier.rise(second))
            Spacer(Modifier.height(16.dp))
            Text(
                text = when {
                    stats == null -> "Counting your plays…"
                    stats.plays == 0 -> "Nothing played ${rangeLabel(selection).lowercase()}. Pick another period, or play a few songs and come back."
                    else -> "${rangeLabel(selection)}. Tap to start."
                },
                style = body(Paper.copy(alpha = 0.8f)),
                modifier = Modifier.rise(third).widthIn(max = 300.dp),
            )
            Spacer(Modifier.height(28.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.rise(third)) {
                WrappedPeriod.entries.forEach { period ->
                    val on = period == selection.period
                    Text(
                        text = when (period) {
                            WrappedPeriod.DAY -> "Day"
                            WrappedPeriod.WEEK -> "Week"
                            WrappedPeriod.MONTH -> "Month"
                            WrappedPeriod.YEAR -> "Year"
                        },
                        style = body(if (on) Ink else Paper, 15.sp),
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (on) Paper else Paper.copy(alpha = 0.12f))
                            .clickable { onSelect(period) }
                            .padding(horizontal = 16.dp, vertical = 9.dp),
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.rise(third).padding(top = 8.dp)) {
                IconButton(onClick = { onStep(-1) }) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Earlier ${noun(selection.period)}", tint = Paper)
                }
                Text(rangeLabel(selection), style = body(Paper, 15.sp), modifier = Modifier.widthIn(min = 96.dp))
                IconButton(onClick = { onStep(1) }, enabled = selection.offset < 0) {
                    Icon(
                        Icons.AutoMirrored.Outlined.ArrowForward,
                        contentDescription = "Later ${noun(selection.period)}",
                        tint = Paper.copy(alpha = if (selection.offset < 0) 1f else 0.3f),
                    )
                }
            }
        }
    }
}

@Composable
private fun MinutesSlide(stats: WrappedStats, motion: Float) {
    val lead = entrance(80, motion)
    val count = countUp(stats.minutes, motion)
    val after = entrance(1_500, motion)
    val bars = rememberInfiniteTransition(label = "eq")
    val text = if (stats.minutes < 1) "<1" else wholeNumber.format(count.value.roundToInt())
    val size = when (text.length) {
        in 0..3 -> 150.sp
        4, 5 -> 118.sp
        else -> 92.sp
    }
    val change = stats.previousMinutes?.takeIf { it >= 1 }?.let { ((stats.minutes - it) / it * 100).roundToInt() }

    Box(Modifier.fillMaxSize()) {
        // An equaliser along the foot of the card, always moving, as music does.
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(120.dp).padding(horizontal = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            repeat(14) { i ->
                val h by bars.animateFloat(
                    initialValue = 0.15f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(
                        tween(if (motion == 0f) Int.MAX_VALUE else 420 + (i * 137) % 380, easing = FastOutSlowInEasing),
                        RepeatMode.Reverse,
                    ),
                    label = "bar$i",
                )
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight(h)
                        .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                        .background(Ink.copy(alpha = 0.85f)),
                )
            }
        }
        Column(
            Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, bottom = 150.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text("You listened for", style = display(34.sp, Ink), modifier = Modifier.rise(lead))
            Text(
                text = text,
                style = display(size, Ink),
                maxLines = 1,
                modifier = Modifier.rise(lead, 60.dp).semantics { contentDescription = "${minutesText(stats.minutes)} minutes" },
            )
            Text("minutes", style = display(44.sp, Ink), modifier = Modifier.rise(lead))
            Spacer(Modifier.height(20.dp))
            Text(
                text = buildString {
                    append("${wholeNumber.format(stats.plays)} ${if (stats.plays == 1) "play" else "plays"} of ")
                    append("${wholeNumber.format(stats.songs)} ${if (stats.songs == 1) "song" else "songs"} by ")
                    append("${wholeNumber.format(stats.artists)} ${if (stats.artists == 1) "artist" else "artists"}.")
                    if (change != null && change != 0) {
                        append(" That's ${kotlin.math.abs(change)}% ${if (change > 0) "more" else "less"} than the ${noun(stats.period)} before.")
                    }
                },
                style = body(Ink),
                modifier = Modifier.rise(after).widthIn(max = 320.dp),
            )
        }
    }
}

@Composable
private fun ArtistSlide(stats: WrappedStats, photos: Map<String, String>, motion: Float) {
    val artist = stats.topArtists.first()
    val lead = entrance(60, motion)
    val pop = remember { Animatable(if (motion == 0f) 1f else 0.4f) }
    LaunchedEffect(Unit) {
        if (motion == 0f) return@LaunchedEffect
        delay(scaledDuration(220, motion).toLong())
        pop.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessLow))
    }
    val drift = rememberInfiniteTransition(label = "drift")
    val zoom by drift.animateFloat(
        initialValue = 1f,
        targetValue = 1.12f,
        animationSpec = infiniteRepeatable(tween(if (motion == 0f) Int.MAX_VALUE else 6_000, easing = LinearEasing), RepeatMode.Reverse),
        label = "zoom",
    )
    val name = entrance(700, motion)
    val meta = entrance(950, motion)

    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
        Text("Your top artist", style = display(34.sp, Paper), modifier = Modifier.rise(lead))
        Spacer(Modifier.height(28.dp))
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val side = minOf(maxWidth, 300.dp)
            Box(
                Modifier
                    .size(side)
                    .graphicsLayer {
                        scaleX = pop.value
                        scaleY = pop.value
                        alpha = ((pop.value - 0.4f) / 0.6f).coerceIn(0f, 1f)
                    }
                    .clip(CircleShape)
                    .background(Paper.copy(alpha = 0.15f)),
            ) {
                Picture(
                    url = photos[artist.name] ?: squareCover(artist.track.thumbnailUrl ?: thumbOf(artist.track), large = true).url,
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        scaleX = zoom
                        scaleY = zoom
                    },
                )
            }
        }
        Spacer(Modifier.height(28.dp))
        Text(
            text = artist.name,
            style = display(if (artist.name.length > 14) 46.sp else 62.sp, Paper),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.rise(name, 48.dp),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "${minutesText(artist.minutes)} minutes, ${artist.plays} ${if (artist.plays == 1) "play" else "plays"}",
            style = body(Paper),
            modifier = Modifier.rise(meta),
        )
    }
}

@Composable
private fun ArtistsSlide(stats: WrappedStats, photos: Map<String, String>, motion: Float) {
    val lead = entrance(60, motion)
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
        Text("Who else\nyou played", style = display(48.sp, Ink), modifier = Modifier.rise(lead))
        Spacer(Modifier.height(28.dp))
        stats.topArtists.forEachIndexed { i, artist ->
            val row = entrance(260 + i * 110, motion, durationMs = 560)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 7.dp)
                    .graphicsLayer {
                        alpha = row.value
                        translationX = (1f - row.value) * -80.dp.toPx()
                    },
            ) {
                Text("${i + 1}", style = display(34.sp, Ink), modifier = Modifier.width(30.dp))
                Box(Modifier.size(64.dp).clip(CircleShape).background(Ink.copy(alpha = 0.12f))) {
                    Picture(
                        photos[artist.name] ?: squareCover(artist.track.thumbnailUrl ?: thumbOf(artist.track), large = false).url,
                        Modifier.fillMaxSize(),
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(artist.name, style = display(26.sp, Ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${minutesText(artist.minutes)} min", style = body(Ink.copy(alpha = 0.7f), 15.sp))
                }
            }
        }
    }
}

@Composable
private fun SongsSlide(stats: WrappedStats, motion: Float, onPlay: (List<Track>, Int) -> Unit) {
    val lead = entrance(60, motion)
    val action = entrance(260 + stats.topSongs.size * 110 + 200, motion)
    val tracks = stats.topSongs.map { it.track }
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
        Text("On repeat", style = display(56.sp, Ink), modifier = Modifier.rise(lead))
        Spacer(Modifier.height(24.dp))
        stats.topSongs.forEachIndexed { i, song ->
            val row = entrance(260 + i * 110, motion, durationMs = 560)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp)
                    .graphicsLayer {
                        alpha = row.value
                        translationY = (1f - row.value) * 40.dp.toPx()
                        rotationZ = (1f - row.value) * -6f
                        transformOrigin = TransformOrigin(0f, 0.5f)
                    },
            ) {
                Text("${i + 1}", style = display(34.sp, Ink), modifier = Modifier.width(30.dp))
                val cover = squareCover(song.track.thumbnailUrl ?: thumbOf(song.track), large = false)
                Box(Modifier.size(60.dp).clip(RoundedCornerShape(6.dp)).background(Ink.copy(alpha = 0.12f))) {
                    Picture(cover.url, Modifier.fillMaxSize().graphicsLayer {
                        if (cover.letterboxed) {
                            scaleX = 1.34f
                            scaleY = 1.34f
                        }
                    })
                }
                Column(Modifier.weight(1f)) {
                    Text(song.track.title, style = display(22.sp, Ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${Wrapped.artistOf(song.track)}, ${song.plays} ${if (song.plays == 1) "play" else "plays"}",
                        style = body(Ink.copy(alpha = 0.7f), 15.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.height(20.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .rise(action)
                .clip(CircleShape)
                .background(Ink)
                .clickable { onPlay(tracks, 0) }
                .padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            Icon(Icons.Outlined.PlayArrow, contentDescription = null, tint = Orange)
            Text("Play these", style = body(Paper, 16.sp))
        }
    }
}

@Composable
private fun ClockSlide(stats: WrappedStats, motion: Float) {
    val peak = stats.peakHour ?: 0
    val tallest = stats.byHour.maxOrNull()?.takeIf { it > 0 } ?: 1.0
    val lead = entrance(60, motion)
    val title = entrance(1_100, motion)
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
        Spacer(Modifier.height(32.dp))
        Text("You listened most\naround ${hourText(peak)}", style = display(40.sp, Paper), modifier = Modifier.rise(lead))
        Spacer(Modifier.weight(1f))
        Row(
            Modifier.fillMaxWidth().height(220.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            stats.byHour.forEachIndexed { hour, minutes ->
                val grow = remember { Animatable(if (motion == 0f) 1f else 0f) }
                LaunchedEffect(Unit) {
                    if (motion == 0f) return@LaunchedEffect
                    delay(scaledDuration(250 + hour * 28, motion).toLong())
                    grow.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow))
                }
                val share = (minutes / tallest).toFloat().coerceAtLeast(0.02f)
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight(share)
                        .graphicsLayer {
                            scaleY = grow.value
                            transformOrigin = TransformOrigin(0.5f, 1f)
                        }
                        .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                        .background(if (hour == peak) Lime else Paper.copy(alpha = 0.22f)),
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            listOf("12 AM", "6 AM", "12 PM", "6 PM").forEach {
                Text(it, style = body(Paper.copy(alpha = 0.6f), 12.sp), modifier = Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(32.dp))
        Text(Wrapped.listenerKind(peak), style = display(48.sp, Lime), modifier = Modifier.rise(title, 48.dp))
        Spacer(Modifier.height(40.dp))
    }
}

@Composable
private fun MoreSlide(stats: WrappedStats, motion: Float) {
    val lead = entrance(60, motion)
    val facts = buildList {
        if (stats.period != WrappedPeriod.DAY) {
            add(Triple(stats.streak.toDouble(), if (stats.streak == 1) "day in a row" else "days in a row", "Your longest streak"))
        }
        stats.biggestDay?.let { (day, minutes) ->
            add(Triple(minutes, "minutes on ${day.format(dayFormat)}", "Your biggest day"))
        }
        stats.newArtists?.let { add(Triple(it.size.toDouble(), if (it.size == 1) "new artist" else "new artists", newArtistsLine(it))) }
    }
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
        Text("Also this ${noun(stats.period)}", style = display(44.sp, Ink), modifier = Modifier.rise(lead))
        Spacer(Modifier.height(24.dp))
        facts.forEachIndexed { i, (number, unit, label) ->
            val shown = entrance(300 + i * 260, motion)
            val count = countUp(number, motion, delayMs = 300 + i * 260, durationMs = 1_100)
            Column(Modifier.padding(vertical = 12.dp).rise(shown)) {
                Text(label, style = body(Ink.copy(alpha = 0.7f), 15.sp))
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        if (number in 0.0..0.99 && number > 0) "<1" else wholeNumber.format(count.value.roundToInt()),
                        style = display(72.sp, Ink),
                    )
                    Text(unit, style = display(24.sp, Ink), modifier = Modifier.padding(bottom = 12.dp))
                }
            }
        }
    }
}

private fun newArtistsLine(names: List<String>): String = when {
    names.isEmpty() -> "Only artists you'd played before"
    names.size <= 2 -> "New to you: ${names.joinToString(" and ")}"
    else -> "New to you: ${names.take(2).joinToString(", ")} and ${names.size - 2} more"
}

@Composable
private fun SummarySlide(stats: WrappedStats, selection: WrappedSelection, photos: Map<String, String>, motion: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val layer = rememberGraphicsLayer()
    val pop = remember { Animatable(if (motion == 0f) 1f else 0.82f) }
    LaunchedEffect(Unit) {
        if (motion == 0f) return@LaunchedEffect
        pop.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessLow))
    }
    val actions = entrance(500, motion)
    var busy by remember { mutableStateOf(false) }
    val saver = rememberGallerySaver()
    val fileName = "hakai-wrapped-${selection.period.name.lowercase()}-${Wrapped.rangeOf(selection.period, System.currentTimeMillis(), selection.offset).firstDay}"

    fun withImage(block: suspend (android.graphics.Bitmap) -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                block(captureCard(layer))
            } finally {
                busy = false
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
        val cardWidth = minOf(maxWidth, (maxHeight - 96.dp) * (9f / 16f))
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(8.dp))
            Box(
                Modifier
                    .width(cardWidth)
                    .aspectRatio(9f / 16f)
                    .graphicsLayer {
                        scaleX = pop.value
                        scaleY = pop.value
                        alpha = ((pop.value - 0.82f) / 0.18f).coerceIn(0f, 1f)
                    }
                    .drawWithContent {
                        layer.record { this@drawWithContent.drawContent() }
                        drawLayer(layer)
                    },
            ) {
                ShareCard(stats, selection, photos, cardWidth)
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.rise(actions)) {
                CardAction(Icons.Outlined.Download, "Save image", filled = true, enabled = !busy) {
                    withImage { bitmap -> saver.save(bitmap, fileName) }
                }
                CardAction(Icons.Outlined.Share, "Share", filled = false, enabled = !busy) {
                    withImage { bitmap -> shareImage(context, bitmap, fileName) }
                }
            }
        }
    }
}

@Composable
private fun CardAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, filled: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .clip(CircleShape)
            .background(if (filled) Lime else Paper.copy(alpha = 0.12f))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = if (filled) Ink else Paper)
        Text(label, style = body(if (filled) Ink else Paper, 16.sp))
    }
}

/**
 * The card that is kept: drawn at the size it is shown, every length relative to its width so the
 * saved picture looks the same on any phone.
 */
@Composable
private fun ShareCard(stats: WrappedStats, selection: WrappedSelection, photos: Map<String, String>, width: Dp) {
    val density = LocalDensity.current
    val u = width / 320f // one design unit
    val su: (Float) -> TextUnit = { with(density) { (u * it).toSp() } }
    val lead = stats.topArtists.firstOrNull()
    Column(
        Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(u * 18f))
            .background(Lime)
            .padding(u * 20f),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "HAKAI WRAPPED",
                style = TextStyle(fontSize = su(11f), fontWeight = FontWeight.Black, letterSpacing = 0.2.em, color = Ink),
                modifier = Modifier.weight(1f),
            )
            Text(rangeLabel(selection), style = TextStyle(fontSize = su(11f), fontWeight = FontWeight.Bold, color = Ink))
        }
        Spacer(Modifier.height(u * 14f))
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(u * 12f))
                .background(Ink.copy(alpha = 0.1f)),
        ) {
            val url = lead?.let { photos[it.name] ?: squareCover(it.track.thumbnailUrl ?: thumbOf(it.track), large = true).url }
            if (url != null) Picture(url, Modifier.fillMaxSize())
        }
        Spacer(Modifier.height(u * 14f))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(minutesText(stats.minutes), style = display(su(52f), Ink))
            Text(" minutes", style = display(su(18f), Ink), modifier = Modifier.padding(bottom = u * 7f))
        }
        Spacer(Modifier.height(u * 12f))
        Row(horizontalArrangement = Arrangement.spacedBy(u * 12f)) {
            CardList("Top artists", stats.topArtists.map { it.name }, Modifier.weight(1f), u, su)
            CardList("Top songs", stats.topSongs.map { it.track.title }, Modifier.weight(1f), u, su)
        }
        Spacer(Modifier.weight(1f))
        Text(
            "music.hakai.my.id",
            style = TextStyle(fontSize = su(10f), fontWeight = FontWeight.Bold, color = Ink.copy(alpha = 0.6f)),
        )
    }
}

@Composable
private fun CardList(title: String, names: List<String>, modifier: Modifier, u: Dp, su: (Float) -> TextUnit) {
    Column(modifier) {
        Text(title, style = TextStyle(fontSize = su(11f), fontWeight = FontWeight.Bold, color = Ink.copy(alpha = 0.65f)))
        Spacer(Modifier.height(u * 4f))
        names.take(5).forEachIndexed { i, name ->
            Text(
                "${i + 1}  $name",
                style = TextStyle(fontSize = su(13f), lineHeight = su(17f), fontWeight = FontWeight.Black, color = Ink),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** A picture drawn in software, so the card that holds it can be turned into an image. */
@Composable
private fun Picture(url: String, modifier: Modifier) {
    val context = LocalContext.current
    val request = remember(url) {
        ImageRequest.Builder(context).data(url).allowHardware(false).build()
    }
    AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier)
}

private fun thumbOf(track: Track): String = "https://i.ytimg.com/vi/${track.id}/hqdefault.jpg"

private suspend fun captureCard(layer: GraphicsLayer): android.graphics.Bitmap =
    layer.toImageBitmap().asAndroidBitmap()
