# Changelog

## 1.0.0

First public-release cut (1.0.0). Adds the license, static docs site, macOS builds, Linux ARM64
builds and the one9s-style asset names on top of 0.13.0.

- **Apache License 2.0**: added `LICENSE` and `NOTICE`; license included inside every desktop
  release zip and as `META-INF/LICENSE` in the MCP jar; README/docs license sections.
- **Static landing + docs site (`docs/`)**: dark one9s-style landing (`index.html`) and docs
  (`docs.html`) with hero, badges, CSS task-board mockup, feature cards, philosophy, download
  table, quick start, FAQ, docs sidebar, copy-to-clipboard buttons and mobile menu. Header has
  a **Portfolio** link (https://www.scszero.com). Canonical/og URLs point to
  `https://pageport.scszero.com`. No terminal block on the landing (the app is GUI-first);
  instead it shows two task-board blocks (Work and Personal) with everyday example tasks.
- **SEO / sharing for the site**: `CNAME` (pageport.scszero.com), `robots.txt`, `sitemap.xml`,
  `pageport.svg` favicon, `apple-touch-icon.png`, `pageport_banner.png` (1200×630 Open Graph /
  Twitter image), full Open Graph + Twitter Card tags, `SoftwareApplication` JSON-LD and
  GoatCounter analytics (`https://pageport.goatcounter.com`). Pure static files with relative
  links, works from `file://`, and served by GitHub Pages from `docs/`.
- **Old phone as a desk board**: README, docs and landing note that a spare Android phone can
  be left on the task board in read-only mode as an always-on display (refreshes on resume and
  every minute while visible).
- **Multiplatform release builds + one9s-style asset names**:
  - `pageport-<ver>-windows-amd64.zip` (+ LICENSE), `.msi`
  - `pageport-<ver>-linux-amd64.zip` (+ LICENSE), `.deb`, `.rpm`
  - `pageport-<ver>-linux-arm64.zip` (+ LICENSE, built on an arm64 GitHub runner)
  - `pageport-<ver>-darwin-amd64.zip` and `pageport-<ver>-darwin-arm64.zip` (unsigned `.app` +
    LICENSE, built on macOS Intel/ARM runners; `tools/make-icns.sh` generates the `.icns`)
  - `pageport-<ver>.apk` (release build signed in CI with a dedicated Pageport release keystore
    from GitHub Actions secrets; local builds without secrets fall back to the debug keystore),
    `pageport-mcp-<ver>.jar`
  - Reworked `.github/workflows/desktop-release.yml`: tests job + Linux amd64/arm64, macOS
    amd64/arm64, Windows amd64, Android APK and MCP jobs; each uploads workflow artifacts and
    attaches files to the release. macOS Gatekeeper (`xattr -dr com.apple.quarantine`)
    documented.
- Version 1.0.0 (Android versionCode 33, desktop/macOS appVersion 1.0.0, MCP 1.0.0); macOS
  jpackage requires a non-zero major version, so the first public cut is 1.0.0.

## 0.13.0

- **MCP server (`mcp/`, issue #1 implemented)**: standalone `pageport-mcp` jar speaking MCP over
  stdio (newline-delimited JSON-RPC 2.0) so AI agents/editors (Zed, Claude, VS Code…) can read
  and write Pageport notes directly in Drive.
  - Tools: `list_notes` (filters folder/status/tag), `search_notes` (text + filters + limit),
    `read_note(id)`, `create_note(title, body?, folder?, tags?, status?)`,
    `update_note(id, title?, body?, folder?, tags?, status?)` and `list_folders`.
  - Reuses the connected Pageport desktop profile (active profile or `PAGEPORT_PROFILE` /
    `--profile`; data dir override with `PAGEPORT_DATA_DIR` / `--data-dir`; env
    `PAGEPORT_CLIENT_ID`/`PAGEPORT_CLIENT_SECRET`/`PAGEPORT_REFRESH_TOKEN` override credentials)
    and obtains Google access tokens with the shared `LoopbackOAuth.refresh` flow. Each tool call
    creates a fresh `GoogleDriveRemoteStore` so the Drive folder tree is never stale.
  - Writes normal Pageport Markdown notes with front matter (including `status:` for tasks) and
    `appProperties.noteId`; existing desktop/Android apps adopt them on the next sync.
  - `mcp:fatJar` builds `mcp/build/dist/pageport-mcp-<version>.jar` (~5 MB self-contained, Java
    17+); the GitHub Actions release workflow now builds/tests it and attaches it to releases.
  - Tests: `McpServerTest` (fake remote store) covers front matter creation, read/update/list/
    search/folders, validation errors and the JSON-RPC protocol (initialize, notifications,
    tools/list, tools/call, unknown method). 4 tests.
- **Desktop task board drag & drop**: drag a task card from one column and drop it onto another
  status column to change its status (same semantics as Android: target column highlights,
  floating title chip follows the pointer, dropping on the current column is a no-op,
  `setTaskStatus` updates the note, refreshes the board and schedules a Drive sync). Added a
  small hint in the board header.
- **Windows process name**: jpackage `description` changed from the long tagline to `Pageport`
  so Task Manager lists the process as **Pageport** instead of "Plain-text notes in your own
  Google Drive".
- Android 0.13.0 matches 0.12.1/0.12.2 (task status sync fix, language picker, task board).
- Tests: 99 total (66 shared + 29 desktop + 4 MCP).

## 0.12.1

- **Fix: task status not arriving on devices that had synced the note with an older app**. If a
  phone/PC (pre-0.12) downloaded a task created elsewhere, it ignored `status:` but recorded the
  remote `modifiedTime`; after updating it believed the note was up to date and never pulled
  the status. One-time repair now clears the remote timestamp of clean notes during the DB
  upgrade (Android schema v10; desktop `.status-sync-v1` marker when the `status` column is
  added) so the next sync re-downloads clean notes once and recovers task statuses. New notes,
  including remote-only task notes, already download with their status (new SyncEngine test).
- **Android language picker**: ⋮ → **Language** / **Idioma** with **System default** (initial
  default), **English** and **Español**. Implemented with a locale-aware Context wrapper for
  Application/Activity plus in-place application resource update; changing language recreates
  the Activity immediately, and `Locale.setDefault` also switches date formatting. Stored
  globally in `pageport_profiles` (`language`). Task statuses stay canonical English keys in
  Markdown regardless of UI language; UI labels are translated (Por hacer / En progreso / En
  pausa / Hecho in Spanish). Desktop remains English-only for now.
- Tests: 95 total (66 shared + 29 desktop).

## 0.12.0

- **Tasks / task board (Android + desktop)**:
  - Shared `TaskStatus` (`todo`, `in-progress`, `on-hold`, `done`, plus aliases normalized) stored
    in the Markdown front matter as `status: ...` (omitted for regular notes). `NoteFormat`
    encode/decode (strict + lenient), `LocalNote.status`, `contentHash` includes status only when
    non-empty (old hashes stay valid for regular notes) and `SyncEngine` pushes/pulls/conflicts
    status like title/body/tags. Status round-trips through the docs-folder bridge too.
  - Android: **Tasks** button in the notes top bar opens a task board with horizontally
    scrollable columns Todo / In progress / On hold / Done. Cards show title, body snippet,
    folder/tags; card menu changes status or removes the note from the board (status ""); FAB
    creates a new task (title + status). **Long-press drag** moves a card to the column under
    the pointer (highlighted while hovering). A **lock** button toggles a persisted Read-only
    mode (no drag, no menus, no card click, no new-task FAB) with a banner. The board syncs on
    resume, on manual refresh and every minute while visible (no kiosk mode needed). Editor
    gained a **Task** status dropdown; notes DB schema v9 (`status` column).
  - Desktop: **Tasks** button in the top bar replaces the editor area with the four-column
    board (cards clickable to open, ⋯ menu for status/remove, **+ New task** dialog); editor
    gained a Task status dropdown; `DesktopStore` adds `status` column (auto-migration),
    `saveDraft(status=...)` and `setStatus()`.
  - Tests: 94 total (65 shared + 29 desktop), including status format/normalization, status
    sync (push, pull, remove), desktop store status persistence.

## 0.11.2

- **Android profile switching fix**: `Activity.recreate()` keeps the `ViewModelStore`, so after
  switching profile the retained `NotesViewModel` (and Editor/Setup view models) stayed bound
  to the previous profile's `AppContainer`/database: the title showed the new profile (from the
  global `ProfileStore`) while the list, search and sync were still the old profile's, and
  trying to switch back was ignored because the stale view model compared against its old
  container id. Now `MainActivity.onCreate` clears the `ViewModelStore` whenever the active
  profile differs from the one the UI was built for (`PageportApp.activeUiProfileId`), view
  models are keyed by profile id as a second safeguard, and `NotesViewModel.switchProfile`
  compares against `ProfileStore.activeId`. Each profile now really loads, edits and syncs its
  own database.

## 0.11.1

- **Cleaner desktop top bar**: Google Drive sync status, **Sync now** and **Google Cloud OAuth
  setup** moved from the top bar to the bottom status bar (which already shows the sync
  status). The top bar now only has workspace actions: sidebar toggle, Preview/Edit, Outline,
  Theme, Docs folder and Logs. When disconnected the bottom link reads **Connect Google
  Drive**; **Sync now** is only shown while connected and not syncing.
- Docs: documented how to bring back a folder deleted in Pageport from a git-backed docs
  folder (`git restore -- gpu` + Docs folder → Sync now re-imports the files under
  `m_notas/gpu/...`, creating the folder automatically).

## 0.11.0

- **Version in the bottom-left corner + update checks (desktop + Android)**:
  - Desktop status bar starts with `Pageport <version>` (generated from `appVersion` in
    `desktopApp/build.gradle.kts`); clicking it checks for updates manually. Android already
    showed the version in the ⋮ menu and now has **Check for updates** there too.
  - On startup (once per app process) the app asks the GitHub releases API for the latest
    release and, if it is newer than the installed version, shows an update dialog with
    **Open release page**, **Don't show again for <version>** and **Later**.
  - Skipping stores the version (global `update.skipped` on desktop, `skipped_update_version`
    in ProfileStore on Android). It stays hidden for that release; when a newer release is
    published (e.g. installed 0.10.1, skipped 0.11.0, 0.12.0 comes out) the prompt shows again.
  - Shared `UpdateChecker` (version comparison, release JSON parsing, path to release page).
  - Update checks call the public GitHub releases API of the repository (no token needed).
- **Undo delete (desktop)**: deleting a note, folder or the whole multi-selection stores a
  snapshot and shows `Deleted …` + **Undo** in the status bar. Undo restores notes/folders; if
  the sync already trashed the Drive files and removed the tombstones, folders are re-created
  and notes are uploaded again (new Drive files). Docs folder files are regenerated for
  restored notes. (Files deleted by hand from the docs folder were already re-exported as long
  as the note existed; deleting in Pageport removes the note itself, which is what Undo is
  for.)
- **Linux docs-folder diagnostics + symlink handling**: new desktop `DesktopLog` writes to
  `<data dir>/pageport.log` (Linux `~/.config/Pageport/pageport.log`, Windows
  `%APPDATA%\Pageport\pageport.log`), rotated to `.log.1` at 512 KB, and the top bar has a
  **Logs** dialog (log file path + last 400 lines, selectable). Bridge sync logs the resolved
  folder, target folder, scanned/unreadable counts and changes; the status bar now says
  `Docs folder: no .md files found`, `N unreadable .md file(s)` or
  `Docs folder active · N .md file(s)` instead of a blind "active". Symlinked subfolders
  inside the docs folder are followed (`FileVisitOption.FOLLOW_LINKS`, falling back if loops).
- Tests: 89 total (61 shared + 28 desktop), including 4 new `UpdateChecker` tests.

## 0.10.1

- **Multi-select + bulk delete (desktop)**: new **Select** button in the sidebar switches the
  tree into selection mode (checkboxes on notes and folders, folder arrows still expand and
  collapse). A bar shows `N selected` with **Clear** and **Delete…**; the confirmation dialog
  states how many notes/folders are selected and warns that selected folders are deleted with
  everything inside. Nested selections inside an already selected folder are not deleted
  twice; tabs/selection are cleaned up and the deletions go to the Drive trash on the next
  sync. Dragging, row menus and + buttons are disabled while in selection mode.
- **Docs folder paths on Linux**: the folder field now resolves `~`, `$HOME`/`${HOME}`,
  wrapping quotes, `file://` URIs and relative paths (against the user's home folder instead
  of the process working directory), stores the resulting absolute path, and the bridge
  resolves a symlinked docs folder with `toRealPath()` before walking it (common on Linux).
  Bridge errors are logged with the path and target folder.
- Tests: 85 total (57 shared + 28 desktop), with a new test for path resolution.

## 0.10.0

- **Drag & drop folders (desktop)**: drag a folder from the sidebar tree and drop it on another
  folder row (or the root `Pageport` row) to move it there, keeping its name. Invalid targets
  (itself, its own descendants, its current parent) are not highlighted; notes and subfolders
  inside travel with it. The folder is re-pathed locally immediately and the move is queued for
  the next sync.
- **Real folder moves in Drive**: `LocalFolder` / folders table gained `moved_from` (desktop
  migration automatic; Android schema v8). `SyncEngine` runs pending folder moves before folder
  reconciliation using the new `RemoteNoteStore.moveFolder(old, new)`; `GoogleDriveRemoteStore`
  moves/renames the actual Drive folder (`files.update` with `addParents`/`removeParents`/`name`)
  so its Drive id and children are preserved, with a fallback to creating the new folder when it
  never existed in Drive. Moved notes are pushed as metadata updates (same Drive files).
- **Local docs folder → Folder in Pageport**: new "Folder in Pageport" setting
  (`local.folderTarget`). Pointing the docs folder at `/home/me/ldap_docu` with target
  `ldap_docu` imports `ldap.md` and `ldap_scripts/adduser.md` as notes in `ldap_docu` and
  `ldap_docu/ldap_scripts`, creating the parent and intermediate folders automatically
  (locally and in Drive); exports go to the matching relative paths. New configurations
  pre-fill the target with the local folder's base name (empty when the folder is called
  `Pageport`); existing configurations keep their root mapping until edited. Notes outside the
  target folder are ignored by that bridge and a note moved out of it has its mirrored file
  removed. External edits/files win; renames/moves of files and folders inside the docs folder
  are followed; changing the target re-maps existing files by their front matter note id
  without duplicates.
- Tests: 84 total (57 shared + 27 desktop), including 2 new `SyncEngine` folder-move tests,
  4 desktop folder-move store tests and 5 new bridge target-folder tests.
- Android: database schema v8 (`folders.moved_from`), ready for folder moves on mobile in the
  future; desktop-only folder drag for now.

## 0.9.0

- **Profiles / workspaces with separate Google accounts (Android + desktop)**: e.g. *Personal*
  and *Work* with different Google Drives, fully isolated.
  - Each profile has its own OAuth client credentials, refresh token and Google account,
    SQLite database, settings, `lastSyncAt`, (Android) WorkManager periodic sync and
    (desktop) Local docs folder + `local_bridge.properties` + window title suffix.
  - Theme is global (shared by all profiles) and stored in the device-level settings.
  - **Zero-migration default profile**: existing installs become *Personal* (id `default`)
    reusing the existing `pageport.db` / `pageport_settings` (Android) and
    `%APPDATA%\Pageport` / `~/.config/Pageport` files (desktop) in place. Existing theme is
    migrated to the global settings file.
  - **Create profile**: name + "use the same OAuth client" checkbox (checked by default) that
    copies only the client ID/secret to the new profile (never the refresh token), so the new
    profile just signs in with the other account. The shared loopback OAuth now always sends
    `prompt=consent select_account` so Google shows the account chooser and never silently
    reuses the previous account.
  - **Delete profile**: removes local data only (database, settings/tokens, scheduled sync,
    desktop profile folder); files in that Google Drive stay untouched. The default profile
    cannot be deleted. Deleting the active profile switches back to *Personal*.
  - **Desktop**: `ProfileRegistry` (`profiles.properties`) + `GlobalSettings` +
    `DesktopEnvironment`; `DesktopContainer(profileDir)` is created per active profile and
    recreated on switch; profile chip + Manage profiles dialog in the sidebar.
  - **Android**: `ProfileStore` (`pageport_profiles` prefs) + per-profile `AppContainer`
    cache in `PageportApp`; `Settings`/`NotesDatabase` take the profile's prefs/DB name;
    `SyncWorker` receives `profileId` input data and gets one unique periodic/immediate work
    per profile (legacy unnamed work cancelled on startup); switching/deleting the active
    profile recreates the Activity; ⋮ → **Profiles** dialog creates/switches/renames/deletes.
  - 73 tests total (55 shared + 18 desktop, including 8 new profile/migration/isolation tests).
  - English + Spanish strings for the profile UI.

## 0.8.1

- **Drag & drop to move notes (desktop)**: drag a note from the sidebar tree and drop it on
  any visible folder row (or the root `Pageport` row) to move it. The target folder highlights
  with a border while hovering and a small floating chip follows the pointer with the note
  title. Dropping on the note's current folder is a no-op; dropping on a folder expands it.
  Uses the existing `moveNote` logic (folder updated, note marked dirty, reparented in Drive
  by `SyncEngine`).
- 65 tests still passing (drag & drop is UI interaction; state logic is covered by the
  existing store/sync tests).

## 0.8.0

- **Local docs folder bridge (desktop)**: two-way bridge between Pageport's note database and
  a normal folder on disk ("Docs folder" button in the top bar → paste a path → Use folder).
  - Notes are exported as Markdown (same front matter + file naming as Drive). Notes created or
    edited in Pageport, or pulled from Drive (e.g. edited on the phone), are written to the folder.
  - External `.md` files and edits (Zed, VS Code, AI agents, scripts) are imported: new files
    become new notes (title from the first `# Heading` or the file name, Pageport front matter
    with the note id written back), edited files update their note and mark it dirty so the
    next sync uploads it to Drive. Renames/moves made outside are followed.
  - Deleting a note in Pageport deletes its file; deleting a file from the folder re-exports it.
    Tracked in `local_bridge.properties` (id ↔ path ↔ hash). Polled every 2.5 s while running;
    the status bar shows the last bridge activity.
- **Desktop icon fix**: the detailed artwork had a malformed page path (AddLine calls with the
  wrong argument count) and the small sizes were unreadable. The script now draws a corrected
  detailed icon for ≥48 px and a dedicated simplified/bolder icon for 16/24/32 px.
- 65 tests total (53 shared + 5 desktop DB + 7 bridge).
- GitHub issue #1 tracks the future MCP server (Option B).

## 0.7.0

- **Markdown preview + outline + links + tags** (docs-hub essentials):
  - Shared `Markdown` parser in `shared` (headings, paragraphs, bold/italic/strikethrough,
    inline code, fenced code blocks, bullet/ordered/task lists, quotes, GFM tables, dividers,
    `[text](url|note.md)`, `[[Wiki note]]`, images) with tests.
  - Android: eye button in the editor switches between editing and a native preview.
  - Desktop: Preview/Edit toggle (`Ctrl+Shift+V`), outline panel with click-to-jump headings,
    backlinks panel, clickable links in the preview (wiki links create the note if missing),
    search results with snippets, `tag:` filters and a tags field.
  - Tags in the front matter (`tags: [...]`): `NoteFormat` writes/reads them, `contentHash`
    includes them (tags-only edits are synced), Android and desktop databases migrated
    (Android schema v7, desktop ALTER) and Android preserves tags when editing.
- **Desktop icon**: own Pageport icon (paper + stamp/plane) generated as PNG + multi-size ICO
  by `tools/generate-icon.ps1`, used by the window, the portable exe and MSI/deb/rpm packages.
- Desktop folder deletion fix (`deleteFolderWithContents`), 58 tests total (53 shared + 5 desktop).

## 0.6.0

- **Themes on Android and desktop**: `ThemeCatalog` in the shared module defines four
  palettes: **GitHub Light High Contrast**, **Paper Light**, **Pageport Dark** and
  **GitHub Dark High Contrast**, plus a *System* option that follows the OS light/dark mode
  (GitHub High Contrast pair). Pickers with colour previews in ⋮ → Theme (Android) and the
  Theme button (desktop); WCAG contrast covered by `ThemeTest`. Android also adapts the
  status/navigation bar icons to the chosen theme.
- **Zed-like desktop shell**: left sidebar with a collapsible folder/note tree (resizable
  by dragging the divider, Ctrl+B toggles it), inline search/Ctrl+P quick filter, per-row
  menus (new note/folder, move, delete), tabs with close buttons, borderless editor with
  title + body, slim top bar and status bar (sync status, word count, current folder).
  Shortcuts: Ctrl+N new note, Ctrl+Shift+N new folder, Ctrl+P search, Ctrl+B sidebar,
  Ctrl+W close tab, Ctrl+S sync now.
- Desktop folder deletion with confirmation (tombstones + Drive trash on sync, same rules
  as Android); desktop database migrated automatically.
- 40 shared tests + 4 desktop database tests.

## 0.5.2

- Fixed desktop sync error `Bad value for type int : … is out of range`: the SQLite reader
  called `getInt` on `remote_modified_at` (epoch milliseconds need 64 bits). Now read as
  `Long`; covered by new desktop DB tests (`DesktopStoreTest`).
- Installer metadata: vendor set to SergioZ3R0.

## 0.5.1

- Fixed desktop "Failed to launch JVM": the bundled runtime was missing the `java.sql` JDK
  module required by sqlite-jdbc (dynamically loaded, so jdeps did not detect it). It is now
  declared explicitly in `nativeDistributions.modules(...)` for the app image, MSI, deb and rpm.
- Desktop package version aligned with the release version.
- **Android: delete folders.** Each folder row now has a trash button; after a confirmation
  the folder and everything inside it (notes and subfolders) are deleted locally and moved to
  the Google Drive trash on the next sync. Deleting a folder in Drive also removes it from the
  app. Database schema v6 (`folders.deleted`, automatic migration); 3 new sync-engine tests.

## 0.5.0

- **Desktop client for Windows and Linux** (`desktopApp`, Compose Multiplatform / JVM):
  setup screen (paste your own Desktop-app OAuth client), browser sign-in with the shared
  loopback + PKCE flow, notes list with folders, breadcrumbs, new note/folder, move/delete,
  editor with autosave, sync status, manual sync and periodic sync every 5 minutes. Data in
  `%APPDATA%\Pageport` / `~/.config/Pageport` (SQLite + settings.properties).
- **Shared module** (`shared`, pure Kotlin JVM): Markdown format, sync engine, Drive REST
  client (now kotlinx.serialization instead of org.json), loopback OAuth with typed errors,
  logging facade. Used by both Android and desktop; 32 unit tests live here.
- GitHub Actions workflow to build `.deb`, `.rpm` and `.msi` desktop packages on release.
- Android 0.5.0 ships the same behaviour as 0.4.4, now built on the shared module.

## 0.4.4

- Fixed `Unable to resolve host "oauth2.googleapis.com"` during the token exchange:
  - The token request now falls back to the other official Google token endpoints
    (`www.googleapis.com/oauth2/v4/token`, `accounts.google.com/o/oauth2/token`) when the
    first host cannot be resolved/reached (e.g. a DNS resolver blocking that host).
  - If the exchange still fails with a transport error while the browser is in the
    foreground (some devices restrict background network for the app), the authorization
    code is kept and the exchange is retried automatically as soon as the app returns to the
    foreground (setup screen and notes list both handle it).
- Loopback browser page now distinguishes: sign-in completed, "return to the app to finish",
  or failed.

## 0.4.3

- Loopback listener timeout raised from 3 to 10 minutes, so a slow consent flow (reading the
  unverified-app warning, choosing the account, etc.) no longer closes the local server before
  the browser redirects (`ERR_CONNECTION_REFUSED` on `127.0.0.1`).
- Clearer waiting text: keep the setup screen open and do not tap Cancel while signing in.

## 0.4.2

- Token endpoint calls (code exchange and refresh) are retried up to 3 times on transport
  errors such as a transient DNS failure ("Unable to resolve host oauth2.googleapis.com"),
  with a clear localised error if it still fails.
- The loopback browser page only says "Sign-in completed" after the authorization code was
  successfully exchanged for tokens; otherwise it shows a failure message.

## 0.4.1

- OAuth client ID is validated before opening the browser (`<project number>-<id>.apps.googleusercontent.com`);
  whitespace and invisible characters from copy/paste are stripped. The diagnostics log now
  records the exact `client_id` and its length used for the loopback request.
- Clearer waiting message: if the browser shows an error page, go back and tap Cancel.

## 0.4.0

- **Bring-your-own OAuth client (self-hosted)**: sign-in now uses the Authorization Code +
  PKCE flow with a loopback redirect (`127.0.0.1`) and a **Desktop app** OAuth client that
  the user creates in their own Google Cloud project. New **Google Cloud OAuth setup** screen
  (menu ⋮) with step-by-step instructions and Client ID / Client secret fields; the system
  browser opens via Chrome Custom Tabs and the refresh token is stored on device.
- Background sync refreshes tokens with the stored refresh token (no Play Services needed);
  the legacy Google Play sign-in is kept only as a fallback for installs that already used it.
- Single universal APK: releases ship no OAuth credentials and updates keep the setup
  (credentials, tokens and database live in app data).
- When no OAuth client is configured, "Connect Google Drive" opens the setup screen.

## 0.3.2

- New folder dialog simplified: removed the "Inside: …" helper line (the "+" menu already
  creates folders in the current location).
- README: documented how OAuth works when distributing the app to other people (developer's
  Cloud project with production consent screen vs. self-hosted projects).

## 0.3.1

- **New "+" menu**: the floating button now opens a small chooser with two options and icons:
  **New note** (file icon) and **New folder** (folder icon). New folders are created inside
  the folder you are currently viewing (subfolders of subfolders work too, and `/` creates
  nested paths in one go).
- **Real folders in sync**: empty folders are now persisted locally (SQLite `folders` table,
  schema v5) and created as real folders in Drive on the next sync; folders discovered in
  Drive are added to the app. Folders are no longer only derived from notes.
- **Themed/monochrome icon fixed**: the monochrome layer for themed launchers (Nothing OS,
  Material You) is now an outlined page with lines and a paper plane instead of a solid blob,
  so it reads well as a white glyph on a dark launcher.
- 32 unit tests passing (4 new for folders).

## 0.3.0

- **Folders**: organize notes in nested folders that map to real folders inside `Pageport/`
  in Google Drive. Breadcrumb navigation, folder rows, "Move to folder" note action, create
  new folders (nested with `/`) from the move dialog. Moving a note in Drive is pulled,
  moving it in the app is pushed. Database schema v4 (`folder` column, automatic migration).
- **Localized UI**: English (default) and Spanish (`values-es`), all user-facing messages
  moved to string resources.
- English project documentation (README, CHANGELOG, release notes).

## 0.2.4

- Automatic sync when the notes list returns to the foreground (`onResume`), so returning
  from the Drive web editor pulls changes without tapping refresh.

## 0.2.3

- The engine downloads the raw remote Markdown before any push and compares its SHA-256
  (`remoteTextHash`) with the last synced one; a different remote is never overwritten and
  is resolved as a conflict instead. Database schema v3 (`remote_text_hash`).
- In-app diagnostics log (menu ⋮ → View diagnostics → Copy) covering sync, auth and saves.

## 0.2.2

- False conflicts eliminated: `syncedHash` (SHA-256 of title + folder + body at the last
  sync) classifies a dirty flag without real content changes as clean. Database schema v2.
- Editor only saves if the user actually edited the note; closing a note no longer flushes
  stale text over data pulled by a background sync.
- Version shown in the overflow menu.

## 0.2.1

- Opening and closing a note without changes no longer marks it as modified.
- Tolerant Markdown parser recovers front matter collapsed into a single line by the Drive
  Markdown editor (2 new tests).

## 0.2.0

- Fixed connection state: the app stays connected even when Google does not return the
  account email with the token (the email is fetched from the Drive `about` endpoint).
- Custom adaptive launcher icon.
- Release build signed with the debug key so it updates over the debug build.

## 0.1.0

- Initial MVP: local notes (SQLite), Google sign-in with `drive.file`, bidirectional sync
  with conflict copies and tombstones, WorkManager background sync.
