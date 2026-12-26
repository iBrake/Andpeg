package ie.andpeg

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Something Andpeg is made of. [file] is the licence's text, in assets/licences. */
class Licence(val name: String, val about: String, val website: String, val file: String)

private val LICENCES = listOf(
    Licence(
        "Andpeg",
        "Copyright © 2026 iBrake. Free software under the GNU General Public License, " +
                "version 3 or later. You may share and change it under those terms. It " +
                "comes with no warranty. The website has all the source code.",
        "https://github.com/iBrake/Andpeg", "gpl-3.txt"
    ),
    Licence(
        "FFmpeg",
        "Copyright © 2000–2026 the FFmpeg developers. Version 9.0.3, under the GNU " +
                "General Public License, version 2 or later. It does the resizing. It " +
                "includes parts of libjpeg, as changed by the FFmpeg developers: this " +
                "software is based in part on the work of the Independent JPEG Group.",
        "https://ffmpeg.org", "gpl-3.txt"
    ),
    Licence(
        "x264",
        "Copyright © 2003–2025 x264 project. Under the GNU General Public License, " +
                "version 2 or later. It writes the H.264 video.",
        "https://www.videolan.org/developers/x264.html", "gpl-3.txt"
    ),
    Licence(
        "dav1d",
        "Copyright © 2018–2025 VideoLAN and dav1d authors. Version 1.5.5, under the " +
                "BSD 2-clause licence. It reads AV1 video.",
        "https://code.videolan.org/videolan/dav1d", "dav1d.txt"
    ),
    Licence(
        "AndroidX and Jetpack Compose",
        "Copyright © The Android Open Source Project. Under the Apache License 2.0. " +
                "They draw the screen.",
        "https://developer.android.com/jetpack/androidx", "apache-2.txt"
    ),
    Licence(
        "Kotlin and kotlinx.coroutines",
        "Copyright © JetBrains s.r.o. and contributors. Under the Apache License 2.0. " +
                "Andpeg is written in Kotlin.",
        "https://kotlinlang.org", "apache-2.txt"
    )
)

private const val HOW_ITS_BUILT =
    "https://github.com/iBrake/Andpeg/blob/main/ffmpeg-build/build-ffmpeg.sh"

/** Credits for everything Andpeg is made of, as their licences ask for. */
class LicencesActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )
        setContent {
            AndpegTheme {
                Surface(Modifier.fillMaxSize()) {
                    var open by remember { mutableStateOf<Licence?>(null) }
                    val scroll = rememberLazyListState()    // so Back returns to the same place
                    BackHandler(enabled = open != null) { open = null }
                    when (val licence = open) {
                        null -> LicenceList(scroll, onOpen = { open = it })
                        else -> LicenceText(licence)
                    }
                }
            }
        }
    }
}

@Composable
private fun LicenceList(scroll: LazyListState, onOpen: (Licence) -> Unit) {
    val context = LocalContext.current
    LazyColumn(Modifier.safeDrawingPadding(), scroll, contentPadding = PaddingValues(16.dp)) {
        item {
            Text("Licences", fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Text(
                "Andpeg is built on other people's work. Thank you to all of them.",
                fontSize = 14.sp,
                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)
            )
        }
        items(LICENCES + extraLicences) { licence ->
            HorizontalDivider()
            Column(Modifier.padding(top = 12.dp)) {
                Text(licence.name, fontWeight = FontWeight.Bold)
                Text(licence.about, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
                Row {
                    TextButton(onClick = { onOpen(licence) }) { Text("Licence") }
                    TextButton(onClick = { openWebPage(context, licence.website) }) { Text("Website") }
                }
            }
        }
        item {
            HorizontalDivider()
            Text(
                "FFmpeg, x264 and dav1d are unmodified. The exact versions, where to get " +
                        "their source code, and how they were built are all in one file.",
                fontSize = 13.sp,
                modifier = Modifier.padding(top = 12.dp)
            )
            TextButton(onClick = { openWebPage(context, HOW_ITS_BUILT) }) { Text("Source code") }
        }
    }
}

@Composable
private fun LicenceText(licence: Licence) {
    val context = LocalContext.current
    // Some of these are long, so they're shown a paragraph at a time.
    val paragraphs by produceState(emptyList<String>(), licence) {
        value = withContext(Dispatchers.IO) {
            context.assets.open("licences/${licence.file}").bufferedReader()
                .use { unwrap(it.readText()) }
        }
    }
    LazyColumn(Modifier.safeDrawingPadding(), contentPadding = PaddingValues(16.dp)) {
        item { Text(licence.name, fontSize = 24.sp, fontWeight = FontWeight.Bold) }
        items(paragraphs) { Text(it, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp)) }
    }
}

/**
 * Splits [text] into paragraphs. The files are laid out for a wide screen, so lines
 * that were only broken for width are joined up again.
 */
internal fun unwrap(text: String): List<String> =
    text.split(Regex("\\n\\s*\\n")).map { paragraph ->
        val lines = paragraph.lines().map { it.trim() }.filter { it.isNotEmpty() }
        buildString {
            lines.forEachIndexed { i, line ->
                append(line)
                if (i < lines.lastIndex) append(if (line.length > 55) ' ' else '\n')
            }
        }
    }.filter { it.isNotEmpty() }
