"use strict";

// ---------------------------------------------------------------------------
// Elements
// ---------------------------------------------------------------------------

// Input: Bundled markup. Output: Video element. Goal: Use Chromium playback and native controls. Description: The element issues native byte-range requests through the private protocol.
const video = document.querySelector("video");
// Input: Bundled markup. Output: Playback status text. Goal: Tell the user what the player is doing. Description: Announced without moving focus.
const statusText = document.querySelector("#status");
// Input: Bundled markup. Output: Retry button. Goal: Reopen media at the saved position. Description: Appears when playback fails.
const retryButton = document.querySelector("#retry");
// Input: Bundled markup. Output: Hidden file picker. Goal: Let the user choose an external subtitle file. Description: Opened by the "Choose file…" subtitle option.
const subtitleInput = document.querySelector("#subtitles");
// Input: Bundled markup. Output: Subtitle dropdown. Goal: Pick no subtitles, a file beside the movie, or a chosen file. Description: Defaults to no subtitles for every movie.
const subtitleChoice = document.querySelector("#subtitle-choice");
// Input: Bundled markup. Output: Subtitle status line. Goal: Report subtitle problems. Description: Kept separate from playback status.
const subtitleStatus = document.querySelector("#subtitle-status");
// Input: Bundled markup. Output: Library grid. Goal: Show every filtered movie. Description: One card button per movie.
const movieList = document.querySelector("#movies");
// Input: Bundled markup. Output: Discover carousel list. Goal: Feature a few movies. Description: Items are positioned around the focused movie.
const discoverList = document.querySelector("#discover-movies");
// Input: Bundled markup. Output: Page sections. Goal: Show one destination at a time. Description: Sections stay mounted so prepared media survives navigation.
const pageViews = [...document.querySelectorAll(".page-view")];
// Input: Bundled markup. Output: Navigation controls. Goal: Switch pages. Description: The current page is marked with aria-current.
const pageLinks = [...document.querySelectorAll("[data-page-link]")];
// Input: Bundled markup. Output: Search field. Goal: Filter by text. Description: Filtering never fetches media.
const searchInput = document.querySelector("#search");
// Input: Bundled markup. Output: Refresh button. Goal: Reload catalogs and movie info. Description: Each source is requested independently.
const refreshButton = document.querySelector("#refresh");
// Input: Bundled markup. Output: Catalog status line. Goal: Show reachable and unavailable sources. Description: No credentials are shown.
const catalogStatus = document.querySelector("#catalog-status");
// Input: Bundled markup. Output: Preview title. Goal: Name the selected movie. Description: Text is inserted with textContent.
const selectedTitle = document.querySelector("#selected-title");
// Input: Bundled markup. Output: Playback source picker. Goal: Choose between copies on different PCs. Description: Option values are catalog indexes.
const playbackSource = document.querySelector("#playback-source");
// Input: Bundled markup. Output: First-run panel. Goal: Require a source before browsing. Description: Shown when no source is saved.
const firstRun = document.querySelector("#first-run");
// Input: Bundled markup. Output: Add-server dialog and form. Goal: Pair another PC. Description: The password is cleared after use.
const serverDialog = document.querySelector("#server-dialog");
const serverForm = document.querySelector("#server-form");
// Input: Bundled markup. Output: Top-bar source label. Goal: Summarize saved sources. Description: Names only.
const sourcesStatus = document.querySelector("#sources-status");
// Input: Bundled markup. Output: Source list. Goal: Show and remove saved sources. Description: Names and types only.
const sourcesList = document.querySelector("#sources-list");
// Input: Bundled markup. Output: Source action status. Goal: Report add, remove and database results. Description: Never includes private connection settings.
const sourceActionStatus = document.querySelector("#source-action-status");

// ---------------------------------------------------------------------------
// State
// ---------------------------------------------------------------------------

// Input: Catalog responses. Output: One row per movie copy. Goal: Search across hosts. Description: Each row remembers its source index and resolved movie info.
let movies = [];
// Input: Catalog rows grouped by identity. Output: One entry per movie. Goal: Avoid duplicate cards. Description: Each group keeps every copy.
let groups = [];
// Input: Selection. Output: Current copy or null. Goal: Route playback and health checks. Description: Keeps its source and asset IDs.
let selectedMovie = null;
// Input: Hover or focus. Output: Pending timer. Goal: Wait for a strong intention signal before preparing media. Description: A changed target cancels it.
let anticipationTimer = null;
// Input: Selection. Output: Loaded copy key or null. Goal: Reuse prepared browser media. Description: Source index plus asset ID.
let preparedMovieKey = null;
// Input: Navigation. Output: Current page name. Goal: Track the visible page. Description: One of discover, library, sources, player.
let currentPage = "discover";
// Input: Navigation. Output: Page shown before the player. Goal: Label and route the Back button. Description: Discover or Library.
let returnPage = "library";
// Input: Saved source settings. Output: First-run gate. Goal: Require a source before browsing. Description: Navigation opens Sources until one exists.
let hasSavedSources = false;
// Input: Saved sources and catalog results. Output: Per-source name, type and reachability. Goal: Show source status and chips. Description: Indexes match catalog routes.
let sourceStates = [];
// Input: /metadata route. Output: Database summary and merged movie info. Goal: Add years, genres and play counts. Description: Empty when no database is chosen.
let metadata = { database: null, movies: [] };
// Input: Metadata entries. Output: Normalized key to entry map. Goal: Match catalog titles quickly. Description: Each entry is registered under all of its keys.
let metadataIndex = new Map();
// Input: User filter choices. Output: Current filter state. Goal: Narrow the Library. Description: Empty values mean no restriction.
const filters = { type: "", watched: "", decade: "", studio: "", genres: new Set(), sources: new Set(), artwork: false, several: false };
// Input: Genre chip toggle. Output: Whether all genres are shown. Goal: Keep the genre row short. Description: Collapsed shows the nine most common.
let showAllGenres = false;
// Input: Discover arrows and clicks. Output: Index of the centred movie. Goal: Drive the carousel. Description: Wraps around.
let carouselIndex = 0;
// Input: Discover rendering. Output: Featured movie groups. Goal: Keep the carousel stable between renders. Description: Rebuilt after each catalog load.
let featured = [];
// Input: Playing events. Output: Copy key already counted. Goal: Count one play per start of a movie. Description: Reset when another copy is prepared.
let countedMovieKey = null;
// Input: Subtitle choices. Output: User-chosen subtitle files for this movie. Goal: Re-select a file without reading it again. Description: Holds name and WebVTT text.
let chosenSubtitles = [];
// Input: Mouse movement while playing. Output: Idle timer. Goal: Hide the overlay header when the mouse rests. Description: 2.5 seconds.
let idleTimer = null;

// ---------------------------------------------------------------------------
// Small helpers
// ---------------------------------------------------------------------------

// Input: Display title. Output: Stable comparison key. Goal: Merge copies with harmless punctuation differences. Description: Must match movie-database.cjs movieTitleKey.
// title. Input: Catalog or database title. Output: Lowercase normalized title. Goal: Group the same movie. Description: Unicode letters and digits are retained.
function movieTitleKey(title) { return title.normalize("NFKD").toLocaleLowerCase().replace(/[^\p{L}\p{N}]+/gu, " ").trim(); }

// Input: Movie record. Output: Private protocol paths. Goal: Request only registered media. Description: Source and asset identifiers are numeric.
// movie. Input: Catalog row. Output: Relative path. Goal: Keep host URLs outside the renderer. Description: IDs come from validated catalog data.
function moviePath(movie) { return `/media/${movie.sourceIndex}/${movie.id}`; }
function posterPath(movie) { return `/poster/${movie.sourceIndex}/${movie.id}`; }
function subtitlePath(movie, index) { return `/subtitle/${movie.sourceIndex}/${movie.id}/${index}`; }

// Input: Tag name, class and text. Output: New element. Goal: Shorten DOM building. Description: Text is never parsed as HTML.
// tag. Input: Element name. Output: Element type. Goal: Create markup. Description: Plain DOM API.
// className. Input: Optional class list. Output: Styled element. Goal: Apply CSS. Description: Empty means none.
// text. Input: Optional text. Output: Element text. Goal: Fill content safely. Description: Uses textContent.
function element(tag, className = "", text = "") {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (text) node.textContent = text;
  return node;
}

// Input: Sprite symbol name. Output: Inline SVG icon. Goal: Reuse the icon sprite in generated markup. Description: Icons are decorative.
// name. Input: Symbol suffix such as "x". Output: <svg><use></svg>. Goal: Draw the icon. Description: The sprite lives in index.html.
function icon(name) {
  const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  svg.setAttribute("class", "icon");
  svg.setAttribute("aria-hidden", "true");
  const use = document.createElementNS("http://www.w3.org/2000/svg", "use");
  use.setAttribute("href", `#i-${name}`);
  svg.append(use);
  return svg;
}

// Input: Byte count. Output: Readable size such as "1.8 GB". Goal: Show file size. Description: Uses 1000-based units like Windows Explorer's "GB" label in sizes over 1 GB.
// bytes. Input: Non-negative number. Output: Formatted text. Goal: Display size. Description: Empty for unknown sizes.
function formatSize(bytes) {
  if (!Number.isFinite(bytes) || bytes <= 0) return "";
  const units = ["B", "KB", "MB", "GB", "TB"];
  // Input: Byte count. Output: Unit index. Goal: Pick the largest unit below the value. Description: log base 1000.
  const unitIndex = Math.min(units.length - 1, Math.floor(Math.log(bytes) / Math.log(1000)));
  return `${(bytes / 1000 ** unitIndex).toFixed(unitIndex >= 3 ? 1 : 0)} ${units[unitIndex]}`;
}

// Input: Seconds. Output: "2h 16m" or "48m". Goal: Show movie length. Description: Empty when unknown.
// seconds. Input: Video duration. Output: Formatted text. Goal: Display length. Description: Rounds to whole minutes.
function formatDuration(seconds) {
  if (!Number.isFinite(seconds) || seconds <= 0) return "";
  const minutes = Math.round(seconds / 60);
  return minutes >= 60 ? `${Math.floor(minutes / 60)}h ${minutes % 60}m` : `${minutes}m`;
}

// Input: List of names. Output: "A", "A and B" or "A, B and C". Goal: Write source lists as prose. Description: Used for availability text.
// names. Input: Strings. Output: Joined text. Goal: Readable list. Description: Empty list gives empty text.
function joinNames(names) {
  return names.length <= 1 ? (names[0] || "") : `${names.slice(0, -1).join(", ")} and ${names[names.length - 1]}`;
}

// Input: Raw catalog title such as "Good.Will.Hunting.1997.1080p.BrRip". Output: Clean title and year. Goal: Show a readable name when the file name carries release tags. Description: Cuts at the first 19xx/20xx that follows other words.
// rawTitle. Input: File or folder name. Output: { title, year }. Goal: Tidy titles. Description: Titles without a release year are returned unchanged.
function cleanTitle(rawTitle) {
  const spaced = rawTitle.replace(/[._]+/g, " ").replace(/\s+/g, " ").trim();
  const match = /^(.+?)[\s([]+((?:19|20)\d\d)(?:[\s)\]]|$)/.exec(spaced);
  return match ? { title: match[1].trim(), year: Number(match[2]) } : { title: spaced || rawTitle, year: null };
}

// ---------------------------------------------------------------------------
// Movie identity and metadata
// ---------------------------------------------------------------------------

// Input: Catalog row. Output: Matching database entry or null. Goal: Attach years, genres and play counts. Description: Tries the title key, the folder key, and the title cut before each embedded year.
// movie. Input: Catalog row with title and optional folder. Output: Metadata entry. Goal: Match by name, never by path. Description: Database paths come from other PCs.
function findInfo(movie) {
  // Input: Title and folder. Output: Candidate keys. Goal: Cover "movie.mkv" files, folder names and release-style file names. Description: Order matters, first hit wins.
  const candidates = [movieTitleKey(movie.title)];
  if (movie.folder) candidates.push(movieTitleKey(movie.folder));
  // Input: Normalized title. Output: Prefixes before each year. Goal: Match "good will hunting 1997 1080p" to "good will hunting". Description: Every year occurrence is tried.
  const titleKey = candidates[0];
  for (const match of titleKey.matchAll(/ (?:19|20)\d\d(?= |$)/g)) candidates.push(titleKey.slice(0, match.index));
  for (const key of candidates) if (key && metadataIndex.has(key)) return metadataIndex.get(key);
  return null;
}

// Input: Catalog rows and metadata. Output: Movie groups. Goal: One card per movie with all its copies. Description: Database matches share identity; others group by cleaned title.
function buildGroups() {
  metadataIndex = new Map();
  // entry. Input: Metadata movies. Output: Indexed keys. Goal: Fast lookups. Description: First entry wins a shared key.
  for (const entry of metadata.movies) for (const key of entry.keys) if (!metadataIndex.has(key)) metadataIndex.set(key, entry);
  // Input: Identity key. Output: Group record. Goal: Collect copies. Description: Insertion order follows the catalog.
  const byIdentity = new Map();
  // movie. Input: Catalog rows. Output: Group membership. Goal: Merge copies. Description: Each row gets info, display title and identity.
  for (const movie of movies) {
    movie.info = findInfo(movie);
    const cleaned = cleanTitle(movie.title);
    movie.displayTitle = movie.info?.title || cleaned.title;
    movie.identity = movie.info ? `db:${movie.info.keys[0]}` : `t:${movieTitleKey(cleaned.title)}`;
    if (!byIdentity.has(movie.identity)) byIdentity.set(movie.identity, { identity: movie.identity, title: movie.displayTitle, info: movie.info, year: movie.info?.year ?? cleaned.year, copies: [] });
    byIdentity.get(movie.identity).copies.push(movie);
  }
  groups = [...byIdentity.values()];
  // group. Input: Movie groups. Output: Poster copy and total size. Goal: Show artwork from any copy that has it. Description: First copy with a poster wins.
  for (const group of groups) group.posterCopy = group.copies.find((copy) => copy.poster) || null;
}

// Input: Movie group. Output: Year or null. Goal: Read a group's year in one place. Description: Database year wins over file-name year.
// group. Input: Movie group. Output: Year. Goal: Filter and sort. Description: May be null.
function groupYear(group) { return group.info?.year ?? group.year ?? null; }

// Input: Movie group. Output: Card subtitle such as "2001 · Living room PC". Goal: Show useful facts under a poster. Description: Copy count replaces the source name when there are several.
// group. Input: Movie group. Output: Caption. Goal: Label a card. Description: Year is omitted when unknown.
function groupCaption(group) {
  const where = group.copies.length > 1 ? `${group.copies.length} sources` : group.copies[0].sourceName;
  return [groupYear(group), where].filter(Boolean).join(" · ");
}

// Input: Copy. Output: Its group. Goal: Navigate from a playing copy to its movie. Description: Matches identity.
// movie. Input: Catalog row. Output: Group or undefined. Goal: Find siblings. Description: Linear search over groups.
function groupOf(movie) { return groups.find((group) => group.identity === movie?.identity); }

// ---------------------------------------------------------------------------
// Navigation
// ---------------------------------------------------------------------------

// Input: Page name. Output: One visible page. Goal: Keep each destination on its own page. Description: The first-run gate forces Sources until a source exists; leaving the player stops the full-window stage.
// pageName. Input: discover, library, sources or player. Output: Visible page. Goal: Route navigation. Description: Unknown values fall back to Discover.
function showPage(pageName) {
  const nextPage = !hasSavedSources ? "sources" : (["discover", "library", "sources", "player"].includes(pageName) ? pageName : "discover");
  if (nextPage === "player" && currentPage !== "player" && (currentPage === "discover" || currentPage === "library")) returnPage = currentPage;
  if (nextPage !== "player") exitStage();
  currentPage = nextPage;
  // pageView. Input: Page sections. Output: Hidden flags. Goal: Show one page. Description: Hidden pages stay mounted.
  for (const pageView of pageViews) pageView.hidden = pageView.dataset.page !== currentPage;
  // pageLink. Input: Navigation buttons. Output: aria-current. Goal: Mark the active page. Description: Only the main navigation shows it visually.
  for (const pageLink of pageLinks) {
    if (pageLink.dataset.pageLink === currentPage && pageLink.closest(".main-nav")) pageLink.setAttribute("aria-current", "page");
    else pageLink.removeAttribute("aria-current");
  }
  document.querySelector("#back-label").textContent = `Back to ${returnPage === "discover" ? "Discover" : "Library"}`;
  document.querySelector(".viewer-content").scrollTop = 0;
}

// ---------------------------------------------------------------------------
// Preparing and previewing a movie
// ---------------------------------------------------------------------------

// Input: Copies of the selected movie. Output: "Play from" options. Goal: Switch copies without duplicate cards. Description: Option values are catalog indexes.
// movie. Input: Selected copy. Output: Options for every copy in its group. Goal: Show every playback source. Description: The selected copy is preselected.
function showPlaybackSources(movie) {
  playbackSource.replaceChildren();
  if (!movie) return;
  // sourceMovie. Input: Group copies. Output: One option. Goal: Offer each PC. Description: Labelled with the source name.
  for (const sourceMovie of groupOf(movie)?.copies || [movie]) {
    const option = element("option", "", sourceMovie.sourceName);
    option.value = String(movies.indexOf(sourceMovie));
    option.selected = sourceMovie === movie;
    playbackSource.append(option);
  }
}

// Input: Selected or predicted copy. Output: Loaded video metadata. Goal: Anticipate playback. Description: Metadata preload starts after sustained hover, focus, or selection and stays usable by Play.
// movie. Input: Catalog row. Output: Prepared video source. Goal: Avoid movie transfer while browsing. Description: One candidate is loaded at a time.
function prepareMovie(movie) {
  if (!movie) return;
  const movieKey = `${movie.sourceIndex}/${movie.id}`;
  if (preparedMovieKey === movieKey) return;
  activeProbe?.abort();
  activeProbe = null;
  video.pause();
  video.removeAttribute("src");
  clearSubtitleTrack();
  video.load();
  savedPosition = 0;
  resumePlaying = false;
  playbackFailed = false;
  retryButton.hidden = true;
  preparedMovieKey = movieKey;
  countedMovieKey = null;
  chosenSubtitles = [];
  selectedMovie = movie;
  selectedTitle.textContent = movie.displayTitle || movie.title;
  document.querySelector("#stage-title").textContent = movie.displayTitle || movie.title;
  showPlaybackSources(movie);
  renderSubtitleChoices();
  statusText.textContent = "Preparing…";
  video.preload = "metadata";
  video.src = moviePath(movie);
  video.load();
}

// Input: Candidate copy. Output: Delayed preparation. Goal: Anticipate only sustained attention. Description: New focus cancels the previous prediction.
// movie. Input: Catalog row. Output: Timer. Goal: Prepare likely playback. Description: Fires after 400 milliseconds.
function anticipateMovie(movie) {
  if (!video.paused) return;
  clearTimeout(anticipationTimer);
  anticipationTimer = setTimeout(() => prepareMovie(movie), 400);
}

// Input: Movie group. Output: Prepared copy and visible preview page. Goal: Open a movie from a card or the carousel. Description: Keeps the already selected copy when it belongs to this group.
// group. Input: Movie group. Output: Preview. Goal: Show details before playing. Description: Playback starts from the Play button.
function openMovie(group) {
  clearTimeout(anticipationTimer);
  const copy = group.copies.includes(selectedMovie) ? selectedMovie : group.copies[0];
  prepareMovie(copy);
  showPage("player");
  renderPreview();
  renderLibrary();
}

// Input: Selected copy and its group. Output: Filled preview page. Goal: Show everything known about the movie. Description: Length and resolution fill in once video metadata loads.
function renderPreview() {
  const group = groupOf(selectedMovie);
  document.querySelector(".preview").hidden = !group;
  document.querySelector("#back-to-library").hidden = !group;
  if (!group) { selectedTitle.textContent = "Select a movie"; return; }
  selectedTitle.textContent = group.title;
  // Input: Group poster. Output: Poster and blurred backdrop. Goal: Show artwork. Description: Placeholder icon remains when there is none.
  const poster = document.querySelector("#preview-poster");
  const backdrop = document.querySelector("#preview-backdrop");
  if (group.posterCopy) { poster.src = posterPath(group.posterCopy); poster.hidden = false; backdrop.src = poster.src; }
  else { poster.removeAttribute("src"); poster.hidden = true; backdrop.removeAttribute("src"); }
  // Input: Database info. Output: Genre, type and collection tags. Goal: Summarize the movie. Description: Type and collection use the accent style.
  const tags = document.querySelector("#movie-tags");
  tags.replaceChildren();
  for (const genre of group.info?.genres || []) tags.append(element("li", "", genre));
  if (group.info?.presentation) tags.append(element("li", "accent", group.info.presentation));
  if (group.info?.studio) tags.append(element("li", "accent", group.info.studio));
  tags.hidden = !tags.childElementCount;
  renderSpecs();
  // Input: Group copies and source states. Output: Copies list. Goal: Show where the movie lives. Description: Size per copy.
  const copies = document.querySelector("#movie-copies");
  copies.replaceChildren();
  for (const copy of group.copies) {
    const row = element("li");
    const sourceType = sourceStates[copy.sourceIndex]?.type;
    row.append(icon(sourceType === "local" ? "monitor" : "sources"), element("span", "name", copy.sourceName), element("span", "size", formatSize(copy.bytes)));
    const pill = element("span", "status-pill");
    pill.append(element("span", "dot"), document.createTextNode(sourceType === "local" ? "Local" : "Online"));
    row.append(pill);
    copies.append(row);
  }
  loadFormat(selectedMovie);
}

// Input: Group info, video metadata and catalog size. Output: Specs list. Goal: Show year, length, resolution, format, size and plays. Description: Unknown values are left out.
function renderSpecs() {
  const group = groupOf(selectedMovie);
  const specs = document.querySelector("#movie-specs");
  specs.replaceChildren();
  if (!group) return;
  // Input: Known facts. Output: Label and value pairs. Goal: Build the list. Description: Empty values are skipped.
  const facts = [
    ["Year", groupYear(group)],
    ["Length", formatDuration(video.duration)],
    ["Resolution", video.videoWidth ? `${video.videoWidth} × ${video.videoHeight}` : ""],
    ["Format", selectedMovie.format || ""],
    ["Size", formatSize(selectedMovie.bytes)],
    ["Watched", group.info ? (group.info.watchCount ? `${group.info.watchCount} ${group.info.watchCount === 1 ? "time" : "times"}` : "Not yet") : ""],
  ];
  for (const [label, value] of facts) {
    if (!value) continue;
    const pair = element("div");
    pair.append(element("dt", "", label), element("dd", "", String(value)));
    specs.append(pair);
  }
}

// Input: Selected copy. Output: Container format such as "MKV". Goal: Show the file format. Description: Read from the media Content-Type with a HEAD request; no movie bytes are sent.
// movie. Input: Catalog row. Output: movie.format. Goal: Fill the Format spec. Description: Cached on the row.
async function loadFormat(movie) {
  if (!movie || movie.format) return;
  try {
    const response = await fetch(moviePath(movie), { method: "HEAD", cache: "no-store" });
    const type = response.headers.get("content-type") || "";
    movie.format = { "video/mp4": "MP4", "video/x-matroska": "MKV", "video/webm": "WebM" }[type.split(";")[0].trim()] || "";
    if (movie === selectedMovie) renderSpecs();
  } catch { /* Format is optional. */ }
}

// ---------------------------------------------------------------------------
// Playing stage
// ---------------------------------------------------------------------------

// Input: Play button or a play event. Output: Full-window video. Goal: Watch the movie without page chrome. Description: The native controls stay available.
function enterStage() {
  if (!selectedMovie) return;
  document.body.classList.add("is-playing");
  nudgeControls();
}

// Input: Back button, Escape or navigation. Output: Preview page again. Goal: Leave the full-window video. Description: Pauses playback.
function exitStage() {
  if (!document.body.classList.contains("is-playing")) return;
  document.body.classList.remove("is-playing", "controls-idle");
  if (!video.paused) video.pause();
  if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
}

// Input: Mouse movement on the stage. Output: Visible overlay header for 2.5 s. Goal: Keep the picture clean. Description: Paused video keeps the header visible.
function nudgeControls() {
  document.body.classList.remove("controls-idle");
  clearTimeout(idleTimer);
  idleTimer = setTimeout(() => { if (!video.paused) document.body.classList.add("controls-idle"); }, 2500);
}

// Input: Play button. Output: Playing video. Goal: Start the movie. Description: Reports autoplay or decode failures in the status line.
function startPlayback() {
  if (!selectedMovie) return;
  enterStage();
  video.play().catch(() => { statusText.textContent = "Could not start playback."; exitStage(); });
}

// Input: Playing event. Output: Incremented play count. Goal: Count plays in movies.db. Description: Once per prepared copy; ignored when there is no database or match.
async function countPlay() {
  const group = groupOf(selectedMovie);
  if (!group?.info || countedMovieKey === preparedMovieKey) return;
  countedMovieKey = preparedMovieKey;
  try {
    const count = await window.shelfAPI.setup("count-play", group.info.keys[0]);
    if (typeof count === "number") { group.info.watchCount = count; renderSpecs(); }
  } catch { /* Counting never interrupts playback. */ }
}

// ---------------------------------------------------------------------------
// Library: filters and grid
// ---------------------------------------------------------------------------

// Input: Filter state, search and sort. Output: Matching groups. Goal: Narrow the Library. Description: Genres and sources match any selected value; other filters must all match.
// ignore. Input: Optional filter name to skip. Output: Matching groups. Goal: Compute counts for one filter while the others apply. Description: Not used for display counts yet.
function filteredGroups() {
  const query = searchInput.value.trim().toLocaleLowerCase();
  // group. Input: All groups. Output: Pass or fail. Goal: Apply every active filter. Description: Search covers title, sources, genres, collection and year.
  const result = groups.filter((group) => {
    const info = group.info;
    if (filters.type && info?.presentation !== filters.type) return false;
    if (filters.watched === "watched" && !(info?.watchCount > 0)) return false;
    if (filters.watched === "unwatched" && info?.watchCount > 0) return false;
    if (filters.decade && Math.floor((groupYear(group) || 0) / 10) * 10 !== Number(filters.decade)) return false;
    if (filters.studio && info?.studio !== filters.studio) return false;
    if (filters.genres.size && !(info?.genres || []).some((genre) => filters.genres.has(genre))) return false;
    if (filters.sources.size && !group.copies.some((copy) => filters.sources.has(copy.sourceIndex))) return false;
    if (filters.artwork && !group.posterCopy) return false;
    if (filters.several && group.copies.length < 2) return false;
    if (query) {
      const haystack = [group.title, ...group.copies.map((copy) => `${copy.title} ${copy.sourceName}`), ...(info?.genres || []), info?.studio || "", String(groupYear(group) || "")].join(" ").toLocaleLowerCase();
      if (!haystack.includes(query)) return false;
    }
    return true;
  });
  // Input: Sort choice. Output: Comparator. Goal: Order the grid. Description: Ties fall back to title.
  const byTitle = (a, b) => a.title.localeCompare(b.title, undefined, { sensitivity: "base", numeric: true });
  const sorters = {
    "title": byTitle,
    "title-desc": (a, b) => byTitle(b, a),
    "year-desc": (a, b) => (groupYear(b) || 0) - (groupYear(a) || 0) || byTitle(a, b),
    "year": (a, b) => (groupYear(a) || 9999) - (groupYear(b) || 9999) || byTitle(a, b),
    "watched": (a, b) => (b.info?.watchCount || 0) - (a.info?.watchCount || 0) || byTitle(a, b),
    "size": (a, b) => Math.max(...b.copies.map((c) => c.bytes || 0)) - Math.max(...a.copies.map((c) => c.bytes || 0)) || byTitle(a, b),
  };
  return result.sort(sorters[document.querySelector("#sort").value] || byTitle);
}

// Input: Groups and metadata. Output: Filter controls with options and counts. Goal: Offer only filters the data supports. Description: Rows without data are hidden.
function renderFilterControls() {
  const withInfo = groups.filter((group) => group.info);
  // Input: Presentation values. Output: Type segmented control. Goal: Filter by live action or animation. Description: Hidden when no movie has a type.
  const typeGroup = document.querySelector("#filter-type");
  const types = ["Live action", "Animation", "Hybrid"].filter((type) => withInfo.some((group) => group.info.presentation === type));
  typeGroup.replaceChildren();
  typeGroup.hidden = !types.length;
  for (const [value, label] of [["", "All types"], ...types.map((type) => [type, type])]) {
    const button = element("button", "", label);
    button.type = "button";
    button.setAttribute("aria-pressed", String(filters.type === value));
    button.addEventListener("click", () => { filters.type = value; renderFilterControls(); renderLibrary(); });
    typeGroup.append(button);
  }
  document.querySelector("#filter-watched-wrap").hidden = !withInfo.length;
  // Input: Years. Output: Decade options. Goal: Filter by decade. Description: Only decades present in the library.
  const decades = [...new Set(groups.map(groupYear).filter(Boolean).map((year) => Math.floor(year / 10) * 10))].sort((a, b) => b - a);
  fillSelect(document.querySelector("#filter-year"), [["", "Any"], ...decades.map((decade) => [String(decade), `${decade}s`])], filters.decade);
  document.querySelector("#filter-year-wrap").hidden = !decades.length;
  // Input: Collections. Output: Studio options. Goal: Filter by collection. Description: Only values present in the library.
  const studios = [...new Set(withInfo.map((group) => group.info.studio).filter(Boolean))].sort();
  fillSelect(document.querySelector("#filter-studio"), [["", "Any"], ...studios.map((studio) => [studio, studio])], filters.studio);
  document.querySelector("#filter-studio-wrap").hidden = !studios.length;
  for (const [selector, value] of [["#filter-watched", filters.watched], ["#filter-year", filters.decade], ["#filter-studio", filters.studio]]) {
    const select = document.querySelector(selector);
    select.value = value;
    select.closest(".dropdown").classList.toggle("active", Boolean(value));
  }
  // Input: Genre counts. Output: Genre chips. Goal: Filter by genre. Description: Most common first; nine shown until expanded.
  const genreCounts = new Map();
  for (const group of withInfo) for (const genre of group.info.genres) genreCounts.set(genre, (genreCounts.get(genre) || 0) + 1);
  const genres = [...genreCounts.entries()].sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0]));
  const genreRow = document.querySelector("#filter-genres");
  genreRow.replaceChildren();
  genreRow.hidden = !genres.length;
  const visibleGenres = showAllGenres ? genres : genres.slice(0, 9);
  for (const [genre, count] of visibleGenres) genreRow.append(chip(genre, count, null, filters.genres.has(genre), () => { toggle(filters.genres, genre); }));
  for (const genre of filters.genres) if (!visibleGenres.some(([name]) => name === genre)) genreRow.append(chip(genre, genreCounts.get(genre) || 0, null, true, () => toggle(filters.genres, genre)));
  if (genres.length > 9) {
    const more = chip(showAllGenres ? "Fewer" : `+${genres.length - 9} more`, null, null, false, () => { showAllGenres = !showAllGenres; });
    more.removeAttribute("aria-pressed");
    genreRow.append(more);
  }
  // Input: Source states. Output: Source and quick-filter chips. Goal: Filter by PC, artwork or duplicates. Description: Unavailable sources are shown disabled.
  const sourceRow = document.querySelector("#filter-sources");
  sourceRow.replaceChildren();
  sourceRow.append(chip("All sources", null, null, filters.sources.size === 0, () => filters.sources.clear()));
  for (const [index, state] of sourceStates.entries()) {
    const count = groups.filter((group) => group.copies.some((copy) => copy.sourceIndex === index)).length;
    const sourceChip = chip(state.name, state.available ? count : "offline", state.type === "local" ? "monitor" : "sources", filters.sources.has(index), () => toggle(filters.sources, index));
    if (!state.available) { sourceChip.disabled = true; sourceChip.classList.add("offline"); }
    sourceRow.append(sourceChip);
  }
  sourceRow.append(element("span", "chip-separator"));
  sourceRow.append(chip("Has artwork", null, "film", filters.artwork, () => { filters.artwork = !filters.artwork; }));
  if (sourceStates.length > 1) sourceRow.append(chip("On several PCs", null, "sources", filters.several, () => { filters.several = !filters.several; }));
}

// Input: Select element, [value, label] pairs, current value. Output: Replaced options. Goal: Rebuild dropdowns. Description: Keeps the current value when present.
// select. Input: <select>. Output: New options. Goal: Fill choices. Description: Text is safe.
// options. Input: Pairs. Output: Option elements. Goal: Offer values. Description: Order preserved.
// value. Input: Current value. Output: Selected option. Goal: Keep state. Description: Falls back to the first.
function fillSelect(select, options, value) {
  select.replaceChildren(...options.map(([optionValue, label]) => { const option = element("option", "", label); option.value = optionValue; return option; }));
  select.value = options.some(([optionValue]) => optionValue === value) ? value : "";
}

// Input: Set and value. Output: Value added or removed. Goal: Toggle multi-select filters. Description: Shared by genre and source chips.
// set. Input: Filter set. Output: Updated set. Goal: Toggle. Description: In place.
// value. Input: Item. Output: Membership flipped. Goal: Toggle. Description: In place.
function toggle(set, value) { if (set.has(value)) set.delete(value); else set.add(value); }

// Input: Label, optional count, icon, pressed state and action. Output: Chip button. Goal: Build filter chips. Description: The action runs, then filters and the grid re-render.
// label. Input: Text. Output: Chip label. Goal: Name the filter. Description: Plain text.
// count. Input: Number, text or null. Output: Small trailing count. Goal: Show how many movies match. Description: Hidden when null.
// iconName. Input: Sprite name or null. Output: Leading icon. Goal: Mark sources. Description: Optional.
// pressed. Input: Boolean. Output: aria-pressed. Goal: Show selection. Description: Styled as accent.
// action. Input: Callback. Output: State change. Goal: Update filters. Description: Followed by a re-render.
function chip(label, count, iconName, pressed, action) {
  const button = element("button", "chip");
  button.type = "button";
  button.setAttribute("aria-pressed", String(pressed));
  if (iconName) button.append(icon(iconName));
  button.append(element("span", "", label));
  if (count !== null && count !== undefined) button.append(element("small", "", String(count)));
  button.addEventListener("click", () => { action(); renderFilterControls(); renderLibrary(); });
  return button;
}

// Input: Active filters. Output: Removable tokens and the Clear button. Goal: Show what narrows the list. Description: Each token clears one filter.
function renderActiveFilters() {
  const container = document.querySelector("#active-filters");
  container.replaceChildren();
  // Input: Active filter list. Output: Label and clear action pairs. Goal: One token each. Description: Search is included.
  const active = [];
  if (searchInput.value.trim()) active.push([`“${searchInput.value.trim()}”`, () => { searchInput.value = ""; }]);
  if (filters.type) active.push([filters.type, () => { filters.type = ""; }]);
  if (filters.watched) active.push([filters.watched === "watched" ? "Watched" : "Unwatched", () => { filters.watched = ""; }]);
  if (filters.decade) active.push([`${filters.decade}s`, () => { filters.decade = ""; }]);
  if (filters.studio) active.push([filters.studio, () => { filters.studio = ""; }]);
  for (const genre of filters.genres) active.push([genre, () => filters.genres.delete(genre)]);
  for (const index of filters.sources) active.push([sourceStates[index]?.name || "Source", () => filters.sources.delete(index)]);
  if (filters.artwork) active.push(["Has artwork", () => { filters.artwork = false; }]);
  if (filters.several) active.push(["On several PCs", () => { filters.several = false; }]);
  for (const [label, clear] of active) {
    const token = element("button", "token");
    token.type = "button";
    token.setAttribute("aria-label", `Remove filter ${label}`);
    token.append(element("span", "", label), icon("x"));
    token.addEventListener("click", () => { clear(); renderFilterControls(); renderLibrary(); });
    container.append(token);
  }
  document.querySelector("#clear-filters").hidden = active.length === 0;
  return active.length;
}

// Input: All filters. Output: Defaults. Goal: Show the whole library again. Description: Also clears search.
function clearFilters() {
  Object.assign(filters, { type: "", watched: "", decade: "", studio: "", artwork: false, several: false });
  filters.genres.clear();
  filters.sources.clear();
  searchInput.value = "";
  renderFilterControls();
  renderLibrary();
}

// Input: Filtered groups. Output: Library grid, count and empty state. Goal: Show the Library. Description: Cards open the preview.
function renderLibrary() {
  const visible = filteredGroups();
  const activeCount = renderActiveFilters();
  document.querySelector("#movies-heading").textContent = `${visible.length} ${visible.length === 1 ? "movie" : "movies"}`;
  const empty = visible.length === 0 && groups.length > 0;
  document.querySelector("#library-status").hidden = !empty;
  const query = searchInput.value.trim();
  document.querySelector("#library-status-title").textContent = query ? `No movies match “${query}”` : (activeCount ? "No movies match these filters" : "No movies yet");
  movieList.replaceChildren();
  renderMovieCards(movieList, visible);
}

// Input: Target list and groups. Output: Poster buttons. Goal: Render Library cards. Description: Choosing a card opens the preview; hovering prepares the movie.
// targetList. Input: <ul>. Output: Appended cards. Goal: Fill the grid. Description: Early posters load eagerly.
// visibleGroups. Input: Groups. Output: One card each. Goal: Show movies. Description: Copies stay grouped.
function renderMovieCards(targetList, visibleGroups) {
  for (const group of visibleGroups) {
    const button = element("button", "movie-card");
    button.type = "button";
    button.setAttribute("aria-current", String(Boolean(selectedMovie && group.copies.includes(selectedMovie))));
    const artwork = element("span", "movie-artwork");
    artwork.append(icon("film"));
    if (group.posterCopy) {
      const posterImage = element("img");
      posterImage.src = posterPath(group.posterCopy);
      posterImage.alt = "";
      posterImage.loading = targetList.childElementCount < 14 ? "eager" : "lazy";
      posterImage.addEventListener("error", () => posterImage.hidden = true);
      artwork.append(posterImage);
    }
    const caption = element("span");
    caption.append(element("strong", "", group.title), element("small", "", groupCaption(group)));
    button.append(artwork, caption);
    button.addEventListener("mouseenter", () => anticipateMovie(group.copies.includes(selectedMovie) ? selectedMovie : group.copies[0]));
    button.addEventListener("focus", () => anticipateMovie(group.copies.includes(selectedMovie) ? selectedMovie : group.copies[0]));
    button.addEventListener("mouseleave", () => clearTimeout(anticipationTimer));
    button.addEventListener("blur", () => clearTimeout(anticipationTimer));
    button.addEventListener("click", () => openMovie(group));
    const row = element("li");
    row.append(button);
    targetList.append(row);
  }
}

// ---------------------------------------------------------------------------
// Discover carousel
// ---------------------------------------------------------------------------

// Input: Groups. Output: Up to ten featured movies. Goal: Suggest movies, favouring ones with artwork and not yet watched. Description: Order changes daily but is stable within a day.
function pickFeatured() {
  const day = new Date().toISOString().slice(0, 10);
  // Input: Text. Output: 32-bit hash. Goal: Stable daily shuffle. Description: FNV-1a.
  // text. Input: Identity plus date. Output: Integer. Goal: Order movies. Description: Deterministic.
  const hash = (text) => { let value = 2166136261; for (const character of text) value = Math.imul(value ^ character.codePointAt(0), 16777619); return value >>> 0; };
  const score = (group) => (group.posterCopy ? 0 : 2) + (group.info?.watchCount ? 1 : 0);
  featured = [...groups].sort((a, b) => score(a) - score(b) || hash(a.identity + day) - hash(b.identity + day)).slice(0, 10);
  carouselIndex = Math.min(carouselIndex, Math.max(0, featured.length - 1));
}

// Input: Featured movies and focus index. Output: Carousel posters, progress, backdrop and focus bar. Goal: Browse suggestions. Description: Posters more than two steps away are hidden.
function renderDiscover() {
  discoverList.replaceChildren();
  const count = featured.length;
  document.querySelector(".page-discover .carousel").hidden = !count;
  document.querySelector(".page-discover .carousel-controls").hidden = count < 2;
  document.querySelector(".page-discover .focus-bar").hidden = !count;
  for (const [index, group] of featured.entries()) {
    const item = element("li");
    item.dataset.index = String(index);
    const button = element("button", "discover-poster");
    button.type = "button";
    const placeholder = icon("film");
    placeholder.classList.add("placeholder");
    button.append(placeholder);
    if (group.posterCopy) { const image = element("img"); image.src = posterPath(group.posterCopy); image.alt = ""; image.addEventListener("error", () => image.hidden = true); button.append(image); }
    const info = element("span", "info");
    info.append(element("strong", "", group.title), element("small", "", group.copies.length > 1 ? `${group.copies.length} sources` : group.copies[0].sourceName));
    button.append(info);
    button.addEventListener("click", () => { if (index === carouselIndex) openMovie(group); else { carouselIndex = index; positionCarousel(); } });
    item.append(button);
    discoverList.append(item);
  }
  positionCarousel();
}

// Input: Focus index. Output: Transforms, progress and focus details. Goal: Move the carousel without rebuilding it. Description: Wraps around the ends.
function positionCarousel() {
  const count = featured.length;
  if (!count) { document.querySelector("#hero-image").removeAttribute("src"); return; }
  const narrow = window.innerWidth <= 760;
  const step = narrow ? 200 : 236;
  for (const item of discoverList.children) {
    const index = Number(item.dataset.index);
    // Input: Item and focus indexes. Output: Signed distance on a ring. Goal: Place neighbours on both sides. Description: Shortest way around.
    let offset = index - carouselIndex;
    if (offset > count / 2) offset -= count;
    if (offset < -count / 2) offset += count;
    const distance = Math.abs(offset);
    item.dataset.offset = String(offset);
    item.style.transform = `translateX(calc(-50% + ${offset * step}px)) translateY(${distance ? 52 : 0}px) scale(${distance ? 0.73 : 1})`;
    item.style.transformOrigin = "top center";
    item.style.opacity = distance === 0 ? "1" : distance === 1 ? "0.5" : distance === 2 ? "0.22" : "0";
    item.style.zIndex = String(10 - distance);
    item.style.pointerEvents = distance > 2 ? "none" : "";
    item.querySelector("button").tabIndex = distance === 0 ? 0 : -1;
    item.setAttribute("aria-hidden", String(distance !== 0));
  }
  const group = featured[carouselIndex];
  document.querySelector("#carousel-index").textContent = String(carouselIndex + 1).padStart(2, "0");
  document.querySelector("#carousel-total").textContent = String(count).padStart(2, "0");
  document.querySelector("#carousel-bar").style.width = `${((carouselIndex + 1) / count) * 100}%`;
  const hero = document.querySelector("#hero-image");
  if (group.posterCopy) hero.src = posterPath(group.posterCopy); else hero.removeAttribute("src");
  document.querySelector("#focus-title").textContent = group.title;
  const facts = [groupYear(group), (group.info?.genres || []).slice(0, 3).join(", "), `Available on ${joinNames(group.copies.map((copy) => copy.sourceName))}`];
  document.querySelector("#focus-detail").textContent = facts.filter(Boolean).join(" · ");
}

// Input: Step of -1 or +1. Output: New focus. Goal: Move through suggestions. Description: Wraps.
// step. Input: Direction. Output: Updated index. Goal: Navigate. Description: No-op with fewer than two movies.
function moveCarousel(step) {
  if (featured.length < 2) return;
  carouselIndex = (carouselIndex + step + featured.length) % featured.length;
  positionCarousel();
}

// ---------------------------------------------------------------------------
// Loading sources, catalogs and metadata
// ---------------------------------------------------------------------------

// Input: /metadata route. Output: metadata state. Goal: Load movie info from movies.db. Description: Failure leaves metadata empty.
async function loadMetadata() {
  try {
    const response = await fetch("/metadata", { cache: "no-store" });
    const body = response.ok ? await response.json() : null;
    metadata = body && Array.isArray(body.movies) ? body : { database: null, movies: [] };
  } catch { metadata = { database: null, movies: [] }; }
  renderDatabaseCard();
}

// Input: metadata.database. Output: Movie info card text. Goal: Show which database is in use. Description: Prompts to choose one when missing.
function renderDatabaseCard() {
  const database = metadata.database;
  document.querySelector("#database-name").textContent = database ? database.name : "No movie database";
  document.querySelector("#database-detail").textContent = database
    ? `${database.titles} titles · ${database.withGenres} with genres · ${database.withYear} with a year · plays are counted`
    : "Choose movies.db to add years, genres and play counts.";
  document.querySelector("#pick-database-label").textContent = database ? "Change" : "Choose file";
}

// Input: Saved sources and their catalogs. Output: movies, groups and every page re-rendered. Goal: Browse all reachable PCs. Description: A failed host does not hide the others.
async function loadCatalogs() {
  catalogStatus.textContent = "Loading libraries…";
  try {
    // Input: Private routes. Output: Source names and types. Goal: Label rows. Description: Credentials stay in the main process.
    const sources = await (await fetch("/sources", { cache: "no-store" })).json();
    const savedSources = await window.shelfAPI.setup("list");
    const metadataLoad = loadMetadata();
    const wasFirstRun = !hasSavedSources;
    hasSavedSources = sources.length > 0;
    firstRun.hidden = hasSavedSources;
    document.querySelector(".page-sources").classList.toggle("first-run-mode", !hasSavedSources);
    movieList.hidden = !hasSavedSources;
    if (!hasSavedSources) {
      movies = []; groups = []; sourceStates = []; featured = [];
      renderSourcesList(savedSources);
      renderAll();
      sourcesStatus.textContent = "No sources yet";
      showPage("sources");
      catalogStatus.textContent = "Add a server or a local folder to begin.";
      return;
    }
    // Input: Saved sources. Output: Per-source catalog results. Goal: Keep reachable hosts usable. Description: Requests run concurrently.
    const results = await Promise.allSettled(sources.map(async (sourceName, sourceIndex) => {
      const response = await fetch(`/catalog/${sourceIndex}`, { cache: "no-store" });
      if (!response.ok) throw new Error("Catalog unavailable");
      const catalog = await response.json();
      if (!Array.isArray(catalog.movies)) throw new Error("Invalid catalog");
      return catalog.movies.filter((movie) => typeof movie.title === "string" && /^\d+-\d+$/.test(movie.id))
        .map((movie) => ({ title: movie.title, id: movie.id, poster: movie.poster === true, bytes: Number(movie.bytes) || 0,
          folder: typeof movie.folder === "string" ? movie.folder : "", subtitles: Array.isArray(movie.subtitles) ? movie.subtitles.filter((name) => typeof name === "string") : [],
          sourceIndex, sourceName }));
    }));
    await metadataLoad;
    movies = results.flatMap((result) => result.status === "fulfilled" ? result.value : []);
    sourceStates = savedSources.map((source, index) => ({ name: source.name, type: source.type, available: results[index]?.status === "fulfilled" }));
    // Input: Previous selection. Output: Same copy in the new catalog, or none. Goal: Keep the preview after a refresh. Description: Matched by source and title because IDs change with each scan.
    if (selectedMovie) {
      const previous = selectedMovie;
      selectedMovie = movies.find((movie) => movie.sourceIndex === previous.sourceIndex && movie.title === previous.title) || null;
      if (!selectedMovie) { preparedMovieKey = null; video.pause(); video.removeAttribute("src"); video.load(); }
      else if (`${selectedMovie.sourceIndex}/${selectedMovie.id}` !== preparedMovieKey) { preparedMovieKey = null; }
    }
    buildGroups();
    pickFeatured();
    const unavailableCount = results.filter((result) => result.status === "rejected").length;
    catalogStatus.textContent = `${groups.length} movies from ${sources.length - unavailableCount} ${sources.length - unavailableCount === 1 ? "source" : "sources"}${unavailableCount ? `, ${unavailableCount} unavailable` : ""}`;
    sourcesStatus.textContent = sources.length <= 2 ? sources.join(" · ") : `${sources.length} sources`;
    renderSourcesList(savedSources);
    renderAll();
    if (wasFirstRun) showPage("discover");
  } catch {
    catalogStatus.textContent = "Could not load source settings. Check the player configuration.";
    setSourceStatus("Could not load sources. Select Refresh on Discover to try again.", true);
  }
}

// Input: All state. Output: Every page re-rendered. Goal: Keep pages consistent after a load. Description: Cheap enough to run after each catalog load.
function renderAll() {
  renderFilterControls();
  renderLibrary();
  renderDiscover();
  renderPreview();
}

// Input: Saved sources and states. Output: Source rows with Remove buttons. Goal: Review and correct setup. Description: Each row has exactly one button.
// savedSources. Input: Names and types. Output: List items. Goal: Show sources. Description: Order matches catalog indexes.
function renderSourcesList(savedSources) {
  sourcesList.replaceChildren();
  for (const [index, source] of savedSources.entries()) {
    const row = element("li");
    const tile = element("span", "tile");
    tile.append(icon(source.type === "local" ? "folder" : "sources"));
    const text = element("div", "grow");
    const count = groups.filter((group) => group.copies.some((copy) => copy.sourceIndex === index)).length;
    const available = sourceStates[index]?.available;
    text.append(element("strong", "", source.name), element("small", "", `${source.type === "local" ? "Local folder" : "Server"}${available ? ` · ${count} ${count === 1 ? "movie" : "movies"}` : ""}`));
    const pill = element("span", `status-pill${available === false ? " offline" : ""}`);
    pill.append(element("span", "dot"), document.createTextNode(available === false ? "Unavailable" : source.type === "local" ? "Local" : "Online"));
    const removeButton = element("button", "button ghost", "Remove");
    removeButton.type = "button";
    removeButton.setAttribute("aria-label", `Remove ${source.name}`);
    removeButton.addEventListener("click", async () => {
      removeButton.disabled = true;
      setSourceStatus(`Removing ${source.name}…`);
      try {
        await window.shelfAPI.setup("remove", index);
        exitStage();
        video.pause(); video.removeAttribute("src"); video.load();
        selectedMovie = null; preparedMovieKey = null; showPlaybackSources(null);
        filters.sources.clear();
        await loadCatalogs();
        setSourceStatus(`${source.name} removed. Movie files were not deleted.`);
      } catch (error) {
        removeButton.disabled = false;
        setSourceStatus(`Could not remove ${source.name}. ${error.message}`, true);
      }
    });
    row.append(tile, text, pill, removeButton);
    sourcesList.append(row);
  }
}

// Input: Message and error flag. Output: Sources status line. Goal: Report results. Description: Errors use the danger colour.
// message. Input: Safe text. Output: Visible status. Goal: Inform. Description: No private settings.
// isError. Input: Boolean. Output: Styling. Goal: Distinguish failures. Description: Defaults to false.
function setSourceStatus(message, isError = false) {
  sourceActionStatus.textContent = message;
  sourceActionStatus.classList.toggle("error", isError);
}

// Input: Add-server buttons. Output: Pairing dialog. Goal: Add another PC at any time. Description: Native dialog keeps focus inside.
function showServerDialog() { document.querySelector("#server-error").textContent = ""; serverDialog.showModal(); }

// Input: Server form submit. Output: Saved source and fresh catalog. Goal: Connect to a host. Description: The host code is verified before the password token is sent.
// event. Input: Submit event. Output: Prevented navigation. Goal: Keep the viewer open. Description: Asynchronous.
async function saveServer(event) {
  event.preventDefault();
  const settings = { name: document.querySelector("#server-name").value, address: document.querySelector("#server-address").value,
    code: document.querySelector("#server-code").value, password: document.querySelector("#server-password").value };
  document.querySelector("#save-server").disabled = true;
  try {
    await window.shelfAPI.setup("add-remote", settings);
    serverForm.reset();
    serverDialog.close();
    await loadCatalogs();
    setSourceStatus("Server added.");
  } catch (error) { document.querySelector("#server-error").textContent = error.message; }
  finally { document.querySelector("#save-server").disabled = false; document.querySelector("#server-password").value = ""; }
}

// Input: Local folder buttons. Output: Saved folder and catalog. Goal: Use this PC without a host. Description: Native folder picker.
async function addLocal() {
  try {
    if (await window.shelfAPI.setup("add-local")) {
      await loadCatalogs();
      setSourceStatus("Local folder added.");
    }
  } catch (error) { setSourceStatus(error.message, true); }
}

// Input: Movie info Change button. Output: New database and refreshed pages. Goal: Choose movies.db. Description: Cancelling makes no change.
async function pickDatabase() {
  try {
    const info = await window.shelfAPI.setup("pick-database");
    if (!info) return;
    await loadCatalogs();
    setSourceStatus(`Using ${info.name}.`);
  } catch (error) { setSourceStatus(error.message, true); }
}

// ---------------------------------------------------------------------------
// Playback recovery (unchanged behaviour)
// ---------------------------------------------------------------------------

// Input: Player events. Output: Last valid position in seconds. Goal: Preserve progress through a disconnect. Description: A replacement load resets currentTime.
let savedPosition = 0;
// Input: Last playback state. Output: Play intent. Goal: Restore paused or playing state after retry. Description: Captured before unloading.
let resumePlaying = false;
// Input: Load and recovery events. Output: Failure state. Goal: Avoid overwriting a saved position. Description: Position events are ignored while failed.
let playbackFailed = false;
// Input: Retry request. Output: Restoration state. Goal: Guard against position events during a reload. Description: Cleared once metadata permits the seek.
let restoringPosition = false;
// Input: Health check lifecycle. Output: Probe controller or null. Goal: Avoid overlapping probes. Description: Cancelled on retry and failure.
let activeProbe = null;
// Input: Subtitle selection. Output: Current blob URL or null. Goal: Release the previous subtitle resource. Description: Loaded through a native track element.
let subtitleUrl = null;

// Input: Video position. Output: Saved position. Goal: Preserve valid progress for retry. Description: Captures playback and seeks.
function savePosition() {
  if (!playbackFailed && !restoringPosition && Number.isFinite(video.currentTime)) savedPosition = video.currentTime;
}

// Input: Safe failure message. Output: Unloaded source and visible retry. Goal: Recover without losing position. Description: Unloading cancels outstanding streams; the stage closes so the message is visible.
// failureMessage. Input: Text. Output: Status. Goal: Explain recovery. Description: Contains no URL or credential.
function failPlayback(failureMessage) {
  if (playbackFailed) return;
  savePosition();
  playbackFailed = true;
  restoringPosition = false;
  activeProbe?.abort();
  activeProbe = null;
  statusText.textContent = failureMessage;
  retryButton.hidden = false;
  video.removeAttribute("src");
  video.load();
  exitStage();
}

// Input: Media error event. Output: Failure state. Goal: Handle decode and source errors. Description: Codes 3 and 4 are unsupported or undecodable media.
function handleMediaError() {
  if (!video.getAttribute("src")) return;
  if (video.error?.code >= 3) failPlayback("The movie could not be opened. Check the source and media format, then retry.");
  else failPlayback("The source became unavailable. Retry when it returns.");
}

// Input: Playing event. Output: Play intent, status and play count. Goal: Indicate playback. Description: Retry restores the last intent.
function markPlaying() {
  resumePlaying = true;
  statusText.textContent = "Playing";
  countPlay();
}

// Input: Pause event. Output: Pause intent and status. Goal: Preserve intentional pauses. Description: Ignores pauses caused by errors, unloads or restoration.
function markPaused() {
  if (playbackFailed || restoringPosition || video.error) return;
  savePosition();
  resumePlaying = false;
  statusText.textContent = "Paused";
  document.body.classList.remove("controls-idle");
}

// Input: Metadata event. Output: Restored position, status and specs. Goal: Resume and show length and resolution. Description: Runs once Chromium knows the duration.
function handleMetadata() {
  if (restoringPosition) {
    video.currentTime = Math.min(savedPosition, video.duration);
    restoringPosition = false;
    if (resumePlaying) video.play().catch(markPaused);
  }
  statusText.textContent = "Ready";
  renderSpecs();
}

// Input: Retry button. Output: Fresh source load. Goal: Recheck TLS, authentication and availability. Description: Reloads the selected copy.
function retryPlayback() {
  if (!selectedMovie) return;
  playbackFailed = false;
  restoringPosition = true;
  retryButton.hidden = true;
  statusText.textContent = "Reconnecting…";
  video.src = moviePath(selectedMovie);
}

// Input: Periodic timer. Output: Source liveness check. Goal: Detect disconnects during buffered playback. Description: HEAD only, no media payload.
async function checkSource() {
  if (!selectedMovie || playbackFailed || activeProbe || !preparedMovieKey) return;
  const probe = new AbortController();
  activeProbe = probe;
  try {
    const response = await fetch(moviePath(selectedMovie), { method: "HEAD", cache: "no-store", signal: probe.signal });
    if (!response.ok && activeProbe === probe) failPlayback("The source is unavailable. Retry when it returns.");
  } catch {
    if (activeProbe === probe) failPlayback("The source is unavailable. Retry when it returns.");
  } finally {
    if (activeProbe === probe) activeProbe = null;
  }
}

// ---------------------------------------------------------------------------
// Subtitles
// ---------------------------------------------------------------------------

// Input: Selected copy and chosen files. Output: Subtitle dropdown options. Goal: Offer no subtitles, files beside the movie, chosen files and a file picker. Description: "No subtitles" is always the default for a newly prepared movie.
function renderSubtitleChoices() {
  const options = [["", "No subtitles"]];
  for (const [index, name] of (selectedMovie?.subtitles || []).entries()) options.push([`side:${index}`, name]);
  for (const [index, file] of chosenSubtitles.entries()) options.push([`file:${index}`, file.name]);
  options.push(["choose", "Choose file…"]);
  const current = subtitleChoice.value;
  fillSelect(subtitleChoice, options, current === "choose" ? "" : current);
  subtitleChoice.dataset.previous = subtitleChoice.value;
}

// Input: Subtitle text and file name. Output: WebVTT text or null. Goal: Support SRT and WebVTT. Description: SRT commas in timestamps become dots; invalid files return null.
// subtitleText. Input: Raw file text. Output: WebVTT. Goal: Normalize. Description: BOM and CRLF removed.
// fileName. Input: Name with extension. Output: Format choice. Goal: Detect SRT. Description: Case-insensitive.
function toWebVtt(subtitleText, fileName) {
  const text = subtitleText.replace(/^﻿/, "").replace(/\r\n?/g, "\n");
  const webVttText = /\.srt$/i.test(fileName)
    ? "WEBVTT\n\n" + text.replace(/^(\d{2,}:\d{2}:\d{2}),(\d{3})\s+-->\s+(\d{2,}:\d{2}:\d{2}),(\d{3}).*$/gm, "$1.$2 --> $3.$4")
    : text;
  return /^WEBVTT(?:\s|$)/.test(webVttText) && /\d\.\d{3}\s+-->\s+\d/.test(webVttText) ? webVttText : null;
}

// Input: None. Output: Removed track and released blob. Goal: Turn subtitles off. Description: Safe when nothing is attached.
function clearSubtitleTrack() {
  video.querySelector("track")?.remove();
  if (subtitleUrl) { URL.revokeObjectURL(subtitleUrl); subtitleUrl = null; }
}

// Input: WebVTT text and label. Output: Showing subtitle track. Goal: Render cues in Chromium. Description: Replaces any previous track.
// webVttText. Input: Valid WebVTT. Output: Blob track. Goal: Show subtitles. Description: Also selectable in the native controls.
// label. Input: File name. Output: Track label. Goal: Identify the track. Description: Plain text.
function attachWebVtt(webVttText, label) {
  clearSubtitleTrack();
  subtitleUrl = URL.createObjectURL(new Blob([webVttText], { type: "text/vtt" }));
  const track = document.createElement("track");
  track.kind = "subtitles";
  track.label = label;
  track.src = subtitleUrl;
  video.append(track);
  track.track.mode = "showing";
  subtitleStatus.textContent = "";
}

// Input: Subtitle dropdown change. Output: Track attached, removed, or the file picker opened. Goal: Switch subtitles. Description: Files beside the movie are fetched through the private protocol.
async function changeSubtitles() {
  const value = subtitleChoice.value;
  const movie = selectedMovie;
  if (value === "choose") { subtitleChoice.value = subtitleChoice.dataset.previous || ""; subtitleInput.value = ""; subtitleInput.click(); return; }
  subtitleChoice.dataset.previous = value;
  if (!value) { clearSubtitleTrack(); subtitleStatus.textContent = ""; return; }
  try {
    if (value.startsWith("file:")) { const file = chosenSubtitles[Number(value.slice(5))]; attachWebVtt(file.webVtt, file.name); return; }
    const index = Number(value.slice(5));
    const name = movie.subtitles[index];
    const response = await fetch(subtitlePath(movie, index), { cache: "no-store" });
    if (!response.ok) throw new Error();
    const webVtt = toWebVtt(await response.text(), name);
    if (movie !== selectedMovie) return;
    if (!webVtt) { subtitleStatus.textContent = `${name} has no valid cue times.`; return; }
    attachWebVtt(webVtt, name);
  } catch { subtitleStatus.textContent = "Could not load those subtitles."; }
}

// Input: File picker selection. Output: New subtitle option, selected and showing. Goal: Load an external SRT or WebVTT. Description: Files over 1 MiB are rejected.
async function attachSubtitles() {
  const selectedFile = subtitleInput.files[0];
  if (!selectedFile) return;
  if (selectedFile.size > 1024 * 1024) { subtitleStatus.textContent = "Choose a subtitle file smaller than 1 MiB."; return; }
  try {
    const webVtt = toWebVtt(await selectedFile.text(), selectedFile.name);
    if (subtitleInput.files[0] !== selectedFile) return;
    if (!webVtt) { subtitleStatus.textContent = "Choose a WebVTT or UTF-8 SRT file with valid cue times."; return; }
    chosenSubtitles.push({ name: selectedFile.name, webVtt });
    renderSubtitleChoices();
    subtitleChoice.value = `file:${chosenSubtitles.length - 1}`;
    subtitleChoice.dataset.previous = subtitleChoice.value;
    attachWebVtt(webVtt, selectedFile.name);
  } catch { subtitleStatus.textContent = "Could not read the selected subtitle file."; }
}

// ---------------------------------------------------------------------------
// Wiring
// ---------------------------------------------------------------------------

video.addEventListener("timeupdate", savePosition);
video.addEventListener("seeking", savePosition);
video.addEventListener("play", enterStage);
video.addEventListener("playing", markPlaying);
video.addEventListener("pause", markPaused);
video.addEventListener("error", handleMediaError);
video.addEventListener("loadedmetadata", handleMetadata);
retryButton.addEventListener("click", retryPlayback);
subtitleInput.addEventListener("change", attachSubtitles);
subtitleChoice.addEventListener("change", changeSubtitles);
searchInput.addEventListener("input", renderLibrary);
document.querySelector("#sort").addEventListener("change", renderLibrary);
document.querySelector("#filter-watched").addEventListener("change", (event) => { filters.watched = event.target.value; renderFilterControls(); renderLibrary(); });
document.querySelector("#filter-year").addEventListener("change", (event) => { filters.decade = event.target.value; renderFilterControls(); renderLibrary(); });
document.querySelector("#filter-studio").addEventListener("change", (event) => { filters.studio = event.target.value; renderFilterControls(); renderLibrary(); });
document.querySelector("#clear-filters").addEventListener("click", clearFilters);
document.querySelector("#clear-all").addEventListener("click", clearFilters);
refreshButton.addEventListener("click", loadCatalogs);
// pageLink. Input: Navigation buttons. Output: Page change. Goal: Route clicks. Description: The first-run gate is enforced by showPage.
for (const pageLink of pageLinks) pageLink.addEventListener("click", () => { showPage(pageLink.dataset.pageLink); if (pageLink.dataset.pageLink === "player") renderPreview(); });
document.querySelector("#back-to-library").addEventListener("click", () => showPage(returnPage));
document.querySelector("#watch-movie").addEventListener("click", startPlayback);
document.querySelector("#stop-playback").addEventListener("click", exitStage);
document.querySelector(".stage").addEventListener("mousemove", nudgeControls);
document.querySelector("#carousel-prev").addEventListener("click", () => moveCarousel(-1));
document.querySelector("#carousel-next").addEventListener("click", () => moveCarousel(1));
document.querySelector("#focus-play").addEventListener("click", () => { const group = featured[carouselIndex]; if (group) { openMovie(group); startPlayback(); } });
document.querySelector("#focus-details").addEventListener("click", () => { const group = featured[carouselIndex]; if (group) openMovie(group); });
document.querySelector("#add-server").addEventListener("click", showServerDialog);
document.querySelector("#add-local").addEventListener("click", addLocal);
for (const button of document.querySelectorAll(".js-add-server")) button.addEventListener("click", showServerDialog);
for (const button of document.querySelectorAll(".js-add-local")) button.addEventListener("click", addLocal);
document.querySelector("#pick-database").addEventListener("click", pickDatabase);
document.querySelector("#cancel-server").addEventListener("click", () => serverDialog.close());
document.querySelector("#close-server").addEventListener("click", () => serverDialog.close());
playbackSource.addEventListener("change", () => { prepareMovie(movies[Number(playbackSource.value)]); renderPreview(); renderLibrary(); });
serverForm.addEventListener("submit", saveServer);
window.addEventListener("resize", positionCarousel);
// event. Input: Key presses. Output: Carousel moves or leaving the stage. Goal: Keyboard control. Description: Ignored while typing in a field.
document.addEventListener("keydown", (event) => {
  if (event.target.closest("input, select, textarea, dialog")) return;
  if (document.body.classList.contains("is-playing")) {
    if (event.key === "Escape" && !document.fullscreenElement) exitStage();
    else nudgeControls();
    return;
  }
  if (currentPage === "discover" && event.key === "ArrowLeft") moveCarousel(-1);
  if (currentPage === "discover" && event.key === "ArrowRight") moveCarousel(1);
});
loadCatalogs();
setInterval(checkSource, 2000);
