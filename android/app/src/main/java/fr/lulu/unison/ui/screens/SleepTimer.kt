package fr.lulu.unison.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.lulu.unison.R
import fr.lulu.unison.i18n.tr
import fr.lulu.unison.i18n.trn
import fr.lulu.unison.playback.SleepTimer
import fr.lulu.unison.ui.AppViewModel
import fr.lulu.unison.ui.theme.Ink
import fr.lulu.unison.ui.theme.Type
import kotlinx.coroutines.delay

/** « 28 min », « 40 s » ou « Fin du titre » pendant que le minuteur tourne ; null sans minuteur. Se met à jour chaque seconde. */
@Composable
fun rememberSleepLabel(vm: AppViewModel): String? {
    val state by vm.sleepTimer.collectAsStateWithLifecycle()
    val armed = state
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState<String?>(null, armed, lifecycle) {
        if (armed == null) { value = null; return@produceState }
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { while (true) {
            val left = vm.sleepTimerRemainingMs()
            value = when {
                left == null -> tr(R.string.sleep_at_track_end)
                left >= 3_600_000 -> {
                    val minutes = (left + 59_999) / 60_000
                    if (minutes % 60 == 0L) tr(R.string.sleep_in_hours, minutes / 60) else tr(R.string.sleep_in_hours_minutes, minutes / 60, "%02d".format(minutes % 60))
                }
                left >= 60_000 -> tr(R.string.sleep_in_minutes, (left + 59_999) / 60_000)
                else -> tr(R.string.sleep_in_seconds, (left + 999) / 1_000)
            }
            delay(1_000)
        } }
    }.value
}

/** Choix du minuteur de sommeil : une durée, la fin du titre en cours, ou désactiver celui qui tourne. */
@Composable
fun SleepTimerSheet(vm: AppViewModel, onDismiss: () -> Unit) {
    val label = rememberSleepLabel(vm)
    var custom by remember { mutableStateOf(false) }
    if (custom) {
        TextPrompt(
            stringResource(R.string.timer_duration), stringResource(R.string.minutes_1_to, SleepTimer.MAX_MIN), confirm = stringResource(R.string.start), numeric = true,
            valid = { (it.toIntOrNull() ?: 0) >= 1 }, onDismiss = { custom = false },
        ) { text ->
            val minutes = text.toIntOrNull()?.takeIf { it >= 1 }
            if (minutes != null) { vm.startSleepTimer(minutes.coerceAtMost(SleepTimer.MAX_MIN)); onDismiss() }
        }
    }
    Sheet(onDismiss) {
        Text(stringResource(R.string.sleep_timer), style = Type.Heading, color = Ink.Primary, modifier = Modifier.padding(horizontal = 22.dp, vertical = 10.dp))
        Text(
            if (label == null) stringResource(R.string.the_music_fades_out_then_stops) else stringResource(R.string.stops, label),
            style = Type.Body, color = Ink.Secondary, modifier = Modifier.padding(horizontal = 22.dp).padding(bottom = 8.dp),
        )
        Column {
            SleepTimer.PRESETS_MIN.forEach { min ->
                SheetAction(R.drawable.ic_time_line, if (min == 60) trn(R.plurals.n_hours, 1) else stringResource(R.string.minutes, min)) { vm.startSleepTimer(min); onDismiss() }
            }
            SheetAction(R.drawable.ic_edit_line, stringResource(R.string.custom_duration)) { custom = true }
            SheetAction(R.drawable.ic_music_line, stringResource(R.string.sleep_at_track_end_option)) { vm.sleepAtTrackEnd(); onDismiss() }
            if (label != null) SheetAction(R.drawable.ic_close_line, stringResource(R.string.turn_off_the_timer), tint = Ink.Danger) { vm.cancelSleepTimer(); onDismiss() }
        }
    }
}
