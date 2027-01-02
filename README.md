# Pageport

Plain-text notes in your own Google Drive. Native apps for Android, Windows, Linux and macOS, plus an MCP server for AI agents.

[Website](https://pageport.scszero.com) · [Docs](https://pageport.scszero.com/docs.html) · [Releases](https://github.com/SergioZ3R0/pageport/releases) · [Changelog](CHANGELOG.md) · [License](LICENSE)

![Pageport](docs/pageport_banner.png)

## Demo

https://github.com/user-attachments/assets/74babb30-3725-479c-9231-c108d94ae8e8

## Features

- **Plain Markdown in Drive**: every note is a `.md` file with YAML front matter inside a `Pageport/` folder of your own Google Drive.
- **Everywhere**: Android app, desktop app (Windows, Linux, macOS) and a standalone MCP server jar.
- **Task board**: Todo / In progress / On hold / Done columns with drag and drop and a read-only lock. Leave an old Android phone on your desk as an always-on board; it refreshes every minute.
- **Profiles**: keep Personal and Work Google accounts fully apart (separate Drive, database, tokens and local mirror).
- **Offline-first sync**: SQLite cache, verified uploads, conflict copies, Drive trash deletes and undo.
- **Local mirror & Import folder** (desktop): link a local Markdown folder as a two-way mirror for Zed, VS Code, scripts or AI agents, or import an existing folder once without modifying the source files.
- **Search, links and preview**: folders, tags, `[[wiki links]]` (e.g. `[[Deploy Guide]]`), relative Markdown links, backlinks, outline and native Markdown preview.
- **Docs, wiki and runbooks**: use Pageport as your own documentation hub instead of hosting a separate wiki. Read and edit project docs from Android or desktop, link pages with `[[wiki links]]` and backlinks, and let AI agents read, rewrite or create new documentation through the MCP server or local mirror.
- **Bring your own OAuth**: Pageport ships no credentials; use your own Google Cloud project with the `drive.file` scope.
- **Themes and languages**: four themes plus System; Android UI in English and Spanish.
- **Apache License 2.0**.

## Downloads

Development builds are published on the [pageport-devel Releases page](https://github.com/SergioZ3R0/pageport-devel/releases) with `pageport-devel-<ver>` asset names. Stable public releases live at [SergioZ3R0/pageport](https://github.com/SergioZ3R0/pageport/releases/latest). Every desktop zip includes `LICENSE`.

| Platform | Asset |
| --- | --- |
| Windows x64 | `pageport-devel-<ver>-windows-amd64.zip`, `pageport-devel-<ver>-windows-amd64.msi` |
| Linux x64 | `pageport-devel-<ver>-linux-amd64.zip`, `pageport-devel_<ver>_amd64.deb`, `pageport-devel-<ver>-1.x86_64.rpm` |
| Linux ARM64 | `pageport-devel-<ver>-linux-arm64.zip` |
| macOS Intel | `pageport-devel-<ver>-darwin-amd64.zip` |
| macOS Apple Silicon | `pageport-devel-<ver>-darwin-arm64.zip` |
| Android | `pageport-devel-<ver>.apk` |
| MCP server | `pageport-devel-mcp-<ver>.jar` |

- **Checksums**: every release attaches `SHA256SUMS` with SHA-256 hashes for all assets. On Linux, download it next to the files you want to verify and run `sha256sum -c SHA256SUMS --ignore-missing`.
- **Portable vs installer**: desktop `.zip` files are portable app images (unzip and run; Linux: `pageport-devel/bin/pageport-devel`, Windows: `pageport-devel\pageport-devel.exe`). `.msi`, `.deb` and `.rpm` are native installers that register the app with the OS and can be updated or removed with the package manager.
- **Side by side with stable**: development builds use the `pageport-devel` app/package/binary name, their own data directory (`%APPDATA%\pageport-devel`, `~/.config/pageport-devel` or `~/Library/Application Support/pageport-devel`) and Android application id `com.pageport.notes.devel`, so they can be installed alongside stable Pageport.
- **macOS**: builds are unsigned. On first open use right-click > Open, or run `xattr -dr com.apple.quarantine /Applications/pageport-devel.app`.
- **Windows**: SmartScreen may warn about an unknown publisher.
- **Android**: releases are signed with the Pageport release keystore. The development APK installs alongside the stable app because it uses a different application id.

## Quick start

Pageport has no built-in OAuth client. Connect your own Google Cloud project (free):

1. Create or pick a project at [console.cloud.google.com](https://console.cloud.google.com).
2. Enable the [Google Drive API](https://console.cloud.google.com/apis/library/drive.googleapis.com) (required).
3. Configure the OAuth consent screen (External) and add the scope `https://www.googleapis.com/auth/drive.file`. Publish the app to **In production** when ready: in Testing, Google refresh tokens expire after 7 days.
4. Create a **Desktop app** OAuth client and copy its Client ID and secret.
5. In Pageport open **Google Cloud OAuth setup**, paste both values and press **Sign in with Google**.

After signing in, the browser may show a `localhost` or `127.0.0.1` connection error, especially on Android. That is expected: it is the loopback redirect back to the app. Close the browser, return to Pageport and wait a few seconds; the sign-in completes and sync starts automatically.

Use the same Google Cloud project on Android and desktop so both see the same `Pageport/` folder. Full guide: [docs](https://pageport.scszero.com/docs.html#google-cloud).

## MCP server

`pageport-mcp-<ver>.jar` is a standalone stdio MCP server that lets AI agents and editors read and write notes in Drive. It needs Java 17+ and reuses the connected desktop profile (or `PAGEPORT_CLIENT_ID`, `PAGEPORT_CLIENT_SECRET` and `PAGEPORT_REFRESH_TOKEN`).

```json
{
  "mcpServers": {
    "pageport": {
      "command": "java",
      "args": ["-jar", "/path/to/pageport-devel-mcp-1.1.3.jar"]
    }
  }
}
```

Tools: `list_notes`, `search_notes`, `read_note`, `create_note`, `update_note`, `list_folders`. Options: `--profile <id|name>`, `--data-dir <path>`, `--version`, `--help`. More in the [docs](https://pageport.scszero.com/docs.html#mcp).

## Build and test

Requires JDK 17+ (with `jpackage` for desktop builds) and, for Android, SDK platform 36 and build-tools 37.

```powershell
# Tests: 67 shared + 36 desktop + 4 MCP
.\gradlew.bat :shared:test :desktopApp:test :mcp:test

# Android APK: app/build/outputs/apk/release/app-release.apk
.\gradlew.bat :app:assembleRelease

# MCP server jar: mcp/build/dist/pageport-mcp-<version>.jar
.\gradlew.bat :mcp:fatJar

# Desktop app image
.\gradlew.bat :desktopApp:createDistributable
```

Release builds for all platforms are produced by [`.github/workflows/desktop-release.yml`](.github/workflows/desktop-release.yml). Known limitations and FAQ are in the [docs](https://pageport.scszero.com/docs.html#faq).

## License

[Apache License 2.0](LICENSE) (see also [NOTICE](NOTICE)).
