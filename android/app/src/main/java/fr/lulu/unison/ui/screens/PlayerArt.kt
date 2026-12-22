package fr.lulu.unison.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import fr.lulu.unison.ui.LocalReduceMotion
import fr.lulu.unison.ui.components.Cover
import fr.lulu.unison.ui.theme.Motion
import fr.lulu.unison.ui.theme.Radius
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Pochette qu'on fait glisser pour changer de titre : vers la gauche le suivant, vers la droite le précédent.
 * Elle suit le doigt (avec un léger basculement), part au-delà d'un seuil ou d'un geste vif, et revient en
 * ressort sinon. Le glissement vertical reste à l'écran parent, qui ferme le lecteur.
 */
@Composable
internal fun ArtPage(
    cover: String?,
    playing: Boolean,
    nextCover: String?,
    hasNext: Boolean,
    previousCover: () -> String?,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
) {
    // En pause, la pochette se réduit et revient en ressort souple à la reprise.
    val reduce = LocalReduceMotion.current
    val scale by animateFloatAsState(
        if (playing) 1f else 0.86f,
        if (reduce) snap() else spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessLow),
        label = "art",
    )
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    var previous by remember { mutableStateOf<String?>(null) }
    // Pochette qui sortait quand le geste a abouti : tant que la session n'a pas changé de titre, on la garde hors champ.
    var leaving by remember { mutableStateOf<String?>(null) }
    var leavingSince by remember { mutableLongStateOf(0L) }
    val currentCover by rememberUpdatedState(cover)
    val canNext by rememberUpdatedState(hasNext)

    // Le nouveau titre est arrivé : la pochette voisine, déjà au centre, devient la pochette courante sans saut.
    LaunchedEffect(cover) {
        if (leaving != null && leaving != cover) { offset.snapTo(0f); leaving = null }
    }
    // Garde-fou : si la session ne suit pas (titre identique, commande perdue), la pochette revient.
    LaunchedEffect(leavingSince) {
        if (leaving == null) return@LaunchedEffect
        delay(1_500)
        if (leaving != null) { leaving = null; offset.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 300f)) }
    }

    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
        val side = minOf(maxWidth, maxHeight)
        val width = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        // Distance entre deux pochettes : la voisine entre par le bord de l'écran.
        val step = width + with(LocalDensity.current) { 56.dp.toPx() }
        val tracker = remember { VelocityTracker() }
        var crossed by remember { mutableStateOf(false) }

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
                val outgoing = currentCover
                val sameCover = direction > 0 && previous == outgoing
                if (crossed.not()) haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                offset.animateTo(direction * step, tween(Motion.Page, easing = Motion.Ease), initialVelocity = velocity)
                if (direction < 0) onNext() else onPrevious()
                // « Précédent » qui recommence le titre : même pochette, on la remet simplement en place.
                if (sameCover) offset.snapTo(0f)
                else { leaving = outgoing; leavingSince = System.nanoTime() }
            }
        }

        Box(
            Modifier.fillMaxSize().pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = {
                        tracker.resetTracking()
                        crossed = false
                        previous = previousCover()
                        scope.launch { offset.stop() }
                    },
                    onDragEnd = { settle(tracker.calculateVelocity().x) },
                    onDragCancel = { settle(0f) },
                ) { change, dx ->
                    change.consume()
                    tracker.addPosition(change.uptimeMillis, change.position)
                    val x = offset.value
                    // Sans titre suivant, la pochette résiste et revient.
                    val resist = if (x + dx < 0 && !canNext) 0.3f else 1f
                    val nx = x + dx * resist
                    val over = abs(nx) > width * 0.28f && (nx > 0 || canNext)
                    if (over && !crossed) haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                    crossed = over
                    scope.launch { offset.snapTo(nx) }
                }
            },
            contentAlignment = Alignment.Center,
        ) {
            val shown = leaving == null || leaving == cover
            // Voisines : la suivante à droite, la précédente à gauche, qui grandissent en approchant du centre.
            if (nextCover != null) NeighbourCover(nextCover, side, { if (shown) offset.value + step else step }, step)
            NeighbourCover(previous ?: cover, side, { if (shown) offset.value - step else -step }, step)
            Cover(
                cover, side,
                Modifier.graphicsLayer {
                    val x = if (shown) offset.value else 0f
                    val f = (x / width).coerceIn(-1.5f, 1.5f)
                    translationX = x
                    rotationZ = f * 7f
                    alpha = (1f - abs(f) * 0.55f).coerceIn(0f, 1f)
                    scaleX = scale; scaleY = scale
                },
                shape = Radius.Art,
            )
        }
    }
}

/** Pochette voisine : placée à [x] du centre, invisible tant qu'elle est loin. */
@Composable
private fun NeighbourCover(url: String?, side: Dp, x: () -> Float, step: Float) {
    Cover(
        url, side,
        Modifier.graphicsLayer {
            val pos = x()
            val near = (1f - abs(pos) / step).coerceIn(0f, 1f)
            translationX = pos
            alpha = near
            val s = 0.86f + 0.14f * near
            scaleX = s; scaleY = s
        },
        shape = Radius.Art,
    )
}
