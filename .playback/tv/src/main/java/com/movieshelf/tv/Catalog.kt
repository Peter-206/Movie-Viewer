package com.movieshelf.tv

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import java.security.MessageDigest
import java.text.Normalizer

// Input: Host settings. Output: Persistent identity. Goal: Reopen a paired host. Description: Certificate is Base64 DER.
data class Source(val name: String, val address: String, val certificate: String, val token: String)

// Input: Catalog fields and host. Output: A playable copy. Goal: Route requests. Description: IDs belong to one catalog version.
data class MovieCopy(val source: Source, val id: String, val title: String, val bytes: Long, val poster: Boolean, val folder: String = "")

// Input: Database fields and host. Output: One metadata row. Goal: Keep original IDs for counting. Description: A year can be missing.
data class MetadataRow(
    val source: Source, val id: Long, val title: String, val folder: String, val year: Int?,
    val studio: String, val presentation: String, val watchCount: Long, val genres: List<String>
)

// Input: Merged database fields. Output: Shared movie info. Goal: Match and count copies. Description: Values retain merge precedence.
data class MovieInfo(
    val keys: List<String>, val title: String, val year: Int?, val genres: List<String>,
    val studio: String, val presentation: String, val watchCount: Long, val rows: List<MetadataRow>
)

// Input: Movie identity and copies. Output: One card. Goal: Present a movie across hosts. Description: The first copy with art supplies the poster.
data class MovieGroup(val identity: String, val title: String, val year: Int?, val info: MovieInfo?, val copies: List<MovieCopy>) {
    // Input: Copies. Output: Optional poster source. Goal: Use available art. Description: Catalog order breaks ties.
    val posterCopy get() = copies.firstOrNull { it.poster }
}

// Input: Bytes. Output: Lowercase SHA-256 hex. Goal: Match the host protocol. Description: Encode each digest byte as two characters.
private fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }

// Input: Password. Output: Bearer token. Goal: Authenticate. Description: Hash the exact UTF-8 bytes.
fun passwordToken(password: String) = sha256Hex(password.toByteArray(Charsets.UTF_8))

// Input: Raw DER certificate bytes. Output: Twelve uppercase hex characters. Goal: Verify a host during pairing. Description: Truncate SHA-256.
fun pairingCode(certificate: ByteArray) = sha256Hex(certificate).take(12).uppercase()

// Input: Display title. Output: Comparison key. Goal: Match the desktop. Description: NFKD and lowercase before replacing runs of nonletters and nonnumbers.
fun titleKey(title: String): String = Normalizer.normalize(title, Normalizer.Form.NFKD)
    .lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

// Input: Catalog title. Output: Clean display title and optional year. Goal: Remove release tags. Description: The first embedded 19xx or 20xx marks the cut.
fun cleanTitle(rawTitle: String): Pair<String, Int?> {
    // Input: Catalog title. Output: Normalized spacing. Goal: Recognize release-style names. Description: Replace dots and underscores too.
    val spaced = rawTitle.replace(Regex("[._]+"), " ").replace(Regex("[\\s\\p{Z}]+"), " ").trim()
    // Input: Normalized title. Output: Optional regex match. Goal: Locate an embedded year. Description: The title must have a prefix.
    val release = Regex("^(.+?)[\\s(\\[]+((?:19|20)[0-9]{2})(?:[\\s)\\]]|$)").find(spaced)
    return if (release == null) spaced.ifEmpty { rawTitle } to null
    else release.groupValues[1].trim() to release.groupValues[2].toInt()
}

// Input: Metadata rows in host order. Output: Merged entries. Goal: Match desktop precedence. Description: Shared keys transitively merge first matches.
fun mergeRows(rows: List<MetadataRow>): List<MovieInfo> {
    // Input: Rows. Output: Ordered working groups. Goal: Preserve first appearance. Description: Later overlapping groups are removed.
    val groups = mutableListOf<MovieInfo>()
    for (row in rows) {
        // Input: Row title and folder. Output: Distinct comparison keys. Goal: Find overlapping groups. Description: Ignore empty keys.
        val keys = listOf(titleKey(row.title), titleKey(row.folder)).filter(String::isNotEmpty).distinct()
        // Input: Keys and groups. Output: Matching group indices. Goal: Keep the earliest group in place. Description: Indices ascend.
        val matches = groups.indices.filter { index -> groups[index].keys.any(keys::contains) }
        // Input: Row. Output: Single-row entry. Goal: Combine it last. Description: Counts start at zero on the desktop.
        val entry = MovieInfo(keys, row.title, row.year, row.genres.distinct(), row.studio,
            row.presentation, maxOf(0, row.watchCount), listOf(row))
        if (matches.isEmpty()) {
            groups.add(entry)
            continue
        }
        groups[matches.first()] = (matches.map { groups[it] } + entry).reduce { first, next ->
            first.copy(
                keys = (first.keys + next.keys).distinct(),
                year = first.year ?: next.year,
                genres = (first.genres + next.genres).distinct(),
                studio = first.studio.ifEmpty { next.studio },
                presentation = first.presentation.ifEmpty { next.presentation },
                watchCount = maxOf(first.watchCount, next.watchCount),
                rows = first.rows + next.rows
            )
        }
        matches.drop(1).asReversed().forEach(groups::removeAt)
    }
    return groups.map { it.copy(genres = it.genres.sorted()) }
}

// Input: Catalog copy and first-wins key index. Output: Optional metadata. Goal: Match by title or folder. Description: Try prefixes before each embedded year last.
fun findInfo(movie: MovieCopy, index: Map<String, MovieInfo>): MovieInfo? {
    // Input: Copy title. Output: Normalized title. Goal: Match direct and release-style names. Description: Use the shared key function.
    val title = titleKey(movie.title)
    // Input: Title and folder. Output: Ordered candidate keys. Goal: Match desktop precedence. Description: Each embedded year contributes a prefix.
    val candidates = listOf(title, titleKey(movie.folder)) +
        Regex(" (?:19|20)[0-9]{2}(?= |$)").findAll(title).map { title.substring(0, it.range.first) }.toList()
    return candidates.firstNotNullOfOrNull { index[it] }
}

// Input: Catalog copies and metadata. Output: Ordered groups. Goal: Browse one card per identity. Description: Unmatched copies share a cleaned title key.
fun buildGroups(copies: List<MovieCopy>, metadata: List<MovieInfo>): List<MovieGroup> {
    // Input: Metadata keys. Output: First-wins index. Goal: Resolve copy names. Description: Match any known alias.
    val index = mutableMapOf<String, MovieInfo>()
    metadata.forEach { info -> info.keys.forEach { key -> index.putIfAbsent(key, info) } }
    // Input: Catalog. Output: Groups with mutable copy lists. Goal: Avoid repeated list copies. Description: Ordered by first appearance.
    val groups = linkedMapOf<String, MovieGroup>()
    for (movie in copies) {
        // Input: Movie. Output: Associated metadata. Goal: Prefer database identity. Description: Missing info uses cleaned title.
        val info = findInfo(movie, index)
        // Input: Movie title. Output: Display title and year fallback. Goal: Tidy release names. Description: Metadata can override both.
        val (title, year) = cleanTitle(movie.title)
        // Input: Matched info or cleaned title. Output: Group key. Goal: Keep copies together. Description: Prefixes mirror the desktop.
        val identity = info?.let { "db:${it.keys.first()}" } ?: "t:${titleKey(title)}"
        // Input: Identity. Output: Group and backing copy list. Goal: Keep first-copy title and year. Description: The list is frozen before return.
        val group = groups.getOrPut(identity) {
            MovieGroup(identity, info?.title?.ifEmpty { title } ?: title, info?.year ?: year, info, mutableListOf())
        }
        (group.copies as MutableList<MovieCopy>).add(movie)
    }
    return groups.values.map { it.copy(copies = it.copies.toList()) }
}

// Input: None. Output: Media route pattern. Goal: Share validation across parsing and requests. Description: Both components use ASCII decimal digits.
internal val mediaIdPattern = Regex("[0-9]+-[0-9]+")

// Input: Optional JSON value. Output: String or null. Goal: Check network field types. Description: Only JSON strings are accepted.
private fun JsonElement?.textValue(): String? =
    this?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

// Input: Optional JSON value. Output: Whole number or null. Goal: Reject malformed numeric fields. Description: Reads a JSON number without truncating fractions.
private fun JsonElement?.integerValue(): Long? =
    this?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asString?.toLongOrNull()

// Input: Catalog JSON and host. Output: Playable copies. Goal: Browse remote files. Description: Current hosts omit the optional folder.
fun parseCatalog(json: String, source: Source): List<MovieCopy> = JsonParser.parseString(json).asJsonObject
    .getAsJsonArray("movies").mapNotNull {
        // Input: Array element. Output: Movie object. Goal: Read one copy. Description: Large byte counts use Long.
        val movie = it.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return@mapNotNull null
        // Input: Server ID. Output: Route-safe ID. Goal: Keep the copy playable. Description: Invalid IDs drop only this row.
        val id = movie["id"].textValue()?.takeIf(mediaIdPattern::matches) ?: return@mapNotNull null
        // Input: Server title. Output: Display title. Goal: Label the copy. Description: Empty titles drop only this row.
        val title = movie["title"].textValue()?.takeIf(String::isNotBlank) ?: return@mapNotNull null
        MovieCopy(source, id, title, movie["bytes"].integerValue() ?: 0L,
            movie["poster"]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean ?: false,
            movie["folder"].textValue().orEmpty())
    }

// Input: Metadata JSON and host. Output: Database rows. Goal: Attach movie information and count plays. Description: JSON null years stay null.
fun parseMetadata(json: String, source: Source): List<MetadataRow> =
    parseMetadataRows(JsonParser.parseString(json).asJsonObject, source)

// Input: Decoded response and source. Output: Database rows. Goal: Share parsing across the catalog and source summary.
// Description: The caller can read the database name from the same object.
private fun parseMetadataRows(body: com.google.gson.JsonObject, source: Source): List<MetadataRow> = body
    .getAsJsonArray("rows").mapNotNull {
        // Input: Array element. Output: Row object. Goal: Read metadata fields. Description: Row IDs are scoped to the host.
        val row = it.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return@mapNotNull null
        // Input: Database ID. Output: Positive row ID. Goal: Route play counts. Description: Invalid IDs drop only this row.
        val id = row["id"].integerValue()?.takeIf { it > 0 } ?: return@mapNotNull null
        // Input: Database title. Output: String title. Goal: Match metadata by title or folder. Description: An explicit empty title is supported.
        val title = row["title"].textValue() ?: return@mapNotNull null
        MetadataRow(source, id, title, row["folder"].textValue().orEmpty(),
            row["year"].integerValue()?.toString()?.toIntOrNull(), row["studio"].textValue().orEmpty(),
            row["presentation"].textValue().orEmpty(), row["watchCount"].integerValue() ?: 0L,
            (row["genres"] as? JsonArray)?.mapNotNull { it.textValue() }.orEmpty())
    }

// Input: Metadata response. Output: Database name and rows. Goal: Render the Movie info card. Description: Older responses may omit the name.
internal data class HostMetadata(val name: String?, val rows: List<MetadataRow>)

// Input: Metadata response and source. Output: Database summary. Goal: Preserve the host's database name. Description: Reuses row parsing for existing callers.
internal fun parseHostMetadata(json: String, source: Source): HostMetadata {
    // Input: Metadata JSON. Output: Parsed object. Goal: Read the name and rows together. Description: Missing database names remain null.
    val body = JsonParser.parseString(json).asJsonObject
    return HostMetadata(body["database"].textValue(), parseMetadataRows(body, source))
}
