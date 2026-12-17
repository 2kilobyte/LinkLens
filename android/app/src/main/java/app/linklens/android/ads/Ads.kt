package app.linklens.android.ads

import android.app.Activity
import android.content.Context
import android.util.Log
import android.view.ViewGroup
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.viewinterop.AndroidView
import app.linklens.android.BuildConfig
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Ad-only monetization:
 *  - Banner at the bottom of the home and control screens.
 *  - Rewarded video each time 1080p / 4K / 60 FPS is picked, valid for that session (720p30 is always free).
 *  - Interstitial only after the user disconnects (never while streaming), at most every 5 min.
 *  - Interstitial when the phone starts sending files, and when files from the PC have arrived
 *    (skipped while streaming; at least [TRANSFER_GAP_MS] apart so ads never stack up).
 */
object Ads {
    private const val TAG = "LinkLensAds"
    private const val INTERSTITIAL_GAP_MS = 5 * 60 * 1000L
    private const val TRANSFER_GAP_MS = 30 * 1000L
    private var lastTransferAd = 0L

    private val initialized = AtomicBoolean(false)
    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready
    private var consent: ConsentInformation? = null

    private var interstitial: InterstitialAd? = null
    private var rewarded: RewardedAd? = null
    private var loadingInterstitial = false
    private var loadingRewarded = false

    /** Gather consent (GDPR/UMP) then initialize the SDK. Call from the main activity. */
    fun init(activity: Activity) {
        val ci = UserMessagingPlatform.getConsentInformation(activity)
        consent = ci
        val params = ConsentRequestParameters.Builder().build()
        ci.requestConsentInfoUpdate(activity, params, {
            UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { err ->
                if (err != null) Log.w(TAG, "consent: ${err.message}")
                if (ci.canRequestAds()) startSdk(activity)
            }
        }, { err ->
            Log.w(TAG, "consent update: ${err.message}")
            if (ci.canRequestAds()) startSdk(activity)
        })
        // Consent from a previous session lets us start right away.
        if (ci.canRequestAds()) startSdk(activity)
    }

    val privacyOptionsRequired: Boolean
        get() = consent?.privacyOptionsRequirementStatus == ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED

    fun showPrivacyOptions(activity: Activity) {
        UserMessagingPlatform.showPrivacyOptionsForm(activity) { }
    }

    private fun startSdk(context: Context) {
        if (!initialized.compareAndSet(false, true)) return
        MobileAds.initialize(context.applicationContext) {
            _ready.value = true
            preloadInterstitial(context)
            preloadRewarded(context)
        }
    }

    private fun request() = AdRequest.Builder().build()

    fun preloadInterstitial(context: Context) {
        if (!_ready.value || interstitial != null || loadingInterstitial) return
        loadingInterstitial = true
        InterstitialAd.load(context, BuildConfig.ADMOB_INTERSTITIAL_ID, request(), object : InterstitialAdLoadCallback() {
            override fun onAdLoaded(ad: InterstitialAd) { interstitial = ad; loadingInterstitial = false }
            override fun onAdFailedToLoad(e: LoadAdError) { loadingInterstitial = false }
        })
    }

    fun preloadRewarded(context: Context) {
        if (!_ready.value || rewarded != null || loadingRewarded) return
        loadingRewarded = true
        RewardedAd.load(context, BuildConfig.ADMOB_REWARDED_ID, request(), object : RewardedAdLoadCallback() {
            override fun onAdLoaded(ad: RewardedAd) { rewarded = ad; loadingRewarded = false }
            override fun onAdFailedToLoad(e: LoadAdError) { loadingRewarded = false }
        })
    }

    /** Shows an interstitial after a session ended, respecting the frequency cap. */
    fun maybeShowAfterDisconnect(activity: Activity, lastShownAt: Long, onShown: (Long) -> Unit) {
        val now = System.currentTimeMillis()
        if (now - lastShownAt < INTERSTITIAL_GAP_MS) return
        val ad = interstitial ?: run { preloadInterstitial(activity); return }
        interstitial = null
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() { preloadInterstitial(activity) }
            override fun onAdFailedToShowFullScreenContent(e: AdError) { preloadInterstitial(activity) }
        }
        ad.show(activity)
        onShown(now)
    }

    /**
     * Interstitial for file transfers. The transfer itself runs in the background either way;
     * no ad is shown while the camera/mic/screen is streaming or if one was shown moments ago.
     */
    fun showForTransfer(activity: Activity) {
        val now = System.currentTimeMillis()
        if (app.linklens.android.StreamController.state.value.streaming) return
        if (now - lastTransferAd < TRANSFER_GAP_MS) return
        val ad = interstitial ?: run { preloadInterstitial(activity); return }
        interstitial = null
        lastTransferAd = now
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() { preloadInterstitial(activity) }
            override fun onAdFailedToShowFullScreenContent(e: AdError) { preloadInterstitial(activity) }
        }
        ad.show(activity)
    }

    /**
     * Shows a rewarded ad; [onReward] runs only when the user earned it. If no ad is ready we
     * load one on demand and wait up to ~10 s. When there is still no ad (no fill, offline,
     * consent denied, SDK not ready) we grant the reward, so users are never stuck.
     */
    fun showRewarded(activity: Activity, onReward: () -> Unit) {
        val ad = rewarded
        if (ad != null) {
            rewarded = null
            present(activity, ad, onReward)
            return
        }
        if (!_ready.value) { onReward(); return }
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        var done = false
        val timeout = Runnable { if (!done) { done = true; onReward() } }
        main.postDelayed(timeout, 10_000)
        loadingRewarded = true
        RewardedAd.load(activity, BuildConfig.ADMOB_REWARDED_ID, request(), object : RewardedAdLoadCallback() {
            override fun onAdLoaded(loaded: RewardedAd) {
                loadingRewarded = false
                if (done) { rewarded = loaded; return }
                done = true
                main.removeCallbacks(timeout)
                present(activity, loaded, onReward)
            }
            override fun onAdFailedToLoad(e: LoadAdError) {
                loadingRewarded = false
                if (done) return
                done = true
                main.removeCallbacks(timeout)
                onReward()
            }
        })
    }

    private fun present(activity: Activity, ad: RewardedAd, onReward: () -> Unit) {
        var earned = false
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                if (earned) onReward()
                preloadRewarded(activity)
            }
            override fun onAdFailedToShowFullScreenContent(e: AdError) {
                onReward()
                preloadRewarded(activity)
            }
        }
        ad.show(activity) { earned = true }
    }
}

/** Adaptive anchored banner. Renders nothing until the SDK is ready. */
@Composable
fun BannerAd(modifier: Modifier = Modifier) {
    val ready by Ads.ready.collectAsState()
    if (!ready) return
    val widthDp = LocalConfiguration.current.screenWidthDp
    AndroidView(
        modifier = modifier.fillMaxWidth().wrapContentHeight(),
        factory = { ctx ->
            AdView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                setAdSize(AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(ctx, widthDp))
                adUnitId = BuildConfig.ADMOB_BANNER_ID
                loadAd(AdRequest.Builder().build())
            }
        },
        onRelease = { it.destroy() },
    )
}
