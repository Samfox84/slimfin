package io.github.samfox84.slimfin

import android.app.Activity
import android.graphics.Color
import android.media.MediaCodecList
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Plays one film or episode. The file is played as it is when the stick can
 * decode it (direct play, the lightest); otherwise the server converts it to
 * H.264/AAC over HLS. Subtitles start on; the Menu key cycles them.
 */
@OptIn(UnstableApi::class)
class PlayerActivity : Activity() {

    private data class Sub(val index: Int, val label: String, val lang: String?, val external: Boolean,
                           val text: Boolean, val default: Boolean, val forced: Boolean)

    private lateinit var view: PlayerView
    private var player: ExoPlayer? = null
    private val handler = Handler(Looper.getMainLooper())
    private val net = Executors.newSingleThreadExecutor()
    private val session = UUID.randomUUID().toString()

    private lateinit var itemId: String
    private var mediaSourceId = ""
    private var transcoding = false
    private var subs: List<Sub> = emptyList()
    /** The chosen subtitle (index into [subs]), or -1 for off. */
    private var subChoice = -1
    private var subsApplied = false
    private var started = false
    private var stopped = false
    /** A converted stream starts at the resume point: its 0 is this far in. */
    private var offsetMs = 0L

    private fun position() = offsetMs + (player?.currentPosition ?: 0L)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Jf.init(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        itemId = intent.getStringExtra("id")!!
        val startTicks = intent.getLongExtra("start", 0L)
        view = PlayerView(this).apply {
            useController = true
            controllerShowTimeoutMs = 3500
            setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
            setShowSubtitleButton(true)
            keepScreenOn = true
            subtitleView?.setStyle(CaptionStyleCompat(Color.WHITE, Color.TRANSPARENT, Color.TRANSPARENT,
                CaptionStyleCompat.EDGE_TYPE_OUTLINE, Color.BLACK, null))
            subtitleView?.setFractionalTextSize(0.06f)
        }
        setContentView(view)
        background({ Jf.detail(itemId) }) { r ->
            r.onSuccess { prepare(it, startTicks / 10_000) }
             .onFailure { fail("Can't load this video (${it.message})") }
        }
    }

    private fun prepare(detail: JSONObject, startMs: Long) {
        val source = detail.optJSONArray("MediaSources")?.optJSONObject(0)
            ?: return fail("This item has no playable file.")
        mediaSourceId = source.optString("Id", itemId)
        val streams = source.optJSONArray("MediaStreams")
        var video: String? = null
        var audio: String? = null
        val defaultAudio = source.optInt("DefaultAudioStreamIndex", -1)
        val list = ArrayList<Sub>()
        for (i in 0 until (streams?.length() ?: 0)) {
            val s = streams!!.getJSONObject(i)
            when (s.optString("Type")) {
                "Video" -> if (video == null) video = s.optString("Codec").lowercase()
                "Audio" -> if (audio == null || s.optInt("Index") == defaultAudio) audio = s.optString("Codec").lowercase()
                "Subtitle" -> list += Sub(
                    index = s.optInt("Index"),
                    label = s.optString("DisplayTitle").ifEmpty { s.optString("Language", "Subtitles") },
                    lang = s.optString("Language").takeIf { it.isNotEmpty() },
                    external = s.optBoolean("IsExternal"),
                    text = s.optBoolean("IsTextSubtitleStream"),
                    default = s.optBoolean("IsDefault"),
                    forced = s.optBoolean("IsForced"),
                )
            }
        }
        subs = list
        /* On by default: the file's default track, else English, else the first. */
        subChoice = list.indexOfFirst { it.default }.takeIf { it >= 0 }
            ?: list.indexOfFirst { it.lang in setOf("eng", "en") && !it.forced }.takeIf { it >= 0 }
            ?: if (list.isNotEmpty()) 0 else -1
        val direct = containerOk(source.optString("Container")) && videoOk(video) && audioOk(audio)
        start(direct, startMs)
    }

    private fun start(direct: Boolean, positionMs: Long) {
        player?.release()
        transcoding = !direct
        subsApplied = false
        offsetMs = if (direct) 0L else positionMs
        val p = ExoPlayer.Builder(this, DefaultRenderersFactory(this).setEnableDecoderFallback(true))
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(15_000, 40_000, 1_500, 3_000).build())
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(this,
                DefaultHttpDataSource.Factory()
                    .setUserAgent("SlimFin/${BuildConfig.VERSION_NAME}")
                    .setAllowCrossProtocolRedirects(true)
                    .setDefaultRequestProperties(mapOf("Authorization" to Jf.playerAuth())))))
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(30_000)
            .build()
        player = p
        view.player = p
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, transcoding || subChoice < 0)
            .build()
        p.setMediaItem(if (direct) directItem() else transcodeItem(positionMs))
        p.addListener(object : Player.Listener {
            override fun onTracksChanged(tracks: Tracks) {
                if (!transcoding && !subsApplied && tracks.groups.any { it.type == C.TRACK_TYPE_TEXT }) {
                    subsApplied = true
                    applyDirectSub()
                }
            }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY && !started) { started = true; report("/Sessions/Playing"); progressLoop() }
                if (state == Player.STATE_ENDED) finish()
            }
            override fun onPlayerError(error: PlaybackException) {
                val at = position()
                if (!transcoding) {
                    Toast.makeText(this@PlayerActivity, "Converting on the server for this device...", Toast.LENGTH_SHORT).show()
                    start(direct = false, positionMs = at)
                } else fail("Playback failed: ${error.errorCodeName}")
            }
        })
        /* HLS from the server starts at the position itself. */
        if (direct && positionMs > 0) p.seekTo(positionMs)
        p.playWhenReady = true
        p.prepare()
    }

    private fun directItem(): MediaItem {
        val url = "${Jf.server}/Videos/$itemId/stream?static=true&mediaSourceId=$mediaSourceId&ApiKey=${Jf.token}"
        val external = subs.filter { it.external && it.text }.map { s ->
            MediaItem.SubtitleConfiguration.Builder(
                Uri.parse("${Jf.server}/Videos/$itemId/$mediaSourceId/Subtitles/${s.index}/0/Stream.srt?ApiKey=${Jf.token}"))
                .setMimeType(MimeTypes.APPLICATION_SUBRIP)
                .setLanguage(s.lang)
                .setLabel(s.label)
                .setId("ext${s.index}")
                .build()
        }
        return MediaItem.Builder().setUri(url).setSubtitleConfigurations(external).build()
    }

    private fun transcodeItem(positionMs: Long): MediaItem {
        val sub = subs.getOrNull(subChoice)
        val url = buildString {
            append("${Jf.server}/Videos/$itemId/master.m3u8?mediaSourceId=$mediaSourceId&ApiKey=${Jf.token}")
            append("&deviceId=${Jf.deviceId}&playSessionId=$session")
            append("&videoCodec=h264&audioCodec=aac&maxAudioChannels=2&transcodingMaxAudioChannels=2")
            append("&videoBitrate=8000000&audioBitrate=192000&maxWidth=1920&maxHeight=1080&segmentContainer=ts")
            if (positionMs > 0) append("&startTimeTicks=${positionMs * 10_000}")
            /* Burned into the picture: the simplest for an old stick. */
            if (sub != null) append("&subtitleStreamIndex=${sub.index}&subtitleMethod=Encode")
        }
        return MediaItem.Builder().setUri(url).setMimeType(MimeTypes.APPLICATION_M3U8).build()
    }

    /** Direct play: picks the chosen subtitle among the player's text tracks. */
    private fun applyDirectSub() {
        val p = player ?: return
        val wanted = subs.getOrNull(subChoice)
        val groups = p.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
        val builder = p.trackSelectionParameters.buildUpon()
        if (wanted == null || groups.isEmpty()) {
            p.trackSelectionParameters = builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
            return
        }
        val match = groups.firstOrNull { g -> g.getTrackFormat(0).id?.endsWith("ext${wanted.index}") == true }
            ?: groups.firstOrNull { g -> wanted.lang != null && langMatches(g.getTrackFormat(0).language, wanted.lang) }
            ?: groups.first()
        p.trackSelectionParameters = builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .addOverride(TrackSelectionOverride(match.mediaTrackGroup, 0))
            .build()
    }

    private fun langMatches(a: String?, b: String): Boolean {
        if (a == null) return false
        val x = a.lowercase().take(2); val y = b.lowercase().take(2)
        return x == y
    }

    /** Menu key: off, then each subtitle in turn. */
    private fun cycleSubtitles() {
        val p = player ?: return
        if (transcoding) {
            if (subs.isEmpty()) { toast("No subtitles"); return }
            subChoice = if (subChoice + 1 >= subs.size) -1 else subChoice + 1
            toast(subs.getOrNull(subChoice)?.label?.let { "Subtitles: $it" } ?: "Subtitles off")
            start(direct = false, positionMs = position())
            return
        }
        val groups = p.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
        if (groups.isEmpty()) { toast("No subtitles"); return }
        val current = groups.indexOfFirst { it.isSelected }
        val next = if (current + 1 >= groups.size) -1 else current + 1
        val builder = p.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_TEXT)
        if (next < 0) {
            p.trackSelectionParameters = builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
            toast("Subtitles off")
        } else {
            val g = groups[next]
            p.trackSelectionParameters = builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .addOverride(TrackSelectionOverride(g.mediaTrackGroup, 0)).build()
            val f = g.getTrackFormat(0)
            toast("Subtitles: " + (f.label ?: f.language ?: "track ${next + 1}"))
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val p = player
        if (event.action == KeyEvent.ACTION_DOWN && p != null) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_MENU -> { cycleSubtitles(); return true }
                KeyEvent.KEYCODE_DPAD_LEFT -> if (!view.isControllerFullyVisible) { p.seekBack(); view.showController(); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (!view.isControllerFullyVisible) { p.seekForward(); view.showController(); return true }
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> if (!view.isControllerFullyVisible) {
                    p.playWhenReady = !p.playWhenReady; view.showController(); return true }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun progressLoop() {
        handler.postDelayed(object : Runnable {
            override fun run() {
                if (stopped) return
                report("/Sessions/Playing/Progress")
                handler.postDelayed(this, 10_000)
            }
        }, 10_000)
    }

    private fun report(path: String) {
        val p = player ?: return
        val body = JSONObject()
            .put("ItemId", itemId).put("MediaSourceId", mediaSourceId).put("PlaySessionId", session)
            .put("PositionTicks", position() * 10_000).put("IsPaused", !p.playWhenReady)
            .put("CanSeek", true).put("PlayMethod", if (transcoding) "Transcode" else "DirectPlay")
        net.execute { Jf.report(path, body) }
    }

    override fun onStop() {
        super.onStop()
        stopPlayback()
        finish()
    }

    private fun stopPlayback() {
        if (stopped) return
        stopped = true
        handler.removeCallbacksAndMessages(null)
        if (started) report("/Sessions/Playing/Stopped")
        val wasTranscoding = transcoding
        player?.release()
        player = null
        if (wasTranscoding) net.execute { Jf.stopEncoding(session) }
        net.shutdown()
    }

    private fun fail(text: String) {
        toast(text)
        finish()
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    companion object {
        private val decoders: Set<String> by lazy {
            MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.filter { !it.isEncoder }
                .flatMap { it.supportedTypes.map(String::lowercase) }.toSet()
        }

        private fun containerOk(container: String) =
            container.lowercase().split(',').any { it.trim() in setOf("mkv", "matroska", "webm", "mp4", "m4v", "mov", "ts", "mpegts") }

        private fun videoOk(codec: String?): Boolean = when (codec) {
            "h264", "avc" -> "video/avc" in decoders
            "hevc", "h265" -> "video/hevc" in decoders
            "mpeg2video" -> "video/mpeg2" in decoders
            "mpeg4" -> "video/mp4v-es" in decoders
            "vp9" -> "video/x-vnd.on2.vp9" in decoders
            "vp8" -> "video/x-vnd.on2.vp8" in decoders
            "av1" -> "video/av01" in decoders
            else -> false
        }

        private fun audioOk(codec: String?): Boolean = when (codec) {
            null -> true
            "aac", "mp3", "mp2" -> true
            "ac3" -> "audio/ac3" in decoders || true
            "eac3" -> "audio/eac3" in decoders || true
            "flac" -> "audio/flac" in decoders
            "opus" -> "audio/opus" in decoders
            "vorbis" -> "audio/vorbis" in decoders
            else -> false
        }
    }
}
