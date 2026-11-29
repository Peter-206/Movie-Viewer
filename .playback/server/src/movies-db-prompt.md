# Update movies.db

Give this file to an AI assistant that can read files and run commands on this PC (for example Claude Code, Codex or Gemini CLI). Start it in the folder that holds this file and say: "Follow movies-db-prompt.md".

---

## Instructions for the assistant

`movies.db` in this folder is a SQLite database that Movie Shelf reads to show each movie's year, genres, studio and play count. The first time the Movie Shelf host shares a folder, it adds one row per movie with only the title and file paths filled in. Your job is to make every row complete and correct. Run this again whenever movies are added.

### Before you change anything

1. Stop if the Movie Shelf host is sharing. Ask the user to click **Stop sharing** first.
2. Copy `movies.db` to `movies.db.before-update-<today's date>` in this folder.
3. Use whatever SQLite tool is available: the `sqlite3` command, Python's `sqlite3` module or Node's `node:sqlite`. Don't install anything without asking.

### Tables

```
movies(
  id            INTEGER PRIMARY KEY,
  title         TEXT NOT NULL,          -- official English title
  folder_path   TEXT NOT NULL UNIQUE,   -- folder holding the movie
  video_path    TEXT,                   -- the movie file
  cover_path    TEXT,                   -- poster image, usually cover.jpg
  thumb_path    TEXT,                   -- optional smaller image, thumb.jpg
  year          INTEGER,                -- original release year
  studio        TEXT NOT NULL DEFAULT '',  -- main production studio, e.g. 'Pixar'
  presentation  TEXT NOT NULL DEFAULT '',  -- '', 'Animation', 'Live action' or 'Hybrid'
  watch_count   INTEGER NOT NULL DEFAULT 0 -- plays counted by Movie Shelf
)
genres(id INTEGER PRIMARY KEY, name TEXT NOT NULL UNIQUE COLLATE NOCASE)
movie_genres(movie_id, genre_id)         -- links movies to genres, PRIMARY KEY (movie_id, genre_id)
```

### What to do

1. **Add missing movies.** The movie library is the folder that contains the `folder_path` of the existing rows. If there are no rows yet, ask the user which folder they share. Each movie folder holds one video file (`.mp4`, `.m4v`, `.mkv` or `.webm`). For every folder that has no row yet, insert one with `title`, `folder_path`, `video_path` and, if they exist, `cover_path` / `thumb_path`. Use the same path style as the existing rows.
2. **Fix titles.** Use the movie's official English title with normal capitalisation, for example `The Lord of the Rings: The Fellowship of the Ring`. Don't add the year to the title.
3. **Fill in `year`, `studio` and `presentation`** for every row:
   - `presentation`:
     - `Animation`: fully animated, including stop-motion.
     - `Live action`: filmed with real actors.
     - `Hybrid`: substantial animation together with live action, such as *Who Framed Roger Rabbit*.
   - `studio`: the main production company, not the distributor. Leave it `''` if you're unsure.
4. **Add genres.** Give each movie 1 to 4 genres. Reuse names already in `genres` before creating new ones. The usual set is Action, Adventure, Animation, Christmas, Comedy, Crime, Documentary, Drama, Family, Fantasy, Horror, Musical, Romance, Science Fiction, Sports, Thriller and War. Insert any new genre into `genres`, then link movies through `movie_genres`.
5. **Look things up** when you aren't certain. If you can browse the web, check IMDb or Wikipedia. If you still can't tell which movie a folder is, leave that row's fields as they are and list the folder in your report. Never guess.

### Rules

- Never change `id` or `watch_count`, and never delete rows. Movie Shelf matches rows by title and folder name, and plays live in `watch_count`.
- Don't rename, move or delete any movie files or folders.
- Make all changes in one transaction (`BEGIN; … COMMIT;`).
- When you're done, run `PRAGMA integrity_check;` and confirm it returns `ok`.

### Report back

Tell the user:
- how many rows you added and how many you updated;
- which folders you couldn't identify;
- the name of the backup file.

They can then start sharing again. The viewer shows the new info after **Refresh**.
