package fr.lulu.unison.ui.screens

import android.util.LruCache
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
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
import androidx.compose.runtime.mutableLongStateOf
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
import fr.lulu.unison.offline.OfflineArt
import fr.lulu.unison.ui.ArtLayout
import fr.lulu.unison.ui.LocalReduceMotion
import fr.lulu.unison.ui.PLAYER_ART_PX
import fr.lulu.unison.ui.components.Glyph
import fr.lulu.unison.ui.components.pressable
import fr.lulu.unison.ui.theme.Ink
import fr.lulu.unison.ui.theme.Motion
import fr.lulu.unison.ui.theme.Radius
import fr.lulu.unison.ui.theme.Type
import fr.lulu.unison.youtube.YtParser
import kotlin.math.abs
import kotlin.math.roundToInt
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
    itemId: String?,
    cover: String?,
    playing: Boolean,
    nextCover: String?,
    hasNext: Boolean,
    previousCover: () -> String?,
    previousRestarts: () -> Boolean,
    place: ArtPlace,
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
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    var previous by remember { mutableStateOf<String?>(null) }
    // Titre qui sortait quand le geste a abouti : tant que la session n'en a pas changé, on garde sa pochette hors champ.
    // C'est bien le titre qu'on suit : deux titres d'un même album ont la même pochette.
    var leaving by remember { mutableStateOf<String?>(null) }
    var leavingSince by remember { mutableLongStateOf(0L) }
    val currentItem by rememberUpdatedState(itemId)
    val restarts by rememberUpdatedState(previousRestarts)
    val canNext by rememberUpdatedState(hasNext)
    val previousNow by rememberUpdatedState(previousCover)
    val next by rememberUpdatedState(onNext)
    val back by rememberUpdatedState(onPrevious)
    val seekBy by rememberUpdatedState(onSeekBy)
    val menu by rememberUpdatedState(onMenu)

    // Le nouveau titre est arrivé : la pochette voisine, déjà au centre, devient la pochette courante sans saut.
    LaunchedEffect(itemId) {
        if (leaving != null && leaving != itemId) { offset.snapTo(0f); leaving = null }
    }
    // Garde-fou : si la session ne suit pas (titre identique, commande perdue), la pochette revient.
    LaunchedEffect(leavingSince) {
        if (leaving == null) return@LaunchedEffect
        delay(1_500)
        if (leaving != null) { leaving = null; offset.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 300f)) }
    }
    // Secondes sautées, affichées un instant du côté touché.
    var jump by remember { mutableIntStateOf(0) }
    var jumps by remember { mutableIntStateOf(0) }
    LaunchedEffect(jumps) { if (jump != 0) { delay(700); jump = 0 } }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val density = LocalDensity.current
        // Distance entre deux pochettes : la voisine entre par le bord de l'écran.
        val step = if (place.full) width else width + with(density) { 56.dp.toPx() }
        val stepNow by rememberUpdatedState(step)

        fun settle(velocity: Float) {
            val x = offset.value
            val threshold = width * 0.28f
            val fling = abs(velocity) > 1_100f
            val direction = when {
                (x < -threshold || (fling && velocity < 0 && x < 0)) && canNext -> -1
                x > threshold || (fling && velocity > 0 && x > 0) -> 1
                else -> 0
            }
            scope.launch {
                if (direction == 0) {
                    offset.animateTo(0f, spring(dampingRatio = 0.72f, stiffness = 380f), initialVelocity = velocity)
                    return@launch
                }
                val outgoing = currentItem
                if (direction > 0) previous = previousNow()
                if (abs(x) <= threshold) haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                offset.animateTo(direction * stepNow, tween(Motion.Page, easing = Motion.Ease), initialVelocity = velocity)
                val restart = direction > 0 && restarts()
                if (direction < 0) next() else back()
                // « Précédent » qui recommence le titre : même pochette, on la remet simplement en place.
                if (restart) offset.snapTo(0f)
                else { leaving = outgoing; leavingSince = System.nanoTime() }
            }
        }

        val shown = leaving == null || leaving == itemId
        // Voisines : la suivante à droite, la précédente à gauche.
        if (!compact) {
            if (nextCover != null) NeighbourCover(nextCover, place, { if (shown) offset.value + step else step }, step)
            NeighbourCover(previous ?: cover, place, { if (shown) offset.value - step else -step }, step)
        }
        ArtImage(
            cover,
            Modifier.artPlace(place, shrink).graphicsLayer {
                val s = shrink.value.coerceIn(0f, 1f)
                val x = if (shown) offset.value else 0f
                translationX = x
                if (!place.full) {
                    val f = (x / width).coerceIn(-1.5f, 1.5f)
                    rotationZ = f * 7f
                    alpha = (1f - abs(f) * 0.55f).coerceIn(0f, 1f)
                }
                if (!place.full) {
                    val resting = 0.86f + 0.14f * lively
                    scaleX = resting + (1f - resting) * s
                    scaleY = scaleX
                }
                val corner = (if (place.full) 0f else 16.dp.toPx()) * (1f - s) + 10.dp.toPx() * s
                shape = RoundedCornerShape(corner)
                clip = true
            }.fadeBottom(place.full) { shrink.value }.zoom(place.full) { 1f + 0.04f * lively * (1f - shrink.value.coerceIn(0f, 1f)) },
            onSharp,
        )

        if (compact) {
            Box(
                Modifier.artPlace(place, shrink).clip(Radius.Control)
                    .semantics { contentDescription = "Afficher la pochette"; role = Role.Button }
                    .pressable(onClick = onExpand),
            )
        } else {
            Box(
                Modifier.fillMaxWidth().height(with(density) { place.art.bottom.toDp() })
                    .semantics {
                        contentDescription = "Pochette"
                        customActions = listOf(
                            CustomAccessibilityAction("Titre suivant") { next(); true },
                            CustomAccessibilityAction("Titre précédent") { back(); true },
                            CustomAccessibilityAction("Avancer de 10 secondes") { seekBy(JUMP_MS); true },
                            CustomAccessibilityAction("Reculer de 10 secondes") { seekBy(-JUMP_MS); true },
                            CustomAccessibilityAction("Ouvrir la file") { onQueue(); true },
                            CustomAccessibilityAction("Plus d'options") { menu(); true },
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
                        detectHorizontalDragGestures(
                            onDragStart = {
                                tracker.resetTracking()
                                crossed = false
                                previous = previousNow()
                                scope.launch { offset.stop() }
                            },
                            onDragEnd = { settle(tracker.calculateVelocity().x) },
                            onDragCancel = { settle(0f) },
                        ) { change, dx ->
                            change.consume()
                            tracker.addPosition(change.uptimeMillis, change.position)
                            val x = offset.value
                            // Sans titre suivant, la pochette résiste et revient.
                            val nx = x + dx * if (x + dx < 0 && !canNext) 0.3f else 1f
                            val over = abs(nx) > width * 0.28f && (nx > 0 || canNext)
                            if (over && !crossed) haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                            crossed = over
                            scope.launch { offset.snapTo(nx) }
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

/** Pochette voisine : placée à [x] du centre ; en carte, elle grandit en approchant et reste invisible tant qu'elle est loin. */
@Composable
private fun NeighbourCover(url: String?, place: ArtPlace, x: () -> Float, step: Float) {
    ArtImage(
        url,
        Modifier.artPlace(place, null).graphicsLayer {
            val pos = x()
            translationX = pos
            val near = (1f - abs(pos) / step).coerceIn(0f, 1f)
            alpha = if (place.full) (if (near > 0f) 1f else 0f) else near
            if (!place.full) { scaleX = 0.86f + 0.14f * near; scaleY = scaleX }
            shape = RoundedCornerShape(if (place.full) 0f else 16.dp.toPx())
            clip = true
        }.fadeBottom(place.full) { 0f }.zoom(place.full) { 1.04f },
    )
}

/** Place et taille entre la pochette et la vignette, d'après [shrink]. */
private fun Modifier.artPlace(place: ArtPlace, shrink: State<Float>?): Modifier = layout { measurable, constraints ->
    val r = lerp(place.art, place.thumb, shrink?.value?.coerceIn(0f, 1f) ?: 0f)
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

/** Netteté déjà connue des dernières pochettes : on ne passe pas deux fois de bord à bord à la carte. */
private val sharpness = LruCache<String, Boolean>(64)

internal fun knownSharp(url: String?): Boolean = when {
    url.isNullOrBlank() || ArtLayout.isVideoThumbnail(url) -> false
    else -> sharpness[url] ?: true
}

/** Grande image de la pochette, par-dessus la petite du mini-lecteur, déjà en mémoire, le temps qu'elle arrive. */
@Composable
private fun ArtImage(url: String?, modifier: Modifier, onSharp: (Boolean) -> Unit = {}) {
    Box(modifier.background(Ink.Elevated), contentAlignment = Alignment.Center) {
        if (url.isNullOrBlank()) { Glyph(R.drawable.ic_music_fill, tint = Ink.Tertiary, size = 96.dp); return@Box }
        val context = LocalContext.current
        val local = OfflineArt[url]
        if (local == null) AsyncImage(YtParser.resize(url, 120), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        AsyncImage(
            model = remember(url, local) { ImageRequest.Builder(context).data(local ?: YtParser.resize(url, PLAYER_ART_PX)).size(PLAYER_ART_PX).build() },
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
            onSuccess = {
                val sharp = ArtLayout.sharp(it.result.image.width, it.result.image.height)
                sharpness.put(url, sharp)
                onSharp(sharp)
            },
        )
    }
}

