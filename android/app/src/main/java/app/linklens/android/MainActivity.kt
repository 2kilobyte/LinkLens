package app.linklens.android

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import app.linklens.android.ads.Ads
import app.linklens.android.net.PcTarget
import app.linklens.android.ui.screens.HomeScreen
import app.linklens.android.ui.screens.OnboardingScreen
import app.linklens.android.ui.screens.SettingsScreen
import app.linklens.android.ui.screens.ShareScreen
import app.linklens.android.share.Sharing
import android.net.Uri
import android.os.Build
import app.linklens.android.ui.screens.StreamScreen
import app.linklens.android.ui.theme.LinkLensTheme

class MainActivity : ComponentActivity() {
    private val pendingTarget = mutableStateOf<PcTarget?>(null)
    /** Opened from another app's Share menu */
    private val openShare = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        StreamController.init(this)
        val prefs = StreamController.prefs
        if (prefs.onboardingDone) Ads.init(this)
        handleIntent(intent)

        setContent {
            LinkLensTheme {
                val state by StreamController.state.collectAsState()
                var onboarded by remember { mutableStateOf(prefs.onboardingDone) }
                var showSettings by remember { mutableStateOf(false) }
                var showShare by openShare
                val target by pendingTarget

                // Connect from a linklens:// link (system camera QR scan)
                LaunchedEffect(target, onboarded) {
                    val t = target
                    if (t != null && onboarded) {
                        StreamController.connect(t)
                        pendingTarget.value = null
                    }
                }
                // Ad after files from the PC have arrived (only while LinkLens is on screen)
                // and a dialog to open the file, or the folder when several files came.
                var justReceived by remember { mutableStateOf<app.linklens.android.share.TransferItem?>(null) }
                LaunchedEffect(Unit) {
                    Sharing.received.collect { id ->
                        justReceived = Sharing.state.value.items.firstOrNull { it.id == id }
                        if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) Ads.showForTransfer(this@MainActivity)
                    }
                }
                justReceived?.let { item -> ReceivedDialog(item) { justReceived = null } }
                // Ask for every runtime permission up front (once per launch, after onboarding), so
                // switching on camera, mic or screen share later never stops for a prompt.
                val permAsk = androidx.activity.compose.rememberLauncherForActivityResult(
                    androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
                ) { }
                LaunchedEffect(onboarded) {
                    if (!onboarded) return@LaunchedEffect
                    val want = buildList {
                        add(android.Manifest.permission.CAMERA)
                        add(android.Manifest.permission.RECORD_AUDIO)
                        if (Build.VERSION.SDK_INT >= 33) {
                            add(android.Manifest.permission.POST_NOTIFICATIONS)
                            add(android.Manifest.permission.NEARBY_WIFI_DEVICES)
                        }
                    }.filter {
                        androidx.core.content.ContextCompat.checkSelfPermission(this@MainActivity, it) != android.content.pm.PackageManager.PERMISSION_GRANTED
                    }
                    if (want.isNotEmpty()) permAsk.launch(want.toTypedArray())
                }
                // Keep screen on while streaming
                LaunchedEffect(state.streaming) {
                    if (state.streaming && prefs.keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }

                val screen = when {
                    !onboarded -> "onboarding"
                    showSettings -> "settings"
                    showShare -> "share"
                    state.phase == Phase.Connected || state.reconnecting -> "stream"
                    else -> "home"
                }
                BackHandler(enabled = showSettings) { showSettings = false }
                BackHandler(enabled = showShare && !showSettings) { showShare = false }

                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onBackground) {
                AnimatedContent(targetState = screen, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "screen") { s ->
                    when (s) {
                        "onboarding" -> OnboardingScreen(onDone = {
                            prefs.onboardingDone = true
                            onboarded = true
                            Ads.init(this@MainActivity)
                        })
                        "settings" -> SettingsScreen(activity = this@MainActivity, onBack = { showSettings = false })
                        "share" -> ShareScreen(connected = state.phase == Phase.Connected, onBack = { showShare = false })
                        "stream" -> StreamScreen(
                            activity = this@MainActivity,
                            state = state,
                            onDisconnect = {
                                StreamController.disconnect()
                                Ads.maybeShowAfterDisconnect(this@MainActivity, prefs.lastInterstitialAt) { prefs.lastInterstitialAt = it }
                            },
                            onSettings = { showSettings = true },
                            onShare = { showShare = true },
                        )
                        else -> HomeScreen(state = state, onSettings = { showSettings = true })
                    }
                }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        when (intent.action) {
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                handleShareIntent(intent)
                return
            }
        }
        val data = intent.dataString ?: return
        PcTarget.fromUri(data)?.let { pendingTarget.value = it }
    }

    /** Something shared into LinkLens from another app: send it to the PC (now or once connected). */
    private fun handleShareIntent(intent: Intent) {
        val uris = mutableListOf<Uri>()
        if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            val list = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
            list?.let { uris.addAll(it) }
        } else {
            val u = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            u?.let { uris.add(it) }
        }
        if (uris.isEmpty() && intent.clipData != null) {
            val cd = intent.clipData!!
            for (i in 0 until cd.itemCount) cd.getItemAt(i).uri?.let { uris.add(it) }
        }
        if (uris.isNotEmpty()) {
            Sharing.sendUris(uris)
            if (StreamController.prefs.onboardingDone) Ads.showForTransfer(this)
        } else {
            val text = listOfNotNull(intent.getStringExtra(Intent.EXTRA_SUBJECT), intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString())
                .filter { it.isNotBlank() }.distinct().joinToString("\n")
            if (text.isNotBlank()) Sharing.sendText(text)
        }
        openShare.value = true
    }
}

@androidx.compose.runtime.Composable
private fun ReceivedDialog(item: app.linklens.android.share.TransferItem, onDismiss: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val single = item.files == 1 && item.openUri?.startsWith("content:") == true
    val sizeText = android.text.format.Formatter.formatShortFileSize(ctx, item.bytes)
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(R.string.received_title)) },
        text = {
            androidx.compose.material3.Text(
                if (single) androidx.compose.ui.res.stringResource(R.string.received_one, item.name)
                else androidx.compose.ui.res.stringResource(R.string.received_many, item.files, sizeText)
            )
        },
        confirmButton = {
            androidx.compose.material3.Button(onClick = {
                onDismiss()
                if (single) app.linklens.android.share.Open.file(ctx, item.openUri)
                else app.linklens.android.share.Open.folder(ctx, item.folder.orEmpty())
            }) { androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(if (single) R.string.open else R.string.open_folder)) }
        },
        dismissButton = {
            androidx.compose.foundation.layout.Row {
                if (single) androidx.compose.material3.TextButton(onClick = {
                    onDismiss(); app.linklens.android.share.Open.folder(ctx, item.folder.orEmpty())
                }) { androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(R.string.open_folder)) }
                androidx.compose.material3.TextButton(onClick = onDismiss) { androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(R.string.close)) }
            }
        },
    )
}
