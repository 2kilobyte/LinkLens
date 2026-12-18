package app.linklens.android.ui.screens

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import app.linklens.android.ui.IconTile
import android.media.projection.MediaProjectionManager
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.StayCurrentLandscape
import androidx.compose.material.icons.rounded.StayCurrentPortrait
import app.linklens.android.ui.ListRow
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.FlashlightOff
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import app.linklens.android.R
import app.linklens.android.StreamController
import app.linklens.android.UiState
import app.linklens.android.ads.Ads
import app.linklens.android.ads.BannerAd
import app.linklens.android.ui.ChoiceChip
import app.linklens.android.ui.ControlButton
import app.linklens.android.ui.ModeTile
import app.linklens.android.ui.SectionCard
import app.linklens.android.ui.SectionTitle
import app.linklens.android.ui.theme.Live
import app.linklens.android.ui.theme.Ok

@Composable
fun StreamScreen(activity: Activity, state: UiState, onDisconnect: () -> Unit, onSettings: () -> Unit, onShare: () -> Unit) {
    val ctx = LocalContext.current
    var dimmed by remember { mutableStateOf(false) }
    var unlockFor by remember { mutableStateOf<(() -> Unit)?>(null) }
    // Screen sharing is unlocked by a rewarded ad each time it is switched on.
    var unlockScreen by remember { mutableStateOf<(() -> Unit)?>(null) }
    val projLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val data = res.data
        if (res.resultCode == Activity.RESULT_OK && data != null) StreamController.startScreenShare(res.resultCode, data)
        else if (!StreamController.state.value.streaming) {
            // Screen capture refused: start the rest (camera, mic, speaker) anyway.
            StreamController.setModes(screen = false)
            StreamController.startStreaming()
        }
    }
    fun askScreen() {
        val mpm = ctx.getSystemService(MediaProjectionManager::class.java)
        projLauncher.launch(mpm.createScreenCaptureIntent())
    }
    fun begin() { if (state.screen) askScreen() else StreamController.startStreaming() }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res.values.all { it }) begin()
    }

    fun has(p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
    val audioPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) StreamController.setPhoneSound(true)
    }
    val camPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) StreamController.setModes(webcam = true)
    }
    fun start() {
        val need = buildList {
            if (state.webcam && !has(Manifest.permission.CAMERA)) add(Manifest.permission.CAMERA)
            if ((state.mic || (state.screen && state.phoneSound)) && !has(Manifest.permission.RECORD_AUDIO)) add(Manifest.permission.RECORD_AUDIO)
            if (android.os.Build.VERSION.SDK_INT >= 33 && !has(Manifest.permission.POST_NOTIFICATIONS)) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (need.isEmpty()) begin() else permLauncher.launch(need.toTypedArray())
    }
    // Premium quality needs a rewarded ad every time it is picked (720p30 is free).
    fun gated(alreadySelected: Boolean, action: () -> Unit) {
        if (!alreadySelected) unlockFor = action
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize()) {
            // Top bar
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(if (state.reconnecting) Color(0xFFD97706) else Ok))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.connected_to, state.pcName), style = MaterialTheme.typography.titleMedium, maxLines = 1, color = MaterialTheme.colorScheme.onBackground)
                    if (state.streaming) {
                        Text(
                            "${state.latencyMs} ms · ${if (state.bitrateKbps > 1000) "%.1f Mbps".format(state.bitrateKbps / 1000f) else "${state.bitrateKbps} kbps"}",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                IconButton(onClick = onShare) { Icon(Icons.Rounded.Share, stringResource(R.string.share), tint = MaterialTheme.colorScheme.onBackground) }
                IconButton(onClick = onSettings) { Icon(Icons.Rounded.Settings, stringResource(R.string.settings), tint = MaterialTheme.colorScheme.onBackground) }
                IconButton(onClick = onDisconnect) { Icon(Icons.Rounded.LinkOff, stringResource(R.string.disconnect), tint = MaterialTheme.colorScheme.error) }
            }

            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                // Preview
                if (state.webcam) {
                    Preview(state)
                    Spacer(Modifier.height(12.dp))
                }

                // Modes
                Text(stringResource(R.string.mode), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.padding(bottom = 8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ModeTile(Icons.Rounded.Videocam, stringResource(R.string.mode_webcam), state.webcam, Modifier.weight(1f)) {
                        if (!state.webcam && state.streaming && !has(Manifest.permission.CAMERA)) camPerm.launch(Manifest.permission.CAMERA)
                        else StreamController.setModes(webcam = !state.webcam)
                    }
                    ModeTile(Icons.Rounded.ScreenShare, stringResource(R.string.mode_screen), state.screen, Modifier.weight(1f)) {
                        if (state.screen) StreamController.setModes(screen = false)
                        else unlockScreen = {
                            if (state.streaming) askScreen() // needs the system "start recording" consent
                            else StreamController.setModes(screen = true)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ModeTile(Icons.Rounded.Mic, stringResource(R.string.mode_mic), state.mic, Modifier.weight(1f)) { StreamController.setModes(mic = !state.mic) }
                    ModeTile(Icons.AutoMirrored.Rounded.VolumeUp, stringResource(R.string.mode_speaker), state.speaker, Modifier.weight(1f)) { StreamController.setModes(speaker = !state.speaker) }
                }
                if (state.screen) {
                    Spacer(Modifier.height(12.dp))
                    SectionCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconTile(Icons.Rounded.ScreenShare)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    stringResource(if (state.screenRunning) R.string.screen_live else R.string.screen_ready),
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                if (state.screenRunning) Text("${state.screenWidth}×${state.screenHeight}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.AutoMirrored.Rounded.VolumeUp, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.phone_sound))
                                Text(
                                    stringResource(if (android.os.Build.VERSION.SDK_INT >= 29) R.string.phone_sound_sub else R.string.phone_sound_old),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = state.phoneSound && android.os.Build.VERSION.SDK_INT >= 29,
                                enabled = android.os.Build.VERSION.SDK_INT >= 29,
                                onCheckedChange = { on ->
                                    if (on && !has(Manifest.permission.RECORD_AUDIO)) audioPerm.launch(Manifest.permission.RECORD_AUDIO)
                                    StreamController.setPhoneSound(on)
                                },
                            )
                        }
                        if (state.screenRunning && state.screenSingleApp != null) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                stringResource(if (state.screenSingleApp == true) R.string.screen_scope_app else R.string.screen_scope_full),
                                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary,
                            )
                            if (state.screenSingleApp == true && !state.screenContentVisible) {
                                Text(stringResource(R.string.screen_scope_app_hidden), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            }
                        }
                        if (!state.screenRunning && android.os.Build.VERSION.SDK_INT >= 34) {
                            Spacer(Modifier.height(8.dp))
                            Text(stringResource(R.string.screen_pick_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.screen_where), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(12.dp))

                // Files, folders, text & links
                SectionCard(Modifier.padding(bottom = 12.dp)) {
                    ListRow(Icons.Rounded.Share, stringResource(R.string.share_card), stringResource(R.string.share_card_sub), onClick = onShare) {
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null)
                    }
                }

                // Quality
                if (state.webcam || state.screen) {
                    SectionCard {
                        SectionTitle(Icons.Rounded.HighQuality, stringResource(R.string.quality))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ChoiceChip("720p", state.resolution == "720p", modifier = Modifier.weight(1f)) { StreamController.setQuality(resolution = "720p") }
                            ChoiceChip("1080p", state.resolution == "1080p", locked = state.resolution != "1080p", modifier = Modifier.weight(1f)) { gated(state.resolution == "1080p") { StreamController.setQuality(resolution = "1080p") } }
                            ChoiceChip("4K", state.resolution == "4k", locked = state.resolution != "4k", enabled = state.screen || state.camera.uhdSupported || state.camera.width == 0, modifier = Modifier.weight(1f)) { gated(state.resolution == "4k") { StreamController.setQuality(resolution = "4k") } }
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Speed, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.fps), Modifier.weight(1f))
                            ChoiceChip("30", state.fps == 30, modifier = Modifier.width(72.dp)) { StreamController.setQuality(fps = 30) }
                            Spacer(Modifier.width(8.dp))
                            ChoiceChip("60", state.fps == 60, locked = state.fps != 60, modifier = Modifier.width(80.dp)) { gated(state.fps == 60) { StreamController.setQuality(fps = 60) } }
                        }
                        if (state.webcam) {
                            Spacer(Modifier.height(12.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.ScreenRotation, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.orientation))
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                IconChoice(Icons.Rounded.StayCurrentLandscape, stringResource(R.string.orient_landscape), state.orientation == "landscape", Modifier.weight(1f)) { StreamController.setOrientation("landscape") }
                                IconChoice(Icons.Rounded.StayCurrentPortrait, stringResource(R.string.orient_portrait), state.orientation == "portrait", Modifier.weight(1f)) { StreamController.setOrientation("portrait") }
                                IconChoice(Icons.Rounded.ScreenRotation, stringResource(R.string.orient_auto), state.orientation == "auto", Modifier.weight(1f)) { StreamController.setOrientation("auto") }
                            }
                            Text(
                                stringResource(when (state.orientation) { "portrait" -> R.string.orient_hint_portrait; "auto" -> R.string.orient_hint_auto; else -> R.string.orient_hint_landscape }),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp),
                            )
                        }
                        if (state.webcam && state.fps == 60 && state.camera.width > 0 && !state.camera.fps60Supported) {
                            Text(stringResource(R.string.not_supported_60), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
                        }
                        if (state.resolution != "720p" || state.fps != 30) {
                            Text(stringResource(R.string.unlocked_session), style = MaterialTheme.typography.bodySmall, color = Ok, modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }

                // Live controls
                if (state.streaming && (state.webcam || state.mic)) {
                    SectionCard {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            if (state.webcam) {
                                ControlButton(Icons.Rounded.Cameraswitch, stringResource(R.string.switch_camera)) { StreamController.switchCamera() }
                                ControlButton(
                                    if (state.camera.torch) Icons.Rounded.FlashlightOn else Icons.Rounded.FlashlightOff,
                                    stringResource(R.string.torch), active = state.camera.torch, enabled = state.camera.torchAvailable,
                                ) { StreamController.setTorch(!state.camera.torch) }
                                ControlButton(Icons.Rounded.CenterFocusStrong, "AF") { StreamController.autoFocus() }
                            }
                            if (state.mic) {
                                ControlButton(
                                    if (state.micMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                                    stringResource(if (state.micMuted) R.string.unmute else R.string.mute), active = state.micMuted,
                                ) { StreamController.setMicMuted(!state.micMuted) }
                            }
                        }
                        if (state.webcam && state.camera.zoomMax > 1f) {
                            SliderRow(Icons.Rounded.ZoomIn, stringResource(R.string.zoom), state.camera.zoom, 1f..minOf(state.camera.zoomMax, 10f), "%.1f×".format(state.camera.zoom)) { StreamController.setZoom(it) }
                        }
                        if (state.webcam && state.camera.exposureMax > state.camera.exposureMin) {
                            SliderRow(Icons.Rounded.Brightness6, stringResource(R.string.brightness), state.camera.exposure.toFloat(), state.camera.exposureMin.toFloat()..state.camera.exposureMax.toFloat(), "${state.camera.exposure}") { StreamController.setExposure(it.toInt()) }
                        }
                        if (state.mic) {
                            SliderRow(Icons.Rounded.Mic, stringResource(R.string.mic_gain), state.micGain, 0f..3f, "${(state.micGain * 100).toInt()}%") { StreamController.setMicGain(it) }
                            LinearProgressIndicator(progress = { state.micLevel.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(6.dp).clip(RoundedCornerShape(3.dp)))
                            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.GraphicEq, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.noise_suppression), Modifier.weight(1f))
                                Switch(checked = state.noiseSuppression, onCheckedChange = { StreamController.setNoiseSuppression(it) })
                            }
                            val micName = if (state.pcOs == "windows") "CABLE Output" else "LinkLens Virtual Mic"
                            Text(stringResource(R.string.mic_on_pc, micName), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
                if (state.speaker) {
                    SectionCard {
                        SliderRow(Icons.AutoMirrored.Rounded.VolumeUp, stringResource(R.string.speaker_volume), state.speakerVolume, 0f..1f, "${(state.speakerVolume * 100).toInt()}%") { StreamController.setSpeakerVolume(it) }
                    }
                    Spacer(Modifier.height(12.dp))
                }
                Spacer(Modifier.height(80.dp))
            }

            // Bottom: start/stop + banner
            Column(Modifier.navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (state.streaming) {
                        Surface(onClick = { dimmed = true }, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.size(56.dp)) {
                            Box(contentAlignment = Alignment.Center) { Icon(Icons.Rounded.DarkMode, stringResource(R.string.dim_screen)) }
                        }
                        Button(
                            onClick = { StreamController.stopStreaming() },
                            modifier = Modifier.weight(1f).height(56.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Live),
                            shape = RoundedCornerShape(16.dp),
                        ) { Icon(Icons.Rounded.Stop, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.stop), fontSize = 16.sp) }
                    } else {
                        Button(
                            onClick = { start() },
                            enabled = state.webcam || state.mic || state.speaker || state.screen,
                            modifier = Modifier.weight(1f).height(56.dp),
                            shape = RoundedCornerShape(16.dp),
                        ) { Icon(Icons.Rounded.PlayArrow, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.start), fontSize = 16.sp) }
                    }
                }
                BannerAd()
            }
        }

        // Battery saver: black overlay keeps streaming running
        AnimatedVisibility(visible = dimmed, modifier = Modifier.fillMaxSize()) {
            DisposableEffect(Unit) {
                val w = activity.window
                val lp = w.attributes
                val old = lp.screenBrightness
                lp.screenBrightness = 0.01f
                w.attributes = lp
                onDispose { lp.screenBrightness = old; w.attributes = lp }
            }
            Box(
                Modifier.fillMaxSize().background(Color.Black).clickable { dimmed = false },
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(R.string.dim_hint), color = Color(0xFF475569), textAlign = TextAlign.Center, modifier = Modifier.padding(32.dp))
            }
        }
    }

    unlockScreen?.let { action ->
        AlertDialog(
            onDismissRequest = { unlockScreen = null },
            icon = { Icon(Icons.Rounded.ScreenShare, null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text(stringResource(R.string.unlock_screen_title)) },
            text = { Text(stringResource(R.string.unlock_screen_body)) },
            confirmButton = {
                Button(onClick = {
                    unlockScreen = null
                    Ads.showRewarded(activity) { action() }
                }) { Icon(Icons.Rounded.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.unlock_watch)) }
            },
            dismissButton = { TextButton(onClick = { unlockScreen = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    unlockFor?.let { action ->
        AlertDialog(
            onDismissRequest = { unlockFor = null },
            icon = { Icon(Icons.Rounded.HighQuality, null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text(stringResource(R.string.unlock_title)) },
            text = { Text(stringResource(R.string.unlock_body)) },
            confirmButton = {
                Button(onClick = {
                    unlockFor = null
                    Ads.showRewarded(activity) { action() }
                }) { Icon(Icons.Rounded.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.unlock_watch)) }
            },
            dismissButton = { TextButton(onClick = { unlockFor = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun SliderRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, value: Float, range: ClosedFloatingPointRange<Float>, valueText: String, onChange: (Float) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(8.dp))
        Text(label, Modifier.width(96.dp), maxLines = 1, style = MaterialTheme.typography.bodyMedium)
        Slider(value = value.coerceIn(range), onValueChange = onChange, valueRange = range, modifier = Modifier.weight(1f))
        Text(valueText, Modifier.width(52.dp), textAlign = TextAlign.End, style = MaterialTheme.typography.bodySmall)
    }
}

/**
 * What the PC receives. "Landscape" lock: the phone is on its side, so a tall box on the (portrait)
 * phone screen is a wide 16:9 picture in the room. Otherwise the PC crops the middle 16:9 band,
 * and the preview shows that same band. No black bars either way.
 */
@Composable
private fun Preview(state: UiState) {
    val cam = state.camera
    val landscape = state.orientation == "landscape"
    val live = state.streaming && cam.running
    val shape = RoundedCornerShape(20.dp)
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val boxMod = if (landscape) Modifier.height(320.dp).aspectRatio(9f / 16f) else Modifier.fillMaxWidth().aspectRatio(16f / 9f)
        BoxWithConstraints(boxMod.clip(shape).background(Color(0xFF05070F)), contentAlignment = Alignment.Center) {
            if (live) {
                // The camera picture is 9:16 on the portrait screen; fill the box and crop the rest.
                val contentMod = if (landscape) Modifier.fillMaxSize() else Modifier.requiredSize(maxWidth, maxWidth * 16f / 9f)
                AndroidView(
                    modifier = contentMod,
                    factory = { ctx ->
                        TextureView(ctx).apply {
                            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                                    val size = StreamController.previewSize()
                                    st.setDefaultBufferSize(size.width, size.height)
                                    StreamController.setPreviewSurface(Surface(st), size)
                                }
                                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {}
                                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                    StreamController.setPreviewSurface(null, null)
                                    return true
                                }
                                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                            }
                        }
                    },
                )
                Row(Modifier.align(Alignment.TopStart).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.live), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.sp,
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Live).padding(horizontal = 8.dp, vertical = 3.dp))
                    Text("${minOf(cam.width, cam.height)}p${cam.fps}", color = Color.White, fontSize = 11.sp,
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = .55f)).padding(horizontal = 8.dp, vertical = 3.dp))
                }
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                    Icon(Icons.Rounded.Computer, null, tint = Color(0xFF64748B), modifier = Modifier.size(40.dp))
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.preview_hint), color = Color(0xFF94A3B8), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall)
                    cam.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
    }
}

/** A square choice showing only an icon (its name is read out by screen readers). */
@Composable
private fun IconChoice(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (selected) cs.primaryContainer else cs.surfaceVariant,
        border = if (selected) androidx.compose.foundation.BorderStroke(1.5.dp, cs.primary) else null,
        modifier = modifier.height(48.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, label, tint = if (selected) cs.primary else cs.onSurfaceVariant, modifier = Modifier.size(24.dp))
        }
    }
}
