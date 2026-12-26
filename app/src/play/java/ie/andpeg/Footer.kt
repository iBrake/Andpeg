package ie.andpeg

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.util.Log
import android.view.View
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.android.libraries.ads.mobile.sdk.MobileAds
import com.google.android.libraries.ads.mobile.sdk.banner.AdSize
import com.google.android.libraries.ads.mobile.sdk.banner.AdView
import com.google.android.libraries.ads.mobile.sdk.banner.BannerAd
import com.google.android.libraries.ads.mobile.sdk.banner.BannerAdRequest
import com.google.android.libraries.ads.mobile.sdk.common.AdLoadCallback
import com.google.android.libraries.ads.mobile.sdk.common.LoadAdError
import com.google.android.libraries.ads.mobile.sdk.initialization.InitializationConfig
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentInformation.ConsentStatus
import com.google.android.ump.ConsentInformation.PrivacyOptionsRequirementStatus
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "AndpegAds"

private const val PRIVACY_POLICY = "https://github.com/iBrake/Andpeg/blob/main/PRIVACY.md"

/** Google's sample banner, which only ever shows test ads. */
private const val TEST_BANNER = "ca-app-pub-3940256099942544/9214589741"

/**
 * The bottom of the Play Store version: privacy links, and an ad from the first
 * resize onwards. If anything goes wrong with the ad, there just isn't one: it must
 * never get in the way of resizing.
 */
@Composable
fun Footer() {
    val activity = LocalContext.current as? Activity ?: return
    var allowed by remember { mutableStateOf(false) }
    var showChoices by remember { mutableStateOf(false) }

    // Nothing may be asked of the ad library until this says so.
    LaunchedEffect(Unit) {
        askConsent(activity) { canShowAds, needsChoicesButton ->
            allowed = canShowAds
            showChoices = needsChoicesButton
        }
    }

    // The ad first appears when a resize starts: something to look at while
    // waiting. It then stays, so it doesn't vanish on anyone who's interested.
    var hasResized by remember { mutableStateOf(false) }
    val idle = ResizeJob.state is ResizeJob.State.Idle
    LaunchedEffect(idle) { if (!idle) hasResized = true }

    // Out of the way while typing, so it isn't tapped by mistake.
    val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        if (!typing) HorizontalDivider()
        if (!typing) Row {
            // Google Play wants this in the app as well as on the store page.
            SmallLink("Privacy policy") { openPrivacyPolicy(activity) }
            // People have to be able to change their mind about consent.
            if (showChoices) SmallLink("Ad privacy choices") {
                UserMessagingPlatform.showPrivacyOptionsForm(activity) { error ->
                    if (error != null) Log.w(TAG, "Ad choices: ${error.message}")
                    allowed = mayShowAds(UserMessagingPlatform.getConsentInformation(activity))
                }
            }
        }
        if (allowed && hasResized) Banner(activity, hidden = typing)
    }
}

@Composable
private fun SmallLink(text: String, onClick: () -> Unit) {
    Text(
        text,
        fontSize = 12.sp,
        color = Color.Gray,
        modifier = Modifier
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp)
    )
}

private fun openPrivacyPolicy(activity: Activity) {
    try {
        activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PRIVACY_POLICY)))
    } catch (e: ActivityNotFoundException) {
        Log.w(TAG, "No browser to show the privacy policy in")
    }
}

private enum class AdStatus { NOT_ASKED, ASKED, LOADED, NONE }

@Composable
private fun Banner(activity: Activity, hidden: Boolean) {
    val width = LocalConfiguration.current.screenWidthDp
    // Google suggests its "large" banner, but that's a fifth of the screen.
    val size = remember(width) {
        AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(activity, width)
    }
    var failed by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        try {
            startAds(activity)
            ready = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Ads didn't start", e)
            failed = true
        }
    }
    if (failed) return

    var status by remember(size) { mutableStateOf(AdStatus.NOT_ASKED) }
    val resizing = ResizeJob.state is ResizeJob.State.Running

    // The space is kept from the start, so that nothing jumps when it loads. If
    // there's no ad to be had (no connection, say), the space closes up.
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxWidth()
            .height(if (hidden || status == AdStatus.NONE) 0.dp else size.height.dp)
    ) {
        if (ready) {
            val view = remember { AdView(activity) }
            AndroidView(
                factory = { view },
                update = { it.visibility = if (hidden) View.GONE else View.VISIBLE }
            )
            // Once is enough, as AdMob refreshes it. But if there wasn't one, try
            // again with the next resize.
            LaunchedEffect(size, resizing) {
                val retry = status == AdStatus.NONE && resizing
                if (status != AdStatus.NOT_ASKED && !retry) return@LaunchedEffect
                status = AdStatus.ASKED
                view.loadAd(
                    BannerAdRequest.Builder(bannerId(activity), size).build(),
                    object : AdLoadCallback<BannerAd> {
                        override fun onAdLoaded(ad: BannerAd) {
                            Log.i(TAG, "Ad loaded")
                            status = AdStatus.LOADED
                        }

                        override fun onAdFailedToLoad(adError: LoadAdError) {
                            Log.w(TAG, "No ad: $adError")
                            // A failed refresh leaves the old ad where it is.
                            if (status != AdStatus.LOADED) status = AdStatus.NONE
                        }
                    }
                )
            }
            DisposableEffect(Unit) { onDispose { view.destroy() } }
        }
    }
}

/**
 * Shows Google's consent form if this person needs to see it (in Europe, say).
 * [onAnswer] gets whether ads are allowed, and whether there has to be a way to
 * change that later. With no connection, the answer from last time is used.
 */
private fun askConsent(activity: Activity, onAnswer: (Boolean, Boolean) -> Unit) {
    val consent = UserMessagingPlatform.getConsentInformation(activity)
    fun report() = onAnswer(
        mayShowAds(consent),
        consent.privacyOptionsRequirementStatus == PrivacyOptionsRequirementStatus.REQUIRED
    )
    consent.requestConsentInfoUpdate(
        activity,
        ConsentRequestParameters.Builder().build(),
        {
            UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { error ->
                if (error != null) Log.w(TAG, "Consent form: ${error.message}")
                report()
            }
        },
        { error ->
            Log.w(TAG, "Consent: ${error.message}")
            report()
        }
    )
}

/**
 * Google's own canRequestAds() says yes if AdMob has no consent form set up for
 * the app. So also check that the question was really answered, or didn't need
 * asking: if not, there are no ads.
 */
private fun mayShowAds(consent: ConsentInformation): Boolean =
    consent.canRequestAds() && (consent.consentStatus == ConsentStatus.OBTAINED ||
            consent.consentStatus == ConsentStatus.NOT_REQUIRED)

private var started = false

private suspend fun startAds(context: Context) = withContext(Dispatchers.IO) {
    if (!started) {
        val appId = context.getString(R.string.admob_app_id)
        MobileAds.initialize(context.applicationContext, InitializationConfig.Builder(appId).build()) {}
        started = true
    }
}

/** Test builds never show real ads: tapping your own can get you banned. */
private fun bannerId(context: Context): String {
    val isTestBuild = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    return if (isTestBuild) TEST_BANNER else context.getString(R.string.admob_banner_id)
}
