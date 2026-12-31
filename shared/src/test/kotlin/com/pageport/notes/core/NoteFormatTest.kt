package com.pageport.notes.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteFormatTest {

  @Test
  fun `encode and decode round trip`() {
    val original = NoteDocument(
      id = "550e8400-e29b-41d4-a716-446655440000",
      title = "Lista de la compra",
      body = "Leche, huevos, pan\n\n- yogur\n- café",
      createdAt = 1_700_000_000_000L,
      updatedAt = 1_700_000_500_000L,
    )

    val text = NoteFormat.encode(original)

    assertTrue(text.startsWith("---\nid: 550e8400-e29b-41d4-a716-446655440000\n"))
    assertTrue(text.contains("title: \"Lista de la compra\""))
    assertTrue(text.contains("created: 2023-11-14T22:13:20Z"))
    assertEquals(original, NoteFormat.decode(text))
  }

  @Test
  fun `task status round trips and is omitted for regular notes`() {
    val task = NoteDocument(
      id = "task-1",
      title = "Revisar nodo3",
      body = "Detalles",
      createdAt = 1_700_000_000_000L,
      updatedAt = 1_700_000_500_000L,
      tags = listOf("work"),
      status = TaskStatus.IN_PROGRESS,
    )
    val text = NoteFormat.encode(task)
    assertTrue(text.contains("\nstatus: in-progress\n"))
    assertEquals(task, NoteFormat.decode(text))

    val plain = task.copy(status = "")
    assertTrue(!NoteFormat.encode(plain).contains("status:"))
    assertEquals("", NoteFormat.decode(NoteFormat.encode(plain))!!.status)
  }

  @Test
  fun `status is normalized from aliases and recovered from collapsed front matter`() {
    assertEquals(TaskStatus.TODO, TaskStatus.normalize("Todo"))
    assertEquals(TaskStatus.IN_PROGRESS, TaskStatus.normalize("in_progress"))
    assertEquals(TaskStatus.IN_PROGRESS, TaskStatus.normalize("in progress"))
    assertEquals(TaskStatus.ON_HOLD, TaskStatus.normalize("on hold"))
    assertEquals(TaskStatus.ON_HOLD, TaskStatus.normalize("blocked"))
    assertEquals(TaskStatus.DONE, TaskStatus.normalize("completed"))
    assertEquals("", TaskStatus.normalize("random"))
    assertEquals("", TaskStatus.normalize(null))

    val collapsed =
      "id: b1348559-7ab0-423f-8b36-f11dd7482458 title: \"Tarea\" created: 2026-12-28T19:50:25Z " +
        "updated: 2026-12-28T19:51:31Z status: on-hold\n\nCuerpo"
    val decoded = NoteFormat.decode(collapsed)!!
    assertEquals(TaskStatus.ON_HOLD, decoded.status)
    assertEquals("Cuerpo", decoded.body)
  }

  @Test
  fun `tricky titles survive quoting`() {
    val original = NoteDocument(
      id = "id-1",
      title = "Día 1: \"citas\" y \\ barras # hashtag",
      body = "cuerpo",
      createdAt = 1_700_000_000_000L,
      updatedAt = 1_700_000_000_000L,
    )

    val decoded = NoteFormat.decode(NoteFormat.encode(original))

    assertEquals(original.title, decoded!!.title)
    assertEquals("cuerpo", decoded.body)
  }

  @Test
  fun `empty title and body are preserved`() {
    val original = NoteDocument("id-2", "", "", 1_700_000_000_000L, 1_700_000_000_000L)
    val decoded = NoteFormat.decode(NoteFormat.encode(original))!!
    assertEquals("", decoded.title)
    assertEquals("", decoded.body)
  }

  @Test
  fun `body with markdown horizontal rules survives`() {
    val body = "Arriba\n\n---\n\nDebajo\n---\nfin"
    val original = NoteDocument("id-3", "Reglas", body, 1_700_000_000_000L, 1_700_000_000_000L)
    assertEquals(body, NoteFormat.decode(NoteFormat.encode(original))!!.body)
  }

  @Test
  fun `crlf input is handled`() {
    val text = "---\r\nid: abc\r\ntitle: \"Hola\"\r\ncreated: 2023-11-14T22:13:20Z\r\nupdated: 2023-11-14T22:13:20Z\r\n---\r\n\r\nCuerpo\r\nlinea 2"
    val decoded = NoteFormat.decode(text)!!
    assertEquals("abc", decoded.id)
    assertEquals("Hola", decoded.title)
    assertEquals("Cuerpo\nlinea 2", decoded.body)
  }

  @Test
  fun `bom and crlf do not change content hash`() {
    val text = NoteFormat.encode(NoteDocument("id-4", "Nota", "Cuerpo\nlinea 2", 1_700_000_000_000L, 1_700_000_000_000L))
    val windows = "\uFEFF" + text.replace("\n", "\r\n")
    assertEquals(textHash(text), textHash(windows))
    val decoded = NoteFormat.decode(windows)!!
    assertEquals("id-4", decoded.id)
    assertEquals("Nota", decoded.title)
    assertEquals("Cuerpo\nlinea 2", decoded.body)
  }

  @Test
  fun `front matter collapsed into one line by Drive editor is recovered`() {
    val text =
      "id: b1348559-7ab0-423f-8b36-f11dd7482458 title: \"Nota de prueba\" " +
        "created: 2026-12-28T19:50:25.342Z updated: 2026-12-28T19:51:31.787Z\n\n" +
        "Nota de prueba a ver si funciona bien, cambio desde drive\nsegunda linea"
    val decoded = NoteFormat.decode(text)!!
    assertEquals("b1348559-7ab0-423f-8b36-f11dd7482458", decoded.id)
    assertEquals("Nota de prueba", decoded.title)
    assertEquals("Nota de prueba a ver si funciona bien, cambio desde drive\nsegunda linea", decoded.body)
    assertTrue(decoded.updatedAt > decoded.createdAt)
    assertEquals(1_798_487_491_787L, decoded.updatedAt)
  }

  @Test
  fun `collapsed front matter followed by a horizontal rule is recovered`() {
    val text =
      "id: b1348559-7ab0-423f-8b36-f11dd7482458 title: \"Nota\" created: 2026-12-28T19:50:25Z " +
        "updated: 2026-12-28T19:51:31Z\n---\n\nCuerpo editado desde Drive"
    val decoded = NoteFormat.decode(text)!!
    assertEquals("b1348559-7ab0-423f-8b36-f11dd7482458", decoded.id)
    assertEquals("Nota", decoded.title)
    assertEquals("Cuerpo editado desde Drive", decoded.body)
  }

  @Test
  fun `tags round trip and normalization`() {
    val original =
      NoteDocument(
        id = "id-tags",
        title = "API docs",
        body = "Body",
        createdAt = 1_700_000_000_000L,
        updatedAt = 1_700_000_000_000L,
        tags = listOf("docs", "api", "v1.2"),
      )
    val text = NoteFormat.encode(original)
    assertTrue(text.contains("tags: [\"docs\", \"api\", \"v1.2\"]"))
    assertEquals(listOf("docs", "api", "v1.2"), NoteFormat.decode(text)!!.tags)
    assertEquals(original, NoteFormat.decode(text))
  }

  @Test
  fun `notes without tags stay valid and write no tags line`() {
    val plain = NoteDocument("id-plain", "Note", "Body", 1_700_000_000_000L, 1_700_000_000_000L)
    val text = NoteFormat.encode(plain)
    assertTrue(!text.contains("tags:"))
    assertTrue(NoteFormat.decode(text)!!.tags.isEmpty())
    val legacy = "---\nid: abc\ntitle: \"Old\"\ncreated: 2023-11-14T22:13:20Z\nupdated: 2023-11-14T22:13:20Z\n---\n\nText"
    assertTrue(NoteFormat.decode(legacy)!!.tags.isEmpty())
  }

  @Test
  fun `tag text parsing strips hashes and deduplicates`() {
    assertEquals(listOf("docs", "api", "v2"), NoteFormat.parseTagsText(" docs, #API, api, , v2 "))
    assertEquals(listOf("my-tag"), NoteFormat.parseTagsText("#my tag"))
  }

  @Test
  fun `collapsed front matter with tags is recovered`() {
    val text = "id: b1348559-7ab0-423f-8b36-f11dd7482458 title: \"Nota\" created: 2026-12-28T19:50:25Z updated: 2026-12-28T19:51:31Z tags: [\"docs\", \"api\"]\n\nCuerpo"
    val decoded = NoteFormat.decode(text)!!
    assertEquals("Nota", decoded.title)
    assertEquals("Cuerpo", decoded.body)
    assertEquals(listOf("docs", "api"), decoded.tags)
  }

  @Test
  fun `plain text without front matter is rejected`() {
    assertNull(NoteFormat.decode("Solo texto plano\nsin cabecera"))
  }

  @Test
  fun `slugify removes accents and symbols`() {
    assertEquals("lista-de-la-compra", NoteFormat.slug("  Lista de la compra!! "))
    assertEquals("resumen-anual-2026", NoteFormat.slug("Resumen anual 2026"))
    assertEquals("nota", NoteFormat.slug("¿¿¡¡¡"))
    assertEquals("nota", NoteFormat.slug(""))
  }

  @Test
  fun `file name includes slug and short id`() {
    val doc = NoteDocument("550e8400-e29b-41d4-a716-446655440000", "Lista de la compra", "", 0, 0)
    assertEquals("lista-de-la-compra-550e8400.md", NoteFormat.fileName(doc))
  }
}
