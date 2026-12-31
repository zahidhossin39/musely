package com.musely.app

import com.musely.app.ui.shouldShowUpdateBanner
import com.musely.app.ui.updateCardTitle
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InAppUpdaterTest {

    private fun sampleInfo(version: String = "4.2.0") = UpdateInfo(
        version = version,
        tagName = "v$version",
        apkUrl = "https://github.com/zahidhossin39/musely/releases/download/v$version/Musely.apk",
        releaseUrl = "https://github.com/zahidhossin39/musely/releases/tag/v$version",
        releaseNotes = "Bug fixes",
        sha256Url = "https://github.com/zahidhossin39/musely/releases/download/v$version/Musely.apk.sha256",
    )

    @Test
    fun `isValidApkDownloadUrl accepts only non-empty https URLs`() {
        assertTrue(isValidApkDownloadUrl("https://github.com/zahidhossin39/musely/releases/download/v4.2.0/Musely.apk"))
        assertFalse(isValidApkDownloadUrl("http://github.com/Musely.apk"))
        assertFalse(isValidApkDownloadUrl("https://"))
        assertFalse(isValidApkDownloadUrl("file:///sdcard/Musely.apk"))
        assertFalse(isValidApkDownloadUrl("   "))
    }

    @Test
    fun `sanitizeApkFileName strips path separators and prefixes`() {
        assertEquals("musely-4.2.0.apk", sanitizeApkFileName("v4.2.0"))
        assertEquals("musely-4.2.0-rc.1.apk", sanitizeApkFileName("4.2.0-rc.1"))
        assertEquals("musely-1_2_3.apk", sanitizeApkFileName("../1/2/3"))
        assertEquals("musely-latest.apk", sanitizeApkFileName("   "))
    }

    @Test
    fun `parseExpectedSha256 handles sha256sum output and rejects invalid hashes`() {
        val hex = "A".repeat(64)
        assertEquals("a".repeat(64), parseExpectedSha256("$hex  Musely.apk\n"))
        assertEquals("a".repeat(64), parseExpectedSha256("  ${"a".repeat(64)} *musely-4.2.0.apk"))
        assertEquals("a".repeat(64), parseExpectedSha256("a".repeat(64)))
        assertNull(parseExpectedSha256(""))
        assertNull(parseExpectedSha256("not-a-hash"))
        assertNull(parseExpectedSha256("a".repeat(63)))
        assertNull(parseExpectedSha256("g".repeat(64)))
    }

    @Test
    fun `computeSha256Hex and sha256Matches verify real file contents`() {
        val temp = Files.createTempFile("musely-sha-test", ".apk").toFile()
        try {
            temp.writeText("abc", Charsets.US_ASCII)
            val expected = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
            val actual = computeSha256Hex(temp)
            assertEquals(expected, actual)
            assertTrue(sha256Matches(expected.uppercase(), actual))
            assertFalse(sha256Matches("0".repeat(64), actual))
            assertFalse(sha256Matches(null, actual))
        } finally {
            temp.delete()
        }
    }

    @Test
    fun `formatUpdateByteProgress formats determinate and unknown sizes`() {
        assertEquals("Starting…", formatUpdateByteProgress(0L, -1L))
        assertEquals("2.0 MB", formatUpdateByteProgress(2L * 1024L * 1024L, -1L))
        assertEquals(
            "5.0 MB / 10.0 MB · 50%",
            formatUpdateByteProgress(5L * 1024L * 1024L, 10L * 1024L * 1024L),
        )
        assertEquals(
            "12.0 MB / 10.0 MB · 100%",
            formatUpdateByteProgress(12L * 1024L * 1024L, 10L * 1024L * 1024L),
        )
    }

    @Test
    fun `shouldAutoResumeInstall triggers only when returning with permission granted`() {
        val info = sampleInfo()
        val needsPerm = UpdateInstallState.NeedsPermission(info, "musely-4.2.0.apk")
        assertTrue(shouldAutoResumeInstall(needsPerm, awaitingPermissionReturn = true, canInstallPackages = true))
        assertFalse(shouldAutoResumeInstall(needsPerm, awaitingPermissionReturn = false, canInstallPackages = true))
        assertFalse(shouldAutoResumeInstall(needsPerm, awaitingPermissionReturn = true, canInstallPackages = false))
        assertFalse(
            shouldAutoResumeInstall(UpdateInstallState.Idle, awaitingPermissionReturn = true, canInstallPackages = true),
        )
    }

    @Test
    fun `cleanupStaleUpdateFiles deletes partial and old APKs while keeping newer or preserved`() {
        val dir = Files.createTempDirectory("musely-updates-test").toFile()
        try {
            val partial = File(dir, "musely-4.2.0.apk.part").apply { writeText("x") }
            val sameVersion = File(dir, "musely-4.1.0.apk").apply { writeText("x") }
            val older = File(dir, "musely-4.0.0.apk").apply { writeText("x") }
            val newer = File(dir, "musely-4.2.0.apk").apply { writeText("x") }
            val junk = File(dir, "random.bin").apply { writeText("x") }

            cleanupStaleUpdateFiles(dir, installedVersion = "4.1.0")

            assertFalse(partial.exists())
            assertFalse(sameVersion.exists())
            assertFalse(older.exists())
            assertFalse(junk.exists())
            assertTrue(newer.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `shouldShowUpdateBanner and updateCardTitle reflect updater states`() {
        val info = sampleInfo("4.2.0")
        val available = UpdateStatus.Available(info)

        assertTrue(shouldShowUpdateBanner(available, UpdateInstallState.Idle, dismissedVersion = null))
        assertFalse(shouldShowUpdateBanner(available, UpdateInstallState.Idle, dismissedVersion = "4.2.0"))
        assertTrue(
            shouldShowUpdateBanner(
                available,
                UpdateInstallState.Downloading(info, 10L, 100L),
                dismissedVersion = "4.2.0",
            ),
        )
        assertTrue(
            shouldShowUpdateBanner(
                available,
                UpdateInstallState.Verifying(info),
                dismissedVersion = "4.2.0",
            ),
        )
        assertFalse(shouldShowUpdateBanner(UpdateStatus.UpToDate("4.1.0"), UpdateInstallState.Idle, null))

        assertEquals("Downloading update", updateCardTitle(available, UpdateInstallState.Downloading(info, 1, 2)))
        assertEquals("Verifying download", updateCardTitle(available, UpdateInstallState.Verifying(info)))
        assertEquals(
            "Permission needed",
            updateCardTitle(available, UpdateInstallState.NeedsPermission(info, "musely-4.2.0.apk")),
        )
        assertEquals(
            "Ready in installer",
            updateCardTitle(available, UpdateInstallState.ReadyToInstall(info, "musely-4.2.0.apk")),
        )
        assertEquals("Update failed", updateCardTitle(available, UpdateInstallState.Error(info, "boom")))
        assertEquals("Update available", updateCardTitle(available, UpdateInstallState.Idle))
    }
}
