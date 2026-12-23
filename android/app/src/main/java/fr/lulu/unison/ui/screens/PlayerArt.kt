package fr.lulu.unison.ui.screens

import android.util.LruCache
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import fr.lulu.unison.R
import fr.lulu.unison.i18n.tr
import fr.lulu.unison.model.Track
import fr.lulu.unison.offline.OfflineArt
import fr.lulu.unison.ui.ArtLayout
import fr.lulu.unison.ui.ArtSlides
import fr.lulu.unison.ui.Swipe
import fr.lulu.unison.ui.LocalReduceMotion
import fr.lulu.unison.ui.PLAYER_ART_PX
import fr.lulu.unison.ui.components.Glyph
import fr.lulu.unison.ui.components.pressable
import fr.lulu.unison.ui.theme.Ink
import fr.lulu.unison.ui.theme.Motion
import fr.lulu.unison.ui.theme.Radius
import fr.lulu.unison.ui.theme.Type
import fr.lulu.unison.youtube.PlayerCovers
import fr.lulu.unison.youtube.YtParser
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Place de la pochette : bord à bord ([full]) ou en carte, et sa vignette dans l'en-tête des paroles et de la file. */
internal class ArtPlace(val full: Boolean, val art: Rect, val thumb: Rect)

/**
 * Pochette qu'on fait glisser pour changer de titre : vers la gauche le suivant, vers la droite le précédent.
 * Elle suit le doigt, part au-delà d'un seuil ou d'un geste vif, et revient en ressort sinon. Deux touchers à
 * gauche ou à droite reculent ou avancent de dix secondes ; un appui long ouvre le menu. Le glissement vertical
 * reste à l'écran parent, qui ferme le lecteur ou ouvre la file.
 *
 * [shrink] va de 0 (pochette) à 1 (vignette) : il n'est lu qu'au placement, sans recomposer.
 */
@Composable
internal fun PlayerArt(
    slides: ArtSlides,
    /** La rangée d'après la file réelle, que l'affichage peut suivre avec un peu de retard pendant des gestes rapides. */
    latest: () -> ArtSlides?,
    playing: Boolean,
    previousRestarts: () -> Boolean,
    full: ArtPlace,
    card: ArtPlace,
    shrink: State<Float>,
    compact: Boolean,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onMenu: () -> Unit,
    onQueue: () -> Unit,
    onExpand: () -> Unit,
    onSharp: (Boolean) -> Unit,
) {
    // En pause, la pochette se réduit et revient en ressort souple à la reprise. Bord à bord, elle ne découvre jamais ses bords.
    val reduce = LocalReduceMotion.current
    val lively by animateFloatAsState(
        if (playing) 1f else 0f,
        if (reduce) snap() else spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessLow),
        label = "art",
    )
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    // Écart en px entre le centre et la pochette visée : [target], ou celle du titre en cours.
    var offset by remember { mutableFloatStateOf(0f) }
    var glide by remember { mutableStateOf<Job?>(null) }
    // Titre vers lequel un geste vient de partir, tant que la session n'y est pas : la pochette n'attend pas son accord.
    var target by remember { mutableStateOf<String?>(null) }
    // À gauche, la pochette du titre en cours plutôt que celle d'avant : « précédent » va le relancer.
    var restart by remember { mutableStateOf(false) }
    var restarting by remember { mutableStateOf(false) }
    val shown by rememberUpdatedState(slides)
    val read by rememberUpdatedState(latest)
    fun now() = read() ?: shown
    val restarts by rememberUpdatedState(previousRestarts)
    val next by rememberUpdatedState(onNext)
    val back by rememberUpdatedState(onPrevious)
    val seekBy by rememberUpdatedState(onSeekBy)
    val menu by rememberUpdatedState(onMenu)

    fun glideTo(to: Float, velocity: Float = 0f, then: () -> Unit = {}) {
        glide?.cancel()
        glide = scope.launch {
            val from = offset
            // Un geste vif ne dépasse pas l'arrivée : la voisine montrerait son bord.
            animate(from, to, velocity, spring(dampingRatio = 1f, stiffness = 420f)) { v, _ -> offset = if ((v - to) * (from - to) < 0f) to else v }
            then()
        }
    }

    // Secondes sautées, affichées un instant du côté touché.
    var jump by remember { mutableIntStateOf(0) }
    var jumps by remember { mutableIntStateOf(0) }
    LaunchedEffect(jumps) { if (jump != 0) { delay(700); jump = 0 } }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Distance entre deux pochettes : la voisine entre par le bord de l'écran.
        val width = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val density = LocalDensity.current

        LaunchedEffect(slides.current.id, target) {
            val wanted = target ?: return@LaunchedEffect
            if (wanted == slides.current.id) { target = null; return@LaunchedEffect }
            // Garde-fou : si la session ne suit pas (commande perdue), la pochette du titre en cours revient.
            delay(1_500)
            offset -= shown.shift(wanted) * width
            target = null
            glideTo(0f)
        }

        fun settle(dragged: Float, velocity: Float) {
            val row = now()
            val at = row.shift(target)
            val to = Swipe.direction(dragged, velocity, width)
            val slide = row.at(at + to)
            when {
                to == 0 || (to > 0 && slide == null) -> glideTo(0f, velocity)
                // « Précédent » qui relance le titre : même pochette, on la remet simplement en place.
                to < 0 && (at == 0 && restarts() || slide == null) -> {
                    restart = true
                    restarting = true
                    back()
                    glideTo(width, velocity) { offset = 0f; restart = false; restarting = false }
                }
                // Le titre change dès que le doigt se lève : un autre glissement peut partir sans attendre la fin de celui-ci.
                else -> {
                    restart = false
                    target = slide?.id
                    offset += to * width
                    if (to > 0) next() else back()
                    glideTo(0f, velocity)
                }
            }
        }

        val shift = slides.shift(target)
        slides.placed(restart || slides.at(-1) == null).forEach { (at, slide) ->
            if (at != 0 && compact) return@forEach
            key(slide.id) {
                Slide(slide.cover, slide.waiting, full, card, shrink, { lively }, { offset + (at - shift) * width }, width, if (at == 0) onSharp else NoSharp)
            }
        }
        val place = if (slides.current.waiting || knownSharp(slides.current.cover)) full else card

        if (compact) {
            Box(
                Modifier.artPlace(place, shrink).clip(Radius.Control)
                    .semantics { contentDescription = tr(R.string.show_cover); role = Role.Button }
                    .pressable(onClick = onExpand),
            )
        } else {
            Box(
                Modifier.fillMaxWidth().height(with(density) { place.art.bottom.toDp() })
                    .semantics {
                        contentDescription = tr(R.string.cover)
                        customActions = listOf(
                            CustomAccessibilityAction(tr(R.string.next_track)) { next(); true },
                            CustomAccessibilityAction(tr(R.string.previous_track)) { back(); true },
                            CustomAccessibilityAction(tr(R.string.skip_forward_10_seconds)) { seekBy(JUMP_MS); true },
                            CustomAccessibilityAction(tr(R.string.skip_back_10_seconds)) { seekBy(-JUMP_MS); true },
                            CustomAccessibilityAction(tr(R.string.open_queue)) { onQueue(); true },
                            CustomAccessibilityAction(tr(R.string.more_options)) { menu(); true },
                        )
                    }
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onDoubleTap = { o ->
                                val sign = if (o.x < size.width / 2) -1 else 1
                                seekBy(sign * JUMP_MS)
                                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                jump = if (jump * sign > 0) jump + sign * 10 else sign * 10
                                jumps++
                            },
                            onLongPress = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); menu() },
                        )
                    }
                    .pointerInput(width) {
                        val tracker = VelocityTracker()
                        var crossed = false
                        var dragged = 0f
                        var startAt = 0L
                        var lastAt = 0L
                        detectHorizontalDragGestures(
                            onDragStart = {
                                tracker.resetTracking()
                                crossed = false
                                dragged = 0f
                                startAt = 0L
                                glide?.cancel()
                                if (restarting) { offset -= width; restarting = false }
                                restart = target == null && restarts()
                            },
                            onDragEnd = { settle(dragged, Swipe.velocity(tracker.calculateVelocity().x, dragged, lastAt - startAt)) },
                            onDragCancel = { settle(0f, 0f) },
                        ) { change, dx ->
                            change.consume()
                            tracker.addPointerInputChange(change)
                            lastAt = change.uptimeMillis
                            if (startAt == 0L) startAt = change.previousUptimeMillis
                            // Sans titre suivant, la pochette résiste et revient.
                            val canNext = now().let { it.at(it.shift(target) + 1) } != null
                            val step = dx * if (dragged + dx < 0 && !canNext) 0.3f else 1f
                            dragged += step
                            offset += step
                            val over = Swipe.direction(dragged, 0f, width).let { it < 0 || it > 0 && canNext }
                            if (over && !crossed) haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                            crossed = over
                        }
                    },
            ) {
                val last = remember { intArrayOf(10) }
                if (jump != 0) last[0] = jump
                AnimatedVisibility(
                    jump != 0, Modifier.align(if (last[0] < 0) Alignment.CenterStart else Alignment.CenterEnd).padding(horizontal = 36.dp),
                    enter = fadeIn(tween(Motion.Fast)), exit = fadeOut(tween(Motion.Page)),
                ) {
                    Text(
                        if (last[0] < 0) "−${-last[0]} s" else "+${last[0]} s", style = Type.Title, color = Ink.Primary,
                        modifier = Modifier.clip(Radius.Pill).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 18.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
}

private const val JUMP_MS = 10_000L

private val NoSharp: (Boolean) -> Unit = {}

/**
 * Une pochette de la rangée, à [x] px du centre. Chaque titre garde la sienne d'un bout à l'autre du geste :
 * rien n'est rechargé quand elle passe de voisine à titre en cours.
 */
@Composable
private fun Slide(url: String?, waiting: Boolean, full: ArtPlace, card: ArtPlace, shrink: State<Float>, lively: () -> Float, x: () -> Float, width: Float, onSharp: (Boolean) -> Unit) {
    // Pendant la recherche, la place est déjà celle de la pochette attendue : rien ne bouge quand elle arrive.
    var sharp by remember(url, waiting) { mutableStateOf(waiting || knownSharp(url)) }
    val place = if (sharp) full else card
    val report by rememberUpdatedState(onSharp)
    LaunchedEffect(sharp, onSharp) { report(sharp) }
    ArtImage(
        url,
        Modifier.artPlace(place, shrink).graphicsLayer {
            val s = shrink.value.coerceIn(0f, 1f)
            val pos = x()
            translationX = pos
            val f = (pos / width).coerceIn(-1f, 1f)
            // Hors de l'écran, rien à dessiner.
            alpha = if (abs(f) >= 1f) 0f else if (place.full) 1f else 1f - abs(f) * 0.55f
            if (!place.full) {
                rotationZ = f * 7f
                val resting = 0.86f + 0.14f * lively()
                scaleX = resting + (1f - resting) * s
                scaleY = scaleX
            }
            val corner = (if (place.full) 0f else 16.dp.toPx()) * (1f - s) + 10.dp.toPx() * s
            shape = RoundedCornerShape(corner)
            clip = true
        }.fadeBottom(place.full) { shrink.value }.zoom(place.full) { 1f + 0.04f * lively() * (1f - shrink.value.coerceIn(0f, 1f)) },
        waiting = waiting,
        onSharp = { sharp = it },
    )
}

/** Place et taille entre la pochette et la vignette, d'après [shrink]. */
private fun Modifier.artPlace(place: ArtPlace, shrink: State<Float>): Modifier = layout { measurable, constraints ->
    val r = lerp(place.art, place.thumb, shrink.value.coerceIn(0f, 1f))
    val w = r.width.roundToInt().coerceAtLeast(0)
    val h = r.height.roundToInt().coerceAtLeast(0)
    val placeable = measurable.measure(Constraints.fixed(w, h))
    layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(r.left.roundToInt(), r.top.roundToInt()) }
}

/** Bord à bord, l'image grandit dans son cadre sans en déborder : sinon la voisine dépasse sur le côté de l'écran. */
private fun Modifier.zoom(on: Boolean, scale: () -> Float): Modifier =
    if (!on) this else graphicsLayer { scaleX = scale(); scaleY = scaleX }

/** Fond le bas de la pochette dans le décor ; [solid] à 1, elle redevient pleine. */
private fun Modifier.fadeBottom(on: Boolean, solid: () -> Float): Modifier = if (!on) this else this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val end = Color.Black.copy(alpha = solid().coerceIn(0f, 1f))
        if (end.alpha < 1f) drawRect(Brush.verticalGradient(0.66f to Color.Black, 0.85f to Color.Black.copy(alpha = 0.45f + 0.55f * end.alpha), 1f to end), blendMode = BlendMode.DstIn)
    }

/** Image du décor derrière le lecteur : celle d'avant reste tant que la pochette de [track] est cherchée. */
@Composable
internal fun rememberBackdropCover(covers: PlayerCovers, track: Track?): String? {
    val last = remember { arrayOfNulls<String>(1) }
    if (!covers.waiting(track)) last[0] = covers.of(track)
    return last[0]
}

/** Netteté déjà connue des dernières pochettes : on ne passe pas deux fois de bord à bord à la carte. */
private val sharpness = LruCache<String, Boolean>(64)

internal fun knownSharp(url: String?): Boolean = when {
    url.isNullOrBlank() || ArtLayout.isVideoThumbnail(url) -> false
    else -> sharpness[url] ?: true
}

/** Grande image de la pochette, par-dessus la petite du mini-lecteur, déjà en mémoire, le temps qu'elle arrive. */
@Composable
private fun ArtImage(url: String?, modifier: Modifier, waiting: Boolean = false, onSharp: (Boolean) -> Unit = {}) {
    // Une pochette attendue arrive en fondu ; les autres sont là tout de suite.
    val arrived by animateFloatAsState(if (waiting) 0f else 1f, if (LocalReduceMotion.current) snap() else tween(Motion.Page), label = "arrivée")
    Box(modifier.background(Ink.Elevated), contentAlignment = Alignment.Center) {
        if (waiting) return@Box
        if (url.isNullOrBlank()) { Glyph(R.drawable.ic_music_fill, tint = Ink.Tertiary, size = 96.dp); return@Box }
        val context = LocalContext.current
        val local = OfflineArt[url]
        if (local == null) AsyncImage(YtParser.resize(url, 120), null, Modifier.fillMaxSize().graphicsLayer { alpha = arrived }, contentScale = ContentScale.Crop)
        AsyncImage(
            model = remember(url, local) { ImageRequest.Builder(context).data(local ?: YtParser.resize(url, PLAYER_ART_PX)).size(PLAYER_ART_PX).build() },
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().graphicsLayer { alpha = arrived },
            onSuccess = {
                val sharp = ArtLayout.sharp(it.result.image.width, it.result.image.height)
                sharpness.put(url, sharp)
                onSharp(sharp)
            },
        )
    }
}

