package com.pageport.notes.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownTest {

  @Test
  fun `headings paragraphs and outline`() {
    val blocks = Markdown.parse("# Title\n\nHello **world**\nstill same paragraph\n\n## Section\n\nText")
    assertEquals(4, blocks.size)
    val h1 = blocks[0] as MdBlock.Heading
    assertEquals(1, h1.level)
    assertEquals("Title", Markdown.plainText(h1.spans))
    val paragraph = blocks[1] as MdBlock.Paragraph
    assertEquals("Hello world\nstill same paragraph", Markdown.plainText(paragraph.spans))
    assertTrue(paragraph.spans.any { it is MdSpan.Bold })
    val outline = Markdown.outline(blocks)
    assertEquals(listOf(OutlineItem(1, "Title", 0), OutlineItem(2, "Section", 2)), outline)
  }

  @Test
  fun `inline formatting spans`() {
    val spans = Markdown.parseInline("a **b** *i* `code` ~~gone~~ end")
    val texts = Markdown.plainText(spans)
    assertEquals("a b i code gone end", texts)
    assertTrue(spans.any { it is MdSpan.Bold })
    assertTrue(spans.any { it is MdSpan.Italic })
    assertTrue(spans.any { it is MdSpan.Code && it.text == "code" })
    assertTrue(spans.any { it is MdSpan.Strikethrough })
  }

  @Test
  fun `links and wikilinks and images`() {
    val spans = Markdown.parseInline("See [docs](https://example.com) and [[Other note|the other]] and [local](sub/note.md) ![pic](a.png)")
    val links = collectLinks(spans)
    assertEquals(
      listOf(
        Triple("https://example.com", LinkKind.URL, "docs"),
        Triple("Other note", LinkKind.WIKI, "the other"),
        Triple("sub/note.md", LinkKind.NOTE, "local"),
      ),
      links,
    )
    val image = spans.filterIsInstance<MdSpan.Image>().single()
    assertEquals("pic", image.alt)
    assertEquals("a.png", image.src)
  }

  @Test
  fun `bullet list with tasks and ordered list`() {
    val blocks = Markdown.parse("- one\n- [ ] todo\n- [x] done\n\n1. first\n2. second")
    val bullets = blocks[0] as MdBlock.BulletList
    assertEquals(3, bullets.items.size)
    assertNull(bullets.items[0].checked)
    assertEquals(false, bullets.items[1].checked)
    assertEquals("todo", Markdown.plainText(bullets.items[1].spans))
    assertEquals(true, bullets.items[2].checked)
    val ordered = blocks[1] as MdBlock.OrderedList
    assertEquals(1, ordered.start)
    assertEquals(listOf("first", "second"), ordered.items.map { Markdown.plainText(it.spans) })
  }

  @Test
  fun `fenced code block keeps content and language`() {
    val blocks = Markdown.parse("Before\n\n```kotlin\nval x = 1\n// **not bold**\n```\n\nAfter")
    val code = blocks.filterIsInstance<MdBlock.CodeBlock>().single()
    assertEquals("kotlin", code.language)
    assertEquals("val x = 1\n// **not bold**", code.code)
    assertEquals(3, blocks.size)
  }

  @Test
  fun `quote divider and table`() {
    val md = "> quoted **text**\n> second line\n\n---\n\n| Name | Value |\n| --- | ---: |\n| a | 1 |\n| b | 2 |"
    val blocks = Markdown.parse(md)
    val quote = blocks[0] as MdBlock.Quote
    assertEquals("quoted text\nsecond line", Markdown.plainText((quote.blocks.single() as MdBlock.Paragraph).spans))
    assertEquals(MdBlock.Divider, blocks[1])
    val table = blocks[2] as MdBlock.Table
    assertEquals(listOf("Name", "Value"), table.header.map { Markdown.plainText(it) })
    assertEquals(2, table.rows.size)
    assertEquals(listOf("a", "1"), table.rows[0].map { Markdown.plainText(it) })
  }

  @Test
  fun `linksIn finds links inside lists and paragraphs`() {
    val links = Markdown.linksIn("- [[Alpha]]\n- [beta](beta.md)\n\nSee [web](https://example.org)")
    assertEquals(listOf("Alpha", "beta.md", "https://example.org"), links.map { it.target })
  }

  @Test
  fun `underscores inside words are not italics`() {
    assertEquals("my_var_name", Markdown.plainText(Markdown.parseInline("my_var_name")))
    assertEquals("x", Markdown.plainText(Markdown.parseInline("_x_")))
  }

  private fun collectLinks(spans: List<MdSpan>): List<Triple<String, LinkKind, String>> =
    spans.filterIsInstance<MdSpan.Link>().map { Triple(it.target, it.kind, Markdown.plainText(it.children)) }
}
