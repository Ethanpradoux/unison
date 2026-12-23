package fr.lulu.unison.ui.screens

import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.lulu.unison.BuildConfig
import fr.lulu.unison.R
import fr.lulu.unison.i18n.tr
import fr.lulu.unison.i18n.trn
import fr.lulu.unison.ui.AppViewModel
import fr.lulu.unison.ui.LocalBottomInset
import fr.lulu.unison.ui.LocalNav
import fr.lulu.unison.ui.LocalReduceMotion
import fr.lulu.unison.ui.WrappedEntry
import fr.lulu.unison.ui.components.Cover
import fr.lulu.unison.ui.components.GlassButton
import fr.lulu.unison.ui.components.Glyph
import fr.lulu.unison.ui.components.IconBtn
import fr.lulu.unison.ui.components.Notice
import fr.lulu.unison.ui.components.PrimaryButton
import fr.lulu.unison.ui.components.Spinner
import fr.lulu.unison.ui.components.TopBar
import fr.lulu.unison.ui.components.pressable
import fr.lulu.unison.ui.theme.Ink
import fr.lulu.unison.ui.theme.Radius
import fr.lulu.unison.ui.theme.Space
import fr.lulu.unison.ui.theme.Type
import fr.lulu.unison.wrapped.Persona
import fr.lulu.unison.wrapped.Wrapped
import fr.lulu.unison.wrapped.WrappedPeriod
import fr.lulu.unison.wrapped.WrappedShare
import fr.lulu.unison.wrapped.WrappedStats
import java.time.DayOfWeek

/** Ouvre la feuille de partage Android avec l'invitation au quiz de ce Wrapped. */
fun shareWrappedQuiz(context: android.content.Context, vm: AppViewModel, w: Wrapped) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, WrappedShare.message(vm.wrappedCard(w)))
    }
    context.startActivity(Intent.createChooser(send, tr(R.string.challenge_my_friends)))
}

private val Gradients = listOf(
    listOf(Color(0xFF7C3AED), Color(0xFFEC4899)),
    listOf(Color(0xFF0EA5E9), Color(0xFF6366F1)),
    listOf(Color(0xFF14B8A6), Color(0xFF84CC16)),
    listOf(Color(0xFFF97316), Color(0xFFEF4444)),
)

private fun gradientFor(period: WrappedPeriod) = Gradients[((period.month ?: 0) + period.year) % Gradients.size]

private fun title(period: WrappedPeriod) = if (period.isYear) tr(R.string.your, period.year) else period.label.replaceFirstChar { it.uppercase() }

// --- Liste ---

@Composable
fun WrappedListScreen(vm: AppViewModel) {
    val nav = LocalNav.current
    val home by vm.wrappedHome.collectAsStateWithLifecycle()
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar(stringResource(R.string.wrapped), onBack = nav.back)
        if (home.entries.isEmpty()) {
            Notice(
                stringResource(R.string.no_wrapped_yet),
                detail = stringResource(R.string.listen_to_music_with_unison_your),
                icon = R.drawable.ic_sparkles_line,
            )
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = Space.Gutter, end = Space.Gutter, bottom = LocalBottomInset.current + 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(home.entries, key = { it.period.key }) { e -> WrappedCardRow(e) { nav.wrappedStory(e.period.key) } }
                item(key = "clear") {
                    Column(Modifier.fillMaxWidth().padding(top = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        GlassButton(
                            if (confirmClear) stringResource(R.string.tap_again_to_erase) else stringResource(R.string.erase_wrapped_data),
                            { if (confirmClear) { vm.clearWrappedData(); confirmClear = false } else confirmClear = true },
                            tint = if (confirmClear) Ink.Danger else Ink.Secondary,
                        )
                        if (confirmClear) {
                            Text(
                                if (BuildConfig.FOSS) stringResource(R.string.erase_history_phone)
                                else stringResource(R.string.erase_history_phone_and_account),
                                style = Type.Caption, color = Ink.Secondary, textAlign = TextAlign.Center,
                                modifier = Modifier.padding(top = 10.dp, start = 24.dp, end = 24.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WrappedCardRow(e: WrappedEntry, onClick: () -> Unit) {
    val colors = gradientFor(e.period)
    Box(
        Modifier.fillMaxWidth().height(if (e.period.isYear) 112.dp else 84.dp).clip(Radius.Panel)
            .background(Brush.linearGradient(if (e.ready) colors else colors.map { it.copy(alpha = 0.45f) }))
            .pressable(scale = 0.98f, onClick = onClick),
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title(e.period), style = if (e.period.isYear) Type.Section else Type.Title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    when {
                        !e.ready && e.period.isYear -> stringResource(R.string.preview_the_full_wrapped_arrives_on)
                        !e.ready -> stringResource(R.string.preview_the_full_wrapped_arrives_on_the)
                        else -> WrappedStats.playsLabel(e.plays)
                    },
                    style = Type.Body, color = Color.White.copy(alpha = 0.85f), maxLines = 2,
                )
            }
            if (e.ready && !e.seen) {
                Text(
                    stringResource(R.string.new_label), style = Type.Caption, color = Color.Black,
                    modifier = Modifier.clip(Radius.Pill).background(Color.White).padding(horizontal = 10.dp, vertical = 4.dp),
                )
            } else {
                Glyph(R.drawable.ic_right_line, tint = Color.White.copy(alpha = 0.8f), size = 20.dp)
            }
        }
    }
}

// --- Story ---

private enum class Slide { Intro, Minutes, TopArtist, Artists, TopTrack, Tracks, Hours, Days, Discover, Months, Persona, Final }

private const val SLIDE_MS = 6_500

private fun slidesOf(w: Wrapped): List<Slide> = buildList {
    add(Slide.Intro); add(Slide.Minutes); add(Slide.TopArtist)
    if (w.topArtists.size >= 2) add(Slide.Artists)
    add(Slide.TopTrack)
    if (w.topTracks.size >= 2) add(Slide.Tracks)
    add(Slide.Hours); add(Slide.Days)
    if (w.newArtists > 0) add(Slide.Discover)
    if (w.period.isYear) add(Slide.Months)
    add(Slide.Persona); add(Slide.Final)
}

private fun palette(slide: Slide) = when (slide) {
    Slide.Intro -> WrappedPalette.Intro
    Slide.Minutes -> WrappedPalette.Minutes
    Slide.TopArtist, Slide.Artists -> WrappedPalette.Artist
    Slide.TopTrack, Slide.Tracks -> WrappedPalette.Tracks
    Slide.Hours, Slide.Months -> WrappedPalette.Hours
    Slide.Days -> WrappedPalette.Days
    Slide.Discover -> WrappedPalette.Discover
    Slide.Persona -> WrappedPalette.Persona
    Slide.Final -> WrappedPalette.Final
}

/**
 * Un Wrapped en pages plein écran, à la manière des stories : une barre par page en haut, un toucher à droite
 * passe à la suivante, à gauche revient, un doigt posé met en pause. Les pages défilent seules.
 */
@Composable
fun WrappedStoryScreen(key: String, vm: AppViewModel) {
    val nav = LocalNav.current
    var wrapped by remember(key) { mutableStateOf<Wrapped?>(null) }
    var loaded by remember(key) { mutableStateOf(false) }
    LaunchedEffect(key) {
        wrapped = vm.wrapped(key)
        loaded = true
        vm.markWrappedSeen(key)
    }
    val w = wrapped
    when {
        w != null -> Story(w, vm)
        !loaded -> Box(Modifier.fillMaxSize().statusBarsPadding(), contentAlignment = Alignment.Center) { Spinner() }
        else -> Column(Modifier.fillMaxSize().statusBarsPadding()) {
            TopBar(stringResource(R.string.wrapped), onBack = nav.back)
            Notice(stringResource(R.string.not_enough_plays), detail = stringResource(R.string.it_takes_at_least_plays_over_the, WrappedStats.MIN_PLAYS), icon = R.drawable.ic_sparkles_line)
        }
    }
}

@Composable
private fun Story(w: Wrapped, vm: AppViewModel) {
    val nav = LocalNav.current
    val context = LocalContext.current
    val reduce = LocalReduceMotion.current
    val slides = remember(w) { slidesOf(w) }
    var index by rememberSaveable(w.period.key) { mutableStateOf(0) }
    var paused by remember { mutableStateOf(false) }
    val progress = remember { Animatable(0f) }
    var shownIndex by remember { mutableIntStateOf(-1) }
    val last = slides.lastIndex

    // Une seule coroutine mène la page en cours : remise à zéro au changement de page, reprise après une pause.
    LaunchedEffect(index, paused) {
        if (shownIndex != index) { progress.snapTo(0f); shownIndex = index }
        if (!paused && index < last) {
            progress.animateTo(1f, tween((SLIDE_MS * (1f - progress.value)).toInt().coerceAtLeast(1), easing = LinearEasing))
            index += 1
        }
    }

    val slide = slides[index.coerceIn(0, last)]
    Box(
        Modifier.fillMaxSize().pointerInput(last) {
            detectTapGestures(
                onPress = { paused = true; tryAwaitRelease(); paused = false },
                // Maintenir met en pause : sans ceci, relâcher compterait comme un appui et changerait de page.
                onLongPress = {},
                onTap = { at -> if (at.x < size.width * 0.3f) index = (index - 1).coerceAtLeast(0) else index = (index + 1).coerceAtMost(last) },
            )
        },
    ) {
        AuroraBackground(palette(slide))
        AnimatedContent(
            targetState = index,
            modifier = Modifier.fillMaxSize(),
            transitionSpec = {
                if (reduce) EnterTransition.None togetherWith ExitTransition.None
                else {
                    val forward = targetState > initialState
                    (fadeIn(tween(380)) + slideInHorizontally(tween(420)) { if (forward) it / 4 else -it / 4 }) togetherWith
                        (fadeOut(tween(220)) + slideOutHorizontally(tween(320)) { if (forward) -it / 4 else it / 4 })
                }
            },
            label = "page",
        ) { i ->
            SlideContent(slides[i.coerceIn(0, last)], w, vm, onQuiz = { nav.quiz(WrappedShare.encode(vm.wrappedCard(w))) }, onShare = { shareWrappedQuiz(context, vm, w) }, onClose = nav.back)
        }
        // Barre de progression et fermeture, par-dessus.
        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                slides.indices.forEach { i ->
                    Box(Modifier.weight(1f).height(3.dp).clip(Radius.Pill).background(Color.White.copy(alpha = 0.28f))) {
                        val fill = when { i < index -> 1f; i == index -> if (index == last) 1f else progress.value; else -> 0f }
                        Box(Modifier.fillMaxWidth(fill.coerceIn(0f, 1f)).fillMaxSize().background(Color.White))
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.unison_wrapped), style = Type.Caption, color = Color.White.copy(alpha = 0.75f), modifier = Modifier.weight(1f).padding(start = 6.dp))
                IconBtn(R.drawable.ic_close_line, stringResource(R.string.close), nav.back, tint = Color.White)
            }
        }
    }
}

@Composable
private fun SlideContent(slide: Slide, w: Wrapped, vm: AppViewModel, onQuiz: () -> Unit, onShare: () -> Unit, onClose: () -> Unit) {
    val inset = LocalBottomInset.current
    Box(Modifier.fillMaxSize()) {
        if (slide == Slide.Intro || slide == Slide.Discover || slide == Slide.Persona) Sparkles(Modifier.fillMaxSize(), seed = slide.ordinal + 3)
        if (slide == Slide.Final) Confetti()
        Column(
            Modifier.fillMaxSize().statusBarsPadding().padding(top = 64.dp, bottom = inset + 12.dp).padding(horizontal = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            when (slide) {
                Slide.Intro -> IntroSlide(w)
                Slide.Minutes -> MinutesSlide(w)
                Slide.TopArtist -> TopArtistSlide(w)
                Slide.Artists -> ArtistsSlide(w)
                Slide.TopTrack -> TopTrackSlide(w)
                Slide.Tracks -> TracksSlide(w)
                Slide.Hours -> HoursSlide(w)
                Slide.Days -> DaysSlide(w)
                Slide.Discover -> DiscoverSlide(w)
                Slide.Months -> MonthsSlide(w)
                Slide.Persona -> PersonaSlide(w)
                Slide.Final -> FinalSlide(w, onQuiz, onShare, onClose)
            }
        }
    }
}

private val Centered = TextAlign.Center

@Composable
private fun Kicker(text: String, delayMs: Int = 0) =
    Reveal(delayMs) { Text(text, style = WrappedType.Lead, color = WrappedSoft, textAlign = Centered) }

@Composable
private fun IntroSlide(w: Wrapped) {
    Reveal(0) { Text(if (w.period.isYear) stringResource(R.string.your_year) else stringResource(R.string.your_month), style = Type.Label, color = WrappedSoft) }
    Spacer(Modifier.height(10.dp))
    Reveal(250) { Text(stringResource(R.string.in_music), style = WrappedType.Mid, color = Color.White) }
    Spacer(Modifier.height(18.dp))
    Reveal(650) { Text(w.period.short.replaceFirstChar { it.uppercase() }, style = WrappedType.Display, color = Color.White, textAlign = Centered) }
    if (!w.period.isYear) Reveal(900) { Text("${w.period.year}", style = WrappedType.Big, color = WrappedSoft) }
    Spacer(Modifier.height(36.dp))
    val pulse by rememberInfiniteTransition(label = "souffle").animateFloat(0.4f, 1f, infiniteRepeatable(tween(1_100), androidx.compose.animation.core.RepeatMode.Reverse), label = "alpha")
    Reveal(1500) { Text(stringResource(R.string.tap_to_continue), style = Type.Body, color = Color.White, modifier = Modifier.graphicsLayer { alpha = pulse }) }
}

@Composable
private fun MinutesSlide(w: Wrapped) {
    Kicker(stringResource(R.string.in_you_listened_to, w.period.short))
    Spacer(Modifier.height(10.dp))
    CountUp(w.minutes, WrappedType.Display.copy(fontSize = 72.sp))
    Reveal(700) { Text(stringResource(R.string.minutes_of_music), style = WrappedType.Mid, color = Color.White, textAlign = Centered) }
    Spacer(Modifier.height(22.dp))
    Reveal(2_100) { Text(WrappedStats.funFact(w.minutes), style = WrappedType.Lead, color = WrappedSoft, textAlign = Centered) }
    Spacer(Modifier.height(10.dp))
    Reveal(2_500) {
        Text(
            "${WrappedStats.playsLabel(w.plays)} · ${trn(R.plurals.n_different_tracks, w.distinctTracks)}",
            style = Type.Body, color = WrappedSoft, textAlign = Centered,
        )
    }
}

@Composable
private fun TopArtistSlide(w: Wrapped) {
    val a = w.topArtists.first()
    Kicker(if (w.period.isYear) stringResource(R.string.your_artist_of_the_year) else stringResource(R.string.your_artist_of_the_month))
    Spacer(Modifier.height(22.dp))
    Reveal(300) {
        Box(contentAlignment = Alignment.Center) {
            SpinningRing(236.dp, listOf(Color(0xFFFF9F43), Color(0xFFFF4FA3), Color(0xFFFFD93D)))
            Cover(a.cover, 200.dp, shape = CircleShape)
        }
    }
    Spacer(Modifier.height(24.dp))
    Reveal(900) { Text(a.name, style = WrappedType.Big, color = Color.White, textAlign = Centered, maxLines = 2, overflow = TextOverflow.Ellipsis) }
    Spacer(Modifier.height(8.dp))
    Reveal(1_300) { Text("${WrappedStats.playsLabel(a.plays)} · ${spaced(a.minutes)} min", style = WrappedType.Lead, color = WrappedSoft) }
}

@Composable
private fun ArtistsSlide(w: Wrapped) {
    Kicker(stringResource(R.string.your_top_artists))
    Spacer(Modifier.height(20.dp))
    w.topArtists.forEachIndexed { i, a ->
        Reveal(250 + i * 220, rise = 36.dp, modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${i + 1}", style = WrappedType.Big, color = if (i == 0) Color.White else WrappedSoft, modifier = Modifier.width(44.dp))
                Cover(a.cover, 56.dp, shape = CircleShape)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(a.name, style = Type.Title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(WrappedStats.playsLabel(a.plays), style = Type.Body, color = WrappedSoft)
                }
            }
        }
    }
}

@Composable
private fun TopTrackSlide(w: Wrapped) {
    val t = w.topTracks.first()
    Kicker(stringResource(R.string.the_track_you_couldnt_let_go_of))
    Spacer(Modifier.height(22.dp))
    Reveal(300) { Cover(t.track.cover, 230.dp, shape = RoundedCornerShape(20.dp)) }
    Spacer(Modifier.height(22.dp))
    Reveal(800) { Text(t.track.title, style = WrappedType.Mid, color = Color.White, textAlign = Centered, maxLines = 2, overflow = TextOverflow.Ellipsis) }
    Reveal(1_000) { Text(t.track.artist, style = WrappedType.Lead, color = WrappedSoft, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    Spacer(Modifier.height(14.dp))
    Reveal(1_300) {
        Text(
            trn(R.plurals.n_times, t.plays), style = Type.Label, color = Color.Black,
            modifier = Modifier.clip(Radius.Pill).background(Color.White).padding(horizontal = 14.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun TracksSlide(w: Wrapped) {
    Kicker(stringResource(R.string.your_favorite_tracks))
    Spacer(Modifier.height(20.dp))
    w.topTracks.forEachIndexed { i, t ->
        Reveal(250 + i * 220, rise = 36.dp, modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${i + 1}", style = WrappedType.Big, color = if (i == 0) Color.White else WrappedSoft, modifier = Modifier.width(44.dp))
                Cover(t.track.cover, 56.dp, shape = RoundedCornerShape(10.dp))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(t.track.title, style = Type.Title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${t.track.artist} · ${t.plays}×", style = Type.Body, color = WrappedSoft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun HoursSlide(w: Wrapped) {
    Kicker(stringResource(R.string.you_mostly_listen))
    Spacer(Modifier.height(8.dp))
    Reveal(300) { Text(WrappedStats.hourLabel(w.peakHour), style = WrappedType.Display, color = Color.White) }
    Reveal(550) { Text(WrappedStats.dayPart(w.peakHour).label, style = WrappedType.Mid, color = Color.White) }
    Spacer(Modifier.height(30.dp))
    BarChart(
        w.hours.map { it.toLong() }, highlight = w.peakHour, accent = Color(0xFFC86BFF), modifier = Modifier.fillMaxWidth(), height = 170.dp,
        labels = { if (it % 6 == 0) "${it}h" else null },
    )
}

@Composable
private fun DaysSlide(w: Wrapped) {
    Kicker(stringResource(R.string.your_favorite_day))
    Spacer(Modifier.height(8.dp))
    Reveal(300) { Text(WrappedStats.dayName(w.peakWeekday).replaceFirstChar { it.uppercase() }, style = WrappedType.Display.copy(fontSize = 52.sp), color = Color.White) }
    Spacer(Modifier.height(26.dp))
    BarChart(
        w.weekdays.map { it.toLong() }, highlight = w.peakWeekday.value - 1, accent = Color(0xFFFFD93D), modifier = Modifier.fillMaxWidth(), height = 130.dp,
        labels = { WrappedStats.dayInitial(DayOfWeek.of(it + 1)) },
    )
    Spacer(Modifier.height(26.dp))
    Reveal(1_400) { Text(trn(R.plurals.n_days_of_listening, w.activeDays), style = WrappedType.Lead, color = Color.White, textAlign = Centered) }
    if (w.longestStreak >= 2) Reveal(1_650) { Text(stringResource(R.string.your_longest_streak_days_in_a_row, w.longestStreak), style = Type.Body, color = WrappedSoft, textAlign = Centered) }
    w.busiestDay?.let { d ->
        Reveal(1_900) {
            Text(
                stringResource(R.string.record_min, WrappedPeriod.day(d), spaced(w.busiestDayMinutes)),
                style = Type.Body, color = WrappedSoft, textAlign = Centered,
            )
        }
    }
}

@Composable
private fun DiscoverSlide(w: Wrapped) {
    Kicker(stringResource(R.string.your_curiosity_led_you_to))
    Spacer(Modifier.height(10.dp))
    CountUp(w.newArtists.toLong(), WrappedType.Display.copy(fontSize = 84.sp))
    Reveal(700) { Text(trn(R.plurals.n_new_artists, w.newArtists), style = WrappedType.Mid, color = Color.White) }
    Spacer(Modifier.height(18.dp))
    Reveal(1_900) { Text(trn(R.plurals.n_out_of_artists_you_listened_to, w.distinctArtists, w.period.during), style = WrappedType.Lead, color = WrappedSoft, textAlign = Centered) }
}

@Composable
private fun MonthsSlide(w: Wrapped) {
    val best = w.monthlyMinutes.indices.maxByOrNull { w.monthlyMinutes[it] } ?: 0
    Kicker(stringResource(R.string.your_golden_month))
    Spacer(Modifier.height(8.dp))
    Reveal(300) { Text(WrappedPeriod.monthName(best + 1).replaceFirstChar { it.uppercase() }, style = WrappedType.Display.copy(fontSize = 52.sp), color = Color.White) }
    Reveal(600) { Text(stringResource(R.string.minutes, spaced(w.monthlyMinutes[best])), style = WrappedType.Lead, color = WrappedSoft) }
    Spacer(Modifier.height(26.dp))
    BarChart(
        w.monthlyMinutes, highlight = best, accent = Color(0xFF3EC5FF), modifier = Modifier.fillMaxWidth(), height = 150.dp,
        labels = { WrappedStats.monthInitial(it + 1) },
    )
}

@Composable
private fun PersonaSlide(w: Wrapped) {
    val p = w.persona
    Kicker(stringResource(R.string.your_listener_profile))
    Spacer(Modifier.height(24.dp))
    val spin by rememberInfiniteTransition(label = "etoile").animateFloat(0f, 360f, infiniteRepeatable(tween(14_000, easing = LinearEasing)), label = "angle")
    Reveal(300) { Glyph(R.drawable.ic_sparkles_fill, Modifier.graphicsLayer { rotationZ = spin }, tint = Color.White, size = 72.dp) }
    Spacer(Modifier.height(20.dp))
    Reveal(800) { Text(p.title, style = WrappedType.Big, color = Color.White, textAlign = Centered) }
    Spacer(Modifier.height(12.dp))
    Reveal(1_200) { Text(p.tagline, style = WrappedType.Lead, color = WrappedSoft, textAlign = Centered) }
}

@Composable
private fun FinalSlide(w: Wrapped, onQuiz: () -> Unit, onShare: () -> Unit, onClose: () -> Unit) {
    val a = w.topArtists.first()
    Reveal(0, modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().clip(Radius.Panel).background(Color.Black.copy(alpha = 0.35f)).border(0.5.dp, Color.White.copy(alpha = 0.25f), Radius.Panel).padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.my_wrapped_of_period, w.period.label), style = Type.Label, color = WrappedSoft)
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Cover(a.cover, 64.dp, shape = CircleShape)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(a.name, style = Type.Title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(R.string.artist_no_1), style = Type.Body, color = WrappedSoft)
                }
            }
            Spacer(Modifier.height(12.dp))
            w.topTracks.take(3).forEachIndexed { i, t ->
                Text("${i + 1}  ${t.track.title}", style = Type.Body, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp))
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${spaced(w.minutes)} min", style = Type.Label, color = Color.White)
                Text(w.persona.title, style = Type.Label, color = Color.White)
            }
        }
    }
    Spacer(Modifier.height(22.dp))
    Reveal(500, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PrimaryButton(stringResource(R.string.challenge_my_friends), onShare, Modifier.fillMaxWidth(), icon = R.drawable.ic_share_line)
            GlassButton(stringResource(R.string.try_my_quiz), onQuiz, Modifier.fillMaxWidth(), icon = R.drawable.ic_sparkles_fill)
            GlassButton(stringResource(R.string.close), onClose, Modifier.fillMaxWidth(), tint = Ink.Secondary)
        }
    }
}
