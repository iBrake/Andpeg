package ie.andpeg

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One of the small grey links at the bottom of the screen. */
@Composable
fun SmallLink(text: String, onClick: () -> Unit) {
    Text(
        text,
        fontSize = 12.sp,
        color = Color.Gray,
        modifier = Modifier
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    )
}

/** Opens a page in the browser, so Andpeg itself doesn't need the internet. */
fun openWebPage(context: Context, address: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address)))
    } catch (e: ActivityNotFoundException) {
        Log.w("Andpeg", "No browser to open $address in")
    }
}

fun openLicences(context: Context) =
    context.startActivity(Intent(context, LicencesActivity::class.java))
