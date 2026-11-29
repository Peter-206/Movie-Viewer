package com.movieshelf.tv

import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

// Input: Probe results. Output: Known file facts. Goal: Fill the Preview LENGTH, RESOLUTION and FORMAT stats.
// Description: Any field can be null when the host or file does not report it.
internal data class MediaInfo(val durationMs: Long?, val width: Int?, val height: Int?, val format: String?)

// Input: None. Output: Process-wide probe cache. Goal: Probe each copy once per app run. Description: Keyed by the versioned copy.
private val mediaInfoCache = ConcurrentHashMap<MovieCopy, MediaInfo>()

// Input: Pinned host and copy. Output: Duration and video size. Goal: Read only the container header. Description: A silent player prepares and is released at READY.
// Description: playWhenReady stays false and no surface is attached, so nothing is decoded or shown.
@OptIn(UnstableApi::class)
private suspend fun probeTracks(context: Context, host: Host, copy: MovieCopy): Triple<Long?, Int?, Int?> =
    withContext(Dispatchers.Main) {
        // Input: Pinned client. Output: Media source. Goal: Reuse auth, pinning and Range support. Description: Same factory as playback.
        val media = ProgressiveMediaSource.Factory(OkHttpDataSource.Factory(host.client))
            .createMediaSource(MediaItem.fromUri(host.mediaUrl(copy)))
        // Input: Activity context. Output: Throwaway player. Goal: Parse the container. Description: Released in every outcome.
        val probe = ExoPlayer.Builder(context).build()
        // Input: Default track parameters. Output: All renderers off. Goal: Read track formats without opening decoders or buffering media.
        // Description: Disabled groups still appear in currentTracks with their formats.
        probe.trackSelectionParameters = probe.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
        try {
            withTimeoutOrNull(20_000L) {
                suspendCancellableCoroutine<Triple<Long?, Int?, Int?>> { done ->
                    probe.addListener(object : Player.Listener {
                        // Input: Player state. Output: Probe result at READY. Goal: Read tracks after the header is parsed. Description: Fires once.
                        override fun onPlaybackStateChanged(state: Int) {
                            if (state != Player.STATE_READY || !done.isActive) return
                            // Input: Selected tracks. Output: First video format. Goal: Report resolution. Description: Audio-only files give null.
                            val video = probe.currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO }?.getTrackFormat(0)
                            done.resume(Triple(probe.duration.takeIf { it > 0 && it != C.TIME_UNSET },
                                video?.width?.takeIf { it > 0 }, video?.height?.takeIf { it > 0 }))
                        }

                        // Input: Probe failure. Output: Empty result. Goal: Never block Preview. Description: Stats are simply omitted.
                        override fun onPlayerError(error: PlaybackException) {
                            if (done.isActive) done.resume(Triple(null, null, null))
                        }
                    })
                    probe.setMediaSource(media)
                    probe.prepare()
                }
            } ?: Triple(null, null, null)
        } finally {
            probe.release()
        }
    }

// Input: Copy and its host. Output: Media facts once known. Goal: Show the Figma stat row in Preview. Description: Cached results return immediately.
@Composable
internal fun rememberMediaInfo(copy: MovieCopy, host: Host?): MediaInfo? {
    // Input: Activity. Output: Context for the probe player. Goal: Build ExoPlayer. Description: Released by the probe.
    val context = LocalContext.current
    // Input: Cache and probe. Output: Current facts. Goal: Recompose when the probe finishes. Description: Starts from the cache.
    var info by remember(copy) { mutableStateOf(mediaInfoCache[copy]) }
    LaunchedEffect(copy, host) {
        if (info != null || host == null) return@LaunchedEffect
        try {
            // Input: HEAD request. Output: Container label. Goal: Fill FORMAT. Description: Failure leaves it null.
            val format = withContext(Dispatchers.IO) { runCatching { host.mediaFormat(copy) }.getOrNull() }
            val (duration, width, height) = probeTracks(context, host, copy)
            info = MediaInfo(duration, width, height, format)
            // Input: Probe result. Output: Cache entry only on success. Goal: Let a failed or timed-out probe retry next time the page opens.
            // Description: A missing duration means the container was not read.
            if (duration != null) mediaInfoCache[copy] = info!!
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.w("MovieShelf", "Media probe failed: ${failure.javaClass.simpleName}")
        }
    }
    return info
}

// Input: Milliseconds. Output: Length such as "2h 16m" or "48m". Goal: Match the Figma LENGTH format. Description: Rounds down to whole minutes.
internal fun formatLength(durationMs: Long): String {
    val minutes = durationMs / 60_000
    return if (minutes >= 60) "${minutes / 60}h ${minutes % 60}m" else "${minutes}m"
}
