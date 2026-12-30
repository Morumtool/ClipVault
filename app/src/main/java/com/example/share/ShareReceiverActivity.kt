package com.example.share

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.example.download.DeviceMediaSaver
import com.example.media.MediaResolver
import com.example.media.ResolvedMedia
import com.example.ui.PlayerScreen
import com.example.ui.theme.ClipVaultTheme

class ShareReceiverActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ShareShortcutManager.publishShareShortcuts(applicationContext)
        DeviceMediaSaver.resetState()

        val sharedText = extractSharedText(intent)
        val sharedUri = extractSharedUris(intent).firstOrNull()
        val mimeType = intent?.type

        setContent {
            var isLoading by remember { mutableStateOf(true) }
            var resolvedMedia by remember { mutableStateOf<ResolvedMedia?>(null) }

            LaunchedEffect(sharedUri, sharedText) {
                isLoading = true
                resolvedMedia = when {
                    sharedUri != null -> MediaResolver.resolveContentUri(applicationContext, sharedUri, mimeType)
                    !sharedText.isNullOrBlank() -> MediaResolver.resolveSharedTextOrUrl(sharedText)
                    else -> ResolvedMedia.Error("共有された動画やURLが見つかりませんでした")
                }
                isLoading = false
            }

            ClipVaultTheme(darkTheme = true) {
                PlayerScreen(
                    isLoading = isLoading,
                    resolvedMedia = resolvedMedia,
                    onBack = { finish() }
                )
            }
        }
    }

    private fun extractSharedText(intent: Intent?): String? {
        if (intent == null) return null
        return intent.getStringExtra(Intent.EXTRA_TEXT)
            ?: intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
            ?: intent.dataString
    }

    @Suppress("DEPRECATION")
    private fun extractSharedUris(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        return when (intent.action) {
            Intent.ACTION_SEND -> {
                val single = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                listOfNotNull(single)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                }
                list ?: emptyList()
            }
            Intent.ACTION_VIEW -> listOfNotNull(intent.data).filter { it.scheme == "content" || it.scheme == "file" }
            else -> emptyList()
        }
    }
}
