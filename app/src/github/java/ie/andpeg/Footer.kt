package ie.andpeg

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity

/** Where the donation link goes. Left empty, there's no link. */
private const val DONATE_URL = "https://ko-fi.com/muxa_play"

/** The Play Store version has more to credit. */
val extraLicences = emptyList<Licence>()

/**
 * The bottom of the screen in the GitHub version: a donation link, and no ads.
 * It opens in the browser, so the app still needs no internet access. The Play
 * Store version's is in src/play. This link must stay out of that one, as Google
 * has its own rules about taking money.
 */
@Composable
fun Footer() {
    val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    if (typing) return

    val context = LocalContext.current
    Row(horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
        if (DONATE_URL.isNotEmpty()) {
            SmallLink("Like Andpeg? Make a donation") { openWebPage(context, DONATE_URL) }
        }
        SmallLink("Licences") { openLicences(context) }
    }
}
