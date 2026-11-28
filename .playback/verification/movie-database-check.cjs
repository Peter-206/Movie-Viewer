"use strict";
// Input: Node test utilities. Output: Assertions and temporary file operations. Goal: Verify database behavior safely. Description: The sample is copied before any database access.
const assert = require("node:assert/strict");
// Input: Node filesystem. Output: File operations. Goal: Create and inspect the temporary copy. Description: The source sample is never opened by SQLite.
const fs = require("node:fs");
// Input: Node path library. Output: Portable paths. Goal: Locate temporary files. Description: The test uses a unique directory.
const path = require("node:path");
// Input: Operating system. Output: Temporary directory. Goal: Isolate test writes. Description: The copy is removed after verification.
const os = require("node:os");
// Input: Node SQLite. Output: Database constructor. Goal: Prepare controlled duplicate rows. Description: Only the temporary copy is opened.
const { DatabaseSync } = require("node:sqlite");
// Input: Application database module. Output: Metadata and play functions. Goal: Test the real implementation. Description: Electron is not required.
const movies = require("../player/movie-database.cjs");
// Input: System temporary directory. Output: Unique test directory. Goal: Isolate the test. Description: All mutations happen here.
const temporaryDirectory = fs.mkdtempSync(path.join(os.tmpdir(), "movie-shelf-check-"));
// Input: Temporary directory. Output: Database copy path. Goal: Avoid opening the source. Description: The copied database is disposable.
const databasePath = path.join(temporaryDirectory, "movies.db");
try {
  // Input: Temporary path. Output: Fixture database with the Movie Shelf schema. Goal: Run without any user data. Description: Duplicate rows exercise shared folder keys and genre unions.
  const database = new DatabaseSync(databasePath);
  database.exec("CREATE TABLE movies (id INTEGER PRIMARY KEY, title TEXT NOT NULL, folder_path TEXT UNIQUE, video_path TEXT, cover_path TEXT, thumb_path TEXT, year INTEGER, studio TEXT NOT NULL DEFAULT '', presentation TEXT NOT NULL DEFAULT '', watch_count INTEGER NOT NULL DEFAULT 0); CREATE TABLE genres (id INTEGER PRIMARY KEY, name TEXT UNIQUE COLLATE NOCASE); CREATE TABLE movie_genres (movie_id INTEGER, genre_id INTEGER); INSERT INTO movies (id,title,folder_path,year,presentation,watch_count) VALUES (1,'Up','E:/Movies/Up',2009,'Animation',1),(2,'Up','F:/Movies/Up',2009,'Animation',0);");
  database.exec("INSERT INTO movies (id,title,folder_path,video_path,cover_path,thumb_path,year,studio,presentation,watch_count) VALUES (90000001,'Test Merge','F:Shared Folder','','','',2001,'Studio','Animation',2), (90000002,'Other Name','E:/Movies/Shared Folder','','','',NULL,'','',5); INSERT INTO genres (id,name) VALUES (90000001,'Test Genre A'),(90000002,'Test Genre B'); INSERT INTO movie_genres (movie_id,genre_id) VALUES (90000001,90000001),(90000002,90000002)");
  database.close();
  // Input: Prepared copy. Output: File attributes. Goal: Verify read-only access. Description: Size and modification time are compared after reading.
  const before = fs.statSync(databasePath);
  // Input: Prepared copy. Output: Merged catalogue. Goal: Verify key and genre merging. Description: Shared folder keys connect the two test rows.
  const metadata = movies.readMetadata(databasePath);
  // Input: Merged catalogue. Output: Test movie. Goal: Inspect the controlled group. Description: Its shared folder key is unique.
  const merged = metadata.movies.filter((movie) => movie.keys.includes("shared folder"));
  assert.equal(merged.length, 1);
  assert(merged[0].keys.includes("test merge"));
  assert.deepEqual(merged[0].genres, ["Test Genre A", "Test Genre B"]);
  assert.equal(merged[0].watchCount, 5);
  assert.equal(fs.statSync(databasePath).size, before.size);
  assert.equal(fs.statSync(databasePath).mtimeMs, before.mtimeMs);
  assert.equal(movies.countPlay(databasePath, "test merge"), 6);
  // Input: First write. Output: Backup bytes. Goal: Verify the backup is created only once. Description: A later write must not replace it.
  const backup = fs.readFileSync(`${databasePath}.before-movie-shelf-plays`);
  assert.equal(movies.countPlay(databasePath, "shared folder"), 7);
  assert.deepEqual(fs.readFileSync(`${databasePath}.before-movie-shelf-plays`), backup);
  // Input: Updated copy. Output: Test row play counts. Goal: Confirm both copies incremented. Description: Read-only inspection follows the writes.
  const checkDatabase = new DatabaseSync(databasePath, { readOnly: true });
  assert.deepEqual(checkDatabase.prepare("SELECT watch_count FROM movies WHERE id IN (90000001,90000002) ORDER BY id").all().map((row) => row.watch_count), [4, 7]);
  checkDatabase.close();
  // Input: Missing path. Output: Error and no new file. Goal: A missing database is never created by counting. Description: The drive may be unplugged.
  const missingPath = path.join(temporaryDirectory, "missing.db");
  assert.throws(() => movies.countPlay(missingPath, "up"));
  assert.equal(fs.existsSync(missingPath), false);
  // Input: Temporary directory. Output: Invalid file path. Goal: Check schema rejection. Description: The file is not SQLite.
  const invalidPath = path.join(temporaryDirectory, "invalid.db");
  fs.writeFileSync(invalidPath, "not a database");
  assert.throws(() => movies.readMetadata(invalidPath));
  console.log("Movie database checks passed.");
} finally { fs.rmSync(temporaryDirectory, { recursive: true, force: true }); }
