package com.movieshelf.tv

import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

// Input: Protocol fixtures and synthetic catalogs. Output: JVM assertions. Goal: Verify compatibility with the desktop and host.
// Description: No Android runtime or live server is required.
class CatalogTest {
    // Input: Fixture host labels and IPs. Output: Distinct sources. Goal: Verify grouping across servers. Description: No real credentials are used.
    private val firstSource = Source("First", "192.0.2.1", "", "")
    // Input: Synthetic second host. Output: Distinct server identity. Goal: Test cross-server grouping. Description: Uses a documentation-only IP.
    private val secondSource = Source("Second", "192.0.2.2", "", "")

    // Input: Fixed X.509 DER fixture. Output: Expected pairing code assertion. Goal: Verify the host fingerprint. Description: Expected prefix was computed independently.
    @Test
    fun pairingCodeUsesDerBytes() {
        // Input: Base64 certificate fixture. Output: Raw DER. Goal: Test the exact bytes the host presents. Description: Public self-signed test certificate.
        val certificate = Base64.getDecoder().decode(
            "MIIBUjCB+qADAgECAgkAxpGDNvxHBRowCgYIKoZIzj0EAwMwHjEcMBoGA1UEAxMTTW92aWUgU2hlbGYgVFYgVGVzdDAeFw0yNjExMjkwMTAwMjdaFw0yNzExMjkwMTAwMjdaMB4xHDAaBgNVBAMTE01vdmllIFNoZWxmIFRWIFRlc3QwWTATBgcqhkjOPQIBBggqhkjOPQMBBwNCAATiQ3vUPr4+z+/ldfltzHqVh0gr7ykqcRQP9B+IA1lcDR32ZTP22yHzjVCghpFkwQBOaRDGJexkWjDqPZ2Q8s4VoyEwHzAdBgNVHQ4EFgQUQgl4BCJMjbaKh7vyKmUrQ7WByjQwCgYIKoZIzj0EAwMDRwAwRAIgQiZw+Hq5Lk9w7c44rMgqATLtH9f6wUm6QoVw+YClT0kCICbj56GYYy/nhhZqs85/F9e4uqjvllSEvZggcJuwBCk0"
        )
        assertEquals("796C65DA9C92", pairingCode(certificate))
    }

    // Input: Unicode password. Output: Expected SHA-256 assertion. Goal: Verify exact UTF-8 and lowercase hex. Description: The space and non-ASCII characters are retained.
    @Test
    fun passwordTokenUsesUtf8() {
        assertEquals("31723c2f2d02e386a3cb4cfa3c1afa13042a89bbb3d05d55f9ceaeff58995c39", passwordToken("Café 🎬"))
    }

    // Input: Compatibility characters and punctuation. Output: Title key assertion. Goal: Verify Unicode desktop normalization.
    // Description: Combining marks delimit runs and non-Latin letters survive.
    @Test
    fun titleKeyNormalizesUnicodeAndPunctuation() {
        assertEquals("cafe d e te 映画 42", titleKey("  Café—D’été! 映画 ４２. "))
        assertEquals("strasse 𐐨", titleKey("STRASSE / 𐐀"))
        assertEquals("", titleKey("~!"))
    }

    // Input: Release filenames. Output: Title and year assertions. Goal: Cut at the first embedded year. Description: A leading year stays in the title.
    @Test
    fun cleanTitleExtractsEmbeddedYear() {
        assertEquals("The Third Man" to 1949, cleanTitle("The.Third_Man.(1949).1080p"))
        assertEquals("Film" to 2001, cleanTitle("Film [2001] 2023"))
        assertEquals("1917" to null, cleanTitle("1917"))
        assertEquals("Movie 1080p" to null, cleanTitle("Movie.1080p"))
    }

    // Input: Two server catalogs with a metadata bridge row. Output: Merge assertions. Goal: Check precedence and transitive grouping.
    // Description: The catalog uses a year suffix and an explicit folder alias.
    @Test
    fun groupsAndMergesAcrossHosts() {
        // Input: Three alias rows. Output: Merged metadata. Goal: Connect previously separate records. Description: Row IDs can repeat across hosts.
        val metadata = mergeRows(listOf(
            MetadataRow(firstSource, 1, "Moon", "Moon folder", null, "First Studio", "", 3, listOf("Sci-Fi")),
            MetadataRow(secondSource, 1, "Luna", "Luna folder", 2009, "Later Studio", "Live action", 9, listOf("Drama")),
            MetadataRow(secondSource, 2, "Moon folder", "Luna folder", 2010, "", "", 1, listOf("Sci-Fi"))
        ))
        // Input: Merged metadata and both catalogs. Output: One movie. Goal: Verify grouping order and aliases. Description: Only the second server has artwork.
        val group = buildGroups(listOf(
            MovieCopy(firstSource, "1-0", "Moon.2009.1080p", 5, false),
            MovieCopy(secondSource, "2-0", "movie", 7, true, "Luna folder")
        ), metadata).single()
        // Input: Movie group. Output: Metadata. Goal: Verify displayed values and the count targets. Description: Original row order is retained.
        val info = requireNotNull(group.info)
        assertEquals("db:moon", group.identity)
        assertEquals("Moon", group.title)
        assertEquals(2009, group.year)
        assertEquals("First Studio", info.studio)
        assertEquals("Live action", info.presentation)
        assertEquals(listOf("Drama", "Sci-Fi"), info.genres)
        assertEquals(9L, info.watchCount)
        assertEquals(listOf(1L), info.rows.filter { it.source == firstSource }.map { it.id })
        assertEquals(listOf(1L, 2L), info.rows.filter { it.source == secondSource }.map { it.id })
        assertEquals(secondSource, group.posterCopy?.source)
    }

    // Input: Rust catalog response shape. Output: Copy assertion. Goal: Preserve versioned IDs and large byte counts. Description: Folder is optional.
    @Test
    fun parsesCatalog() {
        assertEquals(
            listOf(MovieCopy(firstSource, "1724550010000-0", "L’Été", 5_000_000_000, true)),
            parseCatalog("""{"movies":[{"id":"1724550010000-0","title":"L’Été","bytes":5000000000,"poster":true}]}""", firstSource)
        )
    }

    // Input: Mixed catalog rows. Output: One playable copy. Goal: Keep movies without artwork. Description: An invalid ID and title are skipped independently.
    @Test
    fun parsesCatalogWithoutPoster() {
        assertEquals(listOf(MovieCopy(firstSource, "42-0", "Moon", 5, false)), parseCatalog("""
            {"movies":[null,{"id":"bad","title":"Invalid","bytes":2},
                {"id":"42-0","title":"Moon","bytes":5},{"id":"43-0","title":{}}]}
        """.trimIndent(), firstSource))
    }

    // Input: Mixed metadata rows. Output: One row with defaults. Goal: Keep metadata without genres. Description: A malformed year and invalid ID cannot spoil good rows.
    @Test
    fun parsesMetadataWithoutGenres() {
        assertEquals(listOf(MetadataRow(firstSource, 2, "Moon", "", null, "", "", 0, emptyList())),
            parseMetadata("""
                {"rows":[{"id":0,"title":"Invalid"},{"id":2,"title":"Moon","year":[]},{"id":3,"title":false}]}
            """.trimIndent(), firstSource))
    }

    // Input: Rust metadata response with null and known years. Output: Parsed rows assertion. Goal: Keep IDs, counts and missing values.
    // Description: Empty metadata fields remain empty.
    @Test
    fun parsesMetadataIncludingNullYear() {
        assertEquals(
            listOf(
                MetadataRow(firstSource, 1, "", "", null, "", "", 0, emptyList()),
                MetadataRow(firstSource, 2, "Moon", "Moon folder", 2009, "Studio", "Live action", 3, listOf("Drama"))
            ),
            parseMetadata("""
                {"database":"movies.db","rows":[
                    {"id":1,"title":"","folder":"","year":null,"studio":"","presentation":"","watchCount":0,"genres":[]},
                    {"id":2,"title":"Moon","folder":"Moon folder","year":2009,"studio":"Studio","presentation":"Live action","watchCount":3,"genres":["Drama"]}
                ]}
            """.trimIndent(), firstSource)
        )
    }
}
