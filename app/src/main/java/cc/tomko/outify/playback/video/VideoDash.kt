package cc.tomko.outify.playback.video

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/**
 * Turns Spotify's video manifest (`/manifests/v10/json/sources/...`) into a DASH MPD that ExoPlayer plays.
 * Segment URLs carry their own signature, so the segments need no login. Only H.264 video and AAC audio
 * are used: every phone decodes them.
 */
object VideoDash {
    /** Null when the manifest has no usable video or audio. */
    fun toMpd(manifestJson: String): String? {
        val root = Json.parseToJsonElement(manifestJson).jsonObject
        val content = root["contents"]?.jsonArray?.firstOrNull()?.jsonObject ?: return null
        val base = root["base_urls"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.content ?: return null
        val initTemplate = root["initialization_template"]?.jsonPrimitive?.content ?: return null
        val mediaTemplate = root["segment_template"]?.jsonPrimitive?.content ?: return null
        val segmentSeconds = content["segment_length"]?.jsonPrimitive?.int?.takeIf { it > 0 } ?: return null
        val durationMs = root["end_time_millis"]?.jsonPrimitive?.long ?: return null
        val video = content.profiles("video_profiles") { it.codec.startsWith("avc1") }.sortedBy { it.bitrate }
        val audio = content.profiles("audio_profiles") { it.codec.startsWith("mp4a") }.take(1)
        if (video.isEmpty() || audio.isEmpty()) return null

        val full = durationMs / 1000 / segmentSeconds
        val rest = Math.ceil((durationMs / 1000.0) - full * segmentSeconds).toLong()
        val timeline = buildString {
            if (full > 0) append("""<S t="0" d="$segmentSeconds" r="${full - 1}"/>""")
            if (rest > 0) append("""<S d="$rest"/>""")
        }

        fun set(type: String, profiles: List<Profile>) = buildString {
            append("""<AdaptationSet contentType="$type" mimeType="${profiles.first().mime}" segmentAlignment="true" startWithSAP="1">""")
            profiles.forEach { p ->
                val init = (base + initTemplate.template(p.id)).xml()
                val media = (base + mediaTemplate.template(p.id)).replace("{{segment_timestamp}}", "\$Time\$").xml()
                append("""<Representation id="${p.id}" codecs="${p.codec}" bandwidth="${p.bitrate}"""")
                if (type == "video") append(""" width="${p.width}" height="${p.height}"""")
                append("""><SegmentTemplate timescale="1" initialization="$init" media="$media"><SegmentTimeline>$timeline</SegmentTimeline></SegmentTemplate></Representation>""")
            }
            append("</AdaptationSet>")
        }

        return """<?xml version="1.0"?><MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="static" """ +
            """profiles="urn:mpeg:dash:profile:isoff-live:2011" minBufferTime="PT2S" """ +
            """mediaPresentationDuration="PT${durationMs / 1000.0}S"><Period>${set("video", video)}${set("audio", audio)}</Period></MPD>"""
    }

    private class Profile(val id: Int, val codec: String, val bitrate: Int, val width: Int, val height: Int, val mime: String)

    private fun JsonObject.profiles(key: String, keep: (Profile) -> Boolean): List<Profile> =
        (this[key] as? JsonArray).orEmpty().map { it.jsonObject }.map {
            Profile(
                id = it["id"]!!.jsonPrimitive.int,
                codec = it["codec"]!!.jsonPrimitive.content,
                bitrate = it["bitrate"]!!.jsonPrimitive.int,
                width = it["width"]?.jsonPrimitive?.int ?: 0,
                height = it["height"]?.jsonPrimitive?.int ?: 0,
                mime = it["mime_type"]!!.jsonPrimitive.content,
            )
        }.filter(keep)

    private fun String.template(profile: Int) =
        replace("{{profile_id}}", profile.toString()).replace("{{file_type}}", "mp4")

    private fun String.xml() = replace("&", "&amp;").replace("\"", "&quot;")
}
