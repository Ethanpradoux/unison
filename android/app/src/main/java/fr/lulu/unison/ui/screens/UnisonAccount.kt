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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import fr.lulu.unison.account.AccountResult
import fr.lulu.unison.ui.AppViewModel
import fr.lulu.unison.ui.components.GlassButton
import fr.lulu.unison.ui.components.GlassPanel
import fr.lulu.unison.ui.components.PrimaryButton
import fr.lulu.unison.ui.theme.Ink
import fr.lulu.unison.ui.theme.Radius
import fr.lulu.unison.ui.theme.Type
import kotlinx.coroutines.launch

/** Where the privacy policy lives (French; the page links to its English version). */
private const val PRIVACY_URL = "https://unison.lthb.fr/confidentialite/"

/** Page « Compte Unison » : se connecter, créer un compte, se déconnecter, supprimer son compte. */
@Composable
fun UnisonAccountPanel(vm: AppViewModel) {
    val session by vm.account.session.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val uri = LocalUriHandler.current

    fun submit(create: Boolean) {
        busy = true
        message = null
        scope.launch {
            val result = if (create) vm.account.signUp(email, password) else vm.account.signIn(email, password)
            busy = false
            when (result) {
                AccountResult.SignedIn -> password = ""
                AccountResult.ConfirmEmail -> message = "Regarde tes e-mails et ouvre le lien reçu sur ce téléphone : tu seras connecté automatiquement."
                is AccountResult.Failed -> message = result.message
            }
        }
    }

    val s = session
    if (s == null) {
        SignInForm(
            email = email, onEmail = { email = it.trim() }, password = password, onPassword = { password = it },
            busy = busy, message = message, creating = creating, onMode = { creating = it; message = null },
            onSubmit = { submit(creating) }, onPrivacy = { uri.openUri(PRIVACY_URL) },
        )
        return
    }
    GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(16.dp)) {
            Text(s.email, style = Type.Row, color = Ink.Primary)
            val sync by vm.librarySync.ui.collectAsStateWithLifecycle()
            Text(
                when {
                    sync.otherAccount -> "En attente de ton choix"
                    sync.busy -> "Synchronisation…"
                    sync.error != null -> sync.error!!
                    sync.lastAt == 0L -> "Connecté"
                    sync.refused.isNotEmpty() ->
                        "Bibliothèque à jour, sauf ces playlists, trop longues ou trop nombreuses pour le compte : ${sync.refused.joinToString()}"
                    else -> "Bibliothèque à jour"
                },
                style = Type.Caption, color = Ink.Tertiary, modifier = Modifier.padding(top = 4.dp),
            )
            if (sync.otherAccount) {
                // Ce téléphone était relié à un autre compte : on ne mélange rien sans demander.
                Text(
                    "Ce téléphone a encore la bibliothèque d'un autre compte (favoris, playlists, historique). " +
                        "Que veux-tu en faire ?",
                    style = Type.Caption, color = Ink.Secondary, modifier = Modifier.padding(top = 8.dp),
                )
                Spacer(Modifier.height(14.dp))
                PrimaryButton("L'ajouter à ce compte", { scope.launch { vm.librarySync.adopt(keepHere = true) } }, Modifier.fillMaxWidth())
                Spacer(Modifier.height(10.dp))
                GlassButton("L'effacer de ce téléphone", { scope.launch { vm.librarySync.adopt(keepHere = false) } }, Modifier.fillMaxWidth(), tint = Ink.Danger)
                Spacer(Modifier.height(10.dp))
            } else Text(
                "Ton historique, tes favoris et tes playlists se synchronisent avec tes autres appareils.",
                style = Type.Caption, color = Ink.Tertiary, modifier = Modifier.padding(top = 8.dp),
            )
            Spacer(Modifier.height(14.dp))
            PrimaryButton("Synchroniser maintenant", { scope.launch { vm.librarySync.run() } }, Modifier.fillMaxWidth(), enabled = !sync.busy && !sync.otherAccount)
            Spacer(Modifier.height(10.dp))
            GlassButton("Se déconnecter", { scope.launch { vm.account.signOut() } }, Modifier.fillMaxWidth())
            Spacer(Modifier.height(10.dp))
            if (!confirmDelete) {
                GlassButton("Supprimer mon compte", { confirmDelete = true }, Modifier.fillMaxWidth(), tint = Ink.Danger, enabled = !busy)
            } else {
                Text(
                    "Ton compte et tout ce qui a été synchronisé (historique, favoris, playlists) seront effacés du serveur, " +
                        "définitivement. Ce qui est sur ce téléphone reste.",
                    style = Type.Caption, color = Ink.Secondary,
                )
                Spacer(Modifier.height(10.dp))
                GlassButton(if (busy) "Suppression…" else "Supprimer définitivement", {
                    busy = true
                    scope.launch {
                        val result = vm.account.deleteAccount()
                        busy = false
                        confirmDelete = false
                        message = if (result is AccountResult.Failed) result.message else "Compte supprimé."
                    }
                }, Modifier.fillMaxWidth(), tint = Ink.Danger, enabled = !busy)
                Spacer(Modifier.height(10.dp))
                GlassButton("Annuler", { confirmDelete = false }, Modifier.fillMaxWidth(), enabled = !busy)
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
            if (creating) "Crée ton compte" else "Content de te revoir",
            style = Type.Title, color = Ink.Primary, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 16.dp),
        )
        Text(
            "Retrouve ton historique, tes favoris et tes playlists sur tous tes appareils.",
            style = Type.Caption, color = Ink.Tertiary, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp, start = 12.dp, end = 12.dp),
        )
        Spacer(Modifier.height(22.dp))
        Row(Modifier.fillMaxWidth().clip(Radius.Control).background(Ink.Fill).padding(3.dp)) {
            ModeTab("Connexion", !creating, Modifier.weight(1f)) { onMode(false) }
            ModeTab("Créer un compte", creating, Modifier.weight(1f)) { onMode(true) }
        }
        Spacer(Modifier.height(18.dp))
        Field(email, onEmail, "E-mail", KeyboardType.Email, R.drawable.ic_mail_line, ImeAction.Next)
        Spacer(Modifier.height(12.dp))
        Field(
            password, onPassword, "Mot de passe", KeyboardType.Password, R.drawable.ic_lock_line, ImeAction.Done,
            reveal = visible, onReveal = { visible = !visible }, onDone = { if (ready) onSubmit() },
        )
        Text(
            if (creating) "6 caractères minimum." else " ",
            style = Type.Caption, color = Ink.Tertiary, modifier = Modifier.fillMaxWidth().padding(start = 4.dp, top = 6.dp),
        )
        if (message != null) Text(message, style = Type.Caption, color = Ink.Secondary, modifier = Modifier.fillMaxWidth().padding(top = 6.dp, start = 4.dp))
        Spacer(Modifier.height(16.dp))
        PrimaryButton(
            if (busy) (if (creating) "Création…" else "Connexion…") else if (creating) "Créer mon compte" else "Se connecter",
            onSubmit, Modifier.fillMaxWidth(), enabled = ready,
        )
        Text(
            "Sans compte, rien ne quitte ton téléphone." + if (creating) " En créant un compte, tu acceptes la politique de confidentialité." else "",
            style = Type.Caption, color = Ink.Tertiary, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 18.dp, start = 8.dp, end = 8.dp),
        )
        Text(
            "Politique de confidentialité",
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
            if (reveal) "Masquer le mot de passe" else "Afficher le mot de passe",
            onReveal, size = 44.dp, iconSize = 20.dp, tint = Ink.Secondary,
        )
    }
}

@Composable
private fun PrivacyLink(open: () -> Unit) {
    Text(
        "Politique de confidentialité",
        style = Type.Caption.copy(textDecoration = TextDecoration.Underline),
        color = Ink.Accent,
        modifier = Modifier.padding(top = 10.dp).clickable(onClick = open),
    )
}
