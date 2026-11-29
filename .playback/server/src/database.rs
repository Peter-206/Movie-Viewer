// Movie database served by the host: read-only metadata rows and play counting.
// The viewer merges rows from every server, so this module only reads and updates rows by ID.

use std::{
    collections::HashMap,
    io,
    path::{Path, PathBuf},
    sync::atomic::{AtomicBool, Ordering},
    time::Duration,
};

use rusqlite::{Connection, OpenFlags, types::Value};

use crate::escape_json;

// Input: Table names. Output: Columns each table must have. Goal: Reject files that are not a Movie Shelf database. Description: Matches movie-database.cjs in the viewer.
const REQUIRED_COLUMNS: [(&str, &[&str]); 3] = [
    ("movies", &["id", "title", "folder_path", "video_path", "cover_path", "thumb_path", "year", "studio", "presentation", "watch_count"]),
    ("genres", &["id", "name"]),
    ("movie_genres", &["movie_id", "genre_id"]),
];

// Input: Number of row IDs in one play request. Output: Upper limit. Goal: Bound the work one request can cause. Description: One movie rarely has more than a few drive copies.
pub const MAX_PLAY_IDS: usize = 64;

pub struct MovieDatabase {
    // Input: --database. Output: Existing SQLite file path. Goal: Locate the catalogue. Description: Never sent to viewers; only its file name is.
    path: PathBuf,
    // Input: First play request. Output: Whether the one-time backup was made. Goal: Keep the original file before any write. Description: Checked before each write.
    backed_up: AtomicBool,
}

// Input: Nothing. Output: Prompt text for any LLM. Goal: Let people fill in movie info without code in this app. Description: Written next to movies.db once; later edits are kept.
const PROMPT: &str = include_str!("movies-db-prompt.md");

// Input: Nothing. Output: Schema SQL. Goal: Create the same layout the viewer reads. Description: Matches the existing movies.db, including the presentation values.
const SCHEMA: &str = "CREATE TABLE movies (id INTEGER PRIMARY KEY, title TEXT NOT NULL, folder_path TEXT NOT NULL UNIQUE, video_path TEXT, cover_path TEXT, thumb_path TEXT, year INTEGER, studio TEXT NOT NULL DEFAULT '', presentation TEXT NOT NULL DEFAULT '' CHECK (presentation IN ('', 'Animation', 'Live action', 'Hybrid')), watch_count INTEGER NOT NULL DEFAULT 0);
CREATE TABLE genres (id INTEGER PRIMARY KEY, name TEXT NOT NULL COLLATE NOCASE UNIQUE);
CREATE TABLE movie_genres (movie_id INTEGER NOT NULL REFERENCES movies(id) ON DELETE CASCADE, genre_id INTEGER NOT NULL REFERENCES genres(id) ON DELETE CASCADE, PRIMARY KEY (movie_id, genre_id));
CREATE INDEX idx_movies_studio ON movies(studio);
CREATE INDEX idx_movies_presentation ON movies(presentation);";

impl MovieDatabase {
    // Input: Database path and scanned movies. Output: Validated database. Goal: Work with no setup. Description: A missing file is created with one row per movie (title and paths only); the prompt file is written beside it if absent.
    // path. Input: --database or <library>/movies.db. Output: File to use. Goal: Keep movie info with the movies. Description: An existing file is never rewritten here.
    // movies. Input: (title, movie file, poster) per scanned movie. Output: Starter rows. Goal: Give the LLM a list to fill in. Description: Used only when creating.
    pub fn open_or_create(path: PathBuf, movies: &[(String, PathBuf, Option<PathBuf>)]) -> Result<Self, String> {
        create_empty(&path)?;
        let database = Self::open_checked(path)?;
        database.seed_if_empty(movies).map_err(|error| format!("Movie database could not be filled: {error}"))?;
        Ok(database)
    }

    // Input: Scanned movies. Output: Starter rows when the movies table is empty. Goal: Fill the empty database shipped in the release. Description: Does nothing once any row exists, so LLM edits are never touched.
    // movies. Input: Title, movie file and poster. Output: One row per folder. Goal: List every movie. Description: A second movie in the same folder is skipped.
    fn seed_if_empty(&self, movies: &[(String, PathBuf, Option<PathBuf>)]) -> rusqlite::Result<()> {
        let mut connection = self.connect(true)?;
        let transaction = connection.transaction_with_behavior(rusqlite::TransactionBehavior::Immediate)?;
        if transaction.query_row("SELECT COUNT(*) FROM movies", [], |row| row.get::<_, i64>(0))? == 0 {
            let mut insert = transaction.prepare("INSERT OR IGNORE INTO movies (title, folder_path, video_path, cover_path) VALUES (?, ?, ?, ?)")?;
            // title. Input: Catalog title. Output: Starting title. Goal: Name the row. Description: The LLM can correct it.
            // movie. Input: Movie file. Output: Folder and video paths. Goal: Identify the movie. Description: The Windows long-path prefix is removed.
            // poster. Input: Optional artwork. Output: cover_path. Goal: Record existing art. Description: NULL when absent.
            for (title, movie, poster) in movies {
                let folder = movie.parent().map(plain_path).unwrap_or_default();
                insert.execute((title, folder, plain_path(movie), poster.as_deref().map(plain_path)))?;
            }
        }
        transaction.commit()
    }

    // Input: Database path. Output: Validated database or error text. Goal: Fail at startup instead of on the first request. Description: Opens read-only and checks the schema.
    // path. Input: Operator-selected file. Output: Path to keep. Goal: Select the catalogue. Description: Must already exist; it is never created.
    pub fn open_checked(path: PathBuf) -> Result<Self, String> {
        let database = MovieDatabase { path, backed_up: AtomicBool::new(false) };
        database.connect(false).map_err(|error| format!("Movie database could not be opened: {error}"))?;
        Ok(database)
    }

    // Input: Access mode. Output: Schema-checked connection. Goal: Open without ever creating a file. Description: SQLITE_OPEN_CREATE is never passed.
    // writable. Input: Boolean. Output: Read-only or read-write flags. Goal: Only play counting may write. Description: Read-write still refuses a missing file.
    fn connect(&self, writable: bool) -> rusqlite::Result<Connection> {
        let mode = if writable { OpenFlags::SQLITE_OPEN_READ_WRITE } else { OpenFlags::SQLITE_OPEN_READ_ONLY };
        let connection = Connection::open_with_flags(&self.path, mode | OpenFlags::SQLITE_OPEN_NO_MUTEX)?;
        connection.busy_timeout(Duration::from_secs(3))?;
        // table. Input: Required schema. Output: One table name. Goal: Check every table. Description: Names are fixed constants, never user input.
        // columns. Input: Required schema. Output: Column names that must exist. Goal: Detect unrelated databases. Description: Extra columns are allowed.
        for (table, columns) in REQUIRED_COLUMNS {
            let mut statement = connection.prepare(&format!("PRAGMA table_info({table})"))?;
            let present: Vec<String> = statement.query_map([], |row| row.get::<_, String>(1))?.collect::<Result<_, _>>()?;
            if columns.iter().any(|column| !present.iter().any(|name| name == column)) {
                return Err(rusqlite::Error::InvalidQuery);
            }
        }
        Ok(connection)
    }

    // Input: Current database. Output: JSON with the file name and one entry per movie row. Goal: Let viewers show years, genres and plays. Description: Folder paths are reduced to their last segment so no drive layout leaves the host.
    pub fn metadata_json(&self) -> rusqlite::Result<String> {
        let connection = self.connect(false)?;
        // Input: Genre tables. Output: Genre names per movie ID. Goal: Attach genres to rows. Description: Sorted by name.
        let mut genres: HashMap<i64, Vec<String>> = HashMap::new();
        let mut genre_query = connection.prepare("SELECT mg.movie_id, g.name FROM movie_genres mg JOIN genres g ON g.id = mg.genre_id ORDER BY g.name")?;
        // movie_id. Input: Join row. Output: Movie the genre belongs to. Goal: Group genres. Description: Rows without a valid ID are skipped.
        // name. Input: Join row. Output: Genre text. Goal: Display the genre. Description: Empty names are skipped.
        for pair in genre_query.query_map([], |row| Ok((integer(row.get(0)?), text(row.get(1)?))))? {
            let (movie_id, name) = pair?;
            if let (Some(movie_id), false) = (movie_id, name.is_empty()) {
                genres.entry(movie_id).or_default().push(name);
            }
        }
        let file_name = self.path.file_name().and_then(|name| name.to_str()).unwrap_or("movies.db");
        let mut json = format!("{{\"database\":\"{}\",\"rows\":[", escape_json(file_name));
        let mut movie_query = connection.prepare("SELECT id, title, folder_path, year, studio, presentation, watch_count FROM movies ORDER BY id")?;
        let mut rows = movie_query.query([])?;
        let mut first = true;
        while let Some(row) = rows.next()? {
            let Some(id) = integer(row.get(0)?) else { continue };
            if !first {
                json.push(',');
            }
            first = false;
            // Input: Genres for this movie. Output: JSON array text. Goal: Embed genres in the row. Description: Each name is escaped.
            let genre_list = genres
                .get(&id)
                .map(|names| names.iter().map(|name| format!("\"{}\"", escape_json(name))).collect::<Vec<_>>().join(","))
                .unwrap_or_default();
            json.push_str(&format!(
                "{{\"id\":{id},\"title\":\"{}\",\"folder\":\"{}\",\"year\":{},\"studio\":\"{}\",\"presentation\":\"{}\",\"watchCount\":{},\"genres\":[{genre_list}]}}",
                escape_json(&text(row.get(1)?)),
                escape_json(&folder_name(&text(row.get(2)?))),
                integer(row.get(3)?).map_or("null".to_string(), |year| year.to_string()),
                escape_json(&text(row.get(4)?)),
                escape_json(&text(row.get(5)?)),
                integer(row.get(6)?).unwrap_or(0),
            ));
        }
        json.push_str("]}");
        Ok(json)
    }

    // Input: Movie row IDs for one film. Output: Highest new play count, or None when no ID exists. Goal: Count one play on every copy. Description: A one-time backup precedes the first write; all updates share one transaction.
    // ids. Input: Row IDs from this host's metadata. Output: Rows to update. Goal: Keep drive copies in sync. Description: 1 to MAX_PLAY_IDS IDs, checked by the caller.
    pub fn count_play(&self, ids: &[i64]) -> Result<Option<i64>, String> {
        let mut connection = self.connect(true).map_err(|error| error.to_string())?;
        if !self.backed_up.load(Ordering::SeqCst) {
            backup_once(&self.path).map_err(|error| format!("Backup failed: {error}"))?;
            self.backed_up.store(true, Ordering::SeqCst);
        }
        let transaction = connection
            .transaction_with_behavior(rusqlite::TransactionBehavior::Immediate)
            .map_err(|error| error.to_string())?;
        let mut highest = None;
        {
            let mut update = transaction
                .prepare("UPDATE movies SET watch_count = COALESCE(watch_count, 0) + 1 WHERE id = ? RETURNING watch_count")
                .map_err(|error| error.to_string())?;
            // id. Input: Requested row. Output: Its new count, if the row exists. Goal: Track the highest count. Description: Missing IDs are ignored.
            for id in ids {
                let mut rows = update.query([id]).map_err(|error| error.to_string())?;
                if let Some(row) = rows.next().map_err(|error| error.to_string())? {
                    let count = integer(row.get(0).map_err(|error| error.to_string())?).unwrap_or(0);
                    highest = Some(highest.map_or(count, |current: i64| current.max(count)));
                }
            }
        }
        transaction.commit().map_err(|error| error.to_string())?;
        Ok(highest)
    }
}

// Input: Database path. Output: Empty database and prompt file, each only if missing. Goal: Ship and recreate a ready-to-fill database. Description: Used by the release build (--create-database) and at host start.
// path. Input: Target file. Output: New SQLite file with the schema. Goal: Create the catalogue. Description: A failed creation is deleted so a half-made file never remains.
pub fn create_empty(path: &Path) -> Result<(), String> {
    if !path.exists() {
        let created = Connection::open(path).and_then(|connection| connection.execute_batch(&format!("BEGIN; {SCHEMA} COMMIT;")));
        if let Err(error) = created {
            let _ = std::fs::remove_file(path);
            return Err(format!("Movie database could not be created: {error}"));
        }
    }
    let prompt_path = path.with_file_name("movies-db-prompt.md");
    if !prompt_path.exists() {
        std::fs::write(&prompt_path, PROMPT).map_err(|error| format!("Prompt file could not be written: {error}"))?;
    }
    Ok(())
}

// Input: Canonical path. Output: Normal Windows path text. Goal: Store readable paths. Description: Drops the long-path prefix that canonicalize adds.
// path. Input: File or folder. Output: Display text. Goal: Keep paths familiar. Description: Non-Unicode parts are replaced.
fn plain_path(path: &Path) -> String {
    let text = path.to_string_lossy();
    text.strip_prefix(r"\\?\").unwrap_or(&text).to_string()
}

// Input: Database path. Output: <database>.before-movie-shelf-plays, created once. Goal: Keep the original before plays change it. Description: An existing backup is never replaced.
// path. Input: Database file. Output: Source bytes. Goal: Copy the whole file. Description: Same backup name the viewer uses.
fn backup_once(path: &Path) -> io::Result<()> {
    let mut backup_name = path.as_os_str().to_owned();
    backup_name.push(".before-movie-shelf-plays");
    let mut backup = match std::fs::OpenOptions::new().write(true).create_new(true).open(PathBuf::from(backup_name)) {
        Ok(file) => file,
        Err(error) if error.kind() == io::ErrorKind::AlreadyExists => return Ok(()),
        Err(error) => return Err(error),
    };
    io::copy(&mut std::fs::File::open(path)?, &mut backup)?;
    backup.sync_all()
}

// Input: Stored folder path such as E:/Movies/Up or F:Up. Output: Last folder name. Goal: Match movies by folder without revealing the path. Description: Same rules as rowKeys in movie-database.cjs.
// folder_path. Input: Database text. Output: Final segment. Goal: Identify the movie folder. Description: Trailing separators and a leading drive letter are removed.
fn folder_name(folder_path: &str) -> String {
    let trimmed = folder_path.trim_end_matches(['\\', '/']);
    let last = trimmed.rsplit(['\\', '/']).next().unwrap_or("");
    let bytes = last.as_bytes();
    if bytes.len() >= 2 && bytes[0].is_ascii_alphabetic() && bytes[1] == b':' { last[2..].to_string() } else { last.to_string() }
}

// Input: SQLite value. Output: Whole number if it holds one. Goal: Tolerate years or counts stored as text. Description: NULL and non-numbers give None.
// value. Input: Column value. Output: Number to use. Goal: Read loosely typed columns. Description: Reals are truncated.
fn integer(value: Value) -> Option<i64> {
    match value {
        Value::Integer(number) => Some(number),
        Value::Real(number) => Some(number as i64),
        Value::Text(text) => text.trim().parse().ok(),
        _ => None,
    }
}

// Input: SQLite value. Output: Text, empty for NULL. Goal: Read columns that may be NULL. Description: Numbers are converted to text.
// value. Input: Column value. Output: Display string. Goal: Avoid failing on unexpected types. Description: Blobs become empty.
fn text(value: Value) -> String {
    match value {
        Value::Text(text) => text,
        Value::Integer(number) => number.to_string(),
        Value::Real(number) => number.to_string(),
        _ => String::new(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    // Input: Temporary fixture database. Output: Assertions. Goal: Check metadata, counting, backup and refusal to create files. Description: Uses no user data.
    #[test]
    fn metadata_and_play_counting() {
        let directory = std::env::temp_dir().join(format!("movie-host-db-{}", std::process::id()));
        std::fs::create_dir_all(&directory).unwrap();
        let path = directory.join("movies.db");
        let _ = std::fs::remove_file(&path);
        let _ = std::fs::remove_file(directory.join("movies.db.before-movie-shelf-plays"));
        let setup = Connection::open(&path).unwrap();
        setup.execute_batch("CREATE TABLE movies (id INTEGER PRIMARY KEY, title TEXT NOT NULL, folder_path TEXT, video_path TEXT, cover_path TEXT, thumb_path TEXT, year INTEGER, studio TEXT, presentation TEXT, watch_count INTEGER); CREATE TABLE genres (id INTEGER PRIMARY KEY, name TEXT); CREATE TABLE movie_genres (movie_id INTEGER, genre_id INTEGER); INSERT INTO movies (id,title,folder_path,year,watch_count) VALUES (1,'Up \"Pixar\"','E:\\Movies\\Up\\',2009,NULL),(2,'Up','F:Up',NULL,4); INSERT INTO genres VALUES (1,'Family'),(2,'Animation'); INSERT INTO movie_genres VALUES (1,1),(1,2);").unwrap();
        drop(setup);
        let database = MovieDatabase::open_checked(path.clone()).unwrap();
        let json = database.metadata_json().unwrap();
        assert!(json.starts_with("{\"database\":\"movies.db\",\"rows\":["));
        assert!(json.contains("\"id\":1,\"title\":\"Up \\\"Pixar\\\"\",\"folder\":\"Up\",\"year\":2009"));
        assert!(json.contains("\"genres\":[\"Animation\",\"Family\"]"));
        assert!(json.contains("\"id\":2,\"title\":\"Up\",\"folder\":\"Up\",\"year\":null"));
        assert!(!json.contains("Movies"));
        assert_eq!(database.count_play(&[1, 2, 99]).unwrap(), Some(5));
        assert!(directory.join("movies.db.before-movie-shelf-plays").is_file());
        assert_eq!(database.count_play(&[99]).unwrap(), None);
        assert!(MovieDatabase::open_checked(directory.join("missing.db")).is_err());
        assert!(!directory.join("missing.db").exists());
        drop(database);
        let created_path = directory.join("new").join("movies.db");
        std::fs::create_dir_all(created_path.parent().unwrap()).unwrap();
        let movie = PathBuf::from(r"\\?\E:\Movies\Up\movie.mkv");
        let created = MovieDatabase::open_or_create(created_path.clone(), &[("Up".into(), movie, None)]).unwrap();
        assert!(created.metadata_json().unwrap().contains(r#""title":"Up","folder":"Up""#));
        assert!(created_path.with_file_name("movies-db-prompt.md").is_file());
        drop(created);
        // Input: Database that already has rows. Output: Unchanged rows. Goal: Seeding only fills an empty database. Description: A new scan must not add rows.
        let again = MovieDatabase::open_or_create(created_path.clone(), &[("Cars".into(), PathBuf::from(r"E:\Movies\Cars\movie.mkv"), None)]).unwrap();
        assert!(!again.metadata_json().unwrap().contains("Cars"));
        drop(again);
        std::fs::remove_dir_all(&directory).unwrap();
    }
}
