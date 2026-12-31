package com.pageport.notes.desktop

import com.pageport.notes.core.LocalNote
import com.pageport.notes.core.NoteDocument
import com.pageport.notes.core.NoteFormat
import com.pageport.notes.core.PageportLog
import com.pageport.notes.core.textHash
import com.pageport.notes.core.toDocument
import java.net.URI
import java.nio.file.FileVisitOption
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.Properties
import java.util.UUID

data class BridgeReport(
  val imported: Int = 0,
  val exported: Int = 0,
  val removed: Int = 0,
  val normalized: Int = 0,
  /** .md files found in the docs folder (excluding hidden paths) during this pass. */
  val scanned: Int = 0,
  /** .md files found but unreadable (permissions, encoding…); logged, not imported. */
  val unreadable: Int = 0,
  /** Real directory the docs folder resolved to (symlinks resolved). */
  val resolvedFolder: String = "",
  /** True when the configured folder did not exist and had to be created empty. */
  val createdDirectory: Boolean = false,
) {
  val hasChanges: Boolean get() = imported + exported + removed + normalized > 0
}

data class ImportReport(
  /** New notes created from local Markdown files. */
  val imported: Int = 0,
  /** Existing notes updated (matched by Pageport front matter id). */
  val updated: Int = 0,
  /** Plain Markdown files skipped because an identical note already exists. */
  val skipped: Int = 0,
  val scanned: Int = 0,
  val unreadable: Int = 0,
  val resolvedFolder: String = "",
) {
  val changed: Int get() = imported + updated
}

/**
 * Two-way bridge between the Pageport notes database and a normal folder on disk
 * ("Local docs folder"), so external editors and AI agents can read/write plain Markdown files
 * that are then synced to Google Drive by Pageport.
 *
 * Semantics:
 *  - Every `.md` file in the folder maps to a note. Tracking (note id <-> relative path + hash
 *    of the last synchronized text) is persisted in [stateFile].
 *  - [rootFolder] is the Pageport folder the local folder maps to ("" = the Pageport root).
 *    With `rootFolder = "ldap_docu"`, `ldap.md` and `ldap_scripts/adduser.md` become notes in
 *    `ldap_docu` and `ldap_docu/ldap_scripts`, and the parent folder is created automatically.
 *    Notes outside that Pageport folder are neither imported nor exported by this bridge.
 *  - A new file becomes a new note: its title comes from a leading `# Heading` (or the file
 *    name) and Pageport front matter with the note id is written back to the file.
 *  - If the file changed since the last synchronization it wins and is imported into the note
 *    (marked dirty so the next sync uploads it to Drive).
 *  - If only the note changed (edited in Pageport, pulled from Drive from the phone…) it is
 *    exported to the folder, renaming/moving the file when the title or folder changed.
 *  - Notes deleted in Pageport remove their file. Deleting a file from the folder does NOT
 *    delete the note; the file is re-exported on the next pass.
 */
class LocalFolderBridge(private val store: DesktopStore, private val stateFile: Path) {
  private val props = Properties()

  init {
    if (Files.exists(stateFile)) {
      runCatching { Files.newInputStream(stateFile).use { props.load(it) } }
    }
  }

  private fun save() {
    stateFile.parent?.let { Files.createDirectories(it) }
    Files.newOutputStream(stateFile).use { props.store(it, "Pageport local docs folder bridge") }
  }

  private fun trackedIdForPath(relativePath: String): String? =
    props.stringPropertyNames()
      .firstOrNull { it.startsWith("path.") && props.getProperty(it) == relativePath }
      ?.removePrefix("path.")

  private fun setTracking(noteId: String, relativePath: String, fileHash: String) {
    props.setProperty("path.$noteId", relativePath)
    props.setProperty("hash.$noteId", fileHash)
  }

  private fun clearTracking(noteId: String) {
    props.remove("path.$noteId")
    props.remove("hash.$noteId")
  }

  suspend fun sync(folderPath: Path, rootFolder: String = "", now: Long = System.currentTimeMillis()): BridgeReport {
    val existedBefore = Files.exists(folderPath)
    Files.createDirectories(folderPath)
    // Resolve a symlinked docs folder to its real directory (common on Linux) so Files.walk works.
    val root = runCatching { folderPath.toRealPath() }.getOrElse { folderPath.toAbsolutePath().normalize() }
    val target = normalizeTarget(rootFolder)
    // Changing the mapped Pageport folder re-maps every file: reset tracking and re-import by
    // the note id in the front matter instead of treating files as new notes.
    if ((props.getProperty(TARGET_KEY) ?: "") != target) {
      props.stringPropertyNames().toList().forEach { key -> if (key != TARGET_KEY) props.remove(key) }
      props.setProperty(TARGET_KEY, target)
    }
    var imported = 0
    var exported = 0
    var removed = 0
    var normalized = 0
    val notes = store.readAll().associateBy { it.id }.toMutableMap()
    // Follow symlinked files/directories inside the docs folder (common on Linux); if that
    // fails (e.g. a link loop) fall back to a plain walk.
    val files =
      collectMarkdownFiles(root)
        .filter { file -> !root.relativize(file).toString().replace('\\', '/').split('/').any { it.startsWith(".") } }
    var unreadable = 0
    val noteIdsInFolder = HashSet<String>()

    for (file in files) {
      val relative = root.relativize(file).toString().replace('\\', '/')
      val text =
        runCatching { Files.readString(file) }.getOrNull()
          ?: run {
            unreadable++
            PageportLog.log("Bridge", "cannot read markdown file: $file")
            continue
          }
      val fileHash = textHash(text)
      val decoded = NoteFormat.decode(text)
      val noteId =
        decoded?.id?.takeIf { notes.containsKey(it) }
          ?: trackedIdForPath(relative)?.takeIf { notes.containsKey(it) }
      val folder = folderForRelative(relative, target)
      if (noteId == null) {
        // New file created outside Pageport -> new note.
        val newId = decoded?.id?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        val doc = externalDocument(decoded, text, file, newId, now)
        val note =
          LocalNote(
            id = newId,
            title = doc.title,
            body = doc.body,
            createdAt = doc.createdAt,
            updatedAt = doc.updatedAt,
            dirty = true,
            folder = folder,
            tags = doc.tags,
          )
        if (folder.isNotEmpty()) store.createFolder(folder)
        store.upsert(note)
        notes[newId] = note
        val canonical = NoteFormat.encode(note.toDocument())
        Files.writeString(file, canonical)
        setTracking(newId, relative, textHash(canonical))
        noteIdsInFolder += newId
        imported++
        continue
      }

      val existing = notes[noteId] ?: continue
      if (existing.deleted) {
        // Deleted in Pageport -> mirror the deletion in the folder.
        runCatching { Files.deleteIfExists(file) }
        clearTracking(noteId)
        removed++
        continue
      }
      val desiredRelative = targetRelativePath(existing, target)
      val stored = props.getProperty("hash.$noteId")
      val trackedRelative = props.getProperty("path.$noteId")
      if (desiredRelative == null && stored != null && stored == fileHash) {
        // The note was moved outside this docs folder's Pageport folder and its mirrored file
        // is untouched: stop mirroring it. (If the file was edited instead, or tracking was
        // reset because the target folder changed, fall through and import it below.)
        runCatching { Files.deleteIfExists(file) }
        clearTracking(noteId)
        removed++
        continue
      }
      noteIdsInFolder += noteId
      val existingMarkdown = NoteFormat.encode(existing.toDocument())
      val existingMarkdownHash = textHash(existingMarkdown)

      when {
        stored == null && existing.folder == folder && existingMarkdownHash == fileHash -> {
          // Same note already present in the folder before tracking existed.
          setTracking(noteId, relative, fileHash)
        }
        stored == null || stored != fileHash -> {
          // External change (or first import after changing the mapped folder) -> import into the note.
          val doc = externalDocument(decoded, text, file, noteId, now)
          if (folder.isNotEmpty() && folder != existing.folder) store.createFolder(folder)
          val updated =
            existing.copy(
              title = doc.title,
              body = doc.body,
              tags = doc.tags,
              folder = folder,
              updatedAt = maxOf(now, existing.updatedAt + 1),
              dirty = true,
              deleted = false,
            )
          store.upsert(updated)
          notes[noteId] = updated
          val canonical = NoteFormat.encode(updated.toDocument())
          if (canonical != text) {
            Files.writeString(file, canonical)
            normalized++
          }
          setTracking(noteId, relative, textHash(canonical))
          imported++
        }
        existingMarkdownHash != stored -> {
          // Note content/title/tags changed in Pageport: publish to its desired file name/folder.
          val targetFile = root.resolve(desiredRelative!!)
          targetFile.parent?.let { Files.createDirectories(it) }
          Files.writeString(targetFile, existingMarkdown)
          if (desiredRelative != relative) runCatching { Files.deleteIfExists(file) }
          setTracking(noteId, desiredRelative, existingMarkdownHash)
          exported++
        }
        trackedRelative != null && trackedRelative != relative -> {
          // File moved/renamed externally without content changes: follow it, and mirror a
          // folder change back into the note.
          setTracking(noteId, relative, stored)
          if (existing.folder != folder) {
            if (folder.isNotEmpty()) store.createFolder(folder)
            val moved =
              existing.copy(folder = folder, updatedAt = maxOf(now, existing.updatedAt + 1), dirty = true)
            store.upsert(moved)
            notes[noteId] = moved
            imported++
          }
        }
        trackedRelative != null && existing.folder != folderForRelative(trackedRelative, target) -> {
          // The note's folder changed in Pageport while its content did not: move its file into
          // the matching folder inside the docs folder, keeping the file name.
          val newDir = noteFolderRelative(existing.folder, target).orEmpty()
          val fileName = trackedRelative.substringAfterLast('/')
          val newRelative = if (newDir.isEmpty()) fileName else "$newDir/$fileName"
          val targetFile = root.resolve(newRelative)
          targetFile.parent?.let { Files.createDirectories(it) }
          Files.writeString(targetFile, existingMarkdown)
          if (newRelative != relative) runCatching { Files.deleteIfExists(file) }
          setTracking(noteId, newRelative, existingMarkdownHash)
          exported++
        }
        else -> Unit
      }
    }

    // Notes without a file yet (new in Pageport), changed titles/folders already handled above,
    // and tombstones whose files must disappear from the folder.
    for (note in store.readAll()) {
      if (note.deleted) {
        if (noteIdsInFolder.contains(note.id)) continue
        val tracked = props.getProperty("path.${note.id}")
        if (tracked != null) {
          runCatching { Files.deleteIfExists(root.resolve(tracked)) }
          clearTracking(note.id)
          removed++
        }
        continue
      }
      if (noteIdsInFolder.contains(note.id)) continue
      val relative = targetRelativePath(note, target)
      if (relative == null) {
        // Lives outside the mapped Pageport folder: never export it here. If it was tracked
        // before (moved out of the target folder in Pageport), drop the old mirrored file.
        val tracked = props.getProperty("path.${note.id}")
        if (tracked != null) {
          runCatching { Files.deleteIfExists(root.resolve(tracked)) }
          clearTracking(note.id)
          removed++
        }
        continue
      }
      // Skip notes whose tracked file still exists but was not visited (e.g. hidden folder or unreadable).
      val tracked = props.getProperty("path.${note.id}")
      if (tracked != null && Files.exists(root.resolve(tracked)) && Files.isRegularFile(root.resolve(tracked))) continue
      if (note.folder.isNotEmpty()) store.createFolder(note.folder)
      val file = root.resolve(relative)
      file.parent?.let { Files.createDirectories(it) }
      val markdown = NoteFormat.encode(note.toDocument())
      Files.writeString(file, markdown)
      setTracking(note.id, relative, textHash(markdown))
      noteIdsInFolder += note.id
      exported++
    }

    save()
    if (imported + exported + removed + normalized + unreadable > 0) {
      PageportLog.log(
        "Bridge",
        "sync done: folder=$root target='$target' scanned=${files.size} unreadable=$unreadable imported=$imported exported=$exported removed=$removed normalized=$normalized",
      )
    }
    return BridgeReport(
      imported = imported,
      exported = exported,
      removed = removed,
      normalized = normalized,
      scanned = files.size,
      unreadable = unreadable,
      resolvedFolder = root.toString(),
      createdDirectory = !existedBefore,
    )
  }

  /**
   * One-time import of every Markdown file under [folderPath] (recursively). Source files are
   * only read: no front matter is written back, nothing is tracked and no folder is linked.
   * Files carrying Pageport front matter with a known note id update that note; everything
   * else becomes a new note (unchanged plain Markdown duplicates are skipped).
   */
  suspend fun importFolder(folderPath: Path, rootFolder: String = "", now: Long = System.currentTimeMillis()): ImportReport {
    val root = runCatching { folderPath.toRealPath() }.getOrElse { folderPath.toAbsolutePath().normalize() }
    if (!Files.isDirectory(root)) return ImportReport(resolvedFolder = root.toString())
    val target = normalizeTarget(rootFolder)
    val notes = store.readAll().associateBy { it.id }.toMutableMap()
    val files =
      collectMarkdownFiles(root)
        .filter { file -> !root.relativize(file).toString().replace('\\', '/').split('/').any { it.startsWith(".") } }
    var imported = 0
    var updated = 0
    var skipped = 0
    var unreadable = 0
    for (file in files) {
      val relative = root.relativize(file).toString().replace('\\', '/')
      val text =
        runCatching { Files.readString(file) }.getOrNull()
          ?: run {
            unreadable++
            PageportLog.log("Import", "cannot read markdown file: $file")
            continue
          }
      val decoded = NoteFormat.decode(text)
      val folder = folderForRelative(relative, target)
      val existing = decoded?.id?.takeIf { it.isNotBlank() }?.let { notes[it] }?.takeIf { !it.deleted }
      if (existing != null) {
        val doc = externalDocument(decoded, text, file, existing.id, now)
        val candidate =
          existing.copy(
            title = doc.title,
            body = doc.body,
            tags = doc.tags,
            folder = folder,
            status = doc.status,
            updatedAt = maxOf(now, existing.updatedAt + 1),
            dirty = true,
            deleted = false,
          )
        val changed =
          candidate.title != existing.title ||
            candidate.body != existing.body ||
            candidate.tags != existing.tags ||
            candidate.folder != existing.folder ||
            candidate.status != existing.status
        if (changed) {
          store.upsert(candidate)
          notes[existing.id] = candidate
          updated++
        } else {
          skipped++
        }
        continue
      }
      val newId = decoded?.id?.takeIf { it.isNotBlank() && !notes.containsKey(it) } ?: UUID.randomUUID().toString()
      val doc = externalDocument(decoded, text, file, newId, now)
      val duplicate =
        notes.values.any { note ->
          !note.deleted &&
            note.folder == folder &&
            note.title == doc.title &&
            note.body == doc.body &&
            note.tags == doc.tags &&
            note.status == doc.status
        }
      if (duplicate) {
        skipped++
        continue
      }
      val note =
        LocalNote(
          id = newId,
          title = doc.title,
          body = doc.body,
          createdAt = doc.createdAt,
          updatedAt = doc.updatedAt,
          dirty = true,
          folder = folder,
          tags = doc.tags,
          status = doc.status,
        )
      if (folder.isNotEmpty()) store.createFolder(folder)
      store.upsert(note)
      notes[newId] = note
      imported++
    }
    if (imported + updated + skipped + unreadable > 0) {
      PageportLog.log(
        "Import",
        "folder import: folder=$root target='$target' scanned=${files.size} unreadable=$unreadable imported=$imported updated=$updated skipped=$skipped",
      )
    }
    return ImportReport(
      imported = imported,
      updated = updated,
      skipped = skipped,
      scanned = files.size,
      unreadable = unreadable,
      resolvedFolder = root.toString(),
    )
  }

  private fun collectMarkdownFiles(root: Path): List<Path> {
    fun walk(followLinks: Boolean): List<Path> {
      val options = if (followLinks) arrayOf(FileVisitOption.FOLLOW_LINKS) else emptyArray()
      return Files.walk(root, *options).use { stream ->
        stream.filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".md", ignoreCase = true) }.toList()
      }
    }
    return runCatching { walk(true) }.getOrElse { walk(false) }.sortedBy { it.toString() }
  }

  /** Pageport folder for a file at [relative] inside the docs folder. */
  private fun folderForRelative(relative: String, target: String): String {
    val dir = relative.substringBeforeLast('/', "")
    return when {
      dir.isEmpty() -> target
      target.isEmpty() -> dir
      else -> "$target/$dir"
    }
  }

  /** Folder path of [noteFolder] relative to the docs folder root, or null when outside [target]. */
  private fun noteFolderRelative(noteFolder: String, target: String): String? =
    when {
      target.isEmpty() -> noteFolder
      noteFolder == target -> ""
      noteFolder.startsWith("$target/") -> noteFolder.removePrefix("$target/")
      else -> null
    }

  /** Relative path inside the docs folder for [note], or null when it is outside [target]. */
  private fun targetRelativePath(note: LocalNote, target: String): String? {
    val fileName = NoteFormat.fileName(note.toDocument())
    return when {
      target.isEmpty() -> if (note.folder.isEmpty()) fileName else "${note.folder}/$fileName"
      note.folder == target -> fileName
      note.folder.startsWith("$target/") -> note.folder.removePrefix("$target/") + "/" + fileName
      else -> null
    }
  }

  /**
   * Builds the note document for a file created/edited outside Pageport. Files with valid
   * front matter keep their title/tags; plain Markdown files take the title from a leading
   * `# Heading` (or the file name) and use the rest as body.
   */
  private fun externalDocument(decoded: NoteDocument?, text: String, file: Path, id: String, now: Long): NoteDocument {
    if (decoded != null) {
      return decoded.copy(
        id = id,
        createdAt = if (decoded.createdAt > 0) decoded.createdAt else now,
        updatedAt = maxOf(now, decoded.updatedAt + 1),
      )
    }
    val normalized = text.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
    val lines = normalized.split('\n')
    var title: String? = null
    var body = normalized
    val firstNonEmpty = lines.indexOfFirst { it.isNotBlank() }
    if (firstNonEmpty >= 0) {
      val first = lines[firstNonEmpty].trim()
      if (first.startsWith("# ")) {
        title = first.removePrefix("# ").trim()
        body = lines.drop(firstNonEmpty + 1).joinToString("\n").trimStart('\n')
      }
    }
    val fileTitle = file.fileName.toString().let { if (it.endsWith(".md", true)) it.dropLast(3) else it }
    return NoteDocument(
      id = id,
      title = title?.takeIf { it.isNotBlank() } ?: fileTitle,
      body = body.trimEnd(),
      createdAt = now,
      updatedAt = now,
      tags = emptyList(),
    )
  }

  companion object {
    private const val TARGET_KEY = "targetFolder"

    /** Normalizes a Pageport folder path typed by the user (accepts `\` or `/`). */
    fun normalizeTarget(raw: String): String = DesktopStore.normalizeFolder(raw.replace('\\', '/'))

    /**
     * Turns whatever the user typed in the docs folder field into a real path:
     *  - trims whitespace and wrapping quotes (common when pasting from a file manager);
     *  - expands `~`, `$HOME` and `${HOME}` (Linux/macOS users type those all the time);
     *  - accepts `file://` URIs;
     *  - resolves relative paths against the user's home folder instead of the process working
     *    directory (which for an installed app is not where the user expects).
     */
    fun resolveFolderPath(raw: String): Path {
      val home = System.getProperty("user.home")?.takeIf { it.isNotBlank() } ?: "."
      var text = raw.trim().trim('"').trim('\'')
      if (text.startsWith("file:", ignoreCase = true)) {
        val fromUri = runCatching { Paths.get(URI(text)) }.getOrNull()
        if (fromUri != null) return fromUri.toAbsolutePath().normalize()
      }
      text =
        when {
          text == "~" -> home
          text.startsWith("~/") -> home + text.substring(1)
          text.startsWith("~\\") -> home + "/" + text.substring(2)
          text == "\$HOME" || text == "\${HOME}" -> home
          text.startsWith("\$HOME/") -> home + text.removePrefix("\$HOME")
          text.startsWith("\$HOME\\") -> home + "/" + text.removePrefix("\$HOME\\")
          text.startsWith("\${HOME}/") -> home + text.removePrefix("\${HOME}")
          text.startsWith("\${HOME}\\") -> home + "/" + text.removePrefix("\${HOME}\\")
          else -> text
        }
      val path = Paths.get(text)
      return (if (path.isAbsolute) path else Paths.get(home).resolve(path)).normalize()
    }

    /**
     * Suggested Pageport folder for a local docs folder: its own base name, so pointing at
     * `/home/me/ldap_docu` or `~/ldap_docu` imports into `Pageport/ldap_docu/...`. Returns ""
     * (the root) when the folder itself is called `Pageport` or the path is blank.
     */
    fun defaultTargetFolder(rawPath: String): String {
      val cleaned = rawPath.trim().trim('"').trim('\'').trimEnd('/', '\\')
      if (cleaned.isEmpty()) return ""
      val base = cleaned.substringAfterLast('/').substringAfterLast('\\')
      if (base.isBlank() || base.equals("Pageport", ignoreCase = true)) return ""
      return normalizeTarget(base)
    }
  }
}
