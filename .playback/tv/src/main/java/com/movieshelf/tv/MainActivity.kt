package com.movieshelf.tv

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import androidx.tv.material3.darkColorScheme
import kotlinx.coroutines.*
import java.io.IOException

// Input: Viewer actions. Output: Screen identity. Goal: Handle remote navigation. Description: Playback overlays the current screen.
private enum class Screen(val label: String) { Discover("Discover"), Library("Library"), Sources("Sources"), NowPlaying("Now playing"), Preview("Preview") }

// Input: Host fetch results. Output: Per-source state. Goal: Keep a failing host independent. Description: Metadata 503 is handled by Host.
internal data class HostSnapshot(val source: Source, val copies: List<MovieCopy>, val rows: List<MetadataRow>, val status: String, val database: String? = null)

// Input: Activity lifecycle. Output: Full-screen viewer. Goal: Set up the TV app entry point. Description: System bars can appear transiently.
class MainActivity : ComponentActivity() {
    // Input: Android saved instance. Output: Compose content. Goal: Launch Movie Shelf. Description: Use private settings and a process-local art cache.
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                background = shelfBackground, surface = shelfSurface, primary = shelfAccent, onSurface = shelfText
            )) {
                MovieShelf(remember { SourceStore(applicationContext) }, remember { PosterCache() })
            }
        }
    }
}

// Input: Store and artwork cache. Output: App screens. Goal: Coordinate source refresh, navigation and playback.
// Description: All shared state changes run on the main thread.
@Composable
private fun MovieShelf(store: SourceStore, cache: PosterCache) {
    // Input: Private settings. Output: Active sources. Goal: Drive refresh and persistence. Description: Insertion order is significant.
    var sources by remember { mutableStateOf(store.load()) }
    // Input: Active sources. Output: Host clients. Goal: Share TLS between posters and the player. Description: Clients are rebuilt after source edits.
    val hosts = remember(sources) { sources.associateWith(::Host) }
    // Input: Source availability. Output: Starting page. Goal: Start first-run users in pairing. Description: Configured viewers start in Discover.
    var screen by remember { mutableStateOf(if (sources.isEmpty()) Screen.Sources else Screen.Discover) }
    // Input: Refresh action. Output: Reload generation. Goal: Re-fetch catalogs on demand. Description: Changes restart the load effect.
    var refresh by remember { mutableIntStateOf(0) }
    // Input: Per-host responses. Output: Latest combined snapshot. Goal: Present catalog and status. Description: Each host publishes its results as they arrive.
    var snapshots by remember { mutableStateOf(emptyList<HostSnapshot>()) }
    // Input: Refresh lifecycle. Output: Pending flag. Goal: Show feedback. Description: Source status stays visible during a manual refresh.
    var loading by remember { mutableStateOf(true) }
    // Input: Snapshot of catalogs and metadata. Output: Movie cards. Goal: Group across sources. Description: Metadata can come from any paired host.
    val groups = remember(snapshots, sources) {
        // Input: Refresh results and saved sources. Output: Active snapshots. Goal: Remove withdrawn catalogs immediately. Description: Ignore snapshots for deleted hosts.
        val activeSnapshots = snapshots.filter { it.source in sources }
        buildGroups(activeSnapshots.flatMap { it.copies }, mergeRows(activeSnapshots.flatMap { it.rows }))
    }
    // Input: Currently opened card. Output: Selection identity. Goal: Keep the preview current after a count. Description: Resolve against live groups.
    var selectedIdentity by remember { mutableStateOf<String?>(null) }
    // Input: Browse screen. Output: Preview back destination. Goal: Return to the origin. Description: Library and Discover can both open previews.
    var returnScreen by remember { mutableStateOf(Screen.Discover) }
    // Input: Selected movie and copy. Output: Playback session. Goal: Keep the playing copy and count targets stable. Description: The captured session remains available from Now playing.
    var playback by remember { mutableStateOf<Playback?>(null) }
    // Input: Player navigation. Output: Visibility flag. Goal: Keep the current movie available through Now playing. Description: Back pauses and hides the player.
    var playerVisible by remember { mutableStateOf(false) }
    // Input: Initial source inventory and Add server action. Output: Dialog visibility. Goal: Open first-run pairing automatically. Description: Only the first launch state opens it implicitly.
    var adding by remember { mutableStateOf(sources.isEmpty()) }
    // Input: App composition. Output: Coroutine scope. Goal: Finish play writes after the player closes. Description: Lives above the player.
    val scope = rememberCoroutineScope()
    // Input: Current navigation destinations. Output: Initial focus target. Goal: Make remote entry deterministic. Description: Attached to the active tab.
    val navigationFocus = remember { FocusRequester() }
    // Input: Switched screens. Output: Saved browse state. Goal: Keep filters and selection when leaving preview or playback.
    // Description: The pairing form stays transient.
    val browseState = rememberSaveableStateHolder()

    // Input: Host refresh result. Output: Updated snapshots. Goal: Publish later metadata to all screens. Description: Preserve source precedence.
    // Input (snapshot): One host result. Output: Replacement snapshot. Goal: Update only that host. Description: Retain every other host's state.
    fun publish(snapshot: HostSnapshot) {
        snapshots = sources.mapNotNull { source ->
            if (source == snapshot.source) snapshot else snapshots.firstOrNull { it.source == source }
        }
    }

    LaunchedEffect(hosts, refresh) {
        loading = true
        coroutineScope {
            hosts.map { (source, host) -> async {
                // Input: Host catalog request. Output: Optional playable copies. Goal: Detect if a host is reachable. Description: Null represents a failed catalog request.
                val copies = withContext(Dispatchers.IO) { runCatching { host.catalog() }.getOrNull() }
                if (copies == null) {
                    publish(HostSnapshot(source, emptyList(), emptyList(), "Offline"))
                    return@async
                }
                // Input: Last published state for this host. Output: Previous rows and name. Goal: Keep movie identities stable during a reload.
                // Description: Dropping rows mid-refresh would change group identities and lose card focus after a counted play.
                val previous = snapshots.firstOrNull { it.source == source }?.takeIf { it.rows.isNotEmpty() }
                publish(HostSnapshot(source, copies, previous?.rows.orEmpty(), "Loading metadata", previous?.database))
                // Input: Host metadata request. Output: Metadata result. Goal: Keep catalog available if metadata fails. Description: HTTP 503 ends the load.
                val metadata = withContext(Dispatchers.IO) { runCatching { host.metadata() } }
                // Input: Metadata result and previous rows. Output: Rows to show. Goal: Keep the last good info when a reload fails. Description: A 503 still clears info.
                val keepPrevious = metadata.exceptionOrNull() is IOException && previous != null
                publish(HostSnapshot(source, copies,
                    if (keepPrevious) previous!!.rows else metadata.getOrNull()?.rows.orEmpty(),
                    if (metadata.isSuccess || keepPrevious) "Online" else "Metadata unavailable",
                    if (keepPrevious) previous!!.database else metadata.getOrNull()?.name))
                if (metadata.exceptionOrNull() is IOException) this@coroutineScope.launch {
                    delay(15_000L)
                    // Input: Transient initial failure. Output: Optional recovered metadata. Goal: Rejoin the catalog with info. Description: Four background attempts are spaced 15 seconds apart.
                    val recovered = withContext(Dispatchers.IO) {
                        runCatching { host.metadata(List(3) { 15_000L }) }.getOrNull()
                    }
                    if (recovered != null) publish(HostSnapshot(source, copies, recovered.rows, "Online", recovered.name))
                }
            } }.awaitAll()
            loading = false
        }
    }

    // Input: Movie group. Output: Preview selection. Goal: Open the poster details. Description: Back retains the originating section.
    fun preview(group: MovieGroup) {
        if (screen != Screen.Discover && screen != Screen.Library) return
        selectedIdentity = group.identity
        returnScreen = screen
        screen = Screen.Preview
    }

    // Input: Movie, copy, and current clients. Output: Active session. Goal: Start playback and freeze its routing. Description: Includes metadata-only hosts.
    fun play(group: MovieGroup, copy: MovieCopy) {
        // Input: Selected copy and active clients. Output: Matched host. Goal: Route playback. Description: A removed source cannot start a new session.
        val host = hosts[copy.source] ?: return
        if (screen != Screen.Preview) preview(group)
        playback = Playback(group, copy, host, hosts)
        playerVisible = true
    }

    // Input: Current mode and screen. Output: One Back route. Goal: Follow the remote Back hierarchy. Description: Discover delegates Back to Android.
    BackHandler(playerVisible || screen != Screen.Discover) {
        when {
            adding -> adding = false
            playerVisible -> {
                playerVisible = false
                screen = Screen.Preview
            }
            screen == Screen.Preview -> screen = returnScreen
            else -> screen = Screen.Discover
        }
    }

    // Input: Current playback state. Output: Optional session. Goal: Choose the player or browsing UI. Description: A session captures routing.
    val session = playback
    if (session != null) {
        key(session) {
            MoviePlayer(session, playerVisible, onBack = { playerVisible = false }) {
                scope.launch {
                    // Input: Original metadata rows and pinned hosts. Output: Success flags. Goal: Count across all source databases.
                    // Description: Each server receives one independent request, and a failure on one does not stop others.
                    val counted = coroutineScope {
                        session.group.info?.rows.orEmpty().groupBy { it.source }.map { (source, rows) ->
                            // Input: Captured route and current sources. Output: Active count client. Goal: Skip removed hosts. Description: Checked before launching IO.
                            val countHost = session.hosts[source]?.takeIf { source in sources }
                            async(Dispatchers.IO) {
                                // Input: Host metadata rows. Output: Unique row IDs. Goal: Count matching copies once. Description: The host accepts up to 64 IDs.
                                val ids = rows.map { it.id }.distinct().take(64)
                                runCatching { countHost?.countPlay(ids) }.getOrNull() != null
                            }
                        }.awaitAll()
                    }
                    if (counted.any { it }) refresh++
                }
            }
        }
    }
    if (session != null && playerVisible) return

    Column(Modifier.fillMaxSize().background(shelfBackground).padding(48.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TopBar(if (screen == Screen.Preview) returnScreen else screen, sources, snapshots, session != null, navigationFocus) { destination ->
            if (destination == Screen.NowPlaying) {
                if (session != null) {
                    if (selectedIdentity != session.group.identity || screen != Screen.Preview) {
                        if (screen == Screen.Library || screen == Screen.Discover) returnScreen = screen
                        selectedIdentity = session.group.identity
                        screen = Screen.Preview
                    }
                    playerVisible = true
                }
            } else screen = destination
        }
        when (screen) {
            Screen.Discover -> browseState.SaveableStateProvider(Screen.Discover.name) {
                Discover(groups, hosts, cache, loading, navigationFocus, ::preview, ::play)
            }
            Screen.Library -> browseState.SaveableStateProvider(Screen.Library.name) {
                Library(groups, hosts, cache, loading, navigationFocus, ::preview)
            }
            Screen.Preview -> {
                // Input: Preview identity and latest groups. Output: Current preview group. Goal: Refresh info after counting. Description: Missing identity shows an unavailable message.
                val group = groups.firstOrNull { it.identity == selectedIdentity }
                    ?: session?.group?.takeIf { it.identity == selectedIdentity }
                if (group != null) browseState.SaveableStateProvider("Preview:${group.identity}") {
                    Preview(group, hosts, cache, snapshots, returnScreen.label, navigationFocus, { screen = returnScreen }, ::play)
                } else {
                    Text("Movie unavailable", color = shelfMuted)
                    LaunchedEffect(Unit) { navigationFocus.requestFocus() }
                }
            }
            Screen.Sources -> SourceScreen(sources, snapshots, loading, adding, navigationFocus,
                onOpen = { adding = true }, onClose = { adding = false }, onRefresh = { refresh++ },
                onAdd = { address, code, password, name ->
                    require(sources.none { it.address == address.trim() }) { "This host is already added." }
                    // Input: Pairing result. Output: Confirmed source. Goal: Save the verified host. Description: Only saved after a successful catalog request.
                    val source = withContext(Dispatchers.IO) { pairHost(address, code, password, name) }
                    sources = sources + source
                    store.save(sources)
                },
                onRemove = { source ->
                    sources = sources - source
                    if (playback?.copy?.source == source) {
                        playerVisible = false
                        playback = null
                    }
                    store.save(sources)
                })
            Screen.NowPlaying -> Unit
        }
    }
}

// Input: Section, sources and navigation callbacks. Output: Header. Goal: Provide persistent remote navigation.
// Description: A pill groups the four destinations and the active tab anchors Up navigation.
@Composable
private fun TopBar(
    active: Screen, sources: List<Source>, snapshots: List<HostSnapshot>, hasPlayback: Boolean,
    nav: FocusRequester, onNavigate: (Screen) -> Unit
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ShelfIcon(R.drawable.ic_film, shelfAccent)
            Text("MOVIE SHELF", color = shelfText, fontSize = 14.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp, maxLines = 1)
        }
        Row(Modifier.background(shelfSurface, CircleShape).border(1.dp, shelfBorder, CircleShape).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            listOf(Screen.Discover to R.drawable.ic_compass, Screen.Library to R.drawable.ic_grid,
                Screen.Sources to R.drawable.ic_server, Screen.NowPlaying to R.drawable.ic_tv).forEach { (tab, icon) ->
                ShelfButton(tab.label, { onNavigate(tab) }, if (tab == active) Modifier.focusRequester(nav) else Modifier,
                    enabled = tab != Screen.NowPlaying || hasPlayback, selected = tab == active, icon = icon, pill = true, navigation = true)
            }
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            StatusPill(sources.joinToString(" · ") { it.name }.ifEmpty { "No servers" },
                online = snapshots.any { it.status != "Offline" })
        }
    }
}

