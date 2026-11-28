//! library-names: checks and fixes Movie Shelf library naming.
//!
//! Convention (the same one the host, viewer and movies.db use):
//!   <root>\<Clean Title>\movie.<mp4|m4v|mkv|webm>
//!   <root>\<Clean Title>\movie.srt            (one subtitle beside the movie)
//!   <root>\<Clean Title>\movie.<lang>.srt     (several subtitles beside the movie)
//!   <root>\<Clean Title>\cover.jpg, thumb.jpg (artwork)
//! A year stays in the folder name as "Title (1999)" only when the folder already uses that
//! form, or when two folders would otherwise get the same title.
//!
//! Usage:
//!   library-names <root>                     check only, changes nothing
//!   library-names <root> --apply             rename, and write an undo log in <root>
//!   library-names <root> --apply --move-junk also move junk files into <root>\_junk
//!   library-names --undo <log.tsv>           reverse an earlier --apply
//! Exit code: 0 when the library is clean (check) or no problems remain (apply), 1 otherwise, 2 for usage errors.

use std::collections::HashMap;
use std::fs;
use std::io::Write;
use std::path::{Path, PathBuf};
use std::process::ExitCode;
use std::time::{SystemTime, UNIX_EPOCH};

// Input: None. Output: Playable container extensions. Goal: Recognise movie files. Description: Must match the host scanner in server/src/main.rs.
const VIDEO_EXTENSIONS: [&str; 4] = ["mp4", "m4v", "mkv", "webm"];
// Input: None. Output: Video extensions the viewer cannot play. Goal: Flag files that need converting. Description: Reported as problems, never renamed.
const UNSUPPORTED_VIDEO_EXTENSIONS: [&str; 5] = ["avi", "wmv", "mov", "mpg", "flv"];
// Input: None. Output: Subtitle extensions. Goal: Recognise subtitles. Description: Matches the viewer's subtitle support.
const SUBTITLE_EXTENSIONS: [&str; 2] = ["srt", "vtt"];
// Input: None. Output: Image extensions. Goal: Recognise artwork candidates. Description: Only JPEG is served as a poster.
const IMAGE_EXTENSIONS: [&str; 4] = ["jpg", "jpeg", "png", "webp"];
// Input: None. Output: Extensions that are always clutter in a movie folder. Goal: Flag torrent leftovers. Description: Never deleted, only reported or moved.
const JUNK_EXTENSIONS: [&str; 6] = ["nfo", "txt", "url", "exe", "lnk", "html"];
// Input: None. Output: Words that mark advertising images. Goal: Tell torrent banners from posters. Description: Compared against the lowercase file name.
const AD_MARKERS: [&str; 6] = ["yify", "yts", "torrent", "www.", ".com", "rarbg"];
// Input: None. Output: Release tags that end a title. Goal: Cut "Title 1080p BluRay x264" to "Title". Description: Compared against whole lowercase tokens.
const RELEASE_TAGS: [&str; 32] = [
    "4k", "uhd", "hdr", "hdr10", "bluray", "blu-ray", "brrip", "bdrip", "webrip", "web-dl", "webdl", "web", "hdrip", "dvdrip",
    "hddvd", "hdtv", "dvdscr", "x264", "x265", "h264", "h265", "hevc", "avc", "10bit", "remux", "proper", "repack", "yify",
    "yts", "aac", "ac3", "dts",
];

// Input: Planner decisions. Output: One step for one file or folder. Goal: Describe the plan before anything changes. Description: Only Rename and Junk touch the disk.
#[derive(Debug, Clone, PartialEq)]
enum Action {
    Rename { from: PathBuf, to: PathBuf },
    Junk(PathBuf),
    Problem(String),
    Note(String),
}

// Input: One movie folder. Output: Its file actions and optional new folder path. Goal: Group work per movie. Description: Files are renamed before the folder.
#[derive(Debug)]
struct FolderPlan {
    folder: PathBuf,
    file_actions: Vec<Action>,
    new_folder: Option<PathBuf>,
}

// Input: File or folder name. Output: Clean title and the release year if one was found. Goal: Turn release names into titles. Description: A year counts only in parentheses or before a release tag, so "Blade Runner 2049" stays intact.
// name. Input: Raw name such as "Shrek.2.2004.1080p.BluRay.x264.YIFY". Output: ("Shrek 2", Some(2004)). Goal: Find the title. Description: Bracket groups are dropped first.
fn clean_title(name: &str) -> (String, Option<u16>) {
    // Input: Raw name. Output: Name without [..] and {..} groups. Goal: Drop "[1080p]" and "[YTS.MX]". Description: Nested groups are handled by depth.
    let mut without_brackets = String::new();
    let mut depth = 0usize;
    for character in name.chars() {
        match character {
            '[' | '{' => depth += 1,
            ']' | '}' => depth = depth.saturating_sub(1),
            _ if depth == 0 => without_brackets.push(character),
            _ => {}
        }
    }
    // Input: Bracket-free name. Output: Words. Goal: Split dotted release names. Description: Dots and underscores are separators only when the name has no spaces.
    let spaced = if without_brackets.trim().contains(' ') { without_brackets } else { without_brackets.replace(['.', '_'], " ") };
    let tokens: Vec<&str> = spaced.split_whitespace().collect();
    // Input: Words. Output: Index where the title ends, and the year. Goal: Use the last qualifying year (lesson TITLE-001). Description: Index 0 is never a release year, so "1917" survives.
    let mut title_end = tokens.len();
    let mut year = None;
    for index in (1..tokens.len()).rev() {
        let token = tokens[index];
        let parenthesized = token.starts_with('(') && token.ends_with(')');
        let followed_by_tag = tokens.get(index + 1).is_some_and(|next| is_release_tag(next));
        if let Some(found) = parse_year(token.trim_matches(|c| c == '(' || c == ')')) {
            if parenthesized || followed_by_tag {
                title_end = index;
                year = Some(found);
                break;
            }
        }
    }
    if year.is_none() {
        if let Some(index) = tokens.iter().position(|token| is_release_tag(token)) {
            title_end = index.max(1);
        }
    }
    let title = tokens[..title_end].join(" ").trim_end_matches([' ', '-', '.']).to_string();
    (title, year)
}

// Input: Word. Output: Year from 1900 to 2099, or None. Goal: Detect release years. Description: Exactly four digits.
// text. Input: Candidate word. Output: Parsed year. Goal: Validate. Description: Other numbers return None.
fn parse_year(text: &str) -> Option<u16> {
    if text.len() != 4 || !text.bytes().all(|b| b.is_ascii_digit()) { return None; }
    let year: u16 = text.parse().ok()?;
    (1900..=2099).contains(&year).then_some(year)
}

// Input: Word. Output: Whether it is a release tag. Goal: Find where release junk starts. Description: Handles "1080p", "AC3-EVO", "AAC5", "x264".
// token. Input: One word. Output: Decision. Goal: Classify. Description: Only the part before a hyphen is checked, so "AC3-EVO" counts.
fn is_release_tag(token: &str) -> bool {
    let lower = token.to_ascii_lowercase();
    let head = lower.split('-').next().unwrap_or("");
    let resolution = head.len() >= 4 && head.ends_with('p') && head[..head.len() - 1].bytes().all(|b| b.is_ascii_digit());
    let audio = ["aac", "ac3", "ddp", "dd5", "dts"].iter().any(|prefix| head.starts_with(prefix) && head[prefix.len()..].bytes().all(|b| b.is_ascii_digit() || b == b'.'));
    resolution || audio || RELEASE_TAGS.contains(&head) || RELEASE_TAGS.contains(&lower.as_str())
}

// Input: Path. Output: Lowercase extension or "". Goal: Classify files. Description: Case-insensitive.
// path. Input: File path. Output: Extension. Goal: Compare against lists. Description: Missing extension gives "".
fn extension(path: &Path) -> String {
    path.extension().and_then(|e| e.to_str()).unwrap_or("").to_ascii_lowercase()
}

// Input: Path. Output: File or folder name as text. Goal: Print and compare names. Description: Non-UTF-8 names are shown lossily.
// path. Input: Any path. Output: Final component. Goal: Display. Description: Empty for roots.
fn name_of(path: &Path) -> String {
    path.file_name().map(|n| n.to_string_lossy().into_owned()).unwrap_or_default()
}

// Input: Folder name. Output: Whether it is already "Title (1999)" with a clean title. Goal: Keep deliberate year disambiguation such as "Cinderella (1950)". Description: The title part must already be clean.
// name. Input: Folder name. Output: Decision. Goal: Respect earlier cleanup. Description: Exactly one trailing parenthesized year.
fn is_title_with_year(name: &str) -> bool {
    let Some(prefix) = name.strip_suffix(')') else { return false };
    let Some((title, year)) = prefix.rsplit_once(" (") else { return false };
    parse_year(year).is_some() && clean_title(title).0 == title
}

// Input: Movie folder, and how many folders share each clean title. Output: Plan for that folder. Goal: Decide every rename for one movie. Description: Reads the folder; changes nothing.
// folder. Input: Movie folder path. Output: Plan. Goal: Inspect. Description: Only direct children are considered, plus Subs and junk subfolders.
// title_counts. Input: Lowercase clean title to folder count. Output: Collision check. Goal: Keep years when two folders share a title. Description: Built by plan_library.
fn plan_folder(folder: &Path, title_counts: &HashMap<String, usize>) -> FolderPlan {
    let mut actions = Vec::new();
    let mut entries: Vec<PathBuf> = match fs::read_dir(folder) {
        Ok(read) => read.filter_map(|entry| entry.ok().map(|e| e.path())).collect(),
        Err(error) => return FolderPlan { folder: folder.to_path_buf(), file_actions: vec![Action::Problem(format!("cannot read folder: {error}"))], new_folder: None },
    };
    entries.sort();
    // Input: Folder entries. Output: Entries sorted into kinds. Goal: Apply one rule per kind. Description: Unknown files are only noted.
    let (mut videos, mut subtitles, mut images) = (Vec::new(), Vec::new(), Vec::new());
    for path in &entries {
        let file_name = name_of(path);
        let lower = file_name.to_ascii_lowercase();
        if path.is_dir() {
            plan_subfolder(path, &mut actions);
            continue;
        }
        let kind = extension(path);
        if VIDEO_EXTENSIONS.contains(&kind.as_str()) {
            if lower.contains("sample") { actions.push(Action::Junk(path.clone())); } else { videos.push(path.clone()); }
        } else if UNSUPPORTED_VIDEO_EXTENSIONS.contains(&kind.as_str()) {
            actions.push(Action::Problem(format!("{file_name}: the viewer cannot play .{kind}; convert it to MP4 or MKV")));
        } else if SUBTITLE_EXTENSIONS.contains(&kind.as_str()) {
            subtitles.push(path.clone());
        } else if IMAGE_EXTENSIONS.contains(&kind.as_str()) {
            images.push(path.clone());
        } else if JUNK_EXTENSIONS.contains(&kind.as_str()) {
            actions.push(Action::Junk(path.clone()));
        } else {
            actions.push(Action::Note(format!("{file_name}: unrecognised file, left alone")));
        }
    }
    // Input: Playable videos. Output: movie.<ext> rename. Goal: One predictable video name. Description: Several videos need a person to choose.
    match videos.len() {
        0 => {}
        1 => push_rename(&mut actions, &videos[0], folder.join(format!("movie.{}", extension(&videos[0])))),
        _ => actions.push(Action::Problem(format!("{} video files; keep one, or move the extras to their own folders", videos.len()))),
    }
    // Input: Subtitles beside the video. Output: movie.srt or movie.<lang>.srt renames. Goal: Predictable names the viewer lists. Description: Several files keep a 2-3 letter language code, otherwise they are numbered.
    if subtitles.len() == 1 {
        push_rename(&mut actions, &subtitles[0], folder.join(format!("movie.{}", extension(&subtitles[0]))));
    } else {
        let mut used = Vec::new();
        for (number, subtitle) in subtitles.iter().enumerate() {
            let stem = subtitle.file_stem().map(|s| s.to_string_lossy().into_owned()).unwrap_or_default();
            let code = stem.rsplit('.').next().filter(|c| (2..=3).contains(&c.len()) && c.chars().all(|ch| ch.is_ascii_alphabetic()) && stem.contains('.')).map(str::to_ascii_lowercase);
            let mut target = format!("movie.{}.{}", code.clone().unwrap_or_else(|| (number + 1).to_string()), extension(subtitle));
            if used.contains(&target) { target = format!("movie.{}.{}", number + 1, extension(subtitle)); }
            used.push(target.clone());
            push_rename(&mut actions, subtitle, folder.join(target));
        }
    }
    // Input: Images. Output: Kept artwork, a cover.jpg rename, or junk. Goal: Keep posters, drop torrent banners. Description: Only a JPEG can become cover.jpg.
    let mut has_cover = images.iter().any(|image| name_of(image).eq_ignore_ascii_case("cover.jpg"));
    for image in &images {
        let lower = name_of(image).to_ascii_lowercase();
        if lower == "cover.jpg" || lower == "thumb.jpg" { continue; }
        if AD_MARKERS.iter().any(|marker| lower.contains(marker)) {
            actions.push(Action::Junk(image.clone()));
        } else if !has_cover && matches!(extension(image).as_str(), "jpg" | "jpeg") {
            push_rename(&mut actions, image, folder.join("cover.jpg"));
            has_cover = true;
        } else {
            actions.push(Action::Note(format!("{}: extra image, left alone (posters must be cover.jpg or thumb.jpg)", name_of(image))));
        }
    }
    // Input: Folder name and title collisions. Output: New folder path or None. Goal: Clean the folder name. Description: Deliberate "Title (1999)" names are kept.
    let current = name_of(folder);
    let (title, year) = clean_title(&current);
    let mut new_folder = None;
    if title.is_empty() {
        actions.push(Action::Problem("could not work out a title from the folder name".into()));
    } else if !is_title_with_year(&current) && title != current {
        let shared = title_counts.get(&title.to_lowercase()).copied().unwrap_or(0) > 1;
        let target_name = match (shared, year) { (true, Some(y)) => format!("{title} ({y})"), _ => title };
        let target = folder.with_file_name(&target_name);
        if target.exists() && !current.eq_ignore_ascii_case(&target_name) {
            actions.push(Action::Problem(format!("folder should be \"{target_name}\" but that folder already exists")));
        } else {
            new_folder = Some(target);
        }
    }
    FolderPlan { folder: folder.to_path_buf(), file_actions: actions, new_folder }
}

// Input: Subfolder of a movie folder. Output: Note or junk action. Goal: Handle "Subs" and torrent "Other" folders. Description: A folder holding only junk files is junk itself.
// path. Input: Subfolder. Output: Appended action. Goal: Classify. Description: Subtitle folders are kept because they hold extra languages.
// actions. Input: Folder's action list. Output: One more action. Goal: Report. Description: Nothing is moved here.
fn plan_subfolder(path: &Path, actions: &mut Vec<Action>) {
    let children: Vec<PathBuf> = fs::read_dir(path).map(|read| read.filter_map(|e| e.ok().map(|e| e.path())).collect()).unwrap_or_default();
    let subtitle_count = children.iter().filter(|c| SUBTITLE_EXTENSIONS.contains(&extension(c).as_str())).count();
    // Input: Children. Output: True for empty folders or folders of junk files. Goal: Flag torrent "Other" folders. Description: An empty folder is clutter too.
    let all_junk = children.iter().all(|c| c.is_file() && JUNK_EXTENSIONS.contains(&extension(c).as_str()));
    if subtitle_count > 0 && subtitle_count == children.len() {
        actions.push(Action::Note(format!("{}\\ holds {subtitle_count} extra subtitles; the viewer only lists the ones beside the movie", name_of(path))));
    } else if all_junk {
        actions.push(Action::Junk(path.to_path_buf()));
    } else {
        actions.push(Action::Note(format!("{}\\: unrecognised folder, left alone", name_of(path))));
    }
}

// Input: Action list, current path and target path. Output: Rename, or a problem when the target is taken. Goal: Never overwrite. Description: Skips files that already have the right name; a case-only change is allowed.
// actions. Input: Folder's actions. Output: One more action. Goal: Record. Description: No disk change.
// from. Input: Existing file. Output: Rename source. Goal: Record. Description: Unchanged names add nothing.
// to. Input: Wanted path. Output: Rename target. Goal: Record. Description: Must not belong to another file.
fn push_rename(actions: &mut Vec<Action>, from: &Path, to: PathBuf) {
    let (from_name, to_name) = (name_of(from), name_of(&to));
    if from_name == to_name { return; }
    if to.exists() && !from_name.eq_ignore_ascii_case(&to_name) {
        actions.push(Action::Problem(format!("{from_name} should be {to_name}, but {to_name} already exists")));
        return;
    }
    actions.push(Action::Rename { from: from.to_path_buf(), to });
}

// Input: Library root. Output: One plan per movie folder, plus skipped folder names. Goal: Plan the whole library. Description: Folders starting with "_" or "." and folders without a video are skipped.
// root. Input: Folder such as E:\Movies. Output: Plans. Goal: Inspect. Description: Read only.
fn plan_library(root: &Path) -> std::io::Result<(Vec<FolderPlan>, Vec<String>)> {
    let mut folders: Vec<PathBuf> = fs::read_dir(root)?.filter_map(|e| e.ok().map(|e| e.path())).filter(|p| p.is_dir()).collect();
    folders.sort();
    let mut movie_folders = Vec::new();
    let mut skipped = Vec::new();
    for folder in folders {
        let name = name_of(&folder);
        let has_video = fs::read_dir(&folder).map(|read| read.filter_map(|e| e.ok()).any(|e| {
            let kind = extension(&e.path());
            e.path().is_file() && (VIDEO_EXTENSIONS.contains(&kind.as_str()) || UNSUPPORTED_VIDEO_EXTENSIONS.contains(&kind.as_str()))
        })).unwrap_or(false);
        if name.starts_with('_') || name.starts_with('.') || !has_video { skipped.push(name); } else { movie_folders.push(folder); }
    }
    // Input: Movie folders. Output: Lowercase clean title counts. Goal: Detect titles that need a year to stay unique. Description: "Title (1999)" folders count under their title.
    let mut title_counts: HashMap<String, usize> = HashMap::new();
    for folder in &movie_folders {
        let name = name_of(folder);
        let title = if is_title_with_year(&name) { name.rsplit_once(" (").map(|(t, _)| t.to_string()).unwrap_or(name) } else { clean_title(&name).0 };
        *title_counts.entry(title.to_lowercase()).or_default() += 1;
    }
    Ok((movie_folders.iter().map(|folder| plan_folder(folder, &title_counts)).collect(), skipped))
}

// Input: Undo log, source and target. Output: Renamed entry and a log line. Goal: Make every change reversible. Description: The line is flushed before the next change, so a crash leaves an accurate log.
// log. Input: Open TSV file. Output: Appended "from<TAB>to" line. Goal: Record. Description: Windows names cannot contain tabs or newlines.
// from. Input: Existing path. Output: Moved entry. Goal: Rename. Description: fs::rename also handles case-only changes on NTFS.
// to. Input: New path. Output: Entry location. Goal: Rename. Description: Parent folders are created for junk moves.
fn rename_logged(log: &mut fs::File, from: &Path, to: &Path) -> std::io::Result<()> {
    if let Some(parent) = to.parent() { fs::create_dir_all(parent)?; }
    fs::rename(from, to)?;
    writeln!(log, "{}\t{}", from.display(), to.display())?;
    log.flush()
}

// Input: Command line. Output: Exit code. Goal: Check, apply or undo. Description: See the usage text at the top of this file.
fn main() -> ExitCode {
    let arguments: Vec<String> = std::env::args().skip(1).collect();
    if arguments.first().map(String::as_str) == Some("--undo") {
        return match arguments.get(1) { Some(log) => undo(Path::new(log)), None => usage() };
    }
    let Some(root) = arguments.iter().find(|a| !a.starts_with("--")).map(PathBuf::from) else { return usage() };
    let apply = arguments.iter().any(|a| a == "--apply");
    let move_junk = arguments.iter().any(|a| a == "--move-junk");
    if arguments.iter().any(|a| a.starts_with("--") && !["--apply", "--move-junk"].contains(&a.as_str())) { return usage(); }
    let (plans, skipped) = match plan_library(&root) {
        Ok(result) => result,
        Err(error) => { eprintln!("Cannot read {}: {error}", root.display()); return ExitCode::from(2); }
    };
    // Input: Apply flag. Output: Open undo log or None. Goal: Record changes. Description: Named by Unix time so runs never overwrite each other.
    let mut log = None;
    let log_path = root.join(format!("library-renames-{}.tsv", SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_secs()).unwrap_or(0)));
    let (mut renames, mut junk, mut problems, mut clean) = (0, 0, 0, 0);
    for plan in &plans {
        let pending = plan.file_actions.iter().any(|a| !matches!(a, Action::Note(_))) || plan.new_folder.is_some();
        if !pending { clean += 1; continue; }
        println!("{}", name_of(&plan.folder));
        let mut folder_failed = false;
        for action in &plan.file_actions {
            match action {
                Action::Rename { from, to } => {
                    renames += 1;
                    println!("  rename   {} -> {}", name_of(from), name_of(to));
                    if apply {
                        let file = log.get_or_insert_with(|| fs::File::create(&log_path).expect("cannot create undo log"));
                        if let Err(error) = rename_logged(file, from, to) { println!("  FAILED   {error}"); problems += 1; folder_failed = true; }
                    }
                }
                Action::Junk(path) => {
                    junk += 1;
                    println!("  junk     {}", name_of(path));
                    if apply && move_junk {
                        let target = root.join("_junk").join(name_of(&plan.folder)).join(name_of(path));
                        let file = log.get_or_insert_with(|| fs::File::create(&log_path).expect("cannot create undo log"));
                        if let Err(error) = rename_logged(file, path, &target) { println!("  FAILED   {error}"); problems += 1; }
                    }
                }
                Action::Problem(text) => { problems += 1; println!("  PROBLEM  {text}"); }
                Action::Note(text) => println!("  note     {text}"),
            }
        }
        if let Some(target) = &plan.new_folder {
            renames += 1;
            println!("  folder   -> {}", name_of(target));
            if apply && !folder_failed {
                let file = log.get_or_insert_with(|| fs::File::create(&log_path).expect("cannot create undo log"));
                if let Err(error) = rename_logged(file, &plan.folder, target) { println!("  FAILED   {error}"); problems += 1; }
            }
        }
    }
    if !skipped.is_empty() { println!("Skipped (no movie file or starts with _ or .): {}", skipped.join(", ")); }
    let verb = if apply { "done" } else { "needed" };
    println!("\n{} movie folders, {clean} already fine. Renames {verb}: {renames}. Junk files: {junk}{}. Problems: {problems}.",
        plans.len(), if move_junk && apply { " (moved to _junk)" } else { " (left in place)" });
    if apply && log.is_some() { println!("Undo with: library-names --undo \"{}\"", log_path.display()); }
    if !apply && renames > 0 { println!("Run again with --apply to rename."); }
    if problems > 0 || (!apply && renames > 0) { ExitCode::from(1) } else { ExitCode::SUCCESS }
}

// Input: Undo log written by --apply. Output: Every rename reversed, newest first. Goal: Restore the library. Description: Stops at the first failure so later entries stay consistent.
// log_path. Input: TSV file. Output: Restored names. Goal: Undo. Description: Empty _junk folders are removed afterwards.
fn undo(log_path: &Path) -> ExitCode {
    let text = match fs::read_to_string(log_path) { Ok(text) => text, Err(error) => { eprintln!("Cannot read {}: {error}", log_path.display()); return ExitCode::from(2); } };
    for line in text.lines().rev().filter(|l| !l.is_empty()) {
        let Some((from, to)) = line.split_once('\t') else { eprintln!("Bad log line: {line}"); return ExitCode::from(1) };
        if let Err(error) = fs::rename(to, from) { eprintln!("Could not move {to} back to {from}: {error}"); return ExitCode::from(1); }
        println!("restored {from}");
        // Input: Emptied junk folders. Output: Removed folders. Goal: Leave no trace. Description: remove_dir only succeeds on empty folders.
        let moved = Path::new(to);
        if moved.components().any(|c| c.as_os_str() == "_junk") {
            let _ = moved.parent().map(fs::remove_dir);
            let _ = moved.parent().and_then(Path::parent).map(fs::remove_dir);
        }
    }
    println!("Undo complete.");
    ExitCode::SUCCESS
}

// Input: None. Output: Usage text and exit code 2. Goal: Explain the command line. Description: Printed for unknown flags too.
fn usage() -> ExitCode {
    eprintln!("Usage:\n  library-names <root> [--apply] [--move-junk]\n  library-names --undo <library-renames-*.tsv>");
    ExitCode::from(2)
}

#[cfg(test)]
mod tests {
    use super::*;

    // Input: Release and folder names from the real library. Output: Expected titles. Goal: Lock the title rules. Description: Includes the TITLE-001 traps (numeric titles, 2049).
    #[test]
    fn cleans_titles() {
        let cases = [
            ("Shrek.2.2004.1080p.BluRay.x264.YIFY", "Shrek 2", Some(2004)),
            ("Toy.Story.5.2026.1080p.WEBRip.x264.AAC5.1-[YTS.GG - YTS.BZ]", "Toy Story 5", Some(2026)),
            ("Toy.Story.4.2019.1080p.HDRip.X264.AC3-EVO", "Toy Story 4", Some(2019)),
            ("Drive.2011.1080p.BluRay.DDP5.1.x265.10bit-GalaxyRG265[TGx]", "Drive", Some(2011)),
            ("Blade Runner 2049 (2017) [2160p] [4K] [BluRay] [5.1] [YTS.MX]", "Blade Runner 2049", Some(2017)),
            ("Blade Runner (1982) Final Cut 1080p BluRay.x264 SUJAIDR", "Blade Runner", Some(1982)),
            ("Inside Out (2015) [1080p]", "Inside Out", Some(2015)),
            ("Blade Runner 2049", "Blade Runner 2049", None),
            ("2001 A Space Odyssey", "2001 A Space Odyssey", None),
            ("1917", "1917", None),
            ("Aladdin (OG)", "Aladdin (OG)", None),
            ("Batman Ninja Vs. Yakuza League", "Batman Ninja Vs. Yakuza League", None),
            ("Good Will Hunting", "Good Will Hunting", None),
        ];
        for (input, title, year) in cases {
            assert_eq!(clean_title(input), (title.to_string(), year), "{input}");
        }
        assert!(is_title_with_year("Cinderella (1950)"));
        assert!(!is_title_with_year("Aladdin (OG)"));
    }

    // Input: Temporary fixture library. Output: Planned, applied and undone renames. Goal: Prove the whole cycle on disk. Description: Uses only tiny files.
    #[test]
    fn plans_applies_and_undoes() {
        let root = std::env::temp_dir().join(format!("library-names-test-{}", std::process::id()));
        let _ = fs::remove_dir_all(&root);
        let movie = root.join("Up (2009) [1080p]");
        fs::create_dir_all(movie.join("Other")).unwrap();
        for file in ["Up.2009.1080p.BluRay.x264.YIFY.MP4", "Up.2009.1080p.BluRay.x264.YIFY.srt", "WWW.YIFY-TORRENTS.COM.jpg", "poster.jpg", "Other/ad.txt"] {
            fs::write(movie.join(file), b"x").unwrap();
        }
        let kept = root.join("Cinderella (1950)");
        fs::create_dir_all(&kept).unwrap();
        fs::write(kept.join("movie.mkv"), b"x").unwrap();

        let (plans, _) = plan_library(&root).unwrap();
        let up = plans.iter().find(|p| name_of(&p.folder).starts_with("Up")).unwrap();
        assert_eq!(up.new_folder.as_deref().map(name_of), Some("Up".to_string()));
        let renamed: Vec<String> = up.file_actions.iter().filter_map(|a| match a { Action::Rename { to, .. } => Some(name_of(to)), _ => None }).collect();
        assert_eq!(renamed, ["movie.mp4", "movie.srt", "cover.jpg"]);
        assert_eq!(up.file_actions.iter().filter(|a| matches!(a, Action::Junk(_))).count(), 2);
        let cinderella = plans.iter().find(|p| name_of(&p.folder) == "Cinderella (1950)").unwrap();
        assert!(cinderella.new_folder.is_none() && cinderella.file_actions.is_empty());

        // Apply through the same helper main uses, then undo with the log.
        let log_path = root.join("log.tsv");
        let mut log = fs::File::create(&log_path).unwrap();
        for action in &up.file_actions {
            if let Action::Rename { from, to } = action { rename_logged(&mut log, from, to).unwrap(); }
        }
        rename_logged(&mut log, &up.folder, up.new_folder.as_ref().unwrap()).unwrap();
        drop(log);
        let names: Vec<String> = fs::read_dir(root.join("Up")).unwrap().map(|e| e.unwrap().file_name().to_string_lossy().into_owned()).collect();
        for wanted in ["movie.mp4", "movie.srt", "cover.jpg"] { assert!(names.contains(&wanted.to_string()), "{wanted} missing: {names:?}"); }
        let (replanned, _) = plan_library(&root).unwrap();
        assert!(replanned.iter().all(|p| p.new_folder.is_none() && !p.file_actions.iter().any(|a| matches!(a, Action::Rename { .. }))));

        assert_eq!(undo(&log_path), ExitCode::SUCCESS);
        assert!(movie.join("Up.2009.1080p.BluRay.x264.YIFY.MP4").exists());
        assert!(movie.join("poster.jpg").exists());
        fs::remove_dir_all(&root).unwrap();
    }
}
