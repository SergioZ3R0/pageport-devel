package com.pageport.notes.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pageport.notes.core.LinkKind
import com.pageport.notes.core.MdBlock
import com.pageport.notes.core.MdListItem
import com.pageport.notes.core.MdSpan

/**
 * Renders the shared Markdown block model as native Compose UI (no WebView), themed with the
 * active Pageport palette and with clickable links (URLs, relative `.md` notes, `[[wiki]]`).
 */
@Composable
fun MarkdownPreview(
  blocks: List<MdBlock>,
  listState: LazyListState,
  onLink: (LinkKind, String) -> Unit,
  modifier: Modifier = Modifier,
) {
  LazyColumn(
    state = listState,
    modifier = modifier,
    contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 32.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    itemsIndexed(blocks) { _, block -> RenderBlock(block, onLink) }
  }
}

@Composable
private fun RenderBlock(block: MdBlock, onLink: (LinkKind, String) -> Unit) {
  val colors = MaterialTheme.colorScheme
  when (block) {
    is MdBlock.Heading -> {
      val style =
        when (block.level) {
          1 -> MaterialTheme.typography.headlineSmall
          2 -> MaterialTheme.typography.titleLarge
          3 -> MaterialTheme.typography.titleMedium
          else -> MaterialTheme.typography.titleSmall
        }
      Text(
        text = buildSpans(block.spans, colors, onLink),
        style = style,
        fontWeight = FontWeight.SemiBold,
        color = colors.onSurface,
        modifier = Modifier.padding(top = if (block.level <= 2) 6.dp else 2.dp),
      )
    }
    is MdBlock.Paragraph ->
      Text(
        text = buildSpans(block.spans, colors, onLink),
        style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 23.sp),
        color = colors.onSurface,
      )
    is MdBlock.CodeBlock ->
      Surface(color = colors.surfaceVariant, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
        Text(
          text = block.code,
          fontFamily = FontFamily.Monospace,
          fontSize = 13.sp,
          lineHeight = 18.sp,
          color = colors.onSurface,
          modifier = Modifier.horizontalScroll(rememberScrollState()).padding(12.dp),
        )
      }
    is MdBlock.BulletList -> ListBlock(block.items, ordered = false, start = 1, onLink = onLink)
    is MdBlock.OrderedList -> ListBlock(block.items, ordered = true, start = block.start, onLink = onLink)
    is MdBlock.Quote ->
      Row(Modifier.height(IntrinsicSize.Min)) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(colors.primary, RoundedCornerShape(2.dp)))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          block.blocks.forEach { child -> RenderBlock(child, onLink) }
        }
      }
    is MdBlock.Table -> TableBlock(block, onLink)
    MdBlock.Divider -> HorizontalDivider(color = colors.outlineVariant)
  }
}

@Composable
private fun ListBlock(items: List<MdListItem>, ordered: Boolean, start: Int, onLink: (LinkKind, String) -> Unit) {
  val colors = MaterialTheme.colorScheme
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    items.forEachIndexed { index, item ->
      Row(verticalAlignment = Alignment.Top) {
        val marker =
          when {
            item.checked == true -> "☑"
            item.checked == false -> "☐"
            ordered -> "${start + index}."
            else -> "•"
          }
        Text(marker, style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant, modifier = Modifier.width(28.dp))
        Text(
          text = buildSpans(item.spans, colors, onLink),
          style = MaterialTheme.typography.bodyLarge,
          color = colors.onSurface,
          modifier = Modifier.weight(1f),
        )
      }
    }
  }
}

@Composable
private fun TableBlock(table: MdBlock.Table, onLink: (LinkKind, String) -> Unit) {
  val colors = MaterialTheme.colorScheme
  val columns = maxOf(table.header.size, table.rows.maxOfOrNull { it.size } ?: 0)
  if (columns == 0) return
  Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).border(1.dp, colors.outlineVariant, RoundedCornerShape(8.dp))) {
    Row(Modifier.fillMaxWidth().background(colors.surfaceVariant)) {
      for (column in 0 until columns) {
        Text(
          text = table.header.getOrNull(column)?.let { buildSpans(it, colors, onLink) } ?: AnnotatedString(""),
          style = MaterialTheme.typography.bodySmall,
          fontWeight = FontWeight.SemiBold,
          color = colors.onSurface,
          modifier = Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 6.dp),
        )
      }
    }
    table.rows.forEach { row ->
      HorizontalDivider(color = colors.outlineVariant)
      Row(Modifier.fillMaxWidth()) {
        for (column in 0 until columns) {
          Text(
            text = row.getOrNull(column)?.let { buildSpans(it, colors, onLink) } ?: AnnotatedString(""),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurface,
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 6.dp),
          )
        }
      }
    }
  }
}

private fun buildSpans(spans: List<MdSpan>, colors: ColorScheme, onLink: (LinkKind, String) -> Unit): AnnotatedString =
  buildAnnotatedString { appendSpans(spans, colors, onLink) }

private fun AnnotatedString.Builder.appendSpans(
  spans: List<MdSpan>,
  colors: ColorScheme,
  onLink: (LinkKind, String) -> Unit,
) {
  for (span in spans) {
    when (span) {
      is MdSpan.Text -> append(span.text)
      is MdSpan.Bold -> {
        pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
        appendSpans(span.children, colors, onLink)
        pop()
      }
      is MdSpan.Italic -> {
        pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
        appendSpans(span.children, colors, onLink)
        pop()
      }
      is MdSpan.Strikethrough -> {
        pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough))
        appendSpans(span.children, colors, onLink)
        pop()
      }
      is MdSpan.Code -> {
        pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = colors.surfaceVariant, color = colors.onSurface))
        append(" ")
        append(span.text)
        append(" ")
        pop()
      }
      is MdSpan.Link -> {
        val link =
          LinkAnnotation.Clickable(
            tag = "${span.kind.name}:${span.target}",
            styles = TextLinkStyles(style = SpanStyle(color = colors.primary, textDecoration = TextDecoration.Underline)),
            linkInteractionListener = { onLink(span.kind, span.target) },
          )
        pushLink(link)
        appendSpans(span.children, colors, onLink)
        pop()
      }
      is MdSpan.Image -> {
        pushStyle(SpanStyle(color = colors.onSurfaceVariant, fontStyle = FontStyle.Italic))
        append("[image: ${span.alt.ifBlank { span.src }}]")
        pop()
      }
    }
  }
}
