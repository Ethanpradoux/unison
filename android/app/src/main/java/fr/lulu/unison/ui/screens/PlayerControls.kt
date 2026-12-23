package fr.lulu.unison.ui.screens

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import fr.lulu.unison.R
import fr.lulu.unison.i18n.tr
import fr.lulu.unison.model.RepeatMode
import fr.lulu.unison.model.SessionSnapshot
import fr.lulu.unison.session.Cmd
import fr.lulu.unison.source.QualityLabel
import fr.lulu.unison.source.QualityTier
import fr.lulu.unison.ui.AppViewModel
import fr.lulu.unison.ui.LocalReduceMotion
import fr.lulu.unison.ui.components.Glyph
import fr.lulu.unison.ui.components.IconBtn
import fr.lulu.unison.ui.components.PlayPauseButton
import fr.lulu.unison.ui.components.RollingText
import fr.lulu.unison.ui.components.formatTime
import fr.lulu.unison.ui.components.pressable
import fr.lulu.unison.ui.theme.Ink
import fr.lulu.unison.ui.theme.Motion
import fr.lulu.unison.ui.theme.Radius
import fr.lulu.unison.ui.theme.Type
import kotlinx.coroutines.delay

/**
 * Position de lecture, rafraîchie toutes les [periodMs]. C'est un état : le lire dans un `draw` ou un
 * `graphicsLayer` ne redessine que ce qui en dépend, sans recomposer l'écran.
 */
@Composable
fun rememberPositionState(vm: AppViewModel, periodMs: Long = 120): State<Long> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Seulement quand l'écran est visible : app en arrière-plan ou écran éteint, plus rien n'est relu.
    return produceState(vm.positionMs(), lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) { value = vm.positionMs(); delay(periodMs) }
        }
    }
}

/** Durée du titre en cours ; ne recompose que lorsqu'elle change (quand le titre est chargé). */
@Composable
fun rememberDuration(vm: AppViewModel): Long {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val duration by produceState(vm.durationMs(), lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) { value = vm.durationMs(); delay(500) }
        }
    }
    return duration
}

/** Bouton du bas du lecteur : icône et libellé, tous de la même largeur. */
@Composable
internal fun PlayerTab(@DrawableRes icon: Int, label: String, active: Boolean, modifier: Modifier = Modifier, tint: Color? = null, onClick: () -> Unit) {
    val color = tint ?: if (active) Ink.Primary else Ink.Secondary
    Column(
        modifier.clip(Radius.Item).background(if (active) Ink.FillStrong else Color.Transparent)
            .semantics(mergeDescendants = true) { role = Role.Button; selected = active }
            .pressable(onClick = onClick).padding(horizontal = 4.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Glyph(icon, tint = color, size = 22.dp)
        Spacer(Modifier.height(4.dp))
        // Le nombre de personnes dans la session roule quand quelqu'un arrive ou part.
        RollingText(label, style = Type.Caption, color = color, maxLines = 1)
    }
}

/** Barre de progression : on peut la toucher ou la faire glisser pour se déplacer dans le titre. */
@Composable
fun SeekBar(vm: AppViewModel, modifier: Modifier = Modifier) {
    val player by vm.player.collectAsStateWithLifecycle()
    val position = rememberPositionState(vm, 120)
    val duration = rememberDuration(vm)
    // Le texte ne change qu'à chaque seconde : seul lui se recompose, la barre est redessinée à part.
    val second by remember { derivedStateOf { position.value / 1000 } }
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    // Le titre a changé sous le doigt : la position visée était celle de l'autre.
    val current by vm.currentItem.collectAsStateWithLifecycle()
    LaunchedEffect(current?.uid) { dragging = false }
    // La barre s'épaissit sous le doigt, avec un léger rebond.
    val thickness by animateDpAsState(
        if (dragging) 12.dp else 6.dp,
        if (LocalReduceMotion.current) snap() else spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "bar",
    )
    val enabled = duration > 0
    val haptics = LocalHapticFeedback.current
    // Crans haptiques : au début du glisser et en touchant le début ou la fin du titre.
    var atEdge by remember { mutableStateOf(false) }
    fun dragTo(fraction: Float) {
        dragFraction = fraction
        val edge = fraction <= 0f || fraction >= 1f
        if (edge && !atEdge) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        atEdge = edge
    }

    Column(modifier.fillMaxWidth()) {
        Box(
            Modifier.fillMaxWidth().height(28.dp)
                .semantics {
                    contentDescription = tr(R.string.position_in_track)
                    if (enabled) {
                        val at = (second * 1000).coerceIn(0, duration)
                        stateDescription = tr(R.string.of, formatTime(at), formatTime(duration))
                        progressBarRangeInfo = ProgressBarRangeInfo(at.toFloat(), 0f..duration.toFloat())
                        setProgress { vm.send(Cmd.Seek(it.toLong().coerceIn(0, duration))); true }
                    }
                }
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    detectTapGestures { o -> vm.send(Cmd.Seek(((o.x / size.width).coerceIn(0f, 1f) * vm.durationMs()).toLong())) }
                }
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { o ->
                            dragging = true
                            haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                            atEdge = false
                            dragTo((o.x / size.width).coerceIn(0f, 1f))
                        },
                        onDragEnd = { if (dragging) vm.send(Cmd.Seek((dragFraction * vm.durationMs()).toLong())); dragging = false },
                        onDragCancel = { dragging = false },
                    ) { change, _ -> dragTo((change.position.x / size.width).coerceIn(0f, 1f)) }
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxWidth().height(thickness)) {
                val fraction = when {
                    dragging -> dragFraction
                    duration > 0 -> (position.value.toFloat() / duration).coerceIn(0f, 1f)
                    else -> 0f
                }
                val r = CornerRadius(size.height / 2)
                drawRoundRect(Color.White.copy(alpha = 0.24f), cornerRadius = r)
                drawRoundRect(Color.White.copy(alpha = 0.92f), size = Size(size.width * fraction, size.height), cornerRadius = r)
            }
        }
        Box(Modifier.fillMaxWidth()) {
            val shownMs = if (dragging) (dragFraction * duration).toLong() else (second * 1000).coerceAtMost(if (duration > 0) duration else Long.MAX_VALUE)
            Text(formatTime(shownMs), style = Type.Time, color = Ink.Secondary, modifier = Modifier.align(Alignment.CenterStart))
            QualityBadge(player.quality, player.format, player.upgrading, Modifier.align(Alignment.Center))
            Text(if (duration > 0) "−" + formatTime(duration - shownMs) else "–:––", style = Type.Time, color = Ink.Secondary, modifier = Modifier.align(Alignment.CenterEnd))
        }
    }
}

/**
 * Libellé de qualité entre les deux horodatages : « Sans perte », « Haute résolution », « Dolby Atmos » ou
 * « Haute qualité », d'après ce que le décodeur reçoit. Rien pour une qualité standard ou inconnue.
 * Pendant la bascule de YouTube Music vers la source choisie : « Augmentation de la qualité ».
 * Un reflet balaie les libellés sans perte (dessiné à chaque image sans recomposer).
 */
@Composable
private fun QualityBadge(tier: QualityTier?, format: String?, upgrading: Boolean, modifier: Modifier = Modifier) {
    AnimatedContent(
        if (upgrading) null to true else tier to false, modifier = modifier,
        transitionSpec = { fadeIn(tween(Motion.Slow, easing = Motion.Ease)) togetherWith fadeOut(tween(Motion.Fast)) },
        label = "qualité",
    ) { (t, up) ->
        if (t == null && !up) { Spacer(Modifier.height(16.dp)); return@AnimatedContent }
        val label = t?.label ?: QualityLabel.UPGRADING
        val premium = t != QualityTier.HIGH
        val sweep = premium && !LocalReduceMotion.current
        val shimmer = rememberInfiniteTransition(label = "reflet")
        val phase = shimmer.animateFloat(0f, 1f, infiniteRepeatable(tween(3_000, easing = LinearEasing)), label = "phase")
        Row(
            Modifier
                .semantics { contentDescription = if (up) label else listOfNotNull(label, format).joinToString(", ") }
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen; alpha = if (premium) 0.7f else 0.5f }
                .drawWithContent {
                    drawContent()
                    if (!sweep) return@drawWithContent
                    val band = size.width * 0.6f
                    val x = -band + (size.width + 2 * band) * phase.value
                    drawRect(
                        Brush.horizontalGradient(listOf(Color.Transparent, Color.White, Color.Transparent), startX = x, endX = x + band),
                        blendMode = BlendMode.SrcAtop,
                    )
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Glyph(if (premium) R.drawable.ic_sparkles_fill else R.drawable.ic_headphone_line, tint = Ink.Primary, size = 12.dp)
            Spacer(Modifier.width(4.dp))
            Text(label, style = Type.Time.copy(fontWeight = androidx.compose.ui.text.font.FontWeight(600)), color = Ink.Primary)
        }
    }
}

@Composable
internal fun Transport(vm: AppViewModel, snap: SessionSnapshot, modifier: Modifier = Modifier) {
    val player by vm.player.collectAsStateWithLifecycle()
    val has = snap.anchor.item != null
    Row(
        modifier.fillMaxWidth().padding(horizontal = 18.dp),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
    ) {
        ModeBtn(R.drawable.ic_shuffle_line, if (snap.shuffle) stringResource(R.string.turn_off_shuffle) else stringResource(R.string.turn_on_shuffle), snap.shuffle, vm::toggleShuffle)
        IconBtn(R.drawable.ic_prev_fill, stringResource(R.string.previous), { vm.send(Cmd.Previous) }, size = 60.dp, iconSize = 40.dp, enabled = has)
        PlayPauseButton(
            playing = snap.anchor.playing,
            buffering = player.buffering && snap.anchor.playing,
            onClick = vm::togglePlay,
            modifier = Modifier.size(76.dp),
            iconSize = 56.dp,
            enabled = has || snap.queue.isNotEmpty(),
        )
        IconBtn(R.drawable.ic_next_fill, stringResource(R.string.next_track_button), { vm.send(Cmd.Skip) }, size = 60.dp, iconSize = 40.dp, enabled = has)
        val icon = if (snap.repeat == RepeatMode.ONE) R.drawable.ic_repeat_one_line else R.drawable.ic_repeat_line
        ModeBtn(icon, stringResource(R.string.repeat), snap.repeat != RepeatMode.OFF, {
            val next = RepeatMode.entries[(snap.repeat.ordinal + 1) % RepeatMode.entries.size]
            vm.send(Cmd.SetRepeat(next))
            vm.toast(when (next) { RepeatMode.OFF -> tr(R.string.repeat_off); RepeatMode.ALL -> tr(R.string.repeat_queue); RepeatMode.ONE -> tr(R.string.repeat_this_track) })
        })
    }
}

/** Bouton de mode (aléatoire, répétition) : teinté et marqué d'une pastille quand il est actif. */
@Composable
private fun ModeBtn(icon: Int, label: String, on: Boolean, onClick: () -> Unit) {
    Box(contentAlignment = Alignment.BottomCenter) {
        IconBtn(icon, label, onClick, tint = if (on) Ink.Accent else Ink.Secondary)
        if (on) Box(Modifier.padding(bottom = 2.dp).size(4.dp).clip(CircleShape).background(Ink.Accent))
    }
}

/** Interrupteur discret. */
@Composable
fun Toggle(on: Boolean, modifier: Modifier = Modifier) {
    val x by animateFloatAsState(if (on) 1f else 0f, spring(dampingRatio = 0.8f, stiffness = 500f), label = "toggle")
    Box(modifier.size(width = 44.dp, height = 26.dp).clip(Radius.Pill).background(if (on) Ink.Accent else Ink.FillStrong)) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.height / 2 - 3.dp.toPx()
            drawCircle(if (on) Color.Black else Color.White, r, Offset(size.height / 2 + (size.width - size.height) * x, size.height / 2))
        }
    }
}
