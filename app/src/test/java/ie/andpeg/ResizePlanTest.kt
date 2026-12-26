package ie.andpeg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Checks the sums. In Android Studio: right-click this file -> Run.
 * These run on the PC, no phone needed.
 */
class ResizePlanTest {

    private fun video(
        width: Int = 1920, height: Int = 1080, bitrate: Long? = 12_000_000,
        codec: String = "h264", audioCodec: String? = "aac", audioBitrate: Long? = 192_000,
        hdr: Boolean = false
    ) = VideoDetails(60_000, width, height, 30.0, codec, bitrate, hdr, audioCodec, audioBitrate)

    private fun options(
        limitMb: Double? = 20.0, smallAudio: Boolean = false, resolution: Int = 720,
        startMs: Long = 0, endMs: Long = 60_000
    ) = ResizeOptions(startMs, endMs, resolution, smallAudio, limitMb)

    private fun args(plan: ResizePlan, pass: Int? = 2) =
        plan.ffmpegArgs(pass, plan.videoBitrate, "log", "out.mp4").joinToString(" ")

    @Test fun landscapeAndPortrait() {
        assertEquals(1280 to 720, ResizePlan.outputSize(video(), 720))
        assertEquals(720 to 1280, ResizePlan.outputSize(video(1080, 1920), 720))
        assertEquals(854 to 480, ResizePlan.outputSize(video(), 480))
    }

    @Test fun neverEnlargesAndAlwaysEven() {
        assertEquals(640 to 360, ResizePlan.outputSize(video(640, 360), 1080))
        val (w, h) = ResizePlan.outputSize(video(853, 477), 1080)
        assertEquals(0, w % 2)
        assertEquals(0, h % 2)
    }

    @Test fun videoPlusAudioComeToNinetyFivePercentOfTheLimit() {
        for (small in listOf(true, false)) {
            val plan = ResizePlan(video(), options(smallAudio = small))
            val bytes = (plan.videoBitrate!! + plan.audio.bitrate) * 60 / 8
            assertTrue("$bytes", bytes in 18_800_000..19_000_000)
        }
    }

    @Test fun sizeDependsOnTheTrimmedLength() {
        val whole = ResizePlan(video(), options())
        val half = ResizePlan(video(), options(startMs = 10_000, endMs = 40_000))
        assertEquals(30_000, half.durationMs)
        assertTrue(half.videoBitrate!! > whole.videoBitrate!! * 1.9)
    }

    @Test fun doesNotPadOutSmallVideos() {
        val plan = ResizePlan(video(bitrate = 500_000), options(limitMb = 500.0))
        assertEquals(500_000L, plan.videoBitrate)
    }

    @Test fun spotsImpossibleSizes() {
        assertTrue(ResizePlan(video(), options(limitMb = 1.0)).isImpossible)
        assertFalse(ResizePlan(video(), options(limitMb = 1.0, smallAudio = true)).isImpossible)
        assertTrue(ResizePlan(video(), options(limitMb = 1.0, smallAudio = true)).isLowQuality)
        assertFalse(ResizePlan(video(), options()).isLowQuality)
        assertFalse(ResizePlan(video(), options(limitMb = null)).isImpossible)
    }

    @Test fun audioChoices() {
        assertEquals(AudioPlan.Copy(192_000), ResizePlan(video(), options()).audio)
        assertEquals(AudioPlan.Small, ResizePlan(video(), options(smallAudio = true)).audio)
        assertEquals(AudioPlan.Convert, ResizePlan(video(audioCodec = "opus"), options()).audio)
        assertEquals(
            AudioPlan.None,
            ResizePlan(video(audioCodec = null, audioBitrate = null), options(smallAudio = true)).audio
        )
    }

    @Test fun commandLine() {
        val plan = ResizePlan(video(), options(startMs = 1500, smallAudio = true))
        assertTrue(args(plan).contains("-ss 1.500 -t 58.500 -fd 0 -i fd:"))
        assertTrue(args(plan).contains("-c:a aac -b:a 48k -ar 32000 -ac 1"))
        assertTrue(args(ResizePlan(video(), options())).contains("-c:a copy -copypriorss:a 0"))
        assertTrue(args(plan).contains("-x264-params ratetol=0.01"))
        assertTrue(args(plan).endsWith("-f mp4 out.mp4"))
        assertTrue(args(plan).contains("scale=1280:720,"))
        assertTrue(args(plan, pass = 1).contains("scale=640:360,"))
        assertTrue(args(plan, pass = 1).endsWith("-an -f mp4 /dev/null"))
        assertTrue(args(ResizePlan(video(), options(limitMb = null)), null).contains("-crf 23"))
    }

    @Test fun suggestsALimitForMediumSizedVideos() {
        assertNull(ResizePlan.suggestedLimitMb(0))
        assertNull(ResizePlan.suggestedLimitMb(20_000_000))
        assertEquals(20, ResizePlan.suggestedLimitMb(20_000_001))
        assertEquals(20, ResizePlan.suggestedLimitMb(100_000_000))
        assertNull(ResizePlan.suggestedLimitMb(100_000_001))
    }

    @Test fun outputNames() {
        assertEquals("Holiday-AndpegResize.mp4", ResizePlan.outputName("Holiday.mov"))
        assertEquals("a.b-AndpegResize.mp4", ResizePlan.outputName("a.b.mkv"))
        assertEquals("noextension-AndpegResize.mp4", ResizePlan.outputName("noextension"))
    }

    @Test fun readsProbeOutput() {
        val info = parseProbe(
            """{"streams":[
              {"codec_type":"video","codec_name":"mjpeg","width":300,"height":300,
               "disposition":{"attached_pic":1}},
              {"codec_type":"audio","codec_name":"aac","bit_rate":"128000"},
              {"codec_type":"video","codec_name":"hevc","width":1920,"height":1080,
               "sample_aspect_ratio":"1:1","avg_frame_rate":"30000/1001",
               "color_transfer":"arib-std-b67","side_data_list":[{"rotation":-90}]}],
              "format":{"duration":"12.345","bit_rate":"8128000"}}"""
        )!!
        assertEquals(1080 to 1920, info.width to info.height)
        assertEquals(12_345L, info.durationMs)
        assertEquals(29.97, info.fps, 0.01)
        assertEquals("hevc", info.videoCodec)
        assertEquals(8_000_000L, info.videoBitrate)
        assertTrue(info.isHdr)
        assertNull(parseProbe("""{"streams":[],"format":{"duration":"1"}}"""))
    }
}
