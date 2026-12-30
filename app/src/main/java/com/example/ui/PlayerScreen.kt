package com.example.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.example.download.DeviceMediaSaver
import com.example.download.SaveProgress
import com.example.media.MediaKind
import com.example.media.ResolvedMedia

const val YOUTUBE_DLP_EXTERNAL_URL = "https://ghtool.gitlab.io/dlp/"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PlayerScreen(
    isLoading: Boolean,
    resolvedMedia: ResolvedMedia?,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val saveProgress by DeviceMediaSaver.progress.collectAsStateWithLifecycle()

    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var loopEnabled by remember { mutableStateOf(false) }

    val playable = resolvedMedia as? ResolvedMedia.Playable
    val canPlayWithExo = playable != null &&
        (playable.mediaKind == MediaKind.VIDEO || playable.mediaKind == MediaKind.AUDIO)

    val exoPlayer = remember(playable?.playbackUri) {
        if (canPlayWithExo && playable != null) {
            ExoPlayer.Builder(context).build().apply {
                setMediaItem(MediaItem.fromUri(playable.playbackUri))
                prepare()
                playWhenReady = true
            }
        } else null
    }

    DisposableEffect(exoPlayer) {
        onDispose {
            exoPlayer?.release()
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { /* Background save runs even if notification permission is declined */ }

    val legacySaveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { destUri ->
        val currentPlayable = resolvedMedia as? ResolvedMedia.Playable
        if (destUri != null && currentPlayable != null) {
            DeviceMediaSaver.saveToCustomUri(context, currentPlayable, destUri)
        }
    }

    val triggerDirectDeviceSave: (ResolvedMedia.Playable) -> Unit = { target ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            DeviceMediaSaver.saveToDownloadsQ(context, target)
        } else {
            legacySaveLauncher.launch(target.title)
        }
    }

    val openBrowser: (String) -> Unit = { url ->
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }
    }

    val titleText = when (resolvedMedia) {
        is ResolvedMedia.Playable -> resolvedMedia.title
        is ResolvedMedia.YouTubeLink -> "YouTube"
        is ResolvedMedia.WebLink -> resolvedMedia.title
        is ResolvedMedia.Error -> "読み込みエラー"
        null -> "読み込み中..."
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = titleText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("player_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "戻る")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            when {
                isLoading || resolvedMedia == null -> {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(220.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator()
                            Text("メディアを解析中...", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }

                resolvedMedia is ResolvedMedia.Playable -> {
                    when {
                        canPlayWithExo && exoPlayer != null -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(16f / 9f)
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                            ) {
                                AndroidView(
                                    factory = { ctx ->
                                        PlayerView(ctx).apply {
                                            player = exoPlayer
                                            useController = true
                                        }
                                    },
                                    modifier = Modifier.fillMaxSize()
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedButton(onClick = {
                                    exoPlayer.seekTo((exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L))
                                }) {
                                    Icon(Icons.Filled.Replay10, contentDescription = "10秒戻る")
                                    Spacer(Modifier.size(4.dp))
                                    Text("10秒")
                                }
                                OutlinedButton(onClick = {
                                    loopEnabled = !loopEnabled
                                    exoPlayer.repeatMode = if (loopEnabled) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                                }) {
                                    Icon(
                                        if (loopEnabled) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                                        contentDescription = "ループ切替"
                                    )
                                    Spacer(Modifier.size(4.dp))
                                    Text(if (loopEnabled) "ループ中" else "ループ")
                                }
                                OutlinedButton(onClick = {
                                    exoPlayer.seekTo(exoPlayer.currentPosition + 10_000L)
                                }) {
                                    Text("10秒")
                                    Spacer(Modifier.size(4.dp))
                                    Icon(Icons.Filled.Forward10, contentDescription = "10秒進む")
                                }
                            }

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                listOf(0.5f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { speed ->
                                    FilterChip(
                                        selected = playbackSpeed == speed,
                                        onClick = {
                                            playbackSpeed = speed
                                            exoPlayer.playbackParameters = PlaybackParameters(speed)
                                        },
                                        label = { Text("${speed}x") }
                                    )
                                }
                            }
                        }

                        resolvedMedia.mediaKind == MediaKind.IMAGE -> {
                            AsyncImage(
                                model = resolvedMedia.playbackUri,
                                contentDescription = resolvedMedia.title,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(4f / 3f)
                                    .clip(RoundedCornerShape(18.dp)),
                                contentScale = ContentScale.Fit
                            )
                        }

                        else -> {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                                shape = RoundedCornerShape(18.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(20.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Icon(
                                        Icons.Filled.Description,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(36.dp)
                                    )
                                    Column {
                                        Text(resolvedMedia.title, style = MaterialTheme.typography.titleMedium)
                                        Text(
                                            "${resolvedMedia.mimeType} • ${formatBytes(resolvedMedia.fileSizeBytes)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Direct Save-to-Device Section
                    SaveToDeviceCard(
                        media = resolvedMedia,
                        saveProgress = saveProgress,
                        onSaveClick = { triggerDirectDeviceSave(resolvedMedia) },
                        onCancelClick = { DeviceMediaSaver.cancelActiveSave() }
                    )
                }

                resolvedMedia is ResolvedMedia.YouTubeLink -> {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        shape = RoundedCornerShape(20.dp)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text("YouTube リンク", style = MaterialTheme.typography.titleLarge)
                            Text(
                                resolvedMedia.cleanUrl,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = {
                                    context.getSystemService(ClipboardManager::class.java)
                                        ?.setPrimaryClip(ClipData.newPlainText("YouTube URL", resolvedMedia.cleanUrl))
                                    openBrowser(YOUTUBE_DLP_EXTERNAL_URL)
                                },
                                modifier = Modifier.fillMaxWidth().height(50.dp).testTag("player_youtube_dlp_button")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(8.dp))
                                Text("URLをコピーして ghtool.gitlab.io/dlp/ を開く")
                            }
                        }
                    }
                }

                resolvedMedia is ResolvedMedia.WebLink -> {
                    if (!resolvedMedia.thumbnailUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = resolvedMedia.thumbnailUrl,
                            contentDescription = resolvedMedia.title,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(16f / 9f)
                                .clip(RoundedCornerShape(18.dp)),
                            contentScale = ContentScale.Crop
                        )
                    }
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(resolvedMedia.title, style = MaterialTheme.typography.titleMedium)
                            Text(resolvedMedia.cleanUrl, style = MaterialTheme.typography.labelSmall)
                            Button(
                                onClick = { openBrowser(resolvedMedia.cleanUrl) },
                                modifier = Modifier.fillMaxWidth().height(48.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(8.dp))
                                Text("ブラウザで開く")
                            }
                        }
                    }
                }

                resolvedMedia is ResolvedMedia.Error -> {
                    Surface(
                        color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                            Text(resolvedMedia.reason, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SaveToDeviceCard(
    media: ResolvedMedia.Playable,
    saveProgress: SaveProgress,
    onSaveClick: () -> Unit,
    onCancelClick: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(media.platform.displayName, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                if (media.fileSizeBytes > 0L) {
                    Text(formatBytes(media.fileSizeBytes), style = MaterialTheme.typography.labelSmall)
                }
            }

            when (saveProgress) {
                is SaveProgress.Saving -> {
                    if (saveProgress.percent > 0) {
                        LinearProgressIndicator(
                            progress = { saveProgress.percent / 100f },
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp))
                        )
                        Text(
                            "端末へ保存中: ${saveProgress.percent}% (${formatBytes(saveProgress.downloadedBytes)})",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp))
                        )
                        Text("端末へ保存中...", style = MaterialTheme.typography.bodyMedium)
                    }
                    OutlinedButton(
                        onClick = onCancelClick,
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Text("キャンセル")
                    }
                }

                is SaveProgress.Saved -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                        Text("保存完了: ${saveProgress.locationHint}", style = MaterialTheme.typography.bodyMedium)
                    }
                    OutlinedButton(
                        onClick = onSaveClick,
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("save_to_device_button")
                    ) {
                        Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(8.dp))
                        Text("もう一度端末に保存")
                    }
                }

                is SaveProgress.Failed -> {
                    Text(saveProgress.reason, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    Button(
                        onClick = onSaveClick,
                        modifier = Modifier.fillMaxWidth().height(50.dp).testTag("save_to_device_button")
                    ) {
                        Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(8.dp))
                        Text("再試行して端末に保存")
                    }
                }

                SaveProgress.Idle -> {
                    Button(
                        onClick = onSaveClick,
                        modifier = Modifier.fillMaxWidth().height(52.dp).testTag("save_to_device_button")
                    ) {
                        Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.size(8.dp))
                        Text("端末に保存")
                    }
                }
            }
        }
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return ""
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "%.1f KB".format(kb)
    val mb = kb / 1024.0
    return "%.2f MB".format(mb)
}
