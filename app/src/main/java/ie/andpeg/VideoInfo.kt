package ie.andpeg

import android.net.Uri
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

/** What we know about the video the user picked. */
data class VideoInfo(
    val name: String,            // file name, e.g. "Holiday.mov"
    val sizeBytes: Long,
    val details: VideoDetails,
    val uri: Uri
)

/** The part that comes from ffprobe. */
data class VideoDetails(
    val durationMs: Long,
    val width: Int,              // as seen on screen, i.e. after rotation
    val height: Int,
    val fps: Double,
    val videoCodec: String,      // ffmpeg's names: "h264", "hevc", "av1"...
    val videoBitrate: Long?,     // bits per second, null if unknown
    val isHdr: Boolean,
    val audioCodec: String?,     // null = the video has no sound
    val audioBitrate: Long?
)

/**
 * Reads ffprobe's JSON description of a video. Returns null if there's no
 * usable video in it.
 */
fun parseProbe(json: String): VideoDetails? {
    val root = JSONObject(json)
    val format = root.optJSONObject("format") ?: return null
    val streamArray = root.optJSONArray("streams") ?: return null
    val streams = (0 until streamArray.length()).map { streamArray.getJSONObject(it) }

    // Skip "attached pictures": cover art counts as a video stream.
    val video = streams.firstOrNull {
        it.optString("codec_type") == "video" &&
                it.optJSONObject("disposition")?.optInt("attached_pic") != 1
    } ?: return null
    val audio = streams.firstOrNull { it.optString("codec_type") == "audio" }

    val seconds = format.optString("duration").toDoubleOrNull()
        ?: video.optString("duration").toDoubleOrNull()
        ?: return null
    var width = video.optInt("width")
    var height = video.optInt("height")
    if (seconds <= 0 || width <= 0 || height <= 0) return null

    // Some videos have non-square pixels; work out the width as displayed.
    val pixelShape = parseRatio(video.optString("sample_aspect_ratio"), ':')
    if (pixelShape != null) width = (width * pixelShape).roundToInt()

    // Phones record sideways and add a "rotate this" note. ffmpeg applies it.
    val sideData = video.optJSONArray("side_data_list")
    if (sideData != null) {
        for (i in 0 until sideData.length()) {
            val rotation = abs(sideData.getJSONObject(i).optInt("rotation"))
            if (rotation == 90 || rotation == 270) {
                width = height.also { height = width }
                break
            }
        }
    }

    // Not every file type records the video's own bitrate; if it's missing,
    // take the whole file's and subtract the audio.
    val audioBitrate = audio?.optString("bit_rate")?.toLongOrNull()
    val videoBitrate = video.optString("bit_rate").toLongOrNull()
        ?: format.optString("bit_rate").toLongOrNull()?.let { it - (audioBitrate ?: 0) }

    return VideoDetails(
        durationMs = (seconds * 1000).toLong(),
        width = width,
        height = height,
        fps = parseRatio(video.optString("avg_frame_rate"), '/') ?: 30.0,
        videoCodec = video.optString("codec_name"),
        videoBitrate = videoBitrate?.takeIf { it > 0 },
        // The two kinds of HDR: HDR10 and HLG.
        isHdr = video.optString("color_transfer") in setOf("smpte2084", "arib-std-b67"),
        audioCodec = audio?.optString("codec_name"),
        audioBitrate = audioBitrate?.takeIf { it > 0 }
    )
}

/** "30000/1001" -> 29.97. Null if it isn't a sensible ratio. */
private fun parseRatio(text: String, separator: Char): Double? {
    val top = text.substringBefore(separator).toDoubleOrNull() ?: return null
    val bottom = text.substringAfter(separator, "").toDoubleOrNull() ?: return null
    return if (top > 0 && bottom > 0) top / bottom else null
}
