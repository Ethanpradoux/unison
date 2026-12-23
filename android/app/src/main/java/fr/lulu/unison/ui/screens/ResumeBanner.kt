package fr.lulu.unison.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.lulu.unison.R
import fr.lulu.unison.ui.AppViewModel
import fr.lulu.unison.ui.components.GlassButton
import fr.lulu.unison.ui.components.GlassPanel
import fr.lulu.unison.ui.components.PrimaryButton
import fr.lulu.unison.ui.components.formatTime
import fr.lulu.unison.ui.theme.Ink
import fr.lulu.unison.ui.theme.Type

/** Sur l'accueil : reprendre ici ce qu'un appareil fermé du compte écoutait. Rien s'il n'y a rien à reprendre. */
@Composable
fun ResumeBanner(vm: AppViewModel, modifier: Modifier = Modifier) {
    val offer by vm.resumeOffer.collectAsStateWithLifecycle()
    val o = offer ?: return
    GlassPanel(modifier.fillMaxWidth(), padding = PaddingValues(16.dp)) {
        Column {
            Text(
                // Le nom vient de l'autre appareil : il est donné en argument, jamais mis dans le modèle (« PC 100 % »).
                if (o.live) stringResource(R.string.playing_on, o.deviceName, formatTime(o.positionMs))
                else stringResource(R.string.played_on, o.deviceName, formatTime(o.positionMs)),
                style = Type.Caption, color = Ink.Tertiary,
            )
            Text(o.track.title, style = Type.Row, color = Ink.Primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(o.track.artist, style = Type.Caption, color = Ink.Secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryButton(stringResource(R.string.resume_here), { vm.resumeHere() })
                GlassButton(stringResource(R.string.dismiss), { vm.dismissResume(o.track.id) })
            }
        }
    }
}
