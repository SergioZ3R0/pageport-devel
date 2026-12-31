package com.pageport.notes.desktop

import com.pageport.notes.core.AvailableUpdate
import com.pageport.notes.core.UpdateAsset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DesktopUpdaterTest {
  private val update =
    AvailableUpdate(
      version = "1.2.0",
      tagName = "v1.2.0",
      releaseName = "Pageport 1.2.0 (devel)",
      releaseUrl = "https://example.com/release",
      assets =
        listOf(
          UpdateAsset("pageport-devel-1.2.0-windows-amd64.zip", "https://example.com/win.zip"),
          UpdateAsset("pageport-devel-1.2.0-windows-amd64.msi", "https://example.com/win.msi"),
          UpdateAsset("pageport-devel-1.2.0-linux-amd64.zip", "https://example.com/linux.zip"),
          UpdateAsset("pageport-devel-1.2.0-linux-arm64.zip", "https://example.com/linux-arm.zip"),
          UpdateAsset("pageport-devel_1.2.0_amd64.deb", "https://example.com/app.deb"),
          UpdateAsset("pageport-devel-1.2.0-1.x86_64.rpm", "https://example.com/app.rpm"),
          UpdateAsset("pageport-devel-1.2.0-darwin-amd64.zip", "https://example.com/mac.zip"),
          UpdateAsset("pageport-devel-1.2.0-darwin-arm64.zip", "https://example.com/mac-arm.zip"),
          UpdateAsset("pageport-devel-1.2.0.apk", "https://example.com/app.apk"),
          UpdateAsset("SHA256SUMS", "https://example.com/SHA256SUMS"),
        ),
    )

  @Test
  fun `windows installed builds pick MSI and portable builds pick zip`() {
    val installed = DesktopUpdater.selectTarget(update, osName = "Windows 11", arch = "amd64", installed = true)
    assertEquals(DesktopPackageKind.WINDOWS_MSI, installed?.kind)
    assertEquals("https://example.com/win.msi", installed?.asset?.downloadUrl)

    val portable = DesktopUpdater.selectTarget(update, osName = "Windows 11", arch = "amd64", installed = false)
    assertEquals(DesktopPackageKind.WINDOWS_ZIP, portable?.kind)
    assertEquals("https://example.com/win.zip", portable?.asset?.downloadUrl)
  }

  @Test
  fun `linux picks deb rpm or portable zip based on install method architecture and distro`() {
    val deb = DesktopUpdater.selectTarget(update, osName = "Linux", arch = "amd64", installed = true, debDistro = true)
    assertEquals(DesktopPackageKind.LINUX_DEB, deb?.kind)
    val rpm = DesktopUpdater.selectTarget(update, osName = "Linux", arch = "amd64", installed = true, debDistro = false)
    assertEquals(DesktopPackageKind.LINUX_RPM, rpm?.kind)
    val portable = DesktopUpdater.selectTarget(update, osName = "Linux", arch = "amd64", installed = false, debDistro = true)
    assertEquals(DesktopPackageKind.LINUX_ZIP, portable?.kind)
    assertEquals("https://example.com/linux.zip", portable?.asset?.downloadUrl)
    val arm = DesktopUpdater.selectTarget(update, osName = "Linux", arch = "aarch64", installed = true, debDistro = true)
    assertEquals("https://example.com/linux-arm.zip", arm?.asset?.downloadUrl)
  }

  @Test
  fun `macOS picks the matching Intel or Apple Silicon app archive`() {
    val intel = DesktopUpdater.selectTarget(update, osName = "Mac OS X", arch = "x86_64", installed = true)
    assertEquals("https://example.com/mac.zip", intel?.asset?.downloadUrl)
    val apple = DesktopUpdater.selectTarget(update, osName = "Mac OS X", arch = "aarch64", installed = true)
    assertEquals("https://example.com/mac-arm.zip", apple?.asset?.downloadUrl)
    assertNull(DesktopUpdater.selectTarget(update, osName = "Unknown OS", arch = "amd64", installed = true))
  }
}
