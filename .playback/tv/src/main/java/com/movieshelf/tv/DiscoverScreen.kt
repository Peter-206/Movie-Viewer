package com.movieshelf.tv

import android.os.Build
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text

// Input: Catalog and actions. Output: Discover page. Goal: Browse five cover positions from a single stable D-pad target.
// Description: Side covers move around the selected poster while the centered control keeps focus.
@Composable
internal fun Discover(
    groups: List<MovieGroup>, hosts: Map<Source, Host>, cache: PosterCache, loading: Boolean,
    nav: FocusRequester, onPreview: (MovieGroup) -> Unit, onPlay: (MovieGroup, MovieCopy) -> Unit
) {
    // Input: Catalog. Output: Featured titles. Goal: Prefer unwatched titles with posters. Description: Keep existing catalog precedence for ties.
    val featured = remember(groups) {
        groups.sortedBy { (if (it.posterCopy == null) 2 else 0) + (if ((it.info?.watchCount ?: 0) > 0) 1 else 0) }.take(5)
    }
    // Input: Browse position. Output: Stable identity. Goal: Restore selection when returning. Description: Defaults to the third title where available.
    var identity by rememberSaveable { mutableStateOf<String?>(null) }
    // Input: Last active control. Output: Saved focus slot. Goal: Return to poster or action. Description: Kept through preview.
    var focusSlot by rememberSaveable { mutableIntStateOf(0) }
    // Input: Featured movies and identity. Output: Visible position. Goal: Resolve refreshed catalog. Description: Missing selections fall back to the center of the first five.
    val position = featured.indexOfFirst { it.identity == identity }.takeIf { it >= 0 } ?: (featured.size / 2)
    // Input: Carousel position. Output: Current movie. Goal: Drive artwork and actions. Description: Null means this page is empty.
    val movie = featured.getOrNull(position)
    // Input: Movie artwork. Output: Backdrop. Goal: Tint the page with the selected cover. Description: Older Android versions use a weaker unblurred image.
    val backdrop = rememberPoster(movie?.posterCopy, hosts, cache)
    // Input: Three browse actions. Output: Focus requesters. Goal: Restore specific controls. Description: Poster, play and details are stable slots.
    val targets = remember { List(5) { FocusRequester() } }
    // Input: Center poster focus. Output: Scale flag. Goal: Make D-pad location visible. Description: The amber selected border persists when actions have focus.
    var posterFocused by remember { mutableStateOf(false) }

    // Input: Signed movement. Output: Updated selection. Goal: Advance with arrows or D-pad. Description: Wrap around available titles.
    fun move(direction: Int) {
        identity = featured[Math.floorMod(position + direction, featured.size)].identity
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (backdrop != null) {
            // Compose blur uses Android RenderEffect on API 31+ and becomes a no-op earlier.
            Image(backdrop.asImageBitmap(), null, Modifier.matchParentSize().blur(36.dp),
                contentScale = ContentScale.Crop, alpha = if (Build.VERSION.SDK_INT >= 31) 0.42f else 0.15f)
        }
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color(0x303A2C14), shelfBackground))))
        // Input: Available height. Output: Center poster height. Goal: Fit action row on TV. Description: Remaining content can scroll on smaller displays.
        // The height budget subtracts 200 dp for the heading, rows, padding, and spacing to fit the safe area.
        val posterHeight = (maxHeight - 200.dp).coerceIn(120.dp, 276.dp)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PageTitle("Discover")
            if (movie == null) {
                Text(if (loading) "Loading…" else "No movies", color = shelfMuted)
            } else {
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically) {
                    for (offset in -2..2) {
                        // Input: Current position and relative slot. Output: Optional adjacent movie. Goal: Arrange centered covers. Description: Blank slots preserve alignment at the ends.
                        val cover = if (featured.size >= 5) featured[Math.floorMod(position + offset, featured.size)]
                            else featured.getOrNull(position + offset)
                        // Input: Relative slot and available height. Output: Poster size. Goal: Emphasize the center. Description: Side covers are 75 percent as tall.
                        val height = if (offset == 0) posterHeight else posterHeight * 0.75f
                        // Input: Poster height. Output: Portrait dimensions. Goal: Preserve 2:3 artwork. Description: Width equals two thirds of height.
                        val size = Modifier.size(height * (2f / 3f), height)
                        if (cover == null) Spacer(size)
                        else {
                            Box(size.then(if (offset == 0) Modifier.focusRequester(targets[0])
                                .focusProperties { up = nav; down = targets[1] }
                                .onFocusChanged { posterFocused = it.isFocused; if (it.isFocused) focusSlot = 0 }
                                .onPreviewKeyEvent { event ->
                                    if (event.key == Key.DirectionLeft || event.key == Key.DirectionRight) {
                                        if (event.type == KeyEventType.KeyDown) move(if (event.key == Key.DirectionLeft) -1 else 1)
                                        true
                                    } else false
                                }
                                .clickable { onPreview(movie) } else Modifier)
                                .graphicsLayer {
                                    alpha = if (offset == 0) 1f else if (offset == -1 || offset == 1) 0.58f else 0.35f
                                    scaleX = if (offset == 0 && posterFocused) 1.035f else 1f
                                    scaleY = scaleX
                                }.clip(panelShape)
                                .border(if (offset == 0) 2.dp else 0.dp, if (offset == 0) shelfAccent else Color.Transparent, panelShape)) {
                                Poster(cover, hosts, cache, Modifier.matchParentSize())
                                Column(Modifier.align(Alignment.BottomStart).fillMaxWidth()
                                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
                                    .padding(start = 12.dp, end = 12.dp, top = 24.dp, bottom = 10.dp)) {
                                    Text(cover.title, fontSize = if (offset == 0) 18.sp else 13.sp, color = shelfText,
                                        fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(cover.sourceCaption(), fontSize = 11.sp, color = shelfMuted, maxLines = 1,
                                        overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text((position + 1).toString().padStart(2, '0'), color = shelfAccent, fontSize = 12.sp)
                    Box(Modifier.width(100.dp).height(2.dp).background(shelfStrong)) {
                        // Input: One-based index and list size. Output: Progress fraction. Goal: Mark current position. Description: Linear fraction is position divided by count.
                        Box(Modifier.fillMaxWidth((position + 1f) / featured.size).fillMaxHeight().background(shelfAccent))
                    }
                    Text(featured.size.toString().padStart(2, '0'), color = shelfFaint, fontSize = 12.sp)
                    Spacer(Modifier.weight(1f))
                    ShelfButton("", { move(-1) }, Modifier.focusRequester(targets[3])
                        .onFocusChanged { if (it.isFocused) focusSlot = 3 }
                        .focusProperties { up = targets[0] }, icon = R.drawable.ic_left, description = "Previous movie", pill = true)
                    ShelfButton("", { move(1) }, Modifier.focusRequester(targets[4])
                        .onFocusChanged { if (it.isFocused) focusSlot = 4 }
                        .focusProperties { up = targets[0] }, icon = R.drawable.ic_right, description = "Next movie", pill = true)
                }
                ShelfDivider()
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(movie.title, color = shelfText, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        Text("Available on " + movie.copies.map { it.source.name }.distinct().joinToString(" · "),
                            color = shelfMuted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    ShelfButton("Play movie", { onPlay(movie, movie.copies.first()) },
                        Modifier.focusRequester(targets[1]).onFocusChanged { if (it.isFocused) focusSlot = 1 }.focusProperties { up = targets[3] },
                        primary = true, icon = R.drawable.ic_play)
                    ShelfButton("Movie details", { onPreview(movie) },
                        Modifier.focusRequester(targets[2]).onFocusChanged { if (it.isFocused) focusSlot = 2 }.focusProperties { up = targets[4] })
                }
            }
        }
    }
    LaunchedEffect(movie != null) {
        if (movie != null) targets[focusSlot].requestFocus() else nav.requestFocus()
    }
}

