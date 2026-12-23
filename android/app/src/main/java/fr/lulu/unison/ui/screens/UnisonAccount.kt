package fr.lulu.unison.ui.screens

import androidx.compose.foundation.background
import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.Icon
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import fr.lulu.unison.R
import fr.lulu.unison.ui.components.IconBtn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.lulu.unison.ui.AppViewModel
import fr.lulu.unison.ui.components.GlassButton
import fr.lulu.unison.ui.components.GlassPanel
import fr.lulu.unison.ui.components.PrimaryButton
import fr.lulu.unison.ui.theme.Ink
import fr.lulu.unison.ui.theme.Radius
import fr.lulu.unison.ui.theme.Type

/** Where the privacy policy lives (French; the page links to its English version). */
private const val PRIVACY_URL = "https://unison.lthb.fr/confidentialite/"

/** Page « Compte Unison » : se connecter, créer un compte, se déconnecter, supprimer son compte. */
@Composable
fun UnisonAccountPanel(vm: AppViewModel) {
    val session by vm.account.session.collectAsStateWithLifecycle()
    val ui by vm.accountUi.collectAsStateWithLifecycle()
    val busy = ui.busy
    val message = ui.message
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val uri = LocalUriHandler.current
    DisposableEffect(Unit) { onDispose { vm.clearAccountMessage() } }
    LaunchedEffect(busy) { if (!busy) confirmDelete = false }

    val s = session
    LaunchedEffect(s?.userId) { if (s != null) password = "" }
    if (s == null) {
        SignInForm(
            email = email, onEmail = { email = it.trim() }, password = password, onPassword = { password = it },
            busy = busy, message = message, creating = creating, onMode = { creating = it; vm.clearAccountMessage() },
            onSubmit = { vm.signInUnison(email, password, creating) }, onPrivacy = { uri.openUri(PRIVACY_URL) },
        )
        return
    }
    GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(16.dp)) {
            Text(s.email, style = Type.Row, color = Ink.Primary)
            val sync by vm.librarySync.ui.collectAsStateWithLifecycle()
            Text(
                when {
                    sync.otherAccount -> stringResource(R.string.waiting_for_your_choice)
                    sync.busy -> stringResource(R.string.syncing)
                    sync.error != null -> sync.error!!
                    sync.lastAt == 0L -> stringResource(R.string.connected)
                    sync.refused.isNotEmpty() ->
                        stringResource(R.string.library_up_to_date_except_these, sync.refused.joinToString())
                    else -> stringResource(R.string.library_up_to_date)
                },
                style = Type.Caption, color = Ink.Tertiary, modifier = Modifier.padding(top = 4.dp),
            )
            if (sync.otherAccount) {
                // Ce téléphone était relié à un autre compte : on ne mélange rien sans demander.
                Text(
                    stringResource(R.string.other_account_library),
                    style = Type.Caption, color = Ink.Secondary, modifier = Modifier.padding(top = 8.dp),
                )
                Spacer(Modifier.height(14.dp))
                PrimaryButton(stringResource(R.string.add_it_to_this_account), { vm.adoptLibrary(keepHere = true) }, Modifier.fillMaxWidth(), enabled = !busy)
                Spacer(Modifier.height(10.dp))
                GlassButton(stringResource(R.string.erase_it_from_this_phone), { vm.adoptLibrary(keepHere = false) }, Modifier.fillMaxWidth(), tint = Ink.Danger, enabled = !busy)
                Spacer(Modifier.height(10.dp))
            } else Text(
                stringResource(R.string.your_history_favorites_and_playlists),
                style = Type.Caption, color = Ink.Tertiary, modifier = Modifier.padding(top = 8.dp),
            )
            Spacer(Modifier.height(14.dp))
            PrimaryButton(stringResource(R.string.sync_now), { vm.syncLibrary() }, Modifier.fillMaxWidth(), enabled = !sync.busy && !sync.otherAccount)
            Spacer(Modifier.height(10.dp))
            GlassButton(stringResource(R.string.sign_out), { vm.signOutUnison() }, Modifier.fillMaxWidth(), enabled = !busy)
            Spacer(Modifier.height(10.dp))
            if (!confirmDelete) {
                GlassButton(stringResource(R.string.delete_my_account), { confirmDelete = true }, Modifier.fillMaxWidth(), tint = Ink.Danger, enabled = !busy)
            } else {
                Text(
                    stringResource(R.string.your_account_and_everything_that_was),
                    style = Type.Caption, color = Ink.Secondary,
                )
                Spacer(Modifier.height(10.dp))
                GlassButton(if (busy) stringResource(R.string.deleting) else stringResource(R.string.delete_permanently), { vm.deleteUnisonAccount() }, Modifier.fillMaxWidth(), tint = Ink.Danger, enabled = !busy)
                Spacer(Modifier.height(10.dp))
                GlassButton(stringResource(R.string.cancel), { confirmDelete = false }, Modifier.fillMaxWidth(), enabled = !busy)
            }
            message?.let { Text(it, style = Type.Caption, color = Ink.Secondary, modifier = Modifier.padding(top = 10.dp)) }
            PrivacyLink { uri.openUri(PRIVACY_URL) }
    }
}

/** Écran de connexion : un en-tête, deux champs avec icône, et un seul bouton dont le libellé suit l'onglet choisi. */
@Composable
private fun SignInForm(
    email: String, onEmail: (String) -> Unit, password: String, onPassword: (String) -> Unit,
    busy: Boolean, message: String?, creating: Boolean, onMode: (Boolean) -> Unit, onSubmit: () -> Unit, onPrivacy: () -> Unit,
) {
    val ready = !busy && '@' in email && password.length >= 6
    var visible by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(64.dp).clip(CircleShape).background(Ink.Accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) { Icon(painterResource(R.drawable.ic_user_fill), null, Modifier.size(30.dp), tint = Ink.Accent) }
        Text(
            if (creating) stringResource(R.string.create_your_account) else stringResource(R.string.welcome_back),
            style = Type.Title, color = Ink.Primary, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 16.dp),
        )
        Text(
            stringResource(R.string.find_your_history_favorites_and),
            style = Type.Caption, color = Ink.Tertiary, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp, start = 12.dp, end = 12.dp),
        )
        Spacer(Modifier.height(22.dp))
        Row(Modifier.fillMaxWidth().clip(Radius.Control).background(Ink.Fill).padding(3.dp)) {
            ModeTab(stringResource(R.string.sign_in_tab), !creating, Modifier.weight(1f)) { onMode(false) }
            ModeTab(stringResource(R.string.create_account), creating, Modifier.weight(1f)) { onMode(true) }
        }
        Spacer(Modifier.height(18.dp))
        Field(email, onEmail, stringResource(R.string.email), KeyboardType.Email, R.drawable.ic_mail_line, ImeAction.Next)
        Spacer(Modifier.height(12.dp))
        Field(
            password, onPassword, stringResource(R.string.password), KeyboardType.Password, R.drawable.ic_lock_line, ImeAction.Done,
            reveal = visible, onReveal = { visible = !visible }, onDone = { if (ready) onSubmit() },
        )
        Text(
            if (creating) stringResource(R.string.at_least_6_characters) else " ",
            style = Type.Caption, color = Ink.Tertiary, modifier = Modifier.fillMaxWidth().padding(start = 4.dp, top = 6.dp),
        )
        if (message != null) Text(message, style = Type.Caption, color = Ink.Secondary, modifier = Modifier.fillMaxWidth().padding(top = 6.dp, start = 4.dp))
        Spacer(Modifier.height(16.dp))
        PrimaryButton(
            if (busy) (if (creating) stringResource(R.string.creating) else stringResource(R.string.signing_in)) else if (creating) stringResource(R.string.create_my_account) else stringResource(R.string.sign_in),
            onSubmit, Modifier.fillMaxWidth(), enabled = ready,
        )
        Text(
            if (creating) stringResource(R.string.without_account_terms)
            else stringResource(R.string.without_an_account_nothing_leaves_your),
            style = Type.Caption, color = Ink.Tertiary, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 18.dp, start = 8.dp, end = 8.dp),
        )
        Text(
            stringResource(R.string.privacy_policy),
            style = Type.Caption.copy(textDecoration = TextDecoration.Underline), color = Ink.Accent,
            modifier = Modifier.padding(top = 8.dp, bottom = 12.dp).clickable(onClick = onPrivacy),
        )
    }
}

@Composable
private fun ModeTab(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(38.dp).clip(Radius.Control).background(if (selected) Ink.FillStrong else Color.Transparent).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = Type.Label, color = if (selected) Ink.Primary else Ink.Secondary, maxLines = 1) }
}

@Composable
private fun Field(
    value: String, onChange: (String) -> Unit, hint: String, type: KeyboardType, @DrawableRes icon: Int, ime: ImeAction,
    reveal: Boolean = false, onReveal: (() -> Unit)? = null, onDone: () -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    val border by animateColorAsState(if (focused) Ink.Accent.copy(alpha = 0.8f) else Ink.Hairline, label = "bordure")
    val password = type == KeyboardType.Password
    Row(
        Modifier.fillMaxWidth().height(54.dp).clip(Radius.Item).background(Ink.Fill).border(1.dp, border, Radius.Item).padding(start = 14.dp, end = if (onReveal != null) 4.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), null, Modifier.size(20.dp), tint = if (focused) Ink.Accent else Ink.Tertiary)
        Spacer(Modifier.width(12.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) Text(hint, style = Type.Row, color = Ink.Tertiary)
            BasicTextField(
                value = value,
                onValueChange = { onChange(it.take(120)) },
                singleLine = true,
                textStyle = Type.Row.copy(color = Ink.Primary),
                cursorBrush = SolidColor(Ink.Accent),
                keyboardOptions = KeyboardOptions(keyboardType = type, imeAction = ime, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onDone = { onDone() }),
                visualTransformation = if (password && !reveal) PasswordVisualTransformation() else VisualTransformation.None,
                modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
            )
        }
        if (onReveal != null) IconBtn(
            if (reveal) R.drawable.ic_eye_off_line else R.drawable.ic_eye_line,
            if (reveal) stringResource(R.string.hide_password) else stringResource(R.string.show_password),
            onReveal, size = 44.dp, iconSize = 20.dp, tint = Ink.Secondary,
        )
    }
}

@Composable
private fun PrivacyLink(open: () -> Unit) {
    Text(
        stringResource(R.string.privacy_policy),
        style = Type.Caption.copy(textDecoration = TextDecoration.Underline),
        color = Ink.Accent,
        modifier = Modifier.padding(top = 10.dp).clickable(onClick = open),
    )
}
