package com.movieshelf.tv

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text

// Input: Sort choice. Output: Ordering and label. Goal: Present a TV-friendly sort menu. Description: Missing years sort last.
internal enum class MovieSort(val label: String) { Title("Title A–Z"), Year("Year"), Plays("Most played") }

// Input: Catalog, optional filters and sort. Output: Matching ordered groups. Goal: Drive library results.
// Description: Source compares stable addresses. Normalized title breaks ordering ties.
internal fun filterMovies(
    groups: List<MovieGroup>, type: String?, genre: String?, address: String?, sort: MovieSort,
    extra: ExtraFilters = ExtraFilters()
): List<MovieGroup> {
    // Input: Active filters and metadata. Output: Matching groups. Goal: Apply all selected constraints. Description: An unset filter accepts any value.
    val filtered = groups.filter { movie ->
        (type == null || movie.info?.presentation.equals(type, ignoreCase = true)) &&
            (genre == null || genre in movie.info?.genres.orEmpty()) &&
            (address == null || movie.copies.any { it.source.address == address }) &&
            extra.matches(movie)
    }
    // Input: Movie title. Output: Comparator. Goal: Order normalized titles consistently. Description: Breaks year and play count ties.
    val byTitle = compareBy<MovieGroup> { titleKey(it.title) }
    return when (sort) {
        MovieSort.Title -> filtered.sortedWith(byTitle)
        MovieSort.Year -> filtered.sortedWith(compareByDescending<MovieGroup> { it.year ?: Int.MIN_VALUE }.then(byTitle))
        MovieSort.Plays -> filtered.sortedWith(compareByDescending<MovieGroup> { it.info?.watchCount ?: 0L }.then(byTitle))
    }
}

// Input: Desktop filter choices. Output: One immutable filter set. Goal: Match the desktop Watched, Year, Studio, artwork and several-PC filters.
// Description: Null or false means the filter accepts every movie. Decade is the first year of a ten-year span, e.g. 2000 for 2000–2009.
internal data class ExtraFilters(
    val watched: Boolean? = null, val decade: Int? = null, val studio: String? = null,
    val artwork: Boolean = false, val several: Boolean = false
) {
    // Input: None. Output: Whether any filter is set. Goal: Enable Clear filters. Description: Defaults count as unset.
    val active get() = this != ExtraFilters()

    // Input: Movie group. Output: Match flag. Goal: Apply each set filter. Description: Missing metadata counts as unwatched, no year and no studio.
    fun matches(movie: MovieGroup): Boolean {
        // Input: Merged play count. Output: Watched flag. Goal: Split watched and unwatched. Description: Missing info means zero plays.
        val played = (movie.info?.watchCount ?: 0L) > 0
        return (watched == null || played == watched) &&
            (decade == null || movie.year?.let { it / 10 * 10 } == decade) &&
            (studio == null || movie.info?.studio.equals(studio, ignoreCase = true)) &&
            (!artwork || movie.posterCopy != null) &&
            (!several || movie.copies.map { it.source.address }.distinct().size > 1)
    }
}

// Input: Current value and choices. Output: Next value, wrapping to null. Goal: Let one remote OK cycle a filter. Description: Null means Any.
internal fun <T> cycleChoice(current: T?, choices: List<T>): T? {
    val index = if (current == null) -1 else choices.indexOf(current)
    return choices.getOrNull(index + 1)
}

// Input: Movie groups. Output: Sorted genre counts. Goal: Label filters for playable titles.
// Input (groups): Catalog groups and optional metadata. Output: Tags to count. Goal: Count movies once per genre. Description: Alternate copies share one group.
// Description: Blank genres and groups without metadata contribute nothing.
internal fun countLibraryGenres(groups: List<MovieGroup>): Map<String, Int> =
    groups.flatMap { it.info?.genres.orEmpty().filter(String::isNotBlank).distinct() }
        .groupingBy { it }.eachCount().toSortedMap()

// Input: Catalog and navigation callbacks. Output: Filter panel and poster grid. Goal: Browse with D-pad and restore the opened card.
// Description: Headers share the grid's scroll so posters have the full height as the viewer moves down.
@Composable
internal fun Library(
    groups: List<MovieGroup>, hosts: Map<Source, Host>, cache: PosterCache, loading: Boolean,
    nav: FocusRequester, onPreview: (MovieGroup) -> Unit
) {
    // Input: User filters. Output: Selected presentation. Goal: Filter movie type. Description: Null includes all types.
    var type by rememberSaveable { mutableStateOf<String?>(null) }
    // Input: User filters. Output: Selected genre. Goal: Filter by metadata. Description: Null includes every genre.
    var genre by rememberSaveable { mutableStateOf<String?>(null) }
    // Input: User filters. Output: Selected source address. Goal: Match copies by host. Description: Null includes all sources.
    var address by rememberSaveable { mutableStateOf<String?>(null) }
    // Input: Sort menu. Output: Selected ordering. Goal: Order cards. Description: Title is the initial choice.
    var sort by rememberSaveable { mutableStateOf(MovieSort.Title) }
    // Input: Watched chip. Output: Watched choice. Goal: Match the desktop Watched filter. Description: Null is Any, true Watched, false Unwatched.
    var watched by rememberSaveable { mutableStateOf<Boolean?>(null) }
    // Input: Year chip. Output: Decade start. Goal: Match the desktop Year filter. Description: Null is Any.
    var decade by rememberSaveable { mutableStateOf<Int?>(null) }
    // Input: Studio chip. Output: Studio name. Goal: Match the desktop Studio filter. Description: Null is Any.
    var studio by rememberSaveable { mutableStateOf<String?>(null) }
    // Input: Has artwork chip. Output: Toggle. Goal: Show only movies with posters. Description: Off accepts all.
    var artwork by rememberSaveable { mutableStateOf(false) }
    // Input: On several PCs chip. Output: Toggle. Goal: Show movies stored on more than one host. Description: Off accepts all.
    var several by rememberSaveable { mutableStateOf(false) }
    // Input: Extra filter state. Output: Combined filter set. Goal: Pass one value to filtering. Description: Rebuilt on each change.
    val extra = ExtraFilters(watched, decade, studio, artwork, several)
    // Input: Catalog years. Output: Decades present, newest first. Goal: Offer only useful Year choices. Description: Movies without a year are skipped.
    val decades = remember(groups) { groups.mapNotNull { it.year?.let { year -> year / 10 * 10 } }.distinct().sortedDescending() }
    // Input: Catalog studios. Output: Studios present, alphabetical. Goal: Offer only useful Studio choices. Description: Blank studios are skipped.
    val studios = remember(groups) { groups.mapNotNull { it.info?.studio?.takeIf(String::isNotBlank) }.distinct().sortedBy { it.lowercase() } }
    // Input: Sort button. Output: Expanded state. Goal: Offer sort choices. Description: Options remain in the same grid header.
    var sorting by remember { mutableStateOf(false) }
    // Input: Focused card. Output: Saved identity. Goal: Return to the same poster. Description: Stable across reordering.
    var identity by rememberSaveable { mutableStateOf<String?>(null) }
    // Input: Catalog genres. Output: Genre counts. Goal: Label chips. Description: Each group contributes once per genre.
    val genres = remember(groups) { countLibraryGenres(groups) }
    // Input: Catalog copies. Output: Source counts. Goal: Label host chips. Description: Each group contributes once per host.
    val sources = remember(groups) { groups.flatMap { it.copies.map { copy -> copy.source }.distinct() }.groupingBy { it }.eachCount() }
    // Input: Catalog and filters. Output: Visible cards. Goal: Render matches. Description: Changes preserve the on-screen filter focus.
    val shown = remember(groups, type, genre, address, sort, extra) { filterMovies(groups, type, genre, address, sort, extra) }
    // Input: Recomposition. Output: Current results for focus callbacks. Goal: Distinguish navigation from removal. Description: Detached cards can still report focus loss.
    val latestShown by rememberUpdatedState(shown)
    // Input: Card focus events. Output: Active card identity. Goal: Recover only lost card focus. Description: Ordinary movement off the grid clears it.
    var activeCard by remember { mutableStateOf<String?>(null) }
    // Input: Last processed results. Output: Previous card order. Goal: Find a surviving neighbor. Description: Updated before any scroll suspends.
    var previousShown by remember { mutableStateOf(emptyList<MovieGroup>()) }
    // Input: Saved card and results. Output: Initial focus identity. Goal: Return to the last card or start on the first. Description: Captured once results arrive.
    var restore by remember { mutableStateOf<String?>(null) }
    // Input: Grid state. Output: Scroll controller. Goal: Bring restored card into composition. Description: The first item spans all columns.
    val grid = rememberLazyGridState()
    // Input: Target card. Output: Focus requester. Goal: Focus when the card mounts. Description: Reused for a single entry request.
    val cardFocus = remember { FocusRequester() }
    // Input: First filter. Output: Fallback focus. Goal: Keep empty libraries navigable. Description: All types remains available.
    val firstFilter = remember { FocusRequester() }
    // Input: Sort menu changes. Output: Sort focus. Goal: Restore the trigger after selection. Description: Expanded choices share one stable first target.
    val sortFocus = remember { FocusRequester() }
    // Input: Sort options. Output: First option focus. Goal: Enter the menu with OK. Description: Focus returns to trigger after selection.
    val firstSort = remember { FocusRequester() }
    // Input: Entry state. Output: Initialization guard. Goal: Avoid jumping to a poster after filtering. Description: Waits for first catalog load.
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(shown, loading) {
        // Input: Active card and previous results. Output: Old card index or -1. Goal: Recover from removal. Description: The index reflects the previous ordering.
        val oldIndex = previousShown.indexOfFirst { it.identity == activeCard }
        // Input: Current results and active card. Output: Removal flag. Goal: Preserve focus on surviving cards. Description: No active card means another control owns focus.
        val cardRemoved = oldIndex >= 0 && shown.none { it.identity == activeCard }
        // Input: Old card position and surviving results. Output: Preferred fallback identity. Goal: Keep focus near its prior location.
        // Description: Minimize absolute index distance in the old order. With no survivors, reuse the old slot in the new order.
        val neighbor = if (cardRemoved) {
            // Input: New results. Output: Surviving identities. Goal: Check membership efficiently. Description: Each identity appears once.
            val shownIdentities = shown.map(MovieGroup::identity).toSet()
            previousShown.indices
                .filter { previousShown[it].identity in shownIdentities }
                .minByOrNull { kotlin.math.abs(it - oldIndex) }
                ?.let { previousShown[it].identity } ?: shown.getOrNull(oldIndex.coerceAtMost(shown.lastIndex))?.identity
        } else null
        previousShown = shown
        if (cardRemoved) activeCard = null
        if (!entered && (shown.isNotEmpty() || !loading)) {
            entered = true
            // Input: Visible cards and saved identity. Output: Restore index. Goal: Reveal the card before focusing it. Description: The header occupies index zero.
            val index = shown.indexOfFirst { it.identity == identity }.coerceAtLeast(0)
            restore = shown.getOrNull(index)?.identity
            if (restore == null) {
                grid.scrollToItem(0)
                firstFilter.requestFocus()
            }
            else if (index > 0) grid.scrollToItem(index + 1)
        } else if (cardRemoved) {
            if (neighbor == null) {
                grid.scrollToItem(0)
                firstFilter.requestFocus()
            } else {
                grid.scrollToItem(shown.indexOfFirst { it.identity == neighbor } + 1)
                restore = neighbor
            }
        } else if (!entered && grid.firstVisibleItemIndex == 0) firstFilter.requestFocus()
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.padding(start = 4.dp)) { PageTitle("Library") }
        LazyVerticalGrid(GridCells.Fixed(7), Modifier.weight(1f), state = grid, contentPadding = PaddingValues(4.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.fillMaxWidth().background(shelfSurface, panelShape).border(1.dp, shelfBorder, panelShape)
                        .padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(Modifier.background(shelfBackground, panelShape).padding(3.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                listOf(null, "Live action", "Animation", "Hybrid").forEach { choice ->
                                    ShelfButton(choice ?: "All types", { type = choice },
                                        (if (choice == null) Modifier.focusRequester(firstFilter) else Modifier).focusProperties { up = nav },
                                        selected = type == choice, pill = true)
                                }
                            }
                            Spacer(Modifier.weight(1f))
                            ShelfButton("Sort · ${sort.label}", { sorting = !sorting }, Modifier.focusRequester(sortFocus)
                                .focusProperties { up = nav }, icon = R.drawable.ic_down, pill = true)
                        }
                        if (sorting) {
                            Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                MovieSort.entries.forEach { order ->
                                    ShelfButton(order.label, {
                                        sorting = false
                                        sort = order
                                        sortFocus.requestFocus()
                                    }, if (order == MovieSort.Title) Modifier.focusRequester(firstSort) else Modifier, selected = sort == order, pill = true)
                                }
                            }
                            LaunchedEffect(Unit) { firstSort.requestFocus() }
                        }
                        ShelfDivider()
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ShelfButton("All genres", { genre = null }, selected = genre == null, pill = true)
                            // Input (name): Genre label. Output: Filter value. Goal: Identify a chip. Description: Uses the metadata spelling.
                            // Input (count): Matching movie total. Output: Label suffix. Goal: Show genre availability. Description: Counts groups.
                            genres.forEach { (name, count) ->
                                key(name) {
                                    ShelfButton("$name $count", { genre = if (genre == name) null else name },
                                        selected = genre == name, pill = true)
                                }
                            }
                        }
                        ShelfDivider()
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(3.dp)) {
                            item { ShelfButton("All sources", { address = null }, selected = address == null, pill = true) }
                            items(sources.entries.toList(), key = { it.key.address }) { (source, count) ->
                                ShelfButton("${source.name}  $count", { address = if (address == source.address) null else source.address },
                                    selected = address == source.address, pill = true, icon = R.drawable.ic_server)
                            }
                            // Input: Cycling chip choices. Output: Three desktop filter chips. Goal: One OK press steps to the next value.
                            // Description: Each chip wraps back to Any after its last value. They sit in this scrolling row so the top row keeps room for Sort.
                            item {
                                ShelfButton("Watched · " + when (watched) { null -> "Any"; true -> "Watched"; false -> "Unwatched" },
                                    { watched = cycleChoice(watched, listOf(true, false)) }, selected = watched != null, pill = true, icon = R.drawable.ic_down)
                            }
                            item {
                                ShelfButton("Year · " + (decade?.let { "${it}s" } ?: "Any"), { decade = cycleChoice(decade, decades) },
                                    enabled = decades.isNotEmpty(), selected = decade != null, pill = true, icon = R.drawable.ic_down)
                            }
                            item {
                                ShelfButton("Studio · " + (studio ?: "Any"), { studio = cycleChoice(studio, studios) }, Modifier.widthIn(max = 280.dp),
                                    enabled = studios.isNotEmpty(), selected = studio != null, pill = true, icon = R.drawable.ic_down)
                            }
                            item { ShelfButton("Has artwork", { artwork = !artwork }, selected = artwork, pill = true, icon = R.drawable.ic_film) }
                            item { ShelfButton("On several PCs", { several = !several }, selected = several, pill = true, icon = R.drawable.ic_server) }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(if (loading && groups.isEmpty()) "Loading…" else "${shown.size} movies", color = shelfText,
                            fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        type?.let { Text(it, color = shelfAccent, fontSize = 12.sp, modifier = Modifier.background(shelfSoft, panelShape).padding(6.dp)) }
                        genre?.let { Text(it, color = shelfAccent, fontSize = 12.sp, modifier = Modifier.background(shelfSoft, panelShape).padding(6.dp)) }
                        sources.keys.firstOrNull { it.address == address }?.let {
                            Text(it.name, color = shelfAccent, fontSize = 12.sp, modifier = Modifier.background(shelfSoft, panelShape).padding(6.dp))
                        }
                        Spacer(Modifier.weight(1f))
                        decade?.let { Text("${it}s", color = shelfAccent, fontSize = 12.sp, modifier = Modifier.background(shelfSoft, panelShape).padding(6.dp)) }
                        studio?.let { Text(it, color = shelfAccent, fontSize = 12.sp, maxLines = 1, modifier = Modifier.background(shelfSoft, panelShape).padding(6.dp)) }
                        ShelfButton("Clear filters", {
                            firstFilter.requestFocus(); type = null; genre = null; address = null; sort = MovieSort.Title
                            watched = null; decade = null; studio = null; artwork = false; several = false
                        }, icon = R.drawable.ic_close,
                            enabled = type != null || genre != null || address != null || sort != MovieSort.Title || extra.active)
                    }
                }
            }

            items(shown, key = { it.identity }) { movie ->
                // Input: Card focus. Output: Highlight flag. Goal: Outline the artwork and tint the title. Description: Scale applies without relayout.
                var focused by remember { mutableStateOf(false) }
                // Input: Movie and pending target. Output: Restore flag. Goal: Attach requester only to the selected card. Description: Cleared after focus is claimed.
                val restoring = movie.identity == restore
                Column((if (restoring) Modifier.focusRequester(cardFocus) else Modifier)
                    .onFocusChanged {
                        focused = it.isFocused
                        if (it.isFocused) {
                            identity = movie.identity
                            activeCard = movie.identity
                        } else if (activeCard == movie.identity && latestShown.any { it.identity == movie.identity }) {
                            activeCard = null
                        }
                    }
                    .clickable { onPreview(movie) }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    // Input: Desktop card radius. Output: Poster shape. Goal: Match grid artwork corners. Description: Uses 14 dp radius.
                    val shape = RoundedCornerShape(14.dp)
                    Poster(movie, hosts, cache, Modifier.fillMaxWidth().aspectRatio(2f / 3f)
                        .graphicsLayer { scaleX = if (focused) 1.04f else 1f; scaleY = scaleX }
                        .clip(shape).border(if (focused) 2.dp else 1.dp, if (focused) shelfAccent else shelfBorder, shape))
                    Text(movie.title, color = if (focused) shelfAccent else shelfText, fontSize = 14.sp,
                        fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(movie.year?.toString(), movie.sourceCaption()).joinToString(" · "), color = shelfFaint,
                        fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (restoring) LaunchedEffect(Unit) {
                    cardFocus.requestFocus()
                    restore = null
                }
            }
        }
    }
}
