package cc.tomko.outify.playback.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoDashTest {
    private val manifest = """
    {"contents":[{"segment_length":4,
      "audio_profiles":[{"id":13,"bitrate":96000,"codec":"mp4a.40.2","mime_type":"audio/mp4"},{"id":18,"bitrate":96000,"codec":"opus","mime_type":"audio/mp4"}],
      "video_profiles":[{"id":12,"bitrate":162467,"codec":"av01.0.00M.10","width":320,"height":180,"mime_type":"video/mp4"},
                        {"id":5,"bitrate":205702,"codec":"avc1.4d400c","width":320,"height":180,"mime_type":"video/mp4"},
                        {"id":0,"bitrate":3379812,"codec":"avc1.640028","width":1920,"height":1080,"mime_type":"video/mp4"}]}],
     "end_time_millis":18500,
     "base_urls":["https://video-cf.spotifycdn.com/segments/"],
     "initialization_template":"v1/p/{{profile_id}}/inits/{{file_type}}?fauth=a&token=b",
     "segment_template":"v1/p/{{profile_id}}/{{segment_timestamp}}.{{file_type}}?fauth=a&token=b"}
    """

    @Test
    fun buildsOneAdaptationSetEachWithOnlyH264AndAac() {
        val mpd = VideoDash.toMpd(manifest)!!
        assertEquals(2, Regex("<AdaptationSet").findAll(mpd).count())
        assertEquals(3, Regex("<Representation").findAll(mpd).count()) // 2 avc1 + 1 aac
        assertTrue("av01 and opus are skipped", !mpd.contains("av01") && !mpd.contains("opus"))
        assertTrue(mpd.contains("""media="https://video-cf.spotifycdn.com/segments/v1/p/5/${'$'}Time${'$'}.mp4?fauth=a&amp;token=b""""))
        assertTrue(mpd.contains("""initialization="https://video-cf.spotifycdn.com/segments/v1/p/13/inits/mp4?"""))
    }

    @Test
    fun timelineCoversTheWholeDurationWithAShorterLastSegment() {
        val mpd = VideoDash.toMpd(manifest)!!
        assertTrue(mpd.contains("""<S t="0" d="4" r="3"/><S d="3"/>""")) // 4 x 4 s + 3 s = 19 s >= 18.5 s
    }

    @Test
    fun manifestWithoutVideoIsNull() {
        assertNull(VideoDash.toMpd("""{"contents":[{"segment_length":4,"audio_profiles":[],"video_profiles":[]}]}"""))
        assertNotNull(VideoDash.toMpd(manifest))
    }
}
