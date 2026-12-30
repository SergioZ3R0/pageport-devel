# Contributing to Pageport

We welcome contributions to Pageport. This document outlines the standard process for contributing to the project.

## Reporting Issues

Before opening a new issue, please check the existing open issues to avoid duplicates.

When reporting a bug or requesting a feature, use the provided GitHub issue templates. Ensure you include relevant details about your setup and environment, such as:

- Pageport version (e.g. `1.0.0`)
- Component: Android, desktop (Windows/Linux/macOS) or MCP server
- OS and device (Android version, Linux distro, Windows/macOS version)
- Installation method (portable zip, native installer, APK, built from source)
- Sync setup details if relevant (profiles, local docs folder, Drive)
- Logs: desktop **Logs** dialog, Android menu **View diagnostics**, or MCP stderr output

For security issues, please do not open a public issue. Contact the maintainer privately through GitHub instead.

## Local Development Setup

1. Fork the repository on GitHub.
2. Clone your fork locally:
   ```bash
   git clone https://github.com/YOUR_USERNAME/pageport.git
   cd pageport
   ```
3. Install the requirements:
   - JDK 17+ (Android Studio ships one; desktop packaging needs a full JDK with `jpackage`, e.g. Eclipse Temurin 21)
   - Android SDK platform 36 and build-tools 37 for the Android app
4. Build and test:
   ```bash
   # Tests: 67 shared + 36 desktop + 4 MCP
   ./gradlew :shared:test :desktopApp:test :mcp:test

   # Android APK
   ./gradlew :app:assembleDebug
   ./gradlew :app:assembleRelease

   # Desktop app image for the current OS
   ./gradlew :desktopApp:createDistributable

   # Standalone MCP server jar
   ./gradlew :mcp:fatJar
   ```
   On Windows use `gradlew.bat`. Native installers: `:desktopApp:packageMsi` (Windows, requires WiX), `:desktopApp:packageDeb` and `:desktopApp:packageRpm` (Linux). On macOS run `./tools/make-icns.sh` before `:desktopApp:createDistributable`.
5. OAuth uses your own Google Cloud project (a Desktop app OAuth client with the `drive.file` scope). See the README Quick start for setup.

## Pull Request Process

- **Branching**: Create a new branch for your changes (`git checkout -b feature/issue-name`), following conventional branch names (`feat/`, `fix/`, `docs/`, `chore/`).
- **Code Style**: Keep consistency with the existing Kotlin/Compose codebase and follow the official Kotlin style.
- **Testing**: Verify your changes do not break existing functionality. Run the full test suite before submitting:
  ```bash
  ./gradlew :shared:test :desktopApp:test :mcp:test
  ```
  If you touched Android-only code, also build the APK or run `./gradlew :app:assembleDebug`.
- **Commit Messages**: Write clear, concise, and descriptive commit messages.
- **Docs and UI Text**: Update README/docs when behavior changes. Keep user-facing text in English, add Spanish Android strings in `app/src/main/res/values-es/strings.xml` when applicable, and avoid em dashes and en dashes.
- **Submission**: Open a Pull Request against the `main` branch, linking any relevant issues (e.g., `Fixes #10`).

All Pull Requests will be reviewed by the maintainers before merging.
