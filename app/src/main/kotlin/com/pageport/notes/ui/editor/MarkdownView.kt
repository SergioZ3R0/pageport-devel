package com.pageport.notes.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pageport.notes.core.Markdown
import com.pageport.notes.core.MdBlock
import com.pageport.notes.core.MdListItem
import com.pageport.notes.core.MdSpan

/** Renders the shared Markdown block model (preview mode on Android). */
@Composable
fun MarkdownView(markdown: String, modifier: Modifier = Modifier, contentPadding: PaddingValues = PaddingValues(0.dp)) {
  val blocks = remember(markdown) { Markdown.parse(markdown) }
  val colors = MaterialTheme.colorScheme
  Column(
    modifier = modifier.verticalScroll(rememberScrollState()).padding(contentPadding),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    blocks.forEach { block -> RenderBlock(block, colors) }
  }
}

@Composable
private fun RenderBlock(block: MdBlock, colors: ColorScheme) {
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
        text = buildSpans(block.spans, colors),
        style = style,
        fontWeight = FontWeight.SemiBold,
        color = colors.onSurface,
        modifier = Modifier.padding(top = if (block.level <= 2) 6.dp else 2.dp),
      )
    }
    is MdBlock.Paragraph ->
      Text(
        text = buildSpans(block.spans, colors),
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
    is MdBlock.BulletList -> ListBlock(block.items, ordered = false, start = 1, colors = colors)
    is MdBlock.OrderedList -> ListBlock(block.items, ordered = true, start = block.start, colors = colors)
    is MdBlock.Quote ->
      Row(Modifier.height(IntrinsicSize.Min)) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(colors.primary, RoundedCornerShape(2.dp)))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          block.blocks.forEach { RenderBlock(it, colors) }
        }
      }
    is MdBlock.Table -> TableBlock(block, colors)
    MdBlock.Divider -> HorizontalDivider(color = colors.outlineVariant)
  }
}

@Composable
private fun ListBlock(items: List<MdListItem>, ordered: Boolean, start: Int, colors: ColorScheme) {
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
        Text(
          text = marker,
          style = MaterialTheme.typography.bodyLarge,
          color = colors.onSurfaceVariant,
          modifier = Modifier.width(28.dp),
        )
        Text(
          text = buildSpans(item.spans, colors),
          style = MaterialTheme.typography.bodyLarge,
          color = colors.onSurface,
          modifier = Modifier.weight(1f),
        )
      }
    }
  }
}

@Composable
private fun TableBlock(table: MdBlock.Table, colors: ColorScheme) {
  val columns = maxOf(table.header.size, table.rows.maxOfOrNull { it.size } ?: 0)
  if (columns == 0) return
  Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).border(1.dp, colors.outlineVariant, RoundedCornerShape(8.dp))) {
    Row(Modifier.fillMaxWidth().background(colors.surfaceVariant)) {
      for (column in 0 until columns) {
        Text(
          text = table.header.getOrNull(column)?.let { buildSpans(it, colors) } ?: AnnotatedString(""),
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
            text = row.getOrNull(column)?.let { buildSpans(it, colors) } ?: AnnotatedString(""),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurface,
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 6.dp),
          )
        }
      }
    }
  }
}

private fun buildSpans(spans: List<MdSpan>, colors: ColorScheme): AnnotatedString =
  buildAnnotatedString { appendSpans(spans, colors) }

private fun AnnotatedString.Builder.appendSpans(spans: List<MdSpan>, colors: ColorScheme) {
  for (span in spans) {
    when (span) {
      is MdSpan.Text -> append(span.text)
      is MdSpan.Bold -> {
        pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
        appendSpans(span.children, colors)
        pop()
      }
      is MdSpan.Italic -> {
        pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
        appendSpans(span.children, colors)
        pop()
      }
      is MdSpan.Strikethrough -> {
        pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough))
        appendSpans(span.children, colors)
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
        pushStyle(SpanStyle(color = colors.primary, textDecoration = TextDecoration.Underline))
        appendSpans(span.children, colors)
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
