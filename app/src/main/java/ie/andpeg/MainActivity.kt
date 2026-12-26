package ie.andpeg

import android.Manifest
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToLong

private val RESOLUTIONS = listOf(480, 720, 1080)

private val Green = Color(0xFF1B5E20)
private val Amber = Color(0xFF7A5C00)
private val Red = Color(0xFF7A1C1C)

class MainActivity : ComponentActivity() {
    companion object {
        /** So the service knows whether a "finished" notification is any use. */
        @Volatile var isOnScreen = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Draw behind the status and navigation bars. Android 15+ insists on
        // it; asking for it makes older versions look the same.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )
        setContent {
            AndpegTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    // Stay clear of the bars, camera and keyboard.
                    Column(Modifier.safeDrawingPadding()) {
                        ResizeScreen(Modifier.weight(1f))
                        Footer()    // an ad or a donation link: see src/play and src/github
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        isOnScreen = true
    }

    override fun onStop() {
        super.onStop()
        isOnScreen = false
    }
}

@Composable
fun AndpegTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Color(0xFF7FE0B8),
        onPrimary = Color(0xFF00382A)
    ),
    content = content
)

/**
 * The chosen video and options. Kept outside the screen so they're still there
 * if Android closes and reopens it, e.g. while a resize is running.
 */
private object Form {
    var video by mutableStateOf<VideoInfo?>(null)
    var startMs by mutableLongStateOf(0L)
    var endMs by mutableLongStateOf(0L)
    var resolution by mutableIntStateOf(720)
    var smallAudio by mutableStateOf(false)
    var limitText by mutableStateOf("")
}

@Composable
fun ResizeScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()

    var loading by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }

    val job = ResizeJob.state
    val running = job is ResizeJob.State.Running

    // The system file browser. (Android's newer photo picker looks nicer, but
    // it hides the real file name, and the output is named after that.)
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        keepAccess(context, uri)
        Form.video = null
        loadError = null
        loading = true
        ResizeJob.state = ResizeJob.State.Idle
        scope.launch {
            try {
                val info = withContext(Dispatchers.IO) { Ffmpeg.probe(context, uri) }
                Form.startMs = 0
                Form.endMs = info.details.durationMs
                Form.limitText = ResizePlan.suggestedLimitMb(info.sizeBytes)?.toString() ?: ""
                Form.video = info
            } catch (e: CancellationException) {
                throw e    // the screen was closed: nothing to report
            } catch (e: Exception) {
                loadError = e.message ?: e.toString()
            }
            loading = false
        }
    }

    // Resizing works whichever answer they give, so the result doesn't matter.
    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    // Bring the progress into view when it starts, as an ad may have taken some of
    // the space (in the Play Store version), and the result when it's finished.
    val scroll = rememberScrollState()
    val finished = job is ResizeJob.State.Done || job is ResizeJob.State.Failed
    LaunchedEffect(running, finished) {
        if (running || finished) {
            delay(200)    // let it be drawn first
            scroll.animateScrollTo(scroll.maxValue)
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(scroll)
            .padding(16.dp)
    ) {
        Button(
            onClick = { picker.launch(arrayOf("video/*")) },
            enabled = !running && !loading,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
        ) {
            Text(if (Form.video == null) "Choose video" else "Choose another video", fontSize = 18.sp)
        }

        Spacer(Modifier.height(12.dp))

        if (loading) Text("Reading video…", color = Color.Gray)
        loadError?.let { MessageCard("Can't open that video", it, Red) }

        val chosen = Form.video ?: return@Column

        // --- About the video ---
        Text(chosen.name, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        StatRow("Resolution", "${chosen.details.width} × ${chosen.details.height}")
        StatRow("File size", formatSize(chosen.sizeBytes))
        StatRow("Length", formatTime(chosen.details.durationMs))

        Spacer(Modifier.height(16.dp))

        // --- Start and end ---
        TrimSection(
            video = chosen,
            startMs = Form.startMs,
            endMs = Form.endMs,
            enabled = !running,
            onChange = { start, end -> Form.startMs = start; Form.endMs = end }
        )

        Spacer(Modifier.height(16.dp))

        // --- Resolution ---
        ResolutionMenu(
            video = chosen.details,
            selected = Form.resolution,
            enabled = !running,
            onSelect = { Form.resolution = it }
        )

        Spacer(Modifier.height(8.dp))

        // --- Audio ---
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(
                    value = Form.smallAudio,
                    enabled = !running && chosen.details.audioCodec != null,
                    role = Role.Checkbox,
                    onValueChange = { Form.smallAudio = it }
                )
                .padding(vertical = 8.dp)
        ) {
            Checkbox(
                checked = Form.smallAudio,
                onCheckedChange = null,    // the whole row is tappable
                enabled = !running && chosen.details.audioCodec != null
            )
            Column(Modifier.padding(start = 12.dp)) {
                Text("Shrink the audio")
                Text(
                    if (chosen.details.audioCodec == null) "This video has no sound."
                    else "32 kHz, 48 kbps mono AAC. Fine for speech, less so for music.",
                    fontSize = 12.sp,
                    color = Color.Gray
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        // --- Size limit ---
        // Some keyboards type a comma for the decimal point.
        val limitMb = Form.limitText.replace(',', '.').toDoubleOrNull()
        val limitValid = Form.limitText.isEmpty() || (limitMb != null && limitMb > 0)
        OutlinedTextField(
            value = Form.limitText,
            onValueChange = { input ->
                Form.limitText = input.filter { it.isDigit() || it == '.' || it == ',' }.take(7)
            },
            label = { Text("Maximum file size (optional)") },
            suffix = { Text("MB") },
            supportingText = { Text("Leave empty for good quality at whatever size that takes.") },
            isError = !limitValid,
            singleLine = true,
            enabled = !running,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(8.dp))

        val plan = ResizePlan(
            chosen.details,
            ResizeOptions(
                Form.startMs, Form.endMs, Form.resolution, Form.smallAudio,
                limitMb.takeIf { limitValid }
            )
        )

        // --- Will it fit? ---
        // Only suggest things that haven't been done already.
        val suggestions = buildList {
            add("a shorter clip")
            if (Form.resolution > RESOLUTIONS.first()) add("a lower resolution")
            if (plan.audio.bitrate > AudioPlan.Small.bitrate) add("shrinking the audio")
        }.joinToString(" or ")
        if (plan.isImpossible) {
            MessageCard("Too long for that size", "Try $suggestions.", Red)
            Spacer(Modifier.height(8.dp))
        } else if (plan.isLowQuality) {
            MessageCard("This will look rough", "It's a lot to fit in that size. Try $suggestions.", Amber)
            Spacer(Modifier.height(8.dp))
        }

        // --- Go ---
        if (job is ResizeJob.State.Running) {
            LinearProgressIndicator(
                progress = { job.progress },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Resizing… ${(job.progress * 100).toInt()}%",
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(onClick = { ResizeJob.cancel() }) { Text("Cancel") }
            }
        } else {
            Button(
                onClick = {
                    focus.clearFocus()    // put the keyboard away
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    ResizeJob.start(context, chosen, plan)
                },
                enabled = limitValid && !plan.isImpossible,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
            ) {
                Text("Resize", fontSize = 18.sp)
            }
        }

        // --- Result ---
        if (job is ResizeJob.State.Failed) {
            Spacer(Modifier.height(12.dp))
            MessageCard("Resizing failed", job.message, Red)
        }
        if (job is ResizeJob.State.Done) {
            Spacer(Modifier.height(12.dp))
            MessageCard(
                "Done: ${formatSize(job.sizeBytes)}",
                "${job.name}\nSaved in Movies/Andpeg.",
                Green
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { play(context, job.uri) },
                    modifier = Modifier.weight(1f)
                ) { Text("Play") }
                Button(
                    onClick = { share(context, job.uri) },
                    modifier = Modifier.weight(1f)
                ) { Text("Share") }
            }
        }
    }
}

/** The start/end slider, with a picture of the video at each end of the clip. */
@Composable
private fun TrimSection(
    video: VideoInfo,
    startMs: Long,
    endMs: Long,
    enabled: Boolean,
    onChange: (Long, Long) -> Unit
) {
    val duration = video.details.durationMs
    val shortest = min(1000L, duration)     // keep at least a second

    // Snap to tenths of a second, as shown on screen, but do reach the very end.
    fun snap(ms: Float): Long =
        if (ms > duration - 50) duration else (ms / 100).roundToLong() * 100

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FramePreview(video, startMs, Modifier.weight(1f))
        FramePreview(video, endMs, Modifier.weight(1f))
    }
    RangeSlider(
        value = startMs.toFloat()..endMs.toFloat(),
        onValueChange = { range ->
            var start = snap(range.start)
            var end = snap(range.endInclusive)
            // Too close together: hold back whichever end is being dragged.
            if (end - start < shortest) {
                if (start != startMs) start = (end - shortest).coerceAtLeast(0)
                end = (start + shortest).coerceAtMost(duration)
                start = min(start, end - shortest)
            }
            onChange(start, end)
        },
        valueRange = 0f..duration.toFloat(),
        enabled = enabled
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("Start ${formatTime(startMs)}", fontFamily = FontFamily.Monospace, fontSize = 13.sp)
        Text("End ${formatTime(endMs)}", fontFamily = FontFamily.Monospace, fontSize = 13.sp)
    }
    Text(
        "New length: ${formatTime(endMs - startMs)}",
        fontSize = 13.sp,
        color = Color.Gray
    )
}

/** The video's picture at [timeMs]. Just a black box if Android can't read it. */
@Composable
private fun FramePreview(video: VideoInfo, timeMs: Long, modifier: Modifier) {
    val context = LocalContext.current
    var frame by remember(video) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(video, timeMs) {
        delay(150)    // wait for the slider to settle
        withContext(Dispatchers.IO) { grabFrame(context, video, timeMs) }?.let { frame = it }
    }
    Box(
        modifier
            .height(110.dp)
            .background(Color.Black)
    ) {
        frame?.let {
            Image(
                bitmap = it.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

private fun grabFrame(context: Context, video: VideoInfo, timeMs: Long): Bitmap? {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, video.uri)
        // There's no picture at the very end, so step back a little from it.
        val time = min(timeMs, video.details.durationMs - 100).coerceAtLeast(0)
        retriever.getScaledFrameAtTime(
            time * 1000, MediaMetadataRetriever.OPTION_CLOSEST, 480, 480
        )
    } catch (e: Exception) {
        null
    } finally {
        retriever.release()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ResolutionMenu(
    video: VideoDetails,
    selected: Int,
    enabled: Boolean,
    onSelect: (Int) -> Unit
) {
    // Shows the size you'll really get, e.g. "720p (1280 × 720)".
    fun label(resolution: Int): String {
        val (width, height) = ResizePlan.outputSize(video, resolution)
        val alreadySmaller = min(video.width, video.height) < resolution
        return "${resolution}p ($width × $height${if (alreadySmaller) ", not enlarged" else ""})"
    }

    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = open && enabled,
        onExpandedChange = { open = it && enabled }
    ) {
        OutlinedTextField(
            value = label(selected),
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            label = { Text("Resolution") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
            modifier = Modifier
                .menuAnchor()
                .fillMaxWidth()
        )
        ExposedDropdownMenu(expanded = open && enabled, onDismissRequest = { open = false }) {
            RESOLUTIONS.forEach { resolution ->
                DropdownMenuItem(
                    text = { Text(label(resolution)) },
                    onClick = {
                        onSelect(resolution)
                        open = false
                    }
                )
            }
        }
    }
}

@Composable
private fun MessageCard(title: String, body: String, background: Color) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = background)
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(title, fontWeight = FontWeight.Bold, color = Color.White, fontSize = 14.sp)
            Spacer(Modifier.height(2.dp))
            Text(body, fontSize = 12.sp, color = Color.White)
        }
    }
}

@Composable
private fun StatRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 1.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = Color.Gray, fontSize = 13.sp)
        Text(value, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
    }
}

/**
 * Normally we can only read the picked file until this screen closes. Ask to
 * keep access, so a resize isn't cut short, and let go of the previous video's.
 */
private fun keepAccess(context: Context, uri: Uri) {
    val resolver = context.contentResolver
    val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
    try {
        resolver.persistedUriPermissions.forEach {
            if (it.uri != uri) resolver.releasePersistableUriPermission(it.uri, read)
        }
        resolver.takePersistableUriPermission(uri, read)
    } catch (e: SecurityException) {
        // Not every app that offers files allows this. It'll work regardless,
        // as long as Andpeg isn't swiped away while it's resizing.
    }
}

private fun play(context: Context, uri: Uri) {
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, "video/mp4")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(intent, null))
}

private fun share(context: Context, uri: Uri) {
    val intent = Intent(Intent.ACTION_SEND)
        .setType("video/mp4")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    // Lets the share sheet itself show the video's name and picture.
    intent.clipData = ClipData.newUri(context.contentResolver, "Video", uri)
    context.startActivity(Intent.createChooser(intent, null))
}

private fun formatSize(bytes: Long) = formatMb(bytes / ResizePlan.BYTES_PER_MB)

private fun formatMb(mb: Double) =
    String.format(Locale.US, if (mb < 10) "%.2f MB" else "%.1f MB", mb)

/** 83400 -> "1:23.4", or "1:02:03.4" for an hour or more. */
private fun formatTime(ms: Long): String {
    val tenths = ms / 100
    val minutes = tenths / 600
    val rest = String.format(Locale.US, "%02d.%d", tenths / 10 % 60, tenths % 10)
    return if (minutes < 60) "$minutes:$rest"
    else String.format(Locale.US, "%d:%02d:%s", minutes / 60, minutes % 60, rest)
}
