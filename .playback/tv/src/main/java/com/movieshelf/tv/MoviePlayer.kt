package com.movieshelf.tv

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.*
import androidx.compose.ui.input.key.*
import androidx.compose.foundation.focusable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.unit.sp
import android.view.KeyEvent as AndroidKeyEvent
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Text

// Input: Selected group, copy and clients. Output: Immutable playback session. Goal: Keep stream and count routes fixed.
// Description: Routing is captured before host refresh.
internal class Playback(val group: MovieGroup, val copy: MovieCopy, val host: Host, val hosts: Map<Source, Host>)

// Input: Playback session and first-play callback. Output: Full-screen Media3 player. Goal: Play and seek with the remote.
// Description: Media3 supplies video and the Compose overlay handles remote transport controls.
@OptIn(UnstableApi::class)
@Composable
internal fun MoviePlayer(session: Playback, visible: Boolean, onBack: () -> Unit, onFirstPlay: () -> Unit) {
    // Input: Android activity. Output: UI context. Goal: Create player and controls. Description: Platform decoders come from Media3.
    val context = LocalContext.current
    // Input: Current lifecycle. Output: Lifecycle owner. Goal: Pause background audio. Description: A resumed viewer can restart playback.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Input: Recomposition. Output: Latest callback. Goal: Keep listener current. Description: The listener lives as long as the player.
    val firstPlay by rememberUpdatedState(onFirstPlay)
    // Input: Player errors. Output: Visible playback status. Goal: Explain failed streams. Description: Leaves Back available.
    var error by remember(session) { mutableStateOf<String?>(null) }
    // Input: Media3 isPlaying callbacks. Output: Screen-on flag. Goal: Keep the TV awake only while video plays. Description: Paused or ended lets the screensaver run.
    var screenAwake by remember(session) { mutableStateOf(false) }
    // Input: Media URL and authenticated client. Output: Optional ExoPlayer with ranged remote media.
    // Goal: Play the selected copy. Description: The HTTPS client validates the certificate and IP on every new connection.
    val player = remember(session) { runCatching {
        // Input: Pinned HTTP client. Output: Media3 data source factory. Goal: Preserve authentication and byte ranges. Description: Uses the same client as host APIs.
        val dataSource = OkHttpDataSource.Factory(session.host.client)
        // Input: Copy URL and data source. Output: Progressive media source. Goal: Open a remote video. Description: Media3 detects the container.
        val media = ProgressiveMediaSource.Factory(dataSource)
            .createMediaSource(MediaItem.fromUri(session.host.mediaUrl(session.copy)))
        // Input: Activity and seek increments. Output: New player. Goal: Own the player during setup. Description: Released if media configuration fails.
        val builtPlayer = ExoPlayer.Builder(context)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()
        try {
            builtPlayer.trackSelectionParameters = builtPlayer.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
            builtPlayer.setMediaSource(media)
            builtPlayer
        } catch (failure: Exception) {
            builtPlayer.release()
            throw failure
        }
    }.getOrNull() }
    if (player == null) {
        if (visible) {
            // Input: Error screen Back button. Output: Focus requester. Goal: Give the remote an active target. Description: Focus moves here when the error appears.
            val errorBackFocus = remember { FocusRequester() }
            Column(Modifier.fillMaxSize().background(Color.Black).padding(48.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ShelfButton("Back", onBack, Modifier.focusRequester(errorBackFocus), icon = R.drawable.ic_left)
                Text("Unable to start playback", color = shelfDanger)
            }
            LaunchedEffect(Unit) { errorBackFocus.requestFocus() }
        }
        return
    }
    DisposableEffect(player, lifecycle) {
        // Input: Playback events. Output: Count guard. Goal: Send one count per session. Description: Buffering, seeking and resuming do not reset it.
        var counted = false
        // Input: Media3 callbacks. Output: Count or error update. Goal: Count only actual playback. Description: isPlaying is false during buffering.
        val listener = object : Player.Listener {
            // Input: Actual playback state. Output: First-play event. Goal: Record starts once. Description: Fires only when playback begins.
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                screenAwake = isPlaying
                if (isPlaying && !counted) {
                    counted = true
                    firstPlay()
                }
            }

            // Input: Playback failure. Output: Status text. Goal: Explain why the stream stopped. Description: Uses the Media3 error code name.
            override fun onPlayerError(failure: PlaybackException) {
                error = "Playback failed (${failure.errorCodeName})"
            }
        }
        // Input: Activity lifecycle events. Output: Pause when hidden. Goal: Avoid background playback. Description: The user can resume.
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) player.pause()
        }
        lifecycle.addObserver(observer)
        player.addListener(listener)
        player.prepare()
        onDispose {
            lifecycle.removeObserver(observer)
            player.removeListener(listener)
            player.release()
        }
    }

    LaunchedEffect(visible, player) {
        if (visible && player.playbackState == Player.STATE_IDLE) player.prepare()
        if (!visible) player.pause()
    }
    LaunchedEffect(player) { if (visible) player.play() }
    if (!visible) return

    // Input: Transport key events. Output: Overlay generation. Goal: Restart the hide timer with each action. Description: An increment represents one interaction.
    var interaction by remember { mutableIntStateOf(0) }
    // Input: Timer and transport actions. Output: Overlay visibility. Goal: Clear the video after inactivity. Description: The player retains focus when controls hide.
    var controls by remember { mutableStateOf(true) }
    // Input: ExoPlayer clock. Output: Playback timeline values. Goal: Present elapsed time and duration. Description: Sampled while the overlay is visible.
    var position by remember { mutableLongStateOf(player.currentPosition) }
    // Input: Media duration. Output: Total milliseconds. Goal: Present the timeline end. Description: Unknown duration remains unset.
    var duration by remember { mutableLongStateOf(player.duration) }
    // Input: Player play intent. Output: Toggle icon state. Goal: Show the correct action even while buffering. Description: True means pause is available.
    var playing by remember { mutableStateOf(player.playWhenReady) }
    // Input: Player surface. Output: Focus target. Goal: Keep keys routed after auto-hide. Description: Remains focusable for the life of the player.
    val videoFocus = remember { FocusRequester() }
    // Input: Visible overlay. Output: Play control focus. Goal: Show the focused transport action. Description: Down can reach it from video focus.
    val toggleFocus = remember { FocusRequester() }
    // Input: Overlay Back button. Output: Focus requester. Goal: Make Back reachable from the transport row. Description: Attached while controls are visible.
    val backFocus = remember { FocusRequester() }

    // Input: Player play intent. Output: Toggled transport. Goal: Use OK and Media play/pause interchangeably. Description: Buffering still respects pause.
    fun toggle() {
        if (player.playWhenReady) player.pause() else player.play()
    }

    LaunchedEffect(controls) { if (controls) toggleFocus.requestFocus() }
    LaunchedEffect(interaction) {
        delay(4_000)
        videoFocus.requestFocus()
        controls = false
    }
    LaunchedEffect(controls, interaction) {
        while (controls) {
            position = player.currentPosition
            duration = player.duration
            playing = player.playWhenReady
            delay(250)
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)
        .onPreviewKeyEvent { event ->
            // Input: Native Android key. Output: Transport command keycode. Goal: Recognize D-pad and media buttons. Description: Repeated key-down can seek repeatedly.
            val keyCode = event.nativeKeyEvent.keyCode
            // Input: Key and overlay. Output: Handling flag. Goal: Allow ordinary focus navigation to reach overlay actions. Description: Focused buttons receive their own OK click.
            val handled = keyCode in listOf(AndroidKeyEvent.KEYCODE_DPAD_LEFT, AndroidKeyEvent.KEYCODE_DPAD_RIGHT,
                AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, AndroidKeyEvent.KEYCODE_MEDIA_PLAY, AndroidKeyEvent.KEYCODE_MEDIA_PAUSE,
                AndroidKeyEvent.KEYCODE_MEDIA_FAST_FORWARD, AndroidKeyEvent.KEYCODE_MEDIA_REWIND)
            if (handled && event.type == KeyEventType.KeyDown) {
                when (keyCode) {
                    AndroidKeyEvent.KEYCODE_DPAD_LEFT, AndroidKeyEvent.KEYCODE_MEDIA_REWIND -> player.seekBack()
                    AndroidKeyEvent.KEYCODE_DPAD_RIGHT, AndroidKeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> player.seekForward()
                    AndroidKeyEvent.KEYCODE_MEDIA_PLAY -> player.play()
                    AndroidKeyEvent.KEYCODE_MEDIA_PAUSE -> player.pause()
                    else -> toggle()
                }
                controls = true
                interaction++
            }
            handled
        }) {
        AndroidView(factory = { viewContext ->
            PlayerView(viewContext).apply {
                this.player = player
                useController = false
                isFocusable = false
                descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
            }
        }, modifier = Modifier.fillMaxSize(), update = { it.keepScreenOn = screenAwake }, onRelease = { it.player = null })
        Box(Modifier.align(Alignment.Center).size(1.dp).focusRequester(videoFocus)
            .focusProperties { down = if (controls) toggleFocus else FocusRequester.Default }
            .onKeyEvent { event ->
                if (event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter) {
                    if (event.type == KeyEventType.KeyUp) {
                        toggle()
                        controls = true
                        interaction++
                    }
                    true
                } else false
            }.focusable())
        if (controls) {
            Row(Modifier.align(Alignment.TopStart).fillMaxWidth().background(Brush.verticalGradient(listOf(Color(0xCC000000), Color.Transparent)))
                .padding(start = 48.dp, top = 48.dp, end = 48.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                ShelfButton("Back", onBack, Modifier.focusRequester(backFocus).focusProperties { down = toggleFocus }, icon = R.drawable.ic_left)
                Text(session.group.title, color = shelfText, fontSize = 22.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xEE000000))))
                .padding(start = 48.dp, end = 48.dp, top = 24.dp, bottom = 48.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(android.text.format.DateUtils.formatElapsedTime(position / 1000), color = shelfMuted, fontSize = 12.sp)
                    Box(Modifier.weight(1f).height(4.dp).background(shelfStrong, CircleShape)) {
                        // Input: Elapsed and total milliseconds. Output: Progress fraction. Goal: Fill the timeline. Description: Linear fraction is elapsed divided by total.
                        if (duration > 0) Box(Modifier.fillMaxWidth((position.toFloat() / duration).coerceIn(0f, 1f))
                            .fillMaxHeight().background(shelfAccent, CircleShape))
                    }
                    Text(if (duration > 0) android.text.format.DateUtils.formatElapsedTime(duration / 1000) else "–:––",
                        color = shelfMuted, fontSize = 12.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ShelfButton("", { toggle(); interaction++ }, Modifier.focusRequester(toggleFocus).focusProperties { up = backFocus },
                        primary = true, pill = true, icon = if (playing) R.drawable.ic_pause else R.drawable.ic_play,
                        description = if (playing) "Pause" else "Play")
                    Column {
                        Text(session.group.title, color = shelfText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(session.copy.source.name, color = shelfMuted, fontSize = 12.sp)
                    }
                }
            }
        }
        error?.let { message ->
            Text(message, color = shelfDanger, modifier = Modifier.align(Alignment.Center)
                .padding(48.dp).background(shelfBackground).padding(12.dp))
        }
    }
}

