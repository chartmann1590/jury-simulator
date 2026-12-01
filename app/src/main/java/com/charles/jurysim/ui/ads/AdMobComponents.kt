package com.charles.jurysim.ui.ads

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.ViewGroup
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.charles.jurysim.BuildConfig
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import kotlin.random.Random

@Composable
fun GlobalBannerAd(modifier: Modifier = Modifier) {
    // Consent gate: no ad view is created (and no ad requested) until
    // the UMP flow in ConsentManager allows ad requests.
    val canRequestAds by ConsentManager.canRequestAds.collectAsState()
    if (!canRequestAds) return

    val context = androidx.compose.ui.platform.LocalContext.current
    val density = LocalDensity.current

    // While the on-screen keyboard is up, collapse the banner to zero
    // height. The root Scaffold always reserves the height of this
    // banner (plus its navigation-bar padding) at the bottom of every
    // screen, and the IME inset that lifts a chat input is measured
    // from the physical bottom of the window, so with the banner left
    // in place the reserved space stacks underneath the lifted input
    // and leaves a large blank gap between the input and the keyboard.
    // The keyboard covers the banner while typing anyway, so collapsing
    // it loses nothing; it comes back as soon as the keyboard closes.
    val imeVisible = WindowInsets.ime.getBottom(density) > 0

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (imeVisible) Modifier.height(0.dp)
                else Modifier.wrapContentHeight().navigationBarsPadding()
            )
    ) {
        val adWidthPx = with(density) { maxWidth.roundToPx() }
        if (adWidthPx <= 0) return@BoxWithConstraints
        val adWidthDp = with(density) { adWidthPx.toDp().value.toInt().coerceAtLeast(1) }
        val adSize = remember(adWidthDp) {
            AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(context, adWidthDp)
        }
        val adView = remember(adWidthDp) {
            AdView(context).apply {
                adUnitId = BuildConfig.ADMOB_BANNER_ID
                setAdSize(adSize)
                loadAd(AdRequest.Builder().build())
            }
        }
        DisposableEffect(adView) {
            onDispose { adView.destroy() }
        }

        AndroidView(
            modifier = Modifier.fillMaxWidth().wrapContentHeight(),
            factory = {
                adView.apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                }
            }
        )
    }
}

class InterstitialAdController(private val context: Context) {

    companion object {
        /** Minimum gap between two interstitial impressions. */
        const val MIN_INTERVAL_MS = 180_000L

        /**
         * Set by chat surfaces while the player is composing (keyboard
         * visible or text in the input). While true, no interstitial is
         * shown — a full-screen ad must never land on top of a chat
         * send. Static because the controller is owned by the nav graph
         * while the composing state lives in the chat screen.
         */
        @Volatile
        var chatComposing: Boolean = false
    }
    private var interstitialAd: InterstitialAd? = null
    private var lastShownAtMs: Long = 0L

    fun preload() {
        if (!ConsentManager.canRequestAds.value) return
        if (interstitialAd != null) return
        InterstitialAd.load(
            context,
            BuildConfig.ADMOB_INTERSTITIAL_ID,
            AdRequest.Builder().build(),
            object : InterstitialAdLoadCallback() {
                override fun onAdLoaded(ad: InterstitialAd) {
                    interstitialAd = ad
                }

                override fun onAdFailedToLoad(loadAdError: LoadAdError) {
                    interstitialAd = null
                }
            }
        )
    }

    fun maybeShowDuringCase() {
        // Never interrupt a player who is composing a chat message.
        if (chatComposing) return
        val cooldownElapsed = System.currentTimeMillis() - lastShownAtMs > MIN_INTERVAL_MS
        if (!cooldownElapsed) return
        val shouldShow = Random.nextFloat() < 0.30f
        if (shouldShow) {
            showInternal(forceShow = false)
        }
    }

    private fun showInternal(forceShow: Boolean) {
        val ad = interstitialAd ?: run {
            preload()
            return
        }

        val activity = context.findActivity() ?: run {
            if (forceShow) preload()
            return
        }

        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                interstitialAd = null
                lastShownAtMs = System.currentTimeMillis()
                preload()
            }

            override fun onAdFailedToShowFullScreenContent(adError: com.google.android.gms.ads.AdError) {
                interstitialAd = null
                preload()
            }
        }
        ad.show(activity)
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
