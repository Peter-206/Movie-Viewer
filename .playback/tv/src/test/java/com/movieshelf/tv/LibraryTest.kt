package com.movieshelf.tv

import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryTest {
    // Input: Documentation-only address. Output: Synthetic source. Goal: Populate the offline fixture. Description: Contains no credentials.
    private val first = Source("First", "192.0.2.1", "", "")
    // Input: Documentation-only address. Output: Second synthetic source. Goal: Test alternate copies. Description: Contains no credentials.
    private val second = Source("Second", "192.0.2.2", "", "")
    // Input: Fixture copies and metadata. Output: Grouped movies. Goal: Exercise combined filtering and sorting. Description: One title has no known metadata.
    private val catalog = buildGroups(
        listOf(MovieCopy(first, "1-0", "Up", 1, false), MovieCopy(second, "2-0", "Up", 1, false),
            MovieCopy(second, "2-1", "Arrival", 1, false), MovieCopy(first, "1-1", "B Movie", 1, false)),
        mergeRows(listOf(MetadataRow(first, 1, "Up", "", 2009, "", "Animation", 9, listOf("Family")),
            MetadataRow(second, 2, "Arrival", "", 2016, "", "Live action", 5, listOf("Drama"))))
    )

    // Input: Catalog with alternate copies and a title without metadata. Output: Count assertions. Goal: Check Library chip labels.
    // Description: Only the grouped titles with genres contribute.
    @Test
    fun countsGenresPerMovieGroup() {
        assertEquals(mapOf("Drama" to 1, "Family" to 1), countLibraryGenres(catalog))
        assertEquals(emptyMap<String, Int>(), countLibraryGenres(emptyList()))
    }

    // Input: Type, genre and source selections. Output: Matching-title assertions. Goal: Check intersection and alternate copies. Description: Presentation ignores case.
    @Test
    fun combinesFiltersAcrossCopies() {
        assertEquals(listOf("Up"), filterMovies(catalog, "animation", "Family", second.address, MovieSort.Title).map { it.title })
        assertEquals(emptyList<MovieGroup>(), filterMovies(catalog, "Animation", "Drama", second.address, MovieSort.Title))
        assertEquals("2 sources", catalog.first().sourceCaption())
    }

    // Input: Titles, years and play counts. Output: Ordered-title assertions. Goal: Check all ordering options. Description: Unknown years sort last.
    @Test
    fun sortsByTitleYearAndPlays() {
        assertEquals(listOf("Arrival", "B Movie", "Up"), filterMovies(catalog, null, null, null, MovieSort.Title).map { it.title })
        assertEquals(listOf("Arrival", "Up", "B Movie"), filterMovies(catalog, null, null, null, MovieSort.Year).map { it.title })
        assertEquals(listOf("Up", "Arrival", "B Movie"), filterMovies(catalog, null, null, null, MovieSort.Plays).map { it.title })
    }

    // Input: Desktop-style extra filters. Output: Matching-title assertions. Goal: Check Watched, Year, Studio, artwork and several-PC filters.
    // Description: B Movie has no metadata, so it counts as unwatched with no year.
    @Test
    fun appliesExtraFilters() {
        // Input: Filter set. Output: Sorted matching titles. Goal: Keep each assertion short. Description: Uses title order.
        fun titles(extra: ExtraFilters) = filterMovies(catalog, null, null, null, MovieSort.Title, extra).map { it.title }
        assertEquals(listOf("Arrival", "Up"), titles(ExtraFilters(watched = true)))
        assertEquals(listOf("B Movie"), titles(ExtraFilters(watched = false)))
        assertEquals(listOf("Up"), titles(ExtraFilters(decade = 2000)))
        assertEquals(listOf("Up"), titles(ExtraFilters(several = true)))
        assertEquals(emptyList<String>(), titles(ExtraFilters(artwork = true)))
        assertEquals(emptyList<String>(), titles(ExtraFilters(studio = "Pixar")))
    }

    // Input: Cycling chip values. Output: Next-value assertions. Goal: Check one-press cycling wraps to Any. Description: Null is Any.
    @Test
    fun cyclesChipChoices() {
        assertEquals(true, cycleChoice(null, listOf(true, false)))
        assertEquals(false, cycleChoice(true, listOf(true, false)))
        assertEquals(null, cycleChoice(false, listOf(true, false)))
        assertEquals(null, cycleChoice(null, emptyList<Int>()))
    }

    // Input: Durations. Output: Figma-style length labels. Goal: Check the Preview LENGTH stat. Description: Whole minutes, hours when over 60.
    @Test
    fun formatsLength() {
        assertEquals("2h 16m", formatLength(8_160_000))
        assertEquals("48m", formatLength(2_880_000))
        assertEquals("1h 0m", formatLength(3_600_000))
    }

    // Input: Metadata payloads with and without a filename. Output: Summary assertions. Goal: Preserve the real database name. Description: Missing names remain null.
    @Test
    fun readsOptionalDatabaseName() {
        assertEquals(HostMetadata("library.db", emptyList()), parseHostMetadata("""{"database":"library.db","rows":[]}""", first))
        assertEquals(HostMetadata(null, emptyList()), parseHostMetadata("""{"rows":[]}""", first))
    }
}

