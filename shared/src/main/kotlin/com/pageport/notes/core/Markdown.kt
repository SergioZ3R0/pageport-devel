package com.pageport.notes.core

enum class LinkKind { URL, NOTE, WIKI }

sealed interface MdSpan {
  data class Text(val text: String) : MdSpan

  data class Bold(val children: List<MdSpan>) : MdSpan

  data class Italic(val children: List<MdSpan>) : MdSpan

  data class Strikethrough(val children: List<MdSpan>) : MdSpan

  data class Code(val text: String) : MdSpan

  /** [kind] tells whether [target] is an external URL, a relative `.md` path or a `[[wiki]]` title. */
  data class Link(val children: List<MdSpan>, val target: String, val kind: LinkKind) : MdSpan

  data class Image(val alt: String, val src: String) : MdSpan
}

data class MdListItem(val spans: List<MdSpan>, val checked: Boolean? = null)

sealed interface MdBlock {
  data class Heading(val level: Int, val spans: List<MdSpan>) : MdBlock

  data class Paragraph(val spans: List<MdSpan>) : MdBlock

  data class CodeBlock(val language: String?, val code: String) : MdBlock

  data class BulletList(val items: List<MdListItem>) : MdBlock

  data class OrderedList(val start: Int, val items: List<MdListItem>) : MdBlock

  data class Quote(val blocks: List<MdBlock>) : MdBlock

  data class Table(val header: List<List<MdSpan>>, val rows: List<List<List<MdSpan>>>) : MdBlock

  data object Divider : MdBlock
}

data class OutlineItem(val level: Int, val text: String, val blockIndex: Int)

/**
 * Small, dependency-free Markdown parser covering what notes and documentation need:
 * headings, paragraphs, bold/italic/strikethrough, inline code, fenced code blocks, bullet and
 * ordered lists (with `- [ ]` tasks), blockquotes, tables, horizontal rules, links
 * (`[text](target)` / `https://…` / `[[Wiki note]]`) and images (`![alt](src)`).
 *
 * Pure Kotlin, shared by Android (preview) and desktop (preview, outline, links).
 */
object Markdown {

  private val FENCE = Regex("^\\s{0,3}(`{3,}|~{3,})(.*)$")
  private val HEADING = Regex("^\\s{0,3}(#{1,6})\\s+(.*?)\\s*#*\\s*$")
  private val DIVIDER = Regex("^\\s{0,3}([-*_])(\\s*\\1){2,}\\s*$")
  private val QUOTE = Regex("^\\s{0,3}>")
  private val BULLET = Regex("^\\s{0,3}[-*+]\\s+(.*)$")
  private val ORDERED = Regex("^\\s{0,3}(\\d+)[.)]\\s+(.*)$")
  private val TASK = Regex("^\\[([ xX])\\]\\s+(.*)$")
  private val TABLE_SEPARATOR = Regex("^\\s{0,3}\\|?\\s*:?-{3,}:?\\s*(\\|\\s*:?-{3,}:?\\s*)+\\|?\\s*$")

  fun parse(text: String): List<MdBlock> {
    val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
    val blocks = ArrayList<MdBlock>()
    var i = 0
    while (i < lines.size) {
      val line = lines[i]
      if (line.isBlank()) {
        i++
        continue
      }

      // Fenced code block
      val fence = FENCE.find(line)
      if (fence != null) {
        val marker = fence.groupValues[1].take(3)
        val language = fence.groupValues[2].trim().ifEmpty { null }
        val closeRegex = Regex("^\\s{0,3}${Regex.escape(marker)}[`~]*\\s*$")
        val code = StringBuilder()
        i++
        while (i < lines.size) {
          if (closeRegex.matches(lines[i])) {
            i++
            break
          }
          if (code.isNotEmpty()) code.append('\n')
          code.append(lines[i])
          i++
        }
        blocks += MdBlock.CodeBlock(language, code.toString())
        continue
      }

      // ATX heading
      val heading = HEADING.find(line)
      if (heading != null) {
        blocks += MdBlock.Heading(heading.groupValues[1].length, parseInline(heading.groupValues[2].trim()))
        i++
        continue
      }

      // Horizontal rule
      if (DIVIDER.matches(line)) {
        blocks += MdBlock.Divider
        i++
        continue
      }

      // Blockquote: parse inner content recursively
      if (QUOTE.containsMatchIn(line)) {
        val quoted = ArrayList<String>()
        while (i < lines.size && QUOTE.containsMatchIn(lines[i])) {
          quoted += lines[i].replaceFirst(Regex("^\\s{0,3}> ?"), "")
          i++
        }
        blocks += MdBlock.Quote(parse(quoted.joinToString("\n")))
        continue
      }

      // Lists (bullet / ordered / task)
      val isBullet = BULLET.matches(line)
      val isOrdered = ORDERED.matches(line)
      if (isBullet || isOrdered) {
        val items = ArrayList<MdListItem>()
        var start = 1
        var first = true
        while (i < lines.size) {
          val current = lines[i]
          val match = if (isOrdered) ORDERED.find(current) else BULLET.find(current)
          if (match == null) {
            if (current.isBlank()) break
            val nextTrimmed = current.trimStart()
            if (items.isNotEmpty() && !isBlockStart(nextTrimmed) && nextTrimmed != "---") {
              // Continuation line of the previous item.
              val last = items.removeAt(items.size - 1)
              items += last.copy(spans = last.spans + MdSpan.Text(" " + current.trim()))
              i++
              continue
            }
            break
          }
          if (isOrdered && first) {
            start = match.groupValues[1].toIntOrNull() ?: 1
          }
          first = false
          val content = if (isOrdered) match.groupValues[2] else match.groupValues[1]
          val task = TASK.find(content)
          items +=
            if (task != null) {
              MdListItem(parseInline(task.groupValues[2]), checked = task.groupValues[1].lowercase() == "x")
            } else {
              MdListItem(parseInline(content))
            }
          i++
        }
        blocks += if (isOrdered) MdBlock.OrderedList(start, items) else MdBlock.BulletList(items)
        continue
      }

      // GFM table
      if (i + 1 < lines.size && line.contains('|') && TABLE_SEPARATOR.matches(lines[i + 1])) {
        val header = splitRow(line).map { parseInline(it) }
        i += 2
        val rows = ArrayList<List<List<MdSpan>>>()
        while (i < lines.size && lines[i].isNotBlank() && lines[i].contains('|')) {
          rows += splitRow(lines[i]).map { parseInline(it) }
          i++
        }
        blocks += MdBlock.Table(header, rows)
        continue
      }

      // Paragraph
      val paragraph = ArrayList<String>()
      while (i < lines.size) {
        val current = lines[i]
        if (current.isBlank()) break
        if (paragraph.isNotEmpty() && isBlockStart(current.trimStart())) break
        paragraph += current.trim()
        i++
      }
      blocks += MdBlock.Paragraph(parseInline(paragraph.joinToString("\n")))
    }
    return blocks
  }

  fun outline(blocks: List<MdBlock>): List<OutlineItem> =
    blocks.mapIndexedNotNull { index, block ->
      if (block is MdBlock.Heading) OutlineItem(block.level, plainText(block.spans), index) else null
    }

  fun plainText(spans: List<MdSpan>): String = buildString { appendSpans(spans, this) }

  private fun appendSpans(spans: List<MdSpan>, out: StringBuilder) {
    for (span in spans) {
      when (span) {
        is MdSpan.Text -> out.append(span.text)
        is MdSpan.Bold -> appendSpans(span.children, out)
        is MdSpan.Italic -> appendSpans(span.children, out)
        is MdSpan.Strikethrough -> appendSpans(span.children, out)
        is MdSpan.Code -> out.append(span.text)
        is MdSpan.Link -> appendSpans(span.children, out)
        is MdSpan.Image -> out.append(span.alt)
      }
    }
  }

  /** Every link contained in the document (for backlinks and link validation). */
  fun links(blocks: List<MdBlock>): List<MdSpan.Link> {
    val result = ArrayList<MdSpan.Link>()
    fun visitSpans(spans: List<MdSpan>) {
      for (span in spans) {
        when (span) {
          is MdSpan.Link -> {
            result += span
            visitSpans(span.children)
          }
          is MdSpan.Bold -> visitSpans(span.children)
          is MdSpan.Italic -> visitSpans(span.children)
          is MdSpan.Strikethrough -> visitSpans(span.children)
          else -> Unit
        }
      }
    }
    fun visitBlocks(items: List<MdBlock>) {
      for (block in items) {
        when (block) {
          is MdBlock.Heading -> visitSpans(block.spans)
          is MdBlock.Paragraph -> visitSpans(block.spans)
          is MdBlock.BulletList -> block.items.forEach { visitSpans(it.spans) }
          is MdBlock.OrderedList -> block.items.forEach { visitSpans(it.spans) }
          is MdBlock.Quote -> visitBlocks(block.blocks)
          is MdBlock.Table -> {
            block.header.forEach { visitSpans(it) }
            block.rows.forEach { row -> row.forEach { visitSpans(it) } }
          }
          else -> Unit
        }
      }
    }
    visitBlocks(blocks)
    return result
  }

  /** Links found in a raw Markdown body. */
  fun linksIn(markdown: String): List<MdSpan.Link> = links(parse(markdown))

  fun parseInline(text: String): List<MdSpan> {
    val spans = ArrayList<MdSpan>()
    val buffer = StringBuilder()
    fun flush() {
      if (buffer.isNotEmpty()) {
        spans += MdSpan.Text(buffer.toString())
        buffer.clear()
      }
    }
    var i = 0
    while (i < text.length) {
      val c = text[i]

      // Backslash escapes
      if (c == '\\' && i + 1 < text.length && !text[i + 1].isLetterOrDigit()) {
        buffer.append(text[i + 1])
        i += 2
        continue
      }

      // Image ![alt](src)
      if (c == '!' && i + 1 < text.length && text[i + 1] == '[') {
        val close = text.indexOf(']', i + 2)
        if (close > 0 && close + 1 < text.length && text[close + 1] == '(') {
          val end = text.indexOf(')', close + 2)
          if (end > 0) {
            flush()
            spans += MdSpan.Image(text.substring(i + 2, close), text.substring(close + 2, end).trim())
            i = end + 1
            continue
          }
        }
      }

      // Wiki link [[Target|Label]]
      if (c == '[' && i + 1 < text.length && text[i + 1] == '[') {
        val end = text.indexOf("]]", i + 2)
        if (end > 0) {
          val inner = text.substring(i + 2, end)
          val target = inner.substringBefore('|').trim()
          val label = inner.substringAfter('|', target).trim()
          if (target.isNotEmpty()) {
            flush()
            spans += MdSpan.Link(listOf(MdSpan.Text(label.ifEmpty { target })), target, LinkKind.WIKI)
            i = end + 2
            continue
          }
        }
      }

      // Markdown link [label](target)
      if (c == '[') {
        val close = text.indexOf(']', i + 1)
        if (close > 0 && close + 1 < text.length && text[close + 1] == '(') {
          val end = text.indexOf(')', close + 2)
          if (end > 0) {
            val label = text.substring(i + 1, close)
            val target = text.substring(close + 2, end).trim()
            if (target.isNotEmpty()) {
              flush()
              val kind = if (isExternalUrl(target)) LinkKind.URL else LinkKind.NOTE
              spans += MdSpan.Link(parseInline(label), target, kind)
              i = end + 1
              continue
            }
          }
        }
      }

      // Inline code `...`
      if (c == '`') {
        val end = text.indexOf('`', i + 1)
        if (end > i + 1) {
          flush()
          spans += MdSpan.Code(text.substring(i + 1, end))
          i = end + 1
          continue
        }
      }

      // Strikethrough ~~...~~
      if (c == '~' && i + 1 < text.length && text[i + 1] == '~') {
        val end = text.indexOf("~~", i + 2)
        if (end > i + 2) {
          flush()
          spans += MdSpan.Strikethrough(parseInline(text.substring(i + 2, end)))
          i = end + 2
          continue
        }
      }

      // Bold / italic
      if (c == '*' || c == '_') {
        val double = i + 1 < text.length && text[i + 1] == c
        // Underscores inside words (snake_case) are literal text, not emphasis.
        val prevChar = if (i > 0) text[i - 1] else ' '
        val nextChar = if (i + 1 < text.length) text[i + 1] else ' '
        if (c == '_' && prevChar.isLetterOrDigit() && nextChar.isLetterOrDigit()) {
          buffer.append(c)
          i++
          continue
        }
        val marker = if (double) "$c$c" else "$c"
        val end = findClosingMarker(text, i + marker.length, marker, c == '_')
        if (end > 0) {
          val inner = parseInline(text.substring(i + marker.length, end))
          flush()
          spans += if (double) MdSpan.Bold(inner) else MdSpan.Italic(inner)
          i = end + marker.length
          continue
        }
      }

      buffer.append(c)
      i++
    }
    flush()
    return spans
  }

  private fun isBlockStart(trimmed: String): Boolean =
    FENCE.containsMatchIn(trimmed) ||
      HEADING.containsMatchIn(trimmed) ||
      DIVIDER.matches(trimmed) ||
      QUOTE.containsMatchIn(trimmed) ||
      BULLET.matches(trimmed) ||
      ORDERED.matches(trimmed)

  private fun isExternalUrl(target: String): Boolean =
    target.startsWith("http://") ||
      target.startsWith("https://") ||
      target.startsWith("mailto:") ||
      target.startsWith("#")

  private fun findClosingMarker(text: String, from: Int, marker: String, underscore: Boolean): Int {
    var pos = from
    while (true) {
      val found = text.indexOf(marker, pos)
      if (found < 0) return -1
      if (found == from) {
        pos = found + 1
        continue
      }
      if (marker.length == 1) {
        // Do not treat half of a '**' or '__' pair as italic delimiter.
        val before = if (found > 0) text[found - 1] else ' '
        val after = if (found + 1 < text.length) text[found + 1] else ' '
        if (before == marker[0] || after == marker[0]) {
          pos = found + 1
          continue
        }
        if (underscore) {
          val prev = if (found > 0) text[found - 1] else ' '
          val next = if (found + 1 < text.length) text[found + 1] else ' '
          // An underscore between two word characters is literal (snake_case).
          if (prev.isLetterOrDigit() && next.isLetterOrDigit()) {
            pos = found + 1
            continue
          }
        }
      } else {
        // For '**' skip occurrences that are part of a longer run (***).
        val after = if (found + marker.length < text.length) text[found + marker.length] else ' '
        if (after == marker[0]) {
          pos = found + marker.length
          continue
        }
      }
      return found
    }
  }

  private fun splitRow(line: String): List<String> {
    var value = line.trim()
    if (value.startsWith("|")) value = value.substring(1)
    if (value.endsWith("|")) value = value.dropLast(1)
    val cells = ArrayList<String>()
    val current = StringBuilder()
    var escaped = false
    for (c in value) {
      when {
        escaped -> {
          current.append(c)
          escaped = false
        }
        c == '\\' -> escaped = true
        c == '|' -> {
          cells += current.toString().trim()
          current.clear()
        }
        else -> current.append(c)
      }
    }
    cells += current.toString().trim()
    return cells
  }
}
