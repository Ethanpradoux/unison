package fr.lulu.unison.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import fr.lulu.unison.BuildConfig
import fr.lulu.unison.R
import fr.lulu.unison.i18n.tr
import fr.lulu.unison.i18n.trn
import fr.lulu.unison.model.JoinInfo
import fr.lulu.unison.model.TransportKind
import fr.lulu.unison.session.LinkStatus
import fr.lulu.unison.model.blend
import fr.lulu.unison.ui.AppViewModel
import fr.lulu.unison.ui.Busy
import fr.lulu.unison.ui.components.Avatar
import fr.lulu.unison.ui.components.GlassButton
import fr.lulu.unison.ui.components.GlassPanel
import fr.lulu.unison.ui.components.Glyph
import fr.lulu.unison.ui.components.IconBtn
import fr.lulu.unison.ui.components.PrimaryButton
import fr.lulu.unison.ui.components.Spinner
import fr.lulu.unison.ui.components.TopBar
import fr.lulu.unison.ui.components.pressable
import fr.lulu.unison.ui.theme.Ink
import fr.lulu.unison.ui.theme.Radius
import fr.lulu.unison.ui.theme.Type
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

fun qrBitmap(text: String, size: Int = 720): Bitmap {
    val matrix = QRCodeWriter().encode(
        text, BarcodeFormat.QR_CODE, size, size,
        mapOf(EncodeHintType.MARGIN to 1, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M),
    )
    val pixels = IntArray(size * size) { i -> if (matrix[i % size, i / size]) 0xFF0B0B12.toInt() else 0xFFFFFFFF.toInt() }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}

/**
 * « Écouter ensemble » : ouvrir sa file aux autres, rejoindre quelqu'un, ou voir la session en cours.
 * [onShare] et [onScan] passent par l'activité, qui demande d'abord les autorisations nécessaires.
 */
@Composable
fun TogetherScreen(vm: AppViewModel, onShare: (TransportKind) -> Unit, onScan: () -> Unit, onClose: () -> Unit) {
    val snap by vm.snapshot.collectAsStateWithLifecycle()
    val join by vm.joinInfo.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val status by vm.linkStatus.collectAsStateWithLifecycle()
    val listenHere by vm.listenHere.collectAsStateWithLifecycle()
    val driftMs by vm.driftMs.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var pickingBlind by remember { mutableStateOf(false) }
    var blindTracks by remember { mutableStateOf<List<fr.lulu.unison.model.Track>?>(null) }

    Column(Modifier.fillMaxSize().background(Ink.Surface).statusBarsPadding().navigationBarsPadding()) {
        TopBar(stringResource(R.string.listen_together), onBack = onClose)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            val info = join
            when {
                busy is Busy.Opening || busy is Busy.Joining -> Column(Modifier.fillMaxWidth().padding(vertical = 80.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spinner(size = 34.dp)
                    Spacer(Modifier.height(18.dp))
                    Text((busy as? Busy.Joining)?.let { stringResource(R.string.connecting_to, it.hostName) } ?: stringResource(R.string.opening_the_session), style = Type.Title, color = Ink.Primary)
                }

                info == null -> {
                    Text(
                        stringResource(R.string.the_same_music_at_the_same_moment),
                        style = Type.Body, color = Ink.Secondary, modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(stringResource(R.string.invite), style = Type.Heading, color = Ink.Primary, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
                    ChoiceCard(R.drawable.ic_wifi_line, stringResource(R.string.on_the_same_wi_fi), stringResource(R.string.the_simplest_way_when_everyone_is_on)) { onShare(TransportKind.LAN) }
                    if (!BuildConfig.FOSS) {
                        Spacer(Modifier.height(10.dp))
                        ChoiceCard(R.drawable.ic_bluetooth_line, stringResource(R.string.without_wi_fi), stringResource(R.string.in_the_car_or_outdoors_phones_connect)) { onShare(TransportKind.NEARBY) }
                    }
                    Spacer(Modifier.height(22.dp))
                    Text(stringResource(R.string.join), style = Type.Heading, color = Ink.Primary, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
                    ChoiceCard(R.drawable.ic_scan_line, stringResource(R.string.scan_a_qr_code), stringResource(R.string.point_at_the_code_shown_on_the), onClick = onScan)
                    Spacer(Modifier.height(22.dp))
                    GlassButton(stringResource(R.string.send_unison_to_a_friend), { vm.shareApp(context) }, Modifier.fillMaxWidth(), icon = R.drawable.ic_share_line)
                }

                else -> {
                    if (vm.isHost) {
                        val qr = remember(info) { qrBitmap(info.toUri()).asImageBitmap() }
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.padding(top = 8.dp).size(232.dp).clip(Radius.Panel).background(Color.White).padding(14.dp)) {
                                Image(qr, stringResource(R.string.session_qr_code), Modifier.fillMaxSize())
                            }
                            Spacer(Modifier.height(14.dp))
                            Text(stringResource(R.string.have_this_code_scanned_from_unison), style = Type.Title, color = Ink.Primary, textAlign = TextAlign.Center)
                            Text(
                                if (info.transport == TransportKind.NEARBY) stringResource(R.string.direct_connection_no_wi_fi) else stringResource(R.string.same_wi_fi_required, info.host.toString()),
                                style = Type.Body, color = Ink.Secondary, textAlign = TextAlign.Center,
                            )
                        }
                    } else {
                        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(stringResource(R.string.s_session, info.hostName), style = Type.Heading, color = Ink.Primary)
                            Text(
                                when (val s = status) {
                                    LinkStatus.Connected -> stringResource(R.string.connected)
                                    is LinkStatus.Reconnecting -> stringResource(R.string.reconnecting_attempt, s.attempt)
                                    is LinkStatus.Lost -> s.reason
                                },
                                style = Type.Body, color = if (status is LinkStatus.Lost) Ink.Danger else Ink.Secondary,
                            )
                        }
                    }

                    Spacer(Modifier.height(20.dp))
                    if (snap.shared && snap.blind == null) {
                        val mix = remember(snap) { snap.blend() }
                        Text(stringResource(R.string.unison_blend), style = Type.Heading, color = Ink.Primary)
                        Text(stringResource(R.string.each_of_you_adds_tracks_to_the), style = Type.Body, color = Ink.Secondary)
                        val favorites by vm.favorites.collectAsStateWithLifecycle()
                        val picks = remember(favorites) { favorites.filterNot { it.id.startsWith("local:") }.take(5) }
                        if (picks.isNotEmpty()) GlassButton(
                            stringResource(R.string.add_my_first_favorites_to_the_shared, picks.size),
                            { vm.addAllToQueue(picks) }, Modifier.fillMaxWidth(), icon = R.drawable.ic_play_fill,
                        )
                        if (mix != null) {
                            mix.percent?.let { Text(stringResource(R.string.of_the_artists_were_picked_by_several, it), style = Type.Label, color = Ink.Primary) }
                            if (mix.artists.isNotEmpty()) Text(stringResource(R.string.artists_in_common, mix.artists.take(4).joinToString()), style = Type.Caption, color = Ink.Secondary)
                            if (mix.common.isNotEmpty()) Text(stringResource(R.string.tracks_in_common, mix.common.take(4).joinToString()), style = Type.Caption, color = Ink.Secondary)
                            GlassButton(stringResource(R.string.save_the_mix, mix.tracks.size), { vm.createPlaylist("Unison Blend", mix.tracks) }, Modifier.fillMaxWidth(), icon = R.drawable.ic_sparkles_fill)
                        }
                        Spacer(Modifier.height(20.dp))
                    }
                    Text(trn(R.plurals.n_people, snap.members.size), style = Type.Heading, color = Ink.Primary, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
                    GlassPanel(Modifier.fillMaxWidth()) {
                        snap.members.forEach { m ->
                            Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Avatar(m.name, m.color)
                                Spacer(Modifier.width(12.dp))
                                Text(m.name + if (m.id == vm.myId) stringResource(R.string.you_suffix) else "", style = Type.Row, color = Ink.Primary, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (m.isHost) Text(stringResource(R.string.host), style = Type.Caption, color = Ink.Tertiary)
                            }
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(0.dp)) {
                        Row(Modifier.fillMaxWidth().pressable(scale = 0.99f) { vm.setListenHere(!listenHere) }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Glyph(if (listenHere) R.drawable.ic_headphone_fill else R.drawable.ic_headphone_line, tint = Ink.Primary, size = 22.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.listen_on_this_phone), style = Type.Row, color = Ink.Primary)
                                val drift = driftMs
                                Text(
                                    when {
                                        !listenHere -> stringResource(R.string.you_manage_the_queue_without_playing)
                                        !snap.shared -> stringResource(R.string.waiting_for_another_phone)
                                        drift == null -> stringResource(R.string.syncing)
                                        abs(drift) <= 30 -> stringResource(R.string.perfectly_in_sync_ms, drift)
                                        else -> stringResource(R.string.getting_in_sync_ms, drift)
                                    },
                                    style = Type.Caption, color = Ink.Tertiary,
                                )
                            }
                            Toggle(listenHere)
                        }
                    }

                    if (!vm.isHost && snap.blind == null && snap.anchor.item != null) {
                        Spacer(Modifier.height(14.dp))
                        ChoiceCard(
                            R.drawable.ic_play_fill, stringResource(R.string.continue_here),
                            stringResource(R.string.leave_the_session_and_replace_my_queue),
                        ) { vm.keepQueue() }
                    }
                    if (vm.isHost) {
                        Spacer(Modifier.height(14.dp))
                        ChoiceCard(
                            R.drawable.ic_sparkles_fill, stringResource(R.string.start_a_blind_test),
                            stringResource(R.string.choose_a_playlist_everyone_answers_from),
                        ) { pickingBlind = true }
                    }

                    Spacer(Modifier.height(22.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (vm.isHost) GlassButton(stringResource(R.string.share_the_app), { vm.shareApp(context) }, Modifier.weight(1f), icon = R.drawable.ic_share_line)
                        GlassButton(
                            if (vm.isHost) stringResource(R.string.close) else stringResource(R.string.leave), { vm.leave() }, Modifier.weight(1f),
                            icon = R.drawable.ic_exit_line, tint = Ink.Danger,
                        )
                    }
                }
            }
        }
    }
    (busy as? Busy.Failed)?.let { Alert(stringResource(R.string.that_didnt_work), it.message, onDismiss = vm::dismissBusy) }
    if (pickingBlind) BlindPlaylistPicker(vm, onPicked = { pickingBlind = false; blindTracks = it }, onDismiss = { pickingBlind = false })
    blindTracks?.let { BlindSetupSheet(it, vm, onDismiss = { blindTracks = null }, showInvite = false) }
}

@Composable
private fun ChoiceCard(icon: Int, title: String, detail: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(Radius.Panel).background(Ink.Fill).pressable(scale = 0.985f, onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).clip(Radius.Item).background(Ink.FillHover), contentAlignment = Alignment.Center) { Glyph(icon, size = 22.dp) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.Title, color = Ink.Primary)
            Text(detail, style = Type.Body, color = Ink.Secondary)
        }
    }
}

@Composable
fun ScannerScreen(onResult: (String) -> Boolean, onClose: () -> Unit) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val activity = LocalActivity.current
    /** Refusée pour de bon : Android n'affiche plus sa demande, seul le chemin des réglages reste. */
    var blocked by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        blocked = !it && activity?.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) == false
    }
    LifecycleResumeEffect(Unit) {
        granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        onPauseOrDispose { }
    }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }
    var hint by remember { mutableStateOf<String?>(null) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (granted) {
            CameraPreview(onCode = { raw ->
                when (JoinInfo.inspect(raw)) {
                    is JoinInfo.Companion.Parsed.Ok -> onResult(raw)
                    JoinInfo.Companion.Parsed.Outdated -> { hint = tr(R.string.session_from_an_old_version_update); false }
                    JoinInfo.Companion.Parsed.Invalid -> { hint = tr(R.string.this_qr_code_isnt_a_unison_session); false }
                }
            })
            ScanOverlay()
        } else {
            Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.unison_needs_the_camera_to_scan_the), style = Type.Body, color = Ink.Secondary, textAlign = TextAlign.Center)
                Spacer(Modifier.height(16.dp))
                if (blocked) PrimaryButton(stringResource(R.string.open_android_settings), onClick = {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.fromParts("package", context.packageName, null)),
                    )
                })
                else PrimaryButton(stringResource(R.string.allow), onClick = { launcher.launch(Manifest.permission.CAMERA) })
            }
        }
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 10.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.join), style = Type.Heading, color = Color.White, modifier = Modifier.weight(1f))
            IconBtn(R.drawable.ic_close_line, stringResource(R.string.close), onClose, background = Color.Black.copy(alpha = 0.45f))
        }
        Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(24.dp).clip(Radius.Pill).background(Color.Black.copy(alpha = 0.6f))) {
            Text(hint ?: stringResource(R.string.point_at_the_qr_code_shown_by), style = Type.Label, color = Color.White, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 22.dp, vertical = 14.dp))
        }
    }
}

@Composable
private fun CameraPreview(onCode: (String) -> Boolean) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    var handled by remember { mutableStateOf(false) }
    /** Écran fermé : la caméra, longue à s'ouvrir, ne doit plus démarrer. */
    val closed = remember { AtomicBoolean(false) }
    val scanner = remember {
        QrReader { raw -> ContextCompat.getMainExecutor(context).execute { if (!handled && onCode(raw)) handled = true } }
    }
    DisposableEffect(Unit) {
        onDispose {
            closed.set(true)
            runCatching { ProcessCameraProvider.getInstance(context).get().unbindAll() }
            executor.shutdown(); scanner.close()
        }
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            val view = PreviewView(ctx).apply {
                scaleType = PreviewView.ScaleType.FILL_CENTER
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            }
            val providerFuture = ProcessCameraProvider.getInstance(ctx)
            providerFuture.addListener({
                if (closed.get()) return@addListener
                val provider = providerFuture.get()
                val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
                val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                analysis.setAnalyzer(executor, scanner)
                runCatching {
                    provider.unbindAll()
                    provider.bindToLifecycle(lifecycle, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                }
            }, ContextCompat.getMainExecutor(ctx))
            view
        },
    )
}

@Composable
private fun ScanOverlay() {
    val t = rememberInfiniteTransition(label = "scan")
    val pulse by t.animateFloat(0.97f, 1.03f, infiniteRepeatable(tween(1800), RepeatMode.Reverse), label = "p")
    Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
        val side = size.minDimension * 0.68f * pulse
        val topLeft = Offset((size.width - side) / 2, (size.height - side) / 2.2f)
        drawRect(Color.Black.copy(alpha = 0.55f))
        drawRoundRect(Color.Transparent, topLeft, Size(side, side), CornerRadius(56f, 56f), blendMode = BlendMode.Clear)
        drawRoundRect(Color.White.copy(alpha = 0.9f), topLeft, Size(side, side), CornerRadius(56f, 56f), style = Stroke(width = 5f))
    }
}
