package com.example

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.download.DeviceMediaSaver
import com.example.media.MediaResolver
import com.example.media.ResolvedMedia
import com.example.share.ShareShortcutManager
import com.example.ui.PlayerScreen
import com.example.ui.YOUTUBE_DLP_EXTERNAL_URL
import com.example.ui.theme.ClipVaultTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ShareShortcutManager.publishShareShortcuts(applicationContext)

        setContent {
            ClipVaultTheme(darkTheme = true) {
                ClipVaultMainFlow(activity = this)
            }
        }
    }
}

@Composable
private fun ClipVaultMainFlow(activity: ComponentActivity) {
    val scope = rememberCoroutineScope()
    var urlInput by remember { mutableStateOf("") }
    var isPlayerVisible by remember { mutableStateOf(false) }
    var isResolving by remember { mutableStateOf(false) }
    var resolvedMedia by remember { mutableStateOf<ResolvedMedia?>(null) }

    val openInPlayerFromUrl: (String) -> Unit = { raw ->
        DeviceMediaSaver.resetState()
        isPlayerVisible = true
        isResolving = true
        scope.launch {
            resolvedMedia = MediaResolver.resolveSharedTextOrUrl(raw)
            isResolving = false
        }
    }

    val openInPlayerFromUri: (Uri) -> Unit = { uri ->
        DeviceMediaSaver.resetState()
        isPlayerVisible = true
        isResolving = true
        scope.launch {
            resolvedMedia = MediaResolver.resolveContentUri(activity.applicationContext, uri)
            isResolving = false
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) openInPlayerFromUri(uri)
    }

    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) openInPlayerFromUri(uri)
    }

    if (isPlayerVisible) {
        BackHandler {
            isPlayerVisible = false
            resolvedMedia = null
        }
        PlayerScreen(
            isLoading = isResolving,
            resolvedMedia = resolvedMedia,
            onBack = {
                isPlayerVisible = false
                resolvedMedia = null
            }
        )
        return
    }

    val previewHero = if (LocalInspectionMode.current) painterResource(R.drawable.img_vault_hero) else null
    val shareHealth = remember { ShareShortcutManager.inspectShareHealth(activity.applicationContext) }

    Scaffold(contentWindowInsets = WindowInsets.safeDrawing) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    AsyncImage(
                        model = R.drawable.img_vault_hero,
                        contentDescription = "ClipVault バナー",
                        placeholder = previewHero,
                        error = previewHero,
                        modifier = Modifier.fillMaxWidth().height(132.dp),
                        contentScale = ContentScale.Crop
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(132.dp)
                            .background(
                                Brush.horizontalGradient(
                                    listOf(
                                        MaterialTheme.colorScheme.background.copy(alpha = 0.88f),
                                        MaterialTheme.colorScheme.background.copy(alpha = 0.45f)
                                    )
                                )
                            )
                            .padding(18.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("ClipVault", style = MaterialTheme.typography.headlineMedium, color = Color.White)
                            Text(
                                "X・LINE等の共有からそのまま再生＆端末保存",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White.copy(alpha = 0.85f)
                            )
                        }
                    }
                }
            }

            item {
                Card(
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("URLまたはファイルを開く", style = MaterialTheme.typography.titleLarge)
                        OutlinedTextField(
                            value = urlInput,
                            onValueChange = { urlInput = it },
                            label = { Text("URLを貼り付け") },
                            placeholder = { Text("https://x.com/... または .mp4 URL") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("launcher_url_input")
                        )
                        Button(
                            onClick = { openInPlayerFromUrl(urlInput) },
                            enabled = urlInput.isNotBlank(),
                            modifier = Modifier.fillMaxWidth().height(50.dp).testTag("open_player_button")
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("再生画面を開く")
                        }

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = {
                                    photoPickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                                    )
                                },
                                modifier = Modifier.weight(1f).height(48.dp).testTag("pick_media_button")
                            ) {
                                Icon(Icons.Filled.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("動画・写真")
                            }
                            OutlinedButton(
                                onClick = { documentPickerLauncher.launch(arrayOf("*/*")) },
                                modifier = Modifier.weight(1f).height(48.dp).testTag("pick_doc_button")
                            ) {
                                Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("ファイル")
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(YOUTUBE_DLP_EXTERNAL_URL)))
                                }
                            },
                            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("youtube_tool_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(8.dp))
                            Text("YouTube 機能 (ghtool.gitlab.io/dlp/)")
                        }
                    }
                }
            }

            item {
                Card(
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("共有シート常駐設定", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "共有メニューに ClipVault (${shareHealth.publishedShortcutCount}/${shareHealth.maxShortcutCount} ショートカット登録済み) を常時表示しています。下のテストから共有シートを開き、ClipVault を長押しして「ピン留め」すると消えなくなります。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(
                            onClick = {
                                ShareShortcutManager.publishShareShortcuts(activity.applicationContext)
                                val testShare = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, "https://x.com/AndroidDev/status/123456789")
                                }
                                activity.startActivity(Intent.createChooser(testShare, "共有シート確認"))
                            },
                            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("test_share_sheet_button")
                        ) {
                            Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(8.dp))
                            Text("共有シートを確認・ピン留め")
                        }
                    }
                }
            }
        }
    }
}
