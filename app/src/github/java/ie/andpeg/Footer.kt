package ie.andpeg

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp

/** Where the donation link goes. Left empty, there's no link. */
private const val DONATE_URL = "https://ko-fi.com/muxa_play"

/**
 * The bottom of the screen in the GitHub version: a donation link, and no ads.
 * It opens in the browser, so the app still needs no internet access. The Play
 * Store version's is in src/play. This link must stay out of that one, as Google
 * has its own rules about taking money.
 */
@Composable
fun Footer() {
    val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    if (DONATE_URL.isEmpty() || typing) return

    val context = LocalContext.current
    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxWidth()) {
        TextButton(onClick = {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(DONATE_URL)))
            } catch (e: ActivityNotFoundException) {
                // No browser: nothing to open it with.
            }
        }) { Text("Like Andpeg? Make a donation", fontSize = 13.sp, color = Color.Gray) }
    }
}
