package com.example

import com.example.security.SourcePlatform
import com.example.security.UrlSecurityValidator
import com.example.security.UrlValidationResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class UrlSecurityValidatorTest {

    @Test
    fun blocksUnsafeSchemesAndPrivateIps() {
        assertTrue(UrlSecurityValidator.validateUrl("javascript:alert(1)") is UrlValidationResult.Blocked)
        assertTrue(UrlSecurityValidator.validateUrl("file:///etc/passwd") is UrlValidationResult.Blocked)
        assertTrue(UrlSecurityValidator.validateUrl("https://127.0.0.1/admin") is UrlValidationResult.Blocked)
        assertTrue(UrlSecurityValidator.validateUrl("https://169.254.169.254/latest/meta-data") is UrlValidationResult.Blocked)
        assertTrue(UrlSecurityValidator.validateUrl("https://192.168.1.10/video.mp4") is UrlValidationResult.Blocked)
        assertTrue(UrlSecurityValidator.validateUrl("https://172.16.0.5/file") is UrlValidationResult.Blocked)
        assertTrue(UrlSecurityValidator.validateUrl("http://example.com/a.mp4", blockCleartextHttp = true) is UrlValidationResult.Blocked)
    }

    @Test
    fun stripsTrackingParametersAndClassifiesPlatforms() {
        val xRes = UrlSecurityValidator.validateUrl("https://x.com/user/status/123456?s=20&t=abc&utm_source=share")
        assertTrue(xRes is UrlValidationResult.Valid)
        val xValid = xRes as UrlValidationResult.Valid
        assertEquals(SourcePlatform.X_TWITTER, xValid.platform)
        assertEquals("https://x.com/user/status/123456", xValid.sanitizedUrl)
        assertEquals(3, xValid.trackingParamsRemoved)

        val ytRes = UrlSecurityValidator.validateUrl("https://youtu.be/dQw4w9WgXcQ?si=track123&t=42")
        assertTrue(ytRes is UrlValidationResult.Valid)
        val ytValid = ytRes as UrlValidationResult.Valid
        assertEquals(SourcePlatform.YOUTUBE, ytValid.platform)
        assertEquals("https://youtu.be/dQw4w9WgXcQ?t=42", ytValid.sanitizedUrl)
        assertEquals("dQw4w9WgXcQ", UrlSecurityValidator.extractYouTubeVideoId(ytValid.sanitizedUrl))

        val lineRes = UrlSecurityValidator.validateUrl("https://line.me/R/ti/p/demo?utm_medium=social")
        assertTrue(lineRes is UrlValidationResult.Valid)
        assertEquals(SourcePlatform.LINE, (lineRes as UrlValidationResult.Valid).platform)
    }

    @Test
    fun sanitizesDangerousFilenamesAndConfinesPaths() {
        val apkName = UrlSecurityValidator.sanitizeFileName("../../evil.apk")
        assertTrue(apkName.endsWith(".blocked"))
        assertFalse(apkName.contains(".."))
        assertTrue(UrlSecurityValidator.isDangerousExtension(apkName))

        val baseDir = File(System.getProperty("java.io.tmpdir"), "clipvault_test_dir").apply { mkdirs() }
        val resolved = UrlSecurityValidator.resolveConfinedFile(baseDir, "../outside/video.mp4")
        assertNotNull(resolved)
        assertTrue(resolved!!.canonicalPath.startsWith(baseDir.canonicalPath + File.separator))
        assertNull(UrlSecurityValidator.extractFirstUrl("no url here"))
        assertEquals(
            "https://x.com/test/status/1",
            UrlSecurityValidator.extractFirstUrl("動画を見て！ https://x.com/test/status/1)")
        )
    }
}
