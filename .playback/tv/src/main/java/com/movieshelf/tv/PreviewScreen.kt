package com.movieshelf.tv

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import android.text.format.Formatter

// Input: Movie, source status and actions. Output: Detail page. Goal: Review available copies and choose one to play.
// Description: Only known stats are shown. The preview starts on Play movie.
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Preview(
    group: MovieGroup, hosts: Map<Source, Host>, cache: PosterCache, snapshots: List<HostSnapshot>,
    origin: String, nav: FocusRequester, onBack: () -> Unit, onPlay: (MovieGroup, MovieCopy) -> Unit
) {
    // Input: Movie copies. Output: One option per copy. Goal: Allow selection when a server holds multiple versions. Description: Catalog order breaks ties.
    val choices = group.copies
    // Input: Chosen copy. Output: Saved source address. Goal: Keep source choice during playback. Description: Defaults to the first server.
    var chosenAddress by rememberSaveable(group.identity) { mutableStateOf(choices.first().source.address) }
    // Input: Most recently selected copy. Output: Saved catalog ID. Goal: Distinguish versions on the same server. Description: A changed catalog can invalidate the ID.
    var chosenId by rememberSaveable(group.identity) { mutableStateOf(choices.first().id) }
    // Input: Chosen address and available copies. Output: Selected copy. Goal: Route the Play action. Description: Falls back to the first copy if withdrawn.
    val chosen = choices.firstOrNull { it.source.address == chosenAddress && it.id == chosenId }
        ?: choices.firstOrNull { it.source.address == chosenAddress } ?: choices.first()
    // Input: Preview play button. Output: Focus requester. Goal: Provide a remote entry point. Description: Attached when preview opens.
    val playFocus = remember { FocusRequester() }
    // Input: Copy selector. Output: Focus requester. Goal: Return after choosing a source. Description: Remains attached while the choices are open.
    val selector = remember { FocusRequester() }
    // Input: Available choices. Output: First choice focus. Goal: Enter selector with OK. Description: Anchors the expanded list.
    val firstChoice = remember { FocusRequester() }
    // Input: Back control. Output: Focus requester. Goal: Reach top navigation. Description: Used when moving up from details.
    val backFocus = remember { FocusRequester() }
    // Input: Selector action. Output: Expanded state. Goal: Show choices on demand. Description: Collapses after selection.
    var expanded by remember { mutableStateOf(false) }
    // Input: Android context. Output: File size formatter context. Goal: Display readable sizes. Description: Uses locale and platform units.
    val context = LocalContext.current
    // Input: Chosen copy and its host. Output: Probed length, resolution and container. Goal: Fill the Figma stat row. Description: Null until probed.
    val media = rememberMediaInfo(chosen, hosts[chosen.source])
    val stats = listOfNotNull(
        group.year?.let { "Year" to it.toString() },
        media?.durationMs?.let { "Length" to formatLength(it) },
        media?.width?.let { width -> media.height?.let { "Resolution" to "$width × $it" } },
        media?.format?.let { "Format" to it },
        chosen.bytes.takeIf { it > 0 }?.let { "Size" to Formatter.formatShortFileSize(context, it) },
        group.info?.watchCount?.let { "Watched" to if (it == 1L) "1 time" else "$it times" }
    )
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(4.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        ShelfButton("Back to $origin", onBack, Modifier.focusRequester(backFocus).focusProperties { up = nav },
            icon = R.drawable.ic_left)
        Row(Modifier.widthIn(max = 764.dp), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            Poster(group, hosts, cache, Modifier.width(212.dp).aspectRatio(2f / 3f).clip(panelShape))
            Column(Modifier.widthIn(max = 520.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PageTitle(group.title)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    group.info?.genres.orEmpty().forEach { tag ->
                        if (!tag.equals(group.info?.presentation, ignoreCase = true)) {
                            Text(tag, color = shelfMuted, fontSize = 12.sp, modifier = Modifier.background(shelfElevated, panelShape)
                                .padding(horizontal = 10.dp, vertical = 5.dp))
                        }
                    }
                    group.info?.presentation?.takeIf(String::isNotBlank)?.let {
                        Text(it, color = shelfAccent, fontSize = 12.sp, modifier = Modifier.background(shelfSoft, panelShape)
                            .padding(horizontal = 10.dp, vertical = 5.dp))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                    stats.forEach { (label, value) ->
                        Column {
                            ShelfLabel(label)
                            Text(value, color = shelfText, fontSize = 15.sp)
                        }
                    }
                }
                ShelfDivider()
                ShelfLabel("Copies")
                Column(Modifier.fillMaxWidth().background(shelfSurface, controlShape).border(1.dp, shelfBorder, controlShape)) {
                    group.copies.forEachIndexed { index, copy ->
                        if (index > 0) ShelfDivider()
                        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            ShelfIcon(R.drawable.ic_server)
                            Text(copy.source.name, color = shelfText, modifier = Modifier.weight(1f))
                            if (copy.bytes > 0) Text(Formatter.formatShortFileSize(context, copy.bytes), color = shelfMuted)
                            // Input: Host snapshot. Output: Reachability state. Goal: Label each copy. Description: Metadata failure leaves catalog online.
                            val online = snapshots.any { it.source == copy.source && it.status != "Offline" }
                            StatusPill(if (online) "Online" else "Offline", online)
                        }
                    }
                }
                if (choices.size > 1) {
                    ShelfLabel("Play from", shelfAccent)
                    ShelfButton(chosen.source.name, { expanded = !expanded }, Modifier.focusRequester(selector)
                        .focusProperties { up = backFocus }, icon = R.drawable.ic_down)
                    if (expanded) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            itemsIndexed(choices, key = { _, copy -> "${copy.source.address}:${copy.id}" }) { index, copy ->
                                // Input: Source and copy position. Output: Option label. Goal: Identify multiple copies stored on the same host. Description: A unique source uses its name alone.
                                val option = if (choices.count { it.source.address == copy.source.address } > 1)
                                    "${copy.source.name} · Copy ${index + 1}" else copy.source.name
                                ShelfButton(option, {
                                    chosenAddress = copy.source.address
                                    chosenId = copy.id
                                    expanded = false
                                    selector.requestFocus()
                                }, if (copy == choices.first()) Modifier.focusRequester(firstChoice) else Modifier, selected = chosen == copy)
                            }
                        }
                        LaunchedEffect(Unit) { firstChoice.requestFocus() }
                    }
                }
                ShelfButton("Play movie", { onPlay(group, chosen) }, Modifier.focusRequester(playFocus)
                    .focusProperties { up = if (choices.size > 1) selector else backFocus }, primary = true, icon = R.drawable.ic_play)
            }
        }
    }
    LaunchedEffect(group.identity) { playFocus.requestFocus() }
}

