package com.example.media

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import com.example.security.SourcePlatform
import com.example.security.UrlSecurityValidator
import com.example.security.UrlValidationResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.util.concurrent.TimeUnit

enum class MediaKind(val label: String) {
    VIDEO("動画"),
    AUDIO("音声"),
    IMAGE("画像"),
    DOCUMENT("ファイル"),
    WEB_PAGE("Webリンク")
}

sealed class ResolvedMedia {
    data class Playable(
        val title: String,
        val playbackUri: Uri,
        val isRemote: Boolean,
        val sourceUrl: String,
        val platform: SourcePlatform,
        val mediaKind: MediaKind,
        val mimeType: String,
        val fileSizeBytes: Long = 0L,
        val thumbnailUrl: String? = null
    ) : ResolvedMedia()

    data class YouTubeLink(val cleanUrl: String) : ResolvedMedia()

    data class WebLink(
        val title: String,
        val cleanUrl: String,
        val platform: SourcePlatform,
        val thumbnailUrl: String? = null
    ) : ResolvedMedia()

    data class Error(val reason: String) : ResolvedMedia()
}

object MediaResolver {

    private const val MAX_HTML_PEEK_BYTES = 512L * 1024L
    private const val MAX_REDIRECTS = 4

    val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    suspend fun resolveContentUri(
        context: Context,
        uri: Uri,
        declaredMimeType: String? = null
    ): ResolvedMedia = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val mime = (declaredMimeType ?: resolver.getType(uri) ?: "application/octet-stream").lowercase()
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime.substringBefore(';')) ?: "mp4"
        val rawName = queryDisplayName(resolver, uri) ?: "shared_${System.currentTimeMillis()}.$ext"
        val safeName = UrlSecurityValidator.sanitizeFileName(rawName, ext)
        val size = queryFileSize(resolver, uri)
        val kind = inferMediaKind(mime, safeName)

        ResolvedMedia.Playable(
            title = safeName,
            playbackUri = uri,
            isRemote = false,
            sourceUrl = uri.toString(),
            platform = SourcePlatform.LOCAL_SHARE,
            mediaKind = kind,
            mimeType = mime.substringBefore(';').ifBlank { "application/octet-stream" },
            fileSizeBytes = size
        )
    }

    suspend fun resolveSharedTextOrUrl(rawInput: String): ResolvedMedia = withContext(Dispatchers.IO) {
        val extracted = UrlSecurityValidator.extractFirstUrl(rawInput)
            ?: return@withContext ResolvedMedia.Error("有効なURLが見つかりませんでした")

        val check = UrlSecurityValidator.validateUrl(
            rawUrl = extracted,
            blockCleartextHttp = true,
            stripTrackingParams = true,
            resolveDnsForSsrf = true
        )
        val valid = when (check) {
            is UrlValidationResult.Blocked -> return@withContext ResolvedMedia.Error(check.reason)
            is UrlValidationResult.Valid -> check
        }

        if (valid.platform == SourcePlatform.YOUTUBE) {
            return@withContext ResolvedMedia.YouTubeLink(valid.sanitizedUrl)
        }

        val probe = probeRemoteUrl(valid.sanitizedUrl)
            ?: return@withContext ResolvedMedia.WebLink(
                title = valid.platform.displayName,
                cleanUrl = valid.sanitizedUrl,
                platform = valid.platform
            )

        val resolvedUrl = probe.finalUrl
        val contentType = probe.contentType.lowercase()

        if (contentType.contains("text/html") || contentType.contains("application/xhtml")) {
            val og = extractOpenGraphMetadata(probe.bodyBytes ?: ByteArray(0), resolvedUrl)
            val directVideoUrl = og.videoUrl?.let { vUrl ->
                when (val vCheck = UrlSecurityValidator.validateUrl(vUrl, true, false, true)) {
                    is UrlValidationResult.Valid -> vCheck.sanitizedUrl
                    is UrlValidationResult.Blocked -> null
                }
            }
            val title = og.title ?: valid.platform.displayName
            if (directVideoUrl != null) {
                val safeTitle = UrlSecurityValidator.sanitizeFileName(title, "mp4").let {
                    if (it.contains('.')) it else "$it.mp4"
                }
                return@withContext ResolvedMedia.Playable(
                    title = safeTitle,
                    playbackUri = Uri.parse(directVideoUrl),
                    isRemote = true,
                    sourceUrl = directVideoUrl,
                    platform = valid.platform,
                    mediaKind = MediaKind.VIDEO,
                    mimeType = "video/mp4",
                    thumbnailUrl = og.imageUrl
                )
            }
            return@withContext ResolvedMedia.WebLink(
                title = title,
                cleanUrl = resolvedUrl,
                platform = valid.platform,
                thumbnailUrl = og.imageUrl
            )
        }

        val mime = contentType.substringBefore(';').ifBlank { "application/octet-stream" }
        val kind = inferMediaKind(mime, resolvedUrl)
        val fileName = guessFileNameFromUrl(resolvedUrl, mime)

        ResolvedMedia.Playable(
            title = fileName,
            playbackUri = Uri.parse(resolvedUrl),
            isRemote = true,
            sourceUrl = resolvedUrl,
            platform = valid.platform,
            mediaKind = kind,
            mimeType = mime,
            fileSizeBytes = probe.contentLength
        )
    }

    private data class ProbeResult(
        val finalUrl: String,
        val contentType: String,
        val contentLength: Long,
        val bodyBytes: ByteArray?
    )

    private fun probeRemoteUrl(startUrl: String): ProbeResult? {
        var currentUrl = startUrl
        var redirects = 0
        while (redirects <= MAX_REDIRECTS) {
            val check = UrlSecurityValidator.validateUrl(
                currentUrl,
                blockCleartextHttp = true,
                stripTrackingParams = false,
                resolveDnsForSsrf = true
            )
            if (check is UrlValidationResult.Blocked) return null

            val request = Request.Builder()
                .url(currentUrl)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) ClipVault/1.0")
                .build()
            try {
                httpClient.newCall(request).execute().use { response ->
                    if (response.code in 300..399) {
                        val loc = response.header("Location") ?: return null
                        currentUrl = URI(currentUrl).resolve(loc).toASCIIString()
                        redirects++
                        return@use
                    }
                    if (!response.isSuccessful) return null
                    val contentType = response.header("Content-Type") ?: "application/octet-stream"
                    val contentLength = response.header("Content-Length")?.toLongOrNull() ?: 0L
                    val bytes = if (contentType.lowercase().contains("html")) {
                        val source = response.body?.source()
                        if (source != null) {
                            source.request(MAX_HTML_PEEK_BYTES)
                            val buf = source.buffer.clone()
                            val count = minOf(buf.size, MAX_HTML_PEEK_BYTES)
                            buf.readByteArray(count)
                        } else null
                    } else null
                    return ProbeResult(currentUrl, contentType, contentLength, bytes)
                }
            } catch (_: Exception) {
                return null
            }
        }
        return null
    }

    private data class OgMeta(val title: String?, val imageUrl: String?, val videoUrl: String?)

    private fun extractOpenGraphMetadata(bytes: ByteArray, baseUrl: String): OgMeta {
        val html = bytes.toString(Charsets.UTF_8)
        fun findMeta(prop: String): String? {
            val pattern1 = Regex("""<meta[^>]+(?:property|name)=["']$prop["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            val pattern2 = Regex("""<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name)=["']$prop["']""", RegexOption.IGNORE_CASE)
            return (pattern1.find(html)?.groupValues?.getOrNull(1)
                ?: pattern2.find(html)?.groupValues?.getOrNull(1))
                ?.replace("&amp;", "&")
                ?.trim()
                ?.takeIf { it.isNotBlank() }
        }
        val titleTag = Regex("""<title[^>]*>([^<]+)</title>""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.getOrNull(1)?.trim()

        val title = findMeta("og:title") ?: findMeta("twitter:title") ?: titleTag
        val img = findMeta("og:image") ?: findMeta("twitter:image")
        val vid = findMeta("og:video:secure_url") ?: findMeta("og:video:url") ?: findMeta("og:video")
        val resolvedVid = vid?.let {
            if (it.startsWith("http")) it else runCatching { URI(baseUrl).resolve(it).toASCIIString() }.getOrNull()
        }?.takeIf { it.endsWith(".mp4", true) || it.contains(".mp4?", true) }

        return OgMeta(title, img, resolvedVid)
    }

    private fun inferMediaKind(mime: String, nameOrUrl: String): MediaKind {
        val m = mime.lowercase()
        val ext = nameOrUrl.substringBefore('?').substringAfterLast('.', "").lowercase()
        return when {
            m.startsWith("video/") || ext in setOf("mp4", "m4v", "webm", "mov", "mkv", "3gp") -> MediaKind.VIDEO
            m.startsWith("audio/") || ext in setOf("mp3", "m4a", "aac", "ogg", "wav", "flac") -> MediaKind.AUDIO
            m.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "gif", "webp") -> MediaKind.IMAGE
            else -> MediaKind.DOCUMENT
        }
    }

    private fun guessFileNameFromUrl(url: String, mimeType: String): String {
        val pathSegment = runCatching { URI(url).path?.substringAfterLast('/') }.getOrNull()
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType.substringBefore(';')) ?: "mp4"
        return UrlSecurityValidator.sanitizeFileName(pathSegment ?: "", ext)
    }

    private fun queryDisplayName(resolver: ContentResolver, uri: Uri): String? {
        return try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun queryFileSize(resolver: ContentResolver, uri: Uri): Long {
        return try {
            resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0) cursor.getLong(idx) else 0L
                } else 0L
            } ?: 0L
        } catch (_: Exception) {
            0L
        }
    }
}
