package com.pageport.notes.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {

  @Test
  fun `version comparison handles v prefix, missing parts and multi-digit numbers`() {
    assertTrue(UpdateChecker.compareVersions("v0.11.0", "0.10.1") > 0)
    assertTrue(UpdateChecker.compareVersions("0.10.0", "0.9.9") > 0)
    assertTrue(UpdateChecker.compareVersions("1.0", "0.99.99") > 0)
    assertTrue(UpdateChecker.compareVersions("0.10.10", "0.10.2") > 0)
    assertEquals(0, UpdateChecker.compareVersions("v0.10.1", "0.10.1"))
    assertEquals(0, UpdateChecker.compareVersions("0.10", "0.10.0"))
    assertTrue(UpdateChecker.compareVersions("0.10.1", "0.11.0") < 0)
    assertEquals("0.11.0", UpdateChecker.normalizeVersion(" v0.11.0-beta.1 "))
  }

  @Test
  fun `skip this release hides it until a newer one appears`() {
    assertTrue(UpdateChecker.shouldOfferUpdate("0.11.0", "0.10.1", null))
    assertTrue(UpdateChecker.shouldOfferUpdate("v0.11.0", "0.10.1", ""))
    // Skipping 0.11.0 hides it...
    assertFalse(UpdateChecker.shouldOfferUpdate("0.11.0", "0.10.1", "0.11.0"))
    assertFalse(UpdateChecker.shouldOfferUpdate("v0.11.0", "0.10.1", "0.11.0"))
    // ...but 0.12.0 is offered again (even though an older skip is stored).
    assertTrue(UpdateChecker.shouldOfferUpdate("0.12.0", "0.10.1", "0.11.0"))
    // And it is never offered when it is not newer than the installed version.
    assertFalse(UpdateChecker.shouldOfferUpdate("0.10.1", "0.10.1", null))
    assertFalse(UpdateChecker.shouldOfferUpdate("0.9.0", "0.10.1", null))
  }

  @Test
  fun `availableUpdate only returns newer releases`() {
    val latest = AvailableUpdate("0.11.0", "v0.11.0", "Pageport 0.11.0", "https://github.com/SergioZ3R0/pageport/releases/tag/v0.11.0")
    val check = UpdateCheck(latest)
    assertNotNull(check.availableUpdate("0.10.1"))
    assertNull(check.availableUpdate("0.11.0"))
    assertNull(check.availableUpdate("0.12.0"))
    assertNull(UpdateCheck(failed = true).availableUpdate("0.10.1"))
  }

  @Test
  fun `parseReleaseJson extracts tag, name, release url and assets and rejects invalid payloads`() {
    val update =
      UpdateChecker.parseReleaseJson(
        """{"tag_name":"v0.11.0","name":"Pageport 0.11.0","html_url":"https://github.com/SergioZ3R0/pageport/releases/tag/v0.11.0","draft":false,"prerelease":false,"assets":[{"name":"pageport-0.11.0.apk","browser_download_url":"https://example.com/pageport-0.11.0.apk","size":1234},{"name":"","browser_download_url":"ignored"}]}"""
      )
    assertNotNull(update)
    assertEquals("0.11.0", update!!.version)
    assertEquals("v0.11.0", update.tagName)
    assertEquals("Pageport 0.11.0", update.releaseName)
    assertEquals("https://github.com/SergioZ3R0/pageport/releases/tag/v0.11.0", update.releaseUrl)
    assertEquals(1, update.assets.size)
    assertEquals("pageport-0.11.0.apk", update.assets.single().name)
    assertEquals("https://example.com/pageport-0.11.0.apk", update.assets.single().downloadUrl)
    assertEquals(1234L, update.assets.single().size)

    assertNull(UpdateChecker.parseReleaseJson("""{"message":"Not Found"}"""))
    assertNull(UpdateChecker.parseReleaseJson("not json"))
  }

  @Test
  fun `apkAsset selects the devel or stable APK from release assets`() {
    val update =
      AvailableUpdate(
        "1.2.0",
        "v1.2.0",
        "Pageport 1.2.0",
        "https://example.com/release",
        listOf(
          UpdateAsset("pageport-1.2.0-windows-amd64.zip", "https://example.com/win.zip"),
          UpdateAsset("pageport-devel-1.2.0.apk", "https://example.com/devel.apk"),
          UpdateAsset("pageport-1.2.0.apk", "https://example.com/stable.apk"),
          UpdateAsset("SHA256SUMS", "https://example.com/SHA256SUMS"),
        ),
      )
    assertEquals("https://example.com/devel.apk", UpdateChecker.apkAsset(update, devel = true)?.downloadUrl)
    assertEquals("https://example.com/stable.apk", UpdateChecker.apkAsset(update, devel = false)?.downloadUrl)
    assertNull(UpdateChecker.apkAsset(update.copy(assets = listOf(UpdateAsset("a.zip", "u"))), devel = true))
  }
}
