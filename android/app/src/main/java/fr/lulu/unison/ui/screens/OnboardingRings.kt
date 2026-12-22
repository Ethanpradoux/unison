package fr.lulu.unison.ui.screens

import androidx.compose.animation.core.Easing
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate

/** Durée de l'arrivée des anneaux, ondes comprises. */
const val RINGS_MS = 1_800

/** Largeur du logo sur sa hauteur, sans marge. */
const val RINGS_RATIO = 56f / 40f

private val Pink = listOf(Color(0xFFFF6FB5), Color(0xFFB36BFF))
private val Blue = listOf(Color(0xFF7FD8FF), Color(0xFFFFFFFF))

/** Dépasse un peu l'arrivée avant de s'y poser. */
private val Overshoot = Easing { x -> (x - 1f).let { 1f + 2.5f * it * it * it + 1.5f * it * it } }

/** Avancement de l'étape qui va de [from] à [to] quand toute l'animation en est à [clock], de 0 à 1. */
fun stage(clock: Float, from: Float, to: Float): Float = ((clock - from) / (to - from)).coerceIn(0f, 1f)

/**
 * Les deux anneaux du logo (mêmes cotes que ic_launcher_foreground) : deux écoutes à l'unisson. Selon [clock], de 0 à
 * 1, ils arrivent chacun de leur côté, se croisent, puis des ondes partent du point de rencontre. À 1, c'est le logo.
 */
@Composable
fun UnisonRings(modifier: Modifier = Modifier, clock: () -> Float = { 1f }) {
    Canvas(modifier) {
        val t = clock()
        val unit = size.width / 56f
        fun at(x: Float, y: Float) = Offset((x - 26f) * unit, (y - 34f) * unit)
        val radius = 15f * unit
        val stroke = Stroke(5f * unit, cap = StrokeCap.Butt)
        val arrive = stage(t, 0f, 0.55f)
        val shift = (1f - Overshoot.transform(arrive)) * 60f * unit
        val alpha = (arrive * 2.5f).coerceAtMost(1f)

        wave(stage(t, 0.36f, 0.9f), at(54f, 54f), unit, Pink[1])
        wave(stage(t, 0.46f, 1f), at(54f, 54f), unit, Blue[0])

        val pink = Brush.linearGradient(Pink, at(31f, 39f), at(61f, 69f))
        val blue = Brush.linearGradient(Blue, at(47f, 39f), at(77f, 69f))
        translate(-shift) { drawCircle(pink, radius, at(46f, 54f), alpha, stroke) }
        translate(shift) { drawCircle(blue, radius, at(62f, 54f), alpha, stroke) }
        // Le rose repasse au-dessus du bleu en haut : les anneaux sont vraiment passés l'un dans l'autre.
        // Une fois opaque seulement : en transparence, le morceau redessiné se verrait.
        if (alpha >= 1f) translate(-shift) { drawArc(pink, -80f, 44f, false, at(31f, 39f), Size(radius * 2, radius * 2), alpha, stroke) }
    }
}

private fun DrawScope.wave(progress: Float, center: Offset, unit: Float, color: Color) {
    if (progress <= 0f || progress >= 1f) return
    val spread = 1f - (1f - progress) * (1f - progress)
    drawCircle(color, (9f + 32f * spread) * unit, center, alpha = 0.7f * (1f - progress), style = Stroke(unit))
}
