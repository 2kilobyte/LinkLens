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
import app.linklens.android.ui.screens.StreamScreen
import app.linklens.android.ui.theme.LinkLensTheme

class MainActivity : ComponentActivity() {
    private val pendingTarget = mutableStateOf<PcTarget?>(null)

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
                val target by pendingTarget

                // Connect from a linklens:// link (system camera QR scan)
                LaunchedEffect(target, onboarded) {
                    val t = target
                    if (t != null && onboarded) {
                        StreamController.connect(t)
                        pendingTarget.value = null
                    }
                }
                // Keep screen on while streaming
                LaunchedEffect(state.streaming) {
                    if (state.streaming && prefs.keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }

                val screen = when {
                    !onboarded -> "onboarding"
                    showSettings -> "settings"
                    state.phase == Phase.Connected || state.reconnecting -> "stream"
                    else -> "home"
                }
                BackHandler(enabled = showSettings) { showSettings = false }

                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onBackground) {
                AnimatedContent(targetState = screen, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "screen") { s ->
                    when (s) {
                        "onboarding" -> OnboardingScreen(onDone = {
                            prefs.onboardingDone = true
                            onboarded = true
                            Ads.init(this@MainActivity)
                        })
                        "settings" -> SettingsScreen(activity = this@MainActivity, onBack = { showSettings = false })
                        "stream" -> StreamScreen(
                            activity = this@MainActivity,
                            state = state,
                            onDisconnect = {
                                StreamController.disconnect()
                                Ads.maybeShowAfterDisconnect(this@MainActivity, prefs.lastInterstitialAt) { prefs.lastInterstitialAt = it }
                            },
                            onSettings = { showSettings = true },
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
        val data = intent?.dataString ?: return
        PcTarget.fromUri(data)?.let { pendingTarget.value = it }
    }
}
