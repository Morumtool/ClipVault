package com.example.security

import java.io.File
import java.net.InetAddress
import java.net.URI
import java.security.MessageDigest

enum class SourcePlatform(val displayName: String, val badgeCode: String) {
    X_TWITTER("X (旧Twitter)", "X"),
    YOUTUBE("YouTube", "YT"),
    LINE("LINE", "LINE"),
    DIRECT_MEDIA("直接リンク", "FILE"),
    WEB_LINK("Webサイト", "WEB"),
    LOCAL_SHARE("共有ファイル", "SHARE")
}

sealed class UrlValidationResult {
    data class Valid(
        val originalUrl: String,
        val sanitizedUrl: String,
        val platform: SourcePlatform,
        val host: String,
        val trackingParamsRemoved: Int
    ) : UrlValidationResult()

    data class Blocked(val reason: String) : UrlValidationResult()
}

object UrlSecurityValidator {

    private val urlRegex = Regex("""https?://[^\s<>"'\]\)]+""", RegexOption.IGNORE_CASE)

    private val trackingParamNames = setOf(
        "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content",
        "fbclid", "gclid", "mc_cid", "mc_eid", "ref_src", "ref_url",
        "igshid", "igsh", "si", "s", "feature", "pp"
    )

    private val dangerousExtensions = setOf(
        "apk", "dex", "jar", "so", "sh", "bat", "cmd", "exe", "msi", "vbs", "ps1", "scr"
    )

    private val directMediaExtensions = setOf(
        "mp4", "m4v", "webm", "mov", "mkv", "3gp",
        "mp3", "m4a", "aac", "ogg", "wav", "flac",
        "jpg", "jpeg", "png", "gif", "webp",
        "pdf", "zip", "txt", "csv", "json"
    )

    fun extractFirstUrl(rawText: String): String? {
        val trimmed = rawText.trim()
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return trimmed.split(Regex("\\s+")).firstOrNull()
        }
        return urlRegex.find(trimmed)?.value?.trimEnd('.', ',', ')', ']')
    }

    fun validateUrl(
        rawUrl: String,
        blockCleartextHttp: Boolean = true,
        stripTrackingParams: Boolean = true,
        resolveDnsForSsrf: Boolean = false
    ): UrlValidationResult {
        val candidate = rawUrl.trim()
        if (candidate.isEmpty()) {
            return UrlValidationResult.Blocked("URLが空です")
        }

        val lower = candidate.lowercase()
        if (lower.startsWith("javascript:") ||
            lower.startsWith("data:") ||
            lower.startsWith("file:") ||
            lower.startsWith("content:") ||
            lower.startsWith("intent:")
        ) {
            return UrlValidationResult.Blocked("安全でないスキームがブロックされました")
        }

        val uri = try {
            URI(candidate)
        } catch (_: Exception) {
            return UrlValidationResult.Blocked("URLの形式が正しくありません")
        }

        val scheme = uri.scheme?.lowercase()
            ?: return UrlValidationResult.Blocked("http または https のURLのみ対応しています")

        if (scheme != "https" && scheme != "http") {
            return UrlValidationResult.Blocked("未対応のプロトコル ($scheme) です")
        }
        if (scheme == "http" && blockCleartextHttp) {
            return UrlValidationResult.Blocked("暗号化されていないHTTP通信はセキュリティ設定によりブロックされました")
        }

        val host = uri.host?.lowercase()
            ?: return UrlValidationResult.Blocked("ホスト名が見つかりません")

        if (isPrivateOrLoopbackHost(host)) {
            return UrlValidationResult.Blocked("ローカル・プライベートネットワークへのアクセス (SSRF) は禁止されています")
        }

        if (resolveDnsForSsrf) {
            val resolvedAddresses = try {
                InetAddress.getAllByName(host)
            } catch (_: Exception) {
                emptyArray()
            }
            for (addr in resolvedAddresses) {
                if (addr.isLoopbackAddress ||
                    addr.isSiteLocalAddress ||
                    addr.isLinkLocalAddress ||
                    addr.isAnyLocalAddress ||
                    addr.isMulticastAddress
                ) {
                    return UrlValidationResult.Blocked("解決されたIPアドレスがプライベート範囲のためブロックされました")
                }
            }
        }

        var removedCount = 0
        val sanitizedUrl = if (stripTrackingParams && !uri.rawQuery.isNullOrBlank()) {
            val platformPreview = classifyHost(host, uri.path ?: "")
            val pairs = uri.rawQuery.split("&").filter { it.isNotBlank() }
            val kept = mutableListOf<String>()
            for (pair in pairs) {
                val key = pair.substringBefore("=").lowercase()
                // Keep YouTube 't' timestamp if needed, only drop 't' on X/Twitter tracking
                val shouldDrop = when {
                    key.startsWith("utm_") -> true
                    key == "t" && platformPreview == SourcePlatform.X_TWITTER -> true
                    key == "s" && platformPreview == SourcePlatform.X_TWITTER -> true
                    key in trackingParamNames && key != "t" -> true
                    else -> false
                }
                if (shouldDrop) {
                    removedCount++
                } else {
                    kept.add(pair)
                }
            }
            val newQuery = if (kept.isEmpty()) null else kept.joinToString("&")
            URI(
                uri.scheme,
                uri.userInfo,
                uri.host,
                uri.port,
                uri.path,
                newQuery,
                uri.fragment
            ).toASCIIString()
        } else {
            uri.toASCIIString()
        }

        val platform = classifyHost(host, uri.path ?: "")
        return UrlValidationResult.Valid(
            originalUrl = candidate,
            sanitizedUrl = sanitizedUrl,
            platform = platform,
            host = host,
            trackingParamsRemoved = removedCount
        )
    }

    fun isPrivateOrLoopbackHost(host: String): Boolean {
        val h = host.trim().lowercase().trim('[', ']')
        if (h == "localhost" ||
            h.endsWith(".local") ||
            h.endsWith(".internal") ||
            h == "::1" ||
            h == "0.0.0.0" ||
            h == "169.254.169.254" ||
            h.startsWith("127.") ||
            h.startsWith("10.") ||
            h.startsWith("192.168.") ||
            h.startsWith("169.254.") ||
            h.startsWith("fc") ||
            h.startsWith("fd") ||
            h.startsWith("fe80:")
        ) {
            return true
        }
        val parts = h.split(".")
        if (parts.size == 4) {
            val first = parts[0].toIntOrNull()
            val second = parts[1].toIntOrNull()
            if (first == 172 && second != null && second in 16..31) {
                return true
            }
        }
        return false
    }

    fun classifyHost(host: String, path: String): SourcePlatform {
        val h = host.lowercase()
        return when {
            h == "x.com" || h.endsWith(".x.com") ||
                h == "twitter.com" || h.endsWith(".twitter.com") ||
                h == "t.co" || h == "fxtwitter.com" || h == "vxtwitter.com" -> SourcePlatform.X_TWITTER

            h == "youtube.com" || h.endsWith(".youtube.com") ||
                h == "youtu.be" || h == "youtube-nocookie.com" -> SourcePlatform.YOUTUBE

            h == "line.me" || h.endsWith(".line.me") ||
                h.endsWith(".line-scdn.net") || h == "lin.ee" -> SourcePlatform.LINE

            else -> {
                val ext = path.substringAfterLast('.', "").lowercase()
                if (ext in directMediaExtensions) SourcePlatform.DIRECT_MEDIA else SourcePlatform.WEB_LINK
            }
        }
    }

    fun extractYouTubeVideoId(url: String): String? {
        return try {
            val uri = URI(url)
            val host = uri.host?.lowercase() ?: return null
            when {
                host == "youtu.be" -> uri.path?.trim('/')?.takeIf { it.isNotBlank() }
                host.contains("youtube.com") -> {
                    val path = uri.path ?: ""
                    when {
                        path.startsWith("/shorts/") -> path.removePrefix("/shorts/").substringBefore("/")
                        path.startsWith("/embed/") -> path.removePrefix("/embed/").substringBefore("/")
                        path.startsWith("/live/") -> path.removePrefix("/live/").substringBefore("/")
                        else -> uri.rawQuery?.split("&")
                            ?.firstOrNull { it.startsWith("v=") }
                            ?.substringAfter("v=")
                    }
                }
                else -> null
            }?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{6,20}")) }
        } catch (_: Exception) {
            null
        }
    }

    fun sanitizeFileName(rawName: String, fallbackExt: String = "bin"): String {
        val base = rawName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[\\x00-\\x1F\\\\/:*?\"<>|]"), "_")
            .replace("..", "_")
            .trim()
            .take(80)
        val safeBase = if (base.isBlank() || base == "." || base == "_") {
            "clip_${System.currentTimeMillis()}.$fallbackExt"
        } else {
            base
        }
        val ext = safeBase.substringAfterLast('.', "").lowercase()
        return if (ext in dangerousExtensions) {
            "${safeBase}.blocked"
        } else {
            safeBase
        }
    }

    fun isDangerousExtension(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return ext in dangerousExtensions || ext == "blocked"
    }

    fun resolveConfinedFile(baseDir: File, fileName: String): File? {
        val safeName = sanitizeFileName(fileName)
        val target = File(baseDir, safeName)
        val baseCanonical = baseDir.canonicalPath
        val targetCanonical = target.canonicalPath
        return if (targetCanonical.startsWith(baseCanonical + File.separator)) {
            target
        } else {
            null
        }
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var diff = 0
        for (i in a.indices) {
            diff = diff or (a[i].code xor b[i].code)
        }
        return diff == 0
    }
}
