"use strict";
// Input: Node filesystem. Output: Backup operations. Goal: Preserve the original database before plays. Description: Exclusive copy never replaces a backup.
const fs = require("node:fs");
// Input: Node path library. Output: File names. Goal: Keep database paths private. Description: Only the base name is exposed.
const path = require("node:path");
// Input: Runtime state. Output: Paths backed up during this run. Goal: Avoid repeated copies. Description: Each database is checked before its first write.
const backedUp = new Set();
// Input: Database path and mode. Output: Validated SQLite connection. Goal: Reject unrelated files. Description: Required tables and columns are checked before use.
// databasePath. Input: Absolute file path. Output: SQLite connection. Goal: Select the database. Description: The connection is opened without creating files.
// readOnly. Input: Boolean. Output: Access mode. Goal: Protect metadata reads. Description: True prevents writes.
function openDatabase(databasePath, readOnly = true) {
  // Input: Current Node runtime. Output: SQLite constructor. Goal: Allow missing SQLite to be handled by callers. Description: Loading is deferred until needed.
  const { DatabaseSync } = require("node:sqlite");
  // Input: Selected path. Output: Error for missing files. Goal: Never let a writable open create an empty database. Description: SQLite creates missing files in read-write mode.
  if (!fs.statSync(databasePath).isFile()) throw new Error("Not a file");
  // Input: Selected path and mode. Output: SQLite connection. Goal: Read or update the existing file. Description: The caller closes the connection.
  const database = new DatabaseSync(databasePath, { readOnly, allowExtension: false });
  try {
    // Input: Required schema. Output: Table and column requirements. Goal: Validate the catalogue. Description: All interface columns must exist.
    const required = { movies: ["id", "title", "folder_path", "video_path", "cover_path", "thumb_path", "year", "studio", "presentation", "watch_count"], genres: ["id", "name"], movie_genres: ["movie_id", "genre_id"] };
    // table. Input: Required schema. Output: One table name. Goal: Check every table. Description: Names are fixed by this module.
    // columns. Input: Required schema. Output: Required column names. Goal: Check the table. Description: Missing columns reject the file.
    for (const [table, columns] of Object.entries(required)) {
      // Input: SQLite schema. Output: Present column names. Goal: Detect missing fields. Description: The table name comes from fixed constants.
      const present = new Set(database.prepare(`PRAGMA table_info(${table})`).all().map((column) => column.name));
      if (columns.some((column) => !present.has(column))) throw new Error("Invalid schema");
    }
    return database;
  } catch (error) { database.close(); throw error; }
}
// Input: Movie title. Output: Normalized matching key. Goal: Match the renderer. Description: Unicode letters and digits are retained.
// title. Input: Title string. Output: Normalized key. Goal: Match catalog records. Description: Uses the renderer normalization exactly.
function movieTitleKey(title) { return title.normalize("NFKD").toLocaleLowerCase().replace(/[^\p{L}\p{N}]+/gu, " ").trim(); }
// Input: Database movie row. Output: Distinct title and folder keys. Goal: Match names from either source. Description: Handles both Windows separators and malformed drive prefixes.
// row. Input: SQLite movie row. Output: Key array. Goal: Identify a movie. Description: Empty keys are omitted.
function rowKeys(row) {
  // Input: Stored folder path. Output: Final folder segment. Goal: Match migrated libraries. Description: Both slash styles and leading drives are handled.
  const folder = String(row.folder_path || "").replace(/[\\/]+$/, "").split(/[\\/]/).pop().replace(/^[a-z]:/i, "");
  return [...new Set([movieTitleKey(String(row.title || "")), movieTitleKey(folder)].filter(Boolean))];
}
// Input: Database path. Output: Merged metadata and counts. Goal: Supply the viewer without writes. Description: Connected rows sharing any key become one entry.
// databasePath. Input: Selected database path. Output: Metadata object. Goal: Read the catalogue. Description: The connection is read only.
function readMetadata(databasePath) {
  // Input: Selected database. Output: Read-only connection. Goal: Avoid changing the file. Description: Schema validation occurs first.
  const database = openDatabase(databasePath);
  try {
    // Input: Movie and genre tables. Output: Movie rows with their genres. Goal: Combine drive copies. Description: Ordered IDs define first values.
    const rows = database.prepare("SELECT m.*, g.name AS genre FROM movies m LEFT JOIN movie_genres mg ON mg.movie_id=m.id LEFT JOIN genres g ON g.id=mg.genre_id ORDER BY m.id").all();
    // Input: Joined rows. Output: Connected movie groups. Goal: Merge shared keys transitively. Description: Each row can join multiple existing groups.
    const groups = [];
    // row. Input: Joined database rows. Output: One merged group update. Goal: Preserve all metadata. Description: Genre duplicates are removed later.
    for (const row of rows) {
      // Input: Current movie. Output: Normalized keys. Goal: Find related groups. Description: Both title and folder are considered.
      const keys = rowKeys(row);
      // Input: Current groups and keys. Output: Related groups. Goal: Join transitive matches. Description: Overlapping groups are combined.
      const matches = groups.filter((group) => keys.some((key) => group.keys.includes(key)));
      // Input: First related group or row. Output: Target group. Goal: Retain first nonempty values. Description: New groups start with empty metadata.
      const target = matches[0] || { keys: [], title: row.title, year: null, genres: [], studio: "", presentation: "", watchCount: 0 };
      if (!matches.length) groups.push(target);
      // group. Input: Additional related groups and current row. Output: Combined fields. Goal: Merge overlapping components. Description: Existing groups precede the current row.
      for (const group of [...matches.slice(1), { keys, year: row.year, genres: row.genre ? [row.genre] : [], studio: row.studio, presentation: row.presentation, watchCount: row.watch_count }]) {
        target.keys = [...new Set([...target.keys, ...group.keys])];
        target.genres = [...new Set([...target.genres, ...group.genres])];
        if (target.year == null && group.year != null) target.year = group.year;
        if (!target.studio && group.studio) target.studio = group.studio;
        if (!target.presentation && group.presentation) target.presentation = group.presentation;
        target.watchCount = Math.max(target.watchCount, Number(group.watchCount) || 0);
        if (group !== target && groups.includes(group)) groups.splice(groups.indexOf(group), 1);
      }
    }
    groups.forEach((group) => group.genres.sort());
    return { database: { name: path.basename(databasePath), titles: groups.length, withGenres: groups.filter((group) => group.genres.length).length, withYear: groups.filter((group) => group.year != null).length }, movies: groups };
  } finally { database.close(); }
}
// Input: Database path and normalized key. Output: Maximum updated play count or null. Goal: Update every matching drive copy. Description: A one-time exclusive backup precedes a transaction.
// databasePath. Input: Selected database path. Output: Updated file. Goal: Persist plays. Description: Existing backups are preserved.
// key. Input: Renderer key. Output: Matching rows. Goal: Select movies by name. Description: Paths are never compared.
function countPlay(databasePath, key) {
  // Input: Selected database. Output: Writable connection. Goal: Update existing rows. Description: Schema is validated before writing.
  const database = openDatabase(databasePath, false);
  try {
    // Input: All movie names. Output: Matching row IDs. Goal: Update every drive copy. Description: The same normalization is used for reads.
    // Input: All movie names. Output: Rows with their keys. Goal: Match the merged metadata entry. Description: Keys are computed once.
    const rows = database.prepare("SELECT id, title, folder_path FROM movies").all().map((row) => ({ id: row.id, keys: rowKeys(row) }));
    // Input: Requested key. Output: Every key connected to it. Goal: Include copies merged through a shared folder or title, as readMetadata does. Description: Grows until no new row joins.
    const connected = new Set([key]);
    let matching = [];
    for (let previous = -1; matching.length !== previous;) {
      previous = matching.length;
      matching = rows.filter((row) => row.keys.some((rowKey) => connected.has(rowKey)));
      for (const row of matching) for (const rowKey of row.keys) connected.add(rowKey);
    }
    if (!matching.length) return null;
    if (!backedUp.has(databasePath)) {
      try { fs.copyFileSync(databasePath, `${databasePath}.before-movie-shelf-plays`, fs.constants.COPYFILE_EXCL); } catch (error) { if (error.code !== "EEXIST") throw error; }
      backedUp.add(databasePath);
    }
    database.exec("BEGIN IMMEDIATE");
    try {
      // Input: Matching IDs. Output: Incremented play counts. Goal: Keep copies in sync. Description: All updates share one transaction.
      const update = database.prepare("UPDATE movies SET watch_count = COALESCE(watch_count, 0) + 1 WHERE id = ? RETURNING watch_count");
      // Input: Updated rows. Output: Highest play count. Goal: Match merged metadata. Description: The maximum represents the combined entry.
      const counts = matching.map((row) => Number(update.get(row.id).watch_count));
      database.exec("COMMIT");
      return Math.max(...counts);
    } catch (error) { database.exec("ROLLBACK"); throw error; }
  } finally { database.close(); }
}
module.exports = { openDatabase, readMetadata, countPlay, movieTitleKey };
