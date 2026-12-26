package ie.andpeg

import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

/** What the user chose on the main screen. */
data class ResizeOptions(
    val startMs: Long,
    val endMs: Long,
    val resolution: Int,         // 480, 720 or 1080
    val smallAudio: Boolean,     // the "shrink the audio" checkbox
    val limitMb: Double?         // null = no size limit
)

/** What to do with the sound. */
sealed interface AudioPlan {
    val bitrate: Long

    data object None : AudioPlan { override val bitrate = 0L }
    /** Already AAC: keep it exactly as it is. */
    data class Copy(override val bitrate: Long) : AudioPlan
    /** The checkbox: 32 kHz, 48 kbps, mono. */
    data object Small : AudioPlan { override val bitrate = 48_000L }
    /** Not AAC, so it may not play everywhere: convert at normal quality. */
    data object Convert : AudioPlan { override val bitrate = 128_000L }
}

/**
 * All the sums, and the ffmpeg command line. Nothing in here touches Android,
 * so it can be tested on the PC (see ResizePlanTest.kt).
 */
class ResizePlan(private val video: VideoDetails, private val options: ResizeOptions) {

    companion object {
        /** Aim this far below the size the user typed, as ffmpeg can overshoot.
         *  With RATE_TOLERANCE below, this was enough for every real video
         *  tested. Only heavy static at a tiny bitrate has gone past it. */
        const val SAFETY_MARGIN = 0.05

        /** How far x264 may drift from the bitrate it's given. At its usual 1.0,
         *  clips of a few seconds could come out 60% too big, and had to be
         *  redone. This keeps them close, for no visible loss of quality. */
        const val RATE_TOLERANCE = 0.01

        /** 1 MB = 1,000,000 bytes: the smaller of the two definitions, so we're
         *  under the limit whichever one the other end uses. */
        const val BYTES_PER_MB = 1_000_000.0

        /** Below this there isn't enough data to make a watchable video. */
        const val MIN_VIDEO_BITRATE = 50_000L

        /** x264's speed setting. Slower presets look a little better for the
         *  same size: veryfast, faster, fast, medium, slow. */
        const val PRESET = "fast"

        /** Quality when there's no size limit. Lower = better and bigger. */
        const val QUALITY_CRF = 23

        /**
         * The size limit to start with for a newly picked video, or null for
         * none: 20 MB for anything from there up to 100 MB.
         */
        fun suggestedLimitMb(sizeBytes: Long): Int? =
            if (sizeBytes / BYTES_PER_MB > 20 && sizeBytes / BYTES_PER_MB <= 100) 20 else null

        /**
         * The output size for "480p", "720p" or "1080p": that number is the
         * video's shorter side, so 720p is 1280x720 for a normal video and
         * 720x1280 for one filmed upright. Never enlarges. H.264 needs even
         * numbers, so both sides are rounded to one.
         */
        fun outputSize(video: VideoDetails, resolution: Int): Pair<Int, Int> {
            val scale = min(1.0, resolution.toDouble() / min(video.width, video.height))
            fun even(size: Int) = maxOf(2, (size * scale / 2).roundToInt() * 2)
            return even(video.width) to even(video.height)
        }

        /** "Holiday.mov" -> "Holiday-AndpegResize.mp4" */
        fun outputName(inputName: String): String =
            inputName.substringBeforeLast('.') + "-AndpegResize.mp4"
    }

    val durationMs = options.endMs - options.startMs
    private val seconds = durationMs / 1000.0

    val dimensions = outputSize(video, options.resolution)

    val audio: AudioPlan = when {
        video.audioCodec == null -> AudioPlan.None
        options.smallAudio -> AudioPlan.Small
        video.audioCodec == "aac" && video.audioBitrate != null ->
            AudioPlan.Copy(video.audioBitrate)
        else -> AudioPlan.Convert
    }

    /** Pass 1 only measures, and half size is plenty for that: it's over twice
     *  as quick, and the finished video looks the same. */
    private val measuringSize = dimensions.let { (width, height) ->
        maxOf(2, width / 4 * 2) to maxOf(2, height / 4 * 2)
    }

    /** The size the user typed, in bytes. The output must never exceed this. */
    val limitBytes: Long? = options.limitMb?.let { (it * BYTES_PER_MB).toLong() }

    /** The size we actually aim for. */
    val targetBytes: Long? = limitBytes?.let { (it * (1 - SAFETY_MARGIN)).toLong() }

    /** Don't use more bits than the original did: it can't add quality. Codecs
     *  newer than H.264 pack more into each bit, so allow those double. */
    private val usefulBitrate: Long? = video.videoBitrate?.let {
        maxOf(MIN_VIDEO_BITRATE, if (video.videoCodec == "h264") it else it * 2)
    }

    /**
     * Bits per second left for the picture after the sound and the MP4's own
     * index are taken out of the target size. Null when there's no limit.
     */
    private val affordableBitrate: Long? = targetBytes?.let { target ->
        // The index costs roughly 16 bytes per picture and 8 per sound packet
        // (about 50 a second). Tiny, but it adds up in long videos.
        val indexBytes = 5_000 + seconds * (video.fps * 16 + 50 * 8)
        ((target - indexBytes) * 8 / seconds - audio.bitrate).toLong()
    }

    /** Video bitrate to ask ffmpeg for, or null when there's no size limit. */
    val videoBitrate: Long? =
        affordableBitrate?.let { min(it, usefulBitrate ?: Long.MAX_VALUE) }

    /** True if the clip can't be squeezed into the size asked for. */
    val isImpossible = affordableBitrate != null && affordableBitrate < MIN_VIDEO_BITRATE

    /** True if it will fit, but only by looking rough. */
    val isLowQuality: Boolean = affordableBitrate != null && !isImpossible &&
            affordableBitrate < (usefulBitrate ?: Long.MAX_VALUE) &&
            affordableBitrate / (dimensions.first * dimensions.second * min(video.fps, 30.0)) < 0.03

    /**
     * The ffmpeg options (everything after the word "ffmpeg").
     *
     * To hit a size, ffmpeg goes through the video twice: pass 1 only measures
     * how complicated each part is, and pass 2 uses that to share out the bits.
     * With no limit there's one go, aiming for a quality: pass = null.
     */
    fun ffmpegArgs(pass: Int?, bitrate: Long?, passLog: String, output: String): List<String> =
        buildList {
            fun opt(vararg args: String) = addAll(args)

            opt("-hide_banner", "-nostdin", "-y", "-loglevel", "error")
            opt("-progress", "pipe:1")           // progress reports for Ffmpeg.kt

            // Input. Seeking before -i is fast, and still exact.
            if (options.startMs > 0) opt("-ss", toSeconds(options.startMs))
            opt("-t", toSeconds(durationMs))
            opt("-fd", "0", "-i", "fd:")         // the video arrives on stdin

            // First real video track, no subtitles or chapters, and none of the
            // original's hidden details (where it was filmed, which phone...).
            opt("-map", "0:V:0", "-map_metadata", "-1", "-map_chapters", "-1")

            // Picture: H.264 in the most widely playable flavour.
            val (width, height) = if (pass == 1) measuringSize else dimensions
            val toSdr = if (video.isHdr)
                ":out_primaries=bt709:out_transfer=bt709:out_color_matrix=bt709:out_range=tv"
            else ""
            opt("-vf", "scale=$width:$height$toSdr,setsar=1,format=yuv420p")
            opt("-c:v", "libx264", "-preset", PRESET, "-profile:v", "high")
            if (bitrate != null) {
                opt("-b:v", "$bitrate", "-maxrate", "${bitrate * 2}", "-bufsize", "${bitrate * 4}")
                opt("-x264-params", "ratetol=$RATE_TOLERANCE")
            } else {
                opt("-crf", "$QUALITY_CRF")
                if (usefulBitrate != null)
                    opt("-maxrate", "$usefulBitrate", "-bufsize", "${usefulBitrate * 2}")
            }
            if (pass != null) opt("-pass", "$pass", "-passlogfile", passLog)

            if (pass == 1) {
                // Measuring only, so throw the video away. It's still written as
                // an MP4, so that both passes count the pictures the same way.
                opt("-an", "-f", "mp4", "/dev/null")
                return@buildList
            }

            // Sound.
            if (audio != AudioPlan.None) opt("-map", "0:a:0")
            when (audio) {
                AudioPlan.None -> {}
                // Without copypriorss, up to a second or so of sound from before
                // the start of the clip gets hidden in the file.
                is AudioPlan.Copy -> opt("-c:a", "copy", "-copypriorss:a", "0")
                AudioPlan.Small -> opt("-c:a", "aac", "-b:a", "48k", "-ar", "32000", "-ac", "1")
                AudioPlan.Convert -> opt("-c:a", "aac", "-b:a", "128k", "-ac", "2")
            }

            // Dated today, so it shows up as the newest video in the gallery.
            opt("-metadata", "creation_time=now")
            // Put the index at the front, so it can play while downloading.
            opt("-movflags", "+faststart", "-f", "mp4", output)
        }

    private fun toSeconds(ms: Long) = String.format(Locale.US, "%.3f", ms / 1000.0)
}
