package com.pageport.notes.core

import java.text.Normalizer
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A note as it is stored in Drive (Markdown file with YAML front matter). */
data class NoteDocument(
  val id: String,
  val title: String,
  val body: String,
  val createdAt: Long,
  val updatedAt: Long,
  val tags: List<String> = emptyList(),
  /** Task board status (see [TaskStatus]); "" for regular notes. */
  val status: String = "",
)

/**
 * Serializes notes to plain Markdown files with a readable YAML front matter block:
 *
 * ```
 * ---
 * id: 550e8400-e29b-41d4-a716-446655440000
 * title: "Lista de la compra"
 * created: 2026-12-28T10:00:00Z
 * updated: 2026-12-28T10:05:00Z
 * ---
 *
 * Leche, huevos, pan...
 * ```
 *
 * Pure Kotlin on purpose (no Android imports) so it can be reused from a
 * Kotlin Multiplatform module later.
 */
object NoteFormat {
  private const val DELIMITER = "---"

  fun encode(doc: NoteDocument): String = buildString {
    append(DELIMITER).append('\n')
    append("id: ").append(doc.id).append('\n')
    append("title: ").append(quote(doc.title)).append('\n')
    append("created: ").append(Instant.ofEpochMilli(doc.createdAt)).append('\n')
    append("updated: ").append(Instant.ofEpochMilli(doc.updatedAt)).append('\n')
    if (doc.tags.isNotEmpty()) {
      append("tags: [").append(doc.tags.joinToString(", ") { quote(it) }).append("]\n")
    }
    if (doc.status.isNotEmpty()) {
      append("status: ").append(doc.status).append('\n')
    }
    append(DELIMITER).append('\n')
    append('\n')
    append(doc.body)
  }

  /** Returns null when the text has no front matter with an id. */
  fun decode(text: String): NoteDocument? {
    val normalized = text.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
    return strictDecode(normalized) ?: lenientDecode(normalized)
  }

  private fun strictDecode(normalized: String): NoteDocument? {
    if (!normalized.startsWith("$DELIMITER\n")) return null
    val rest = normalized.removePrefix("$DELIMITER\n")
    val end = rest.indexOf("\n$DELIMITER")
    if (end < 0) return null
    val header = rest.substring(0, end)
    var body = rest.substring(end + 1 + DELIMITER.length)
    // Drop the line break that ends the closing delimiter and the blank separator line.
    if (body.startsWith("\n")) body = body.removePrefix("\n")
    if (body.startsWith("\n")) body = body.removePrefix("\n")
    val fields = mutableMapOf<String, String>()
    for (line in header.split('\n')) {
      val idx = line.indexOf(':')
      if (idx <= 0) continue
      fields[line.substring(0, idx).trim()] = unquote(line.substring(idx + 1).trim())
    }
    val id = fields["id"]?.takeIf { it.isNotBlank() } ?: return null
    val created = parseInstant(fields["created"]) ?: 0L
    val updated = parseInstant(fields["updated"]) ?: created
    return NoteDocument(
      id = id,
      title = fields["title"].orEmpty(),
      body = body,
      createdAt = created,
      updatedAt = updated,
      tags = fields["tags"]?.let { parseTagList(it) }.orEmpty(),
      status = TaskStatus.normalize(fields["status"]),
    )
  }

  /**
   * Normalizes user-entered tags: trims, removes a leading '#', replaces inner whitespace with
   * '-', drops empties/invalid characters and removes case-insensitive duplicates.
   */
  fun normalizeTags(tags: List<String>): List<String> {
    val result = ArrayList<String>()
    val seen = HashSet<String>()
    for (raw in tags) {
      val cleaned =
        raw.trim().removePrefix("#").trim()
          .replace(Regex("\\s+"), "-")
          .filter { it.isLetterOrDigit() || it == '-' || it == '_' || it == '/' || it == '.' }
          .lowercase()
      if (cleaned.isEmpty()) continue
      if (seen.add(cleaned)) result += cleaned
    }
    return result
  }

  /** Splits a comma separated list ("docs, api") into normalized tags. */
  fun parseTagsText(text: String): List<String> = normalizeTags(text.split(','))

  /** Parses the value of the front matter `tags` field: `["docs", "api"]` or `docs, api`. */
  private fun parseTagList(raw: String): List<String> {
    val value = raw.trim()
    val inner = if (value.startsWith("[") && value.endsWith("]")) value.substring(1, value.length - 1) else value
    val items = ArrayList<String>()
    val current = StringBuilder()
    var inQuotes = false
    var escaped = false
    for (c in inner) {
      when {
        escaped -> {
          current.append(c)
          escaped = false
        }
        c == '\\' && inQuotes -> escaped = true
        c == '"' -> inQuotes = !inQuotes
        c == ',' && !inQuotes -> {
          items += current.toString().trim()
          current.clear()
        }
        else -> current.append(c)
      }
    }
    if (current.isNotBlank()) items += current.toString().trim()
    return normalizeTags(items.map { unquote(it.trim()) })
  }

  /** Human friendly file name, e.g. `lista-de-la-compra-550e8400.md`. */
  fun fileName(doc: NoteDocument): String = "${slug(doc.title)}-${doc.id.take(8)}.md"

  fun slug(title: String): String {
    val plain = Normalizer.normalize(title, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
    val slug = plain.lowercase(Locale.ROOT)
      .replace(Regex("[^a-z0-9]+"), "-")
      .trim('-')
      .take(48)
      .trim('-')
    return slug.ifEmpty { "nota" }
  }

  /**
   * Tolerant parser for files rewritten by Google Drive's Markdown editor: it can collapse
   * the front matter lines into a single paragraph (`id: ... title: "..." created: ...
   * updated: ...`) and/or turn `---` into a horizontal rule. This recovers the metadata
   * and the body so the note is not lost; the next save rewrites the strict format.
   */
  private fun lenientDecode(text: String): NoteDocument? {
    val head = text.take(2000)
    val idMatch = LENIENT_ID.find(head) ?: return null
    val titleMatch = LENIENT_TITLE.find(head, idMatch.range.last + 1)
    val createdMatch = LENIENT_CREATED.find(head)
    val updatedMatch = LENIENT_UPDATED.find(head)
    val tagsMatch = LENIENT_TAGS.find(head, idMatch.range.last + 1)
    val statusMatch = LENIENT_STATUS.find(head, idMatch.range.last + 1)
    val title = titleMatch?.groupValues?.get(1)?.let { unquote("\"$it\"") }.orEmpty()
    val created = parseInstant(createdMatch?.groupValues?.get(1)) ?: 0L
    val updated = parseInstant(updatedMatch?.groupValues?.get(1)) ?: created
    val bodyStart =
      listOfNotNull(
        idMatch.range.last,
        titleMatch?.range?.last,
        createdMatch?.range?.last,
        updatedMatch?.range?.last,
        tagsMatch?.range?.last,
        statusMatch?.range?.last,
      ).maxOrNull() ?: return null
    var body = text.substring((bodyStart + 1).coerceAtMost(text.length)).trimStart()
    if (body.startsWith(DELIMITER)) body = body.removePrefix(DELIMITER).trimStart()
    val tags = tagsMatch?.groupValues?.get(1)?.let { parseTagList("[$it]") }.orEmpty()
    return NoteDocument(
      id = idMatch.groupValues[1],
      title = title,
      body = body,
      createdAt = created,
      updatedAt = updated,
      tags = tags,
      status = TaskStatus.normalize(statusMatch?.groupValues?.get(1)),
    )
  }

  private fun parseInstant(value: String?): Long? =
    try {
      value?.let { Instant.parse(it).toEpochMilli() }
    } catch (_: Exception) {
      null
    }

  private fun quote(value: String): String = buildString {
    append('"')
    for (c in value) {
      when (c) {
        '"' -> append("\\\"")
        '\\' -> append("\\\\")
        '\n' -> append("\\n")
        '\r' -> append("\\r")
        '\t' -> append("\\t")
        else -> if (c.code < 0x20) append("\\u").append(c.code.toString(16).padStart(4, '0')) else append(c)
      }
    }
    append('"')
  }

  private fun unquote(value: String): String {
    if (!value.startsWith("\"") || !value.endsWith("\"") || value.length < 2) return value
    val inner = value.substring(1, value.length - 1)
    val out = StringBuilder(inner.length)
    var i = 0
    while (i < inner.length) {
      val c = inner[i]
      if (c == '\\' && i + 1 < inner.length) {
        val next = inner[i + 1]
        when (next) {
          '"' -> { out.append('"'); i += 2 }
          '\\' -> { out.append('\\'); i += 2 }
          'n' -> { out.append('\n'); i += 2 }
          'r' -> { out.append('\r'); i += 2 }
          't' -> { out.append('\t'); i += 2 }
          'u' -> {
            val hex = inner.substring(i + 2, minOf(inner.length, i + 6))
            val code = hex.toIntOrNull(16)
            if (code != null && hex.length == 4) { out.append(code.toChar()); i += 6 } else { out.append(c); i++ }
          }
          else -> { out.append(next); i += 2 }
        }
      } else {
        out.append(c); i++
      }
    }
    return out.toString()
  }
}

private val LENIENT_ID =
  Regex("""(?:^|\s)id:\s*([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})""")
private val LENIENT_TITLE = Regex("""(?:^|\s)title:\s*"((?:[^"\\]|\\.)*)"""")
private val LENIENT_CREATED = Regex("""(?:^|\s)created:\s*(\d{4}-\d{2}-\d{2}T[\d:.]+Z)""")
private val LENIENT_UPDATED = Regex("""(?:^|\s)updated:\s*(\d{4}-\d{2}-\d{2}T[\d:.]+Z)""")
private val LENIENT_TAGS = Regex("""(?:^|\s)tags:\s*\[([^\]]*)\]""")
private val LENIENT_STATUS = Regex("""(?:^|\s)status:\s*([A-Za-z-]+)""")

/** Title used for the copy kept when a note was edited both locally and remotely. */
fun conflictTitle(title: String, nowMillis: Long): String {
  val stamp = CONFLICT_STAMP.format(Instant.ofEpochMilli(nowMillis))
  val base = title.ifBlank { "Sin título" }
  return "$base (conflicto $stamp)"
}

private val CONFLICT_STAMP: DateTimeFormatter =
  DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm", Locale.ROOT).withZone(ZoneId.systemDefault())
