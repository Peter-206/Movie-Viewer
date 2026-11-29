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
// Input: Stored folder path. Output: Final folder segment. Goal: Match migrated libraries without exposing paths. Description: Same rules as folder_name in the Rust host.
// folderPath. Input: Text such as E:/Movies/Up or F:Up. Output: Folder name. Goal: Identify the movie folder. Description: Trailing separators and a drive prefix are removed.
function folderName(folderPath) { return String(folderPath || "").replace(/[\\/]+$/, "").split(/[\\/]/).pop().replace(/^[a-z]:/i, ""); }
// Input: Movie row with title and folder name. Output: Distinct title and folder keys. Goal: Match names from either source. Description: Empty keys are omitted.
// row. Input: { title, folder }. Output: Key array. Goal: Identify a movie. Description: folder is already reduced to its last segment.
function rowKeys(row) { return [...new Set([movieTitleKey(String(row.title || "")), movieTitleKey(String(row.folder || ""))].filter(Boolean))]; }
// Input: Database path. Output: File name and plain rows. Goal: Read a local database in the same shape the host's /metadata sends. Description: Read only.
// databasePath. Input: Selected database path. Output: { name, rows }. Goal: Feed mergeRows. Description: Folder paths are reduced to names.
function readRows(databasePath) {
  const database = openDatabase(databasePath);
  try {
    // Input: Genre tables. Output: Genre names per movie. Goal: Attach genres. Description: Sorted by name.
    const genres = new Map();
    for (const link of database.prepare("SELECT mg.movie_id AS id, g.name FROM movie_genres mg JOIN genres g ON g.id = mg.genre_id ORDER BY g.name").all()) {
      if (link.name) genres.set(link.id, [...(genres.get(link.id) || []), link.name]);
    }
    // row. Input: Movie row. Output: Plain row. Goal: Match the host format. Description: Missing values become empty or null.
    const rows = database.prepare("SELECT id, title, folder_path, year, studio, presentation, watch_count FROM movies ORDER BY id").all().map((row) => ({
      id: row.id, title: String(row.title || ""), folder: folderName(row.folder_path), year: row.year == null ? null : Number(row.year) || null,
      studio: String(row.studio || ""), presentation: String(row.presentation || ""), watchCount: Number(row.watch_count) || 0, genres: genres.get(row.id) || [],
    }));
    return { name: path.basename(databasePath), rows };
  } finally { database.close(); }
}
// Input: Rows from any number of databases, each tagged with source. Output: One entry per movie. Goal: Merge drive copies and servers. Description: Rows sharing any key join transitively; first nonempty values win and the highest play count is kept.
// rows. Input: [{ source, id, title, folder, year, studio, presentation, watchCount, genres }]. Output: Groups with keys, info and the rows they came from. Goal: Show one card per movie and know where to count plays. Description: Order decides which value wins.
function mergeRows(rows) {
  const groups = [];
  for (const row of rows) {
    // Input: Current row. Output: Normalized keys. Goal: Find related groups. Description: Title and folder.
    const keys = rowKeys(row);
    const matches = groups.filter((group) => keys.some((key) => group.keys.includes(key)));
    const target = matches[0] || { keys: [], title: row.title, year: null, genres: [], studio: "", presentation: "", watchCount: 0, rows: [] };
    if (!matches.length) groups.push(target);
    // group. Input: Other matching groups and the current row. Output: Combined fields. Goal: Merge overlapping groups. Description: Merged groups are removed.
    for (const group of [...matches.slice(1), { keys, year: row.year, genres: row.genres || [], studio: row.studio, presentation: row.presentation, watchCount: row.watchCount, rows: [{ source: row.source, id: row.id }] }]) {
      target.keys = [...new Set([...target.keys, ...group.keys])];
      target.genres = [...new Set([...target.genres, ...group.genres])];
      target.rows = [...target.rows, ...group.rows];
      if (target.year == null && group.year != null) target.year = group.year;
      if (!target.studio && group.studio) target.studio = group.studio;
      if (!target.presentation && group.presentation) target.presentation = group.presentation;
      target.watchCount = Math.max(target.watchCount, Number(group.watchCount) || 0);
      if (group !== target && groups.includes(group)) groups.splice(groups.indexOf(group), 1);
    }
  }
  groups.forEach((group) => group.genres.sort());
  return groups;
}
// Input: Database label and merged groups. Output: Movie info card numbers. Goal: Show what the data covers. Description: Counts merged titles.
// name. Input: Display label. Output: Card heading. Goal: Name the source. Description: File name or a count of databases.
// groups. Input: mergeRows result. Output: Totals. Goal: Summarize coverage. Description: No paths.
function summarize(name, groups) { return { name, titles: groups.length, withGenres: groups.filter((group) => group.genres.length).length, withYear: groups.filter((group) => group.year != null).length }; }
// Input: Database path. Output: Merged metadata and counts. Goal: Read one local database. Description: Rows are tagged with source "local".
// databasePath. Input: Selected database path. Output: { database, movies }. Goal: Validate and preview a file. Description: Read only.
function readMetadata(databasePath) {
  const { name, rows } = readRows(databasePath);
  const movies = mergeRows(rows.map((row) => ({ ...row, source: "local" })));
  return { database: summarize(name, movies), movies };
}
// Input: Database path and row IDs. Output: Highest new play count, or null if none exist. Goal: Count one play on every copy. Description: A one-time exclusive backup precedes a single transaction.
// databasePath. Input: Selected database path. Output: Updated file. Goal: Persist plays. Description: Existing backups are preserved.
// ids. Input: Row IDs of one movie. Output: Rows to update. Goal: Keep copies in sync. Description: Missing IDs are ignored.
function countPlayIds(databasePath, ids) {
  const database = openDatabase(databasePath, false);
  try {
    if (!backedUp.has(databasePath)) {
      try { fs.copyFileSync(databasePath, `${databasePath}.before-movie-shelf-plays`, fs.constants.COPYFILE_EXCL); } catch (error) { if (error.code !== "EEXIST") throw error; }
      backedUp.add(databasePath);
    }
    database.exec("BEGIN IMMEDIATE");
    try {
      const update = database.prepare("UPDATE movies SET watch_count = COALESCE(watch_count, 0) + 1 WHERE id = ? RETURNING watch_count");
      // id. Input: Requested row. Output: New count or nothing. Goal: Track the highest. Description: Unknown IDs return no row.
      const counts = ids.map((id) => update.get(id)).filter(Boolean).map((row) => Number(row.watch_count));
      database.exec("COMMIT");
      return counts.length ? Math.max(...counts) : null;
    } catch (error) { database.exec("ROLLBACK"); throw error; }
  } finally { database.close(); }
}
// Input: Database path and normalized key. Output: Highest updated play count or null. Goal: Count by name when the row IDs are unknown. Description: Includes copies connected through shared keys.
// databasePath. Input: Selected database path. Output: Updated file. Goal: Persist plays. Description: Delegates the write to countPlayIds.
// key. Input: Renderer key. Output: Matching rows. Goal: Select movies by name. Description: Paths are never compared.
function countPlay(databasePath, key) {
  const group = readMetadata(databasePath).movies.find((movie) => movie.keys.includes(key));
  return group ? countPlayIds(databasePath, group.rows.map((row) => row.id)) : null;
}
module.exports = { openDatabase, readRows, mergeRows, summarize, readMetadata, countPlayIds, countPlay, movieTitleKey };
