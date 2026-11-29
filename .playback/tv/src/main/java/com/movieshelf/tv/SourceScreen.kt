package com.movieshelf.tv

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text

// Input: Saved hosts, connection statuses and actions. Output: Pairing form and source list. Goal: Manage remote hosts using the D-pad.
// Description: The dedicated modal owns the transient form. Database information comes from each host.
@Composable
internal fun SourceScreen(
    sources: List<Source>, snapshots: List<HostSnapshot>, loading: Boolean, adding: Boolean, nav: FocusRequester,
    onOpen: () -> Unit, onClose: () -> Unit, onRefresh: () -> Unit,
    onAdd: suspend (String, String, String, String) -> Unit, onRemove: (Source) -> Unit
) {
    // Input: Add server control. Output: Focus requester. Goal: Provide entry and dialog return focus. Description: Remains on-screen when the source list changes.
    val addFocus = remember { FocusRequester() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) { PageTitle("Sources") }
            ShelfButton(if (loading) "Refreshing…" else "Refresh", { if (!loading) onRefresh() },
                Modifier.focusProperties { up = nav }, enabled = sources.isNotEmpty())
            ShelfButton("Add server", onOpen, Modifier.focusRequester(addFocus).focusProperties { up = nav },
                primary = true, icon = R.drawable.ic_plus)
        }
        if (sources.isEmpty()) Text("No servers", color = shelfMuted)
        sources.forEach { source ->
            // Input: Latest host snapshot. Output: Display status. Goal: Identify reachability. Description: Pending hosts show the current loading state.
            val snapshot = snapshots.firstOrNull { it.source == source }
            // Input: Host status. Output: Connection label. Goal: Distinguish pending, reachable, and unreachable hosts. Description: Metadata can fail independently.
            val status = when (snapshot?.status) {
                "Offline" -> "Offline"
                null -> if (loading) "Connecting…" else "Offline"
                else -> "Online"
            }
            Row(Modifier.fillMaxWidth().background(shelfSurface, panelShape).border(1.dp, shelfBorder, panelShape).padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(34.dp).background(shelfSoft, controlShape), contentAlignment = Alignment.Center) {
                    ShelfIcon(R.drawable.ic_server, shelfAccent)
                }
                Column(Modifier.weight(1f)) {
                    Text(source.name, color = shelfText, fontWeight = FontWeight.Medium)
                    Text(listOfNotNull(source.address, snapshot?.takeUnless { it.status == "Offline" }?.let { "${it.copies.size} movies" })
                        .joinToString(" · "), color = shelfFaint, fontSize = 13.sp)
                }
                StatusPill(status, status == "Online")
                // Input: First OK on Remove. Output: Armed flag. Goal: Prevent one stray remote press from deleting a pairing.
                // Description: Moving focus away disarms it; a second OK removes the host.
                var armed by remember(source) { mutableStateOf(false) }
                ShelfButton(if (armed) "Confirm remove" else "Remove", {
                    if (!armed) armed = true
                    else {
                        addFocus.requestFocus()
                        onRemove(source)
                    }
                }, Modifier.onFocusChanged { if (!it.isFocused) armed = false }, danger = armed)
            }
        }
        Text("Movie info", color = shelfText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        if (sources.isEmpty()) Text("movies.db unavailable", color = shelfFaint, fontSize = 13.sp)
        sources.forEach { source ->
            // Input: Source and refresh results. Output: Current metadata state. Goal: Give each host a Movie info card. Description: A pending host may have no snapshot yet.
            val snapshot = snapshots.firstOrNull { it.source == source }
            Row(Modifier.fillMaxWidth().background(shelfSurface, panelShape).border(1.dp, shelfBorder, panelShape).padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(34.dp).background(shelfSoft, controlShape), contentAlignment = Alignment.Center) {
                    ShelfIcon(R.drawable.ic_grid, shelfAccent)
                }
                Column {
                    if (snapshot?.status == "Online") {
                        Text(snapshot.database ?: source.name, color = shelfText, fontWeight = FontWeight.Medium)
                        Text("${snapshot.rows.size} titles · ${snapshot.rows.count { it.genres.isNotEmpty() }} with genres · " +
                            "${snapshot.rows.count { it.year != null }} with a year · plays are counted", color = shelfFaint, fontSize = 13.sp)
                    } else {
                        Text(source.name, color = shelfText, fontWeight = FontWeight.Medium)
                        Text(if (snapshot?.status == "Loading metadata" || (snapshot == null && loading))
                            "Loading\u2026" else "movies.db unavailable", color = shelfFaint, fontSize = 13.sp)
                    }
                }
            }
        }
    }
    LaunchedEffect(adding) { if (!adding) addFocus.requestFocus() }
    if (adding) AddServerDialog(onClose, onAdd)
}

