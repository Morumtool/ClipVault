package com.example.download

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import com.example.media.MediaResolver
import com.example.media.ResolvedMedia
import com.example.security.UrlSecurityValidator
import com.example.security.UrlValidationResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.OutputStream
import java.net.URI

sealed class SaveProgress {
    data object Idle : SaveProgress()
    data class Saving(
        val fileName: String,
        val percent: Int,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : SaveProgress()
    data class Saved(val fileName: String, val locationHint: String) : SaveProgress()
    data class Failed(val reason: String) : SaveProgress()
}

object DeviceMediaSaver {

    private const val MAX_FILE_BYTES = 512L * 1024L * 1024L
    private const val MAX_REDIRECTS = 4

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null

    private val _progress = MutableStateFlow<SaveProgress>(SaveProgress.Idle)
    val progress: StateFlow<SaveProgress> = _progress.asStateFlow()

    fun resetState() {
        if (activeJob?.isActive != true) {
            _progress.value = SaveProgress.Idle
        }
    }

    fun cancelActiveSave() {
        activeJob?.cancel()
        activeJob = null
        _progress.value = SaveProgress.Idle
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    fun saveToDownloadsQ(context: Context, media: ResolvedMedia.Playable) {
        val appContext = context.applicationContext
        activeJob?.cancel()
        activeJob = scope.launch {
            val safeName = UrlSecurityValidator.sanitizeFileName(media.title)
            _progress.value = SaveProgress.Saving(safeName, 0, 0L, media.fileSizeBytes)
            DownloadForegroundService.startIfNeeded(appContext)

            val resolver = appContext.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                put(MediaStore.Downloads.MIME_TYPE, media.mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/ClipVault")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }

            val destUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (destUri == null) {
                _progress.value = SaveProgress.Failed("端末のダウンロードフォルダを作成できませんでした")
                return@launch
            }

            try {
                resolver.openOutputStream(destUri)?.use { out ->
                    if (media.isRemote) {
                        streamRemoteUrl(media.sourceUrl, safeName, out)
                    } else {
                        streamContentUri(appContext, media.playbackUri, safeName, media.fileSizeBytes, out)
                    }
                } ?: throw IllegalStateException("出力ストリームを開けませんでした")

                val doneValues = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                resolver.update(destUri, doneValues, null, null)
                _progress.value = SaveProgress.Saved(safeName, "Downloads/ClipVault/$safeName")
            } catch (_: CancellationException) {
                resolver.delete(destUri, null, null)
                _progress.value = SaveProgress.Idle
            } catch (e: Exception) {
                resolver.delete(destUri, null, null)
                _progress.value = SaveProgress.Failed(e.message ?: "保存に失敗しました")
            }
        }
    }

    fun saveToCustomUri(context: Context, media: ResolvedMedia.Playable, destinationUri: Uri) {
        val appContext = context.applicationContext
        activeJob?.cancel()
        activeJob = scope.launch {
            val safeName = UrlSecurityValidator.sanitizeFileName(media.title)
            _progress.value = SaveProgress.Saving(safeName, 0, 0L, media.fileSizeBytes)
            DownloadForegroundService.startIfNeeded(appContext)

            try {
                appContext.contentResolver.openOutputStream(destinationUri)?.use { out ->
                    if (media.isRemote) {
                        streamRemoteUrl(media.sourceUrl, safeName, out)
                    } else {
                        streamContentUri(appContext, media.playbackUri, safeName, media.fileSizeBytes, out)
                    }
                } ?: throw IllegalStateException("出力ストリームを開けませんでした")

                _progress.value = SaveProgress.Saved(safeName, "選択したフォルダに保存しました")
            } catch (_: CancellationException) {
                _progress.value = SaveProgress.Idle
            } catch (e: Exception) {
                _progress.value = SaveProgress.Failed(e.message ?: "保存に失敗しました")
            }
        }
    }

    private fun streamContentUri(
        context: Context,
        sourceUri: Uri,
        fileName: String,
        expectedSize: Long,
        out: OutputStream
    ) {
        val input = context.contentResolver.openInputStream(sourceUri)
            ?: throw IllegalStateException("共有ファイルを読み込めませんでした")
        input.use { stream ->
            val buf = ByteArray(16 * 1024)
            var total = 0L
            var lastTick = 0L
            while (true) {
                val read = stream.read(buf)
                if (read <= 0) break
                total += read
                if (total > MAX_FILE_BYTES) throw IllegalStateException("ファイルサイズが上限(512MB)を超えています")
                out.write(buf, 0, read)
                val now = System.currentTimeMillis()
                if (now - lastTick > 200L) {
                    lastTick = now
                    val pct = if (expectedSize > 0L) ((total * 100L) / expectedSize).toInt().coerceIn(0, 99) else 0
                    _progress.value = SaveProgress.Saving(fileName, pct, total, expectedSize)
                }
            }
        }
    }

    private fun streamRemoteUrl(startUrl: String, fileName: String, out: OutputStream) {
        var currentUrl = startUrl
        var redirects = 0

        while (true) {
            val check = UrlSecurityValidator.validateUrl(
                currentUrl,
                blockCleartextHttp = true,
                stripTrackingParams = false,
                resolveDnsForSsrf = true
            )
            if (check is UrlValidationResult.Blocked) {
                throw IllegalStateException(check.reason)
            }

            val req = Request.Builder()
                .url(currentUrl)
                .header("User-Agent", "ClipVault/1.0 (Android)")
                .build()

            MediaResolver.httpClient.newCall(req).execute().use { resp ->
                if (resp.code in 300..399) {
                    val loc = resp.header("Location")
                    if (loc.isNullOrBlank() || redirects >= MAX_REDIRECTS) {
                        throw IllegalStateException("リダイレクト上限に達しました")
                    }
                    currentUrl = URI(currentUrl).resolve(loc).toASCIIString()
                    redirects++
                    return@use
                }
                if (!resp.isSuccessful) {
                    throw IllegalStateException("HTTP ${resp.code}")
                }
                val body = resp.body ?: throw IllegalStateException("レスポンスが空です")
                val totalLength = body.contentLength().coerceAtLeast(0L)
                if (totalLength > MAX_FILE_BYTES) {
                    throw IllegalStateException("ファイルサイズが上限(512MB)を超えています")
                }

                body.byteStream().use { input ->
                    val buf = ByteArray(16 * 1024)
                    var downloaded = 0L
                    var lastTick = 0L
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        downloaded += read
                        if (downloaded > MAX_FILE_BYTES) throw IllegalStateException("ファイルサイズ上限超過")
                        out.write(buf, 0, read)
                        val now = System.currentTimeMillis()
                        if (now - lastTick > 200L) {
                            lastTick = now
                            val pct = if (totalLength > 0L) ((downloaded * 100L) / totalLength).toInt().coerceIn(0, 99) else 0
                            _progress.value = SaveProgress.Saving(fileName, pct, downloaded, totalLength)
                        }
                    }
                }
                return
            }
        }
    }
}
