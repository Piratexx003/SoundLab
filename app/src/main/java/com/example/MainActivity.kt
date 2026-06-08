package com.example

import androidx.activity.compose.BackHandler
import kotlinx.coroutines.delay

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.MediaItem
import com.example.ui.MediaViewModel
import com.example.ui.theme.MyApplicationTheme
import java.io.File
import kotlin.math.sin

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MyApplicationTheme(darkTheme = true, dynamicColor = false) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    AudioStudioScreen()
                }
            }
        }
    }
}

@Composable
fun AudioStudioScreen(viewModel: MediaViewModel = viewModel()) {
    val context = LocalContext.current
    val activeTool by viewModel.activeTool.collectAsStateWithLifecycle()
    val progress by viewModel.progress.collectAsStateWithLifecycle()
    val statusText by viewModel.statusText.collectAsStateWithLifecycle()
    val historyItems by viewModel.allItems.collectAsStateWithLifecycle()

    // Double tap back to exit mechanism
    var backBtnPressedOnce by remember { mutableStateOf(false) }
    
    val activity = LocalContext.current as? android.app.Activity
    BackHandler(enabled = true) {
        if (activeTool != null) {
            viewModel.selectTool(null)
        } else {
            if (backBtnPressedOnce) {
                activity?.moveTaskToBack(true)
            } else {
                backBtnPressedOnce = true
                Toast.makeText(context, "Press back again to minimize", Toast.LENGTH_SHORT).show()
                // Reset after 2 seconds
            }
        }
    }

    LaunchedEffect(backBtnPressedOnce) {
        if (backBtnPressedOnce) {
            delay(2000L)
            backBtnPressedOnce = false
        }
    }

    // Recording permissions launcher
    val requestPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            viewModel.startMicrophoneRecording()
        } else {
            Toast.makeText(context, "Microphone permission is required to record.", Toast.LENGTH_SHORT).show()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (activeTool == null) {
                // Dashboard Deck
                DashboardHeader()

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = "WORKSTATION TOOLS",
                        color = Color.LightGray,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 2.sp,
                        modifier = Modifier.padding(bottom = 12.dp)
                    )

                    ToolsGrid(
                        onToolClick = { tool ->
                            if (tool == "Recorder") {
                                val hasPermission = ContextCompat.checkSelfPermission(
                                    context, Manifest.permission.RECORD_AUDIO
                                ) == PackageManager.PERMISSION_GRANTED
                                if (hasPermission) {
                                    viewModel.selectTool(tool)
                                } else {
                                    requestPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            } else {
                                viewModel.selectTool(tool)
                            }
                        }
                    )

                }
            } else {
                // Active Tool Interactive Panel
                ToolWorkspaceHeader(
                    toolName = activeTool ?: "",
                    onBack = { viewModel.selectTool(null) }
                )

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(16.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    when (activeTool) {
                        "Cutter" -> CutterWorkspace(viewModel)
                        "Merge" -> MergeWorkspace(viewModel)
                        "Converter" -> ConverterWorkspace(viewModel)
                        "Extractor" -> ExtractorWorkspace(viewModel, title = "EXTRACT SOUNDTRACK", type = "Extractor")
                        "VideoToMP3" -> ExtractorWorkspace(viewModel, title = "VIDEO TO MP3 CONVERTER", type = "VideoToMP3")
                        "Looper" -> LooperWorkspace(viewModel)
                        "Recorder" -> RecorderWorkspace(viewModel)
                        "CombineVE" -> CombineVideoAudioWorkspace(viewModel)
                        "AddBGM" -> AddBgmWorkspace(viewModel)
                        "MusicPhoto" -> AddMusicToPhotoWorkspace(viewModel)
                        "Ringtone" -> RingtoneWorkspace(viewModel)
                    }

                    Spacer(modifier = Modifier.height(32.dp))
                    val toolHistory = historyItems.filter { it.toolType == activeTool || (activeTool == "VideoToMP3" && it.toolType == "VideoToMP3") }
                    
                    if (toolHistory.isNotEmpty()) {
                        Text(
                            text = "SAVED CREATIONS (%d)".format(toolHistory.size),
                            color = Color.LightGray,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 2.sp,
                            modifier = Modifier.padding(bottom = 12.dp)
                        )
                        HistoryList(
                            items = toolHistory,
                            onPlay = { item -> viewModel.playMedia(item.filePath) },
                            onDelete = { item -> viewModel.deleteItem(item) },
                            onShare = { item -> shareMediaFile(context, item) }
                        )
                        Spacer(modifier = Modifier.height(80.dp))
                    }
                }
            }
        }

        // Processing progress dialog overlay
        if (progress >= 0f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.82f))
                    .clickable(enabled = false) {},
                contentAlignment = Alignment.Center
            ) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF16161A)),
                    border = BorderStroke(1.dp, Color(0xFF33333C)),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth(0.85f)
                        .padding(16.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(
                            progress = { progress },
                            color = Color(0xFFD0BCFF),
                            strokeWidth = 6.dp,
                            modifier = Modifier.size(72.dp)
                        )

                        Spacer(modifier = Modifier.height(20.dp))

                        Text(
                            text = statusText,
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        Text(
                            text = "${(progress * 100).toInt()}% Done",
                            color = Color(0xFF80DEEA),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // Floating Sticky Foot Audio Player
        val currentPlayingPath by viewModel.currentPlayingPath.collectAsStateWithLifecycle()
        if (currentPlayingPath != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(8.dp)
            ) {
                StickyAudioPlayer(viewModel)
            }
        }
    }
}

// 1. Dashboard UI Components
@Composable
fun DashboardHeader() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .background(Color(0xFFD0BCFF), shape = CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.GraphicEq,
                        contentDescription = "App Icon Logo",
                        tint = Color(0xFF381E72),
                        modifier = Modifier.size(22.dp)
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column {
                    Text(
                        text = "SoundLab",
                        color = Color(0xFFE6E1E5),
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = (-0.5).sp
                    )
                    Text(
                        text = "VERSION ${com.example.BuildConfig.VERSION_NAME} • MADE BY ANIRUDDHA DEY",
                        color = Color(0xFF80DEEA),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.0.sp
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        HorizontalDivider(color = Color(0xFF333138))
    }
}

@Composable
fun ToolWorkspaceHeader(toolName: String, onBack: () -> Unit) {
    val displayTitle = when (toolName) {
        "Cutter" -> "✂️ AUDIO CUTTER"
        "Merge" -> "🔗 CONCAT MULTIPLE AUDIOS"
        "Converter" -> "🔄 FORMAT CONVERTER"
        "Extractor" -> "📥 EXTRACT SOUNDTRACK"
        "VideoToMP3" -> "🎬 TRANSCODE VIDEO TO MP3"
        "Looper" -> "🔁 CONTINUOUS AUDIO LOOPER"
        "Recorder" -> "🎙️ VOCAL & BACKGROUND BGM"
        "CombineVE" -> "🦾 COMBINE VIDEO & AUDIO"
        "AddBGM" -> "🎵 PRO MUSIC MIXER"
        "MusicPhoto" -> "🖼️ PHOTO TO VIDEO CREATOR"
        "Ringtone" -> "🔔 CUSTOM RINGTONE MAKER"
        else -> toolName
    }

    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.Default.ArrowBack, // Standard auto-mirrored/directional icon
                    contentDescription = "Go Back Dashboard",
                    tint = Color(0xFFE6E1E5)
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = displayTitle,
                color = Color(0xFFE6E1E5),
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 0.5.sp
            )
        }
        HorizontalDivider(color = Color(0xFF333138))
    }
}

@Composable
fun ToolsGrid(onToolClick: (String) -> Unit) {
    val toolsList = listOf(
        ToolItem("Cutter", "Audio Cutter", "✂️ Trim, cut and select key audio ranges.", Color(0xFF9575CD)),
        ToolItem("Merge", "Merge Audio", "🔗 Concat multiple audios sequentially.", Color(0xFF4DB6AC)),
        ToolItem("Converter", "Audio Converter", "🔄 Convert formats WAV ⇄ M4A easily.", Color(0xFF4DD0E1)),
        ToolItem("Extractor", "Extract Audio", "📥 Extract M4A sound from high-res MP4.", Color(0xFF81C784)),
        ToolItem("VideoToMP3", "Video to MP3", "🎬 Transcode video media files to WAV/M4A.", Color(0xFFFFB74D)),
        ToolItem("Looper", "Audio Looper", "🔁 Repeat audio tracks in continuous loop.", Color(0xFFE57373)),
        ToolItem("Recorder", "Voice + BGM", "🎙️ Record narration with dynamic music.", Color(0xFFAED581)),
        ToolItem("CombineVE", "Solder Video + Audio", "🦾 Mux single audio track inside MP4.", Color(0xFFF06292)),
        ToolItem("AddBGM", "Music Mixer", "🎵 Layer vocals and background soundtracks.", Color(0xFF64B5F6)),
        ToolItem("MusicPhoto", "Photo Music Video", "🖼️ Turn image frames + music into video card.", Color(0xFFFFD54F)),
        ToolItem("Ringtone", "Ringtone Maker", "🔔 Trims custom alarms & call alerts.", Color(0xFFBA68C8))
    )

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Render cards in double-columns responsive pairs
        for (i in toolsList.indices step 2) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    ToolCard(toolsList[i], onClick = { onToolClick(toolsList[i].id) })
                }
                if (i + 1 < toolsList.size) {
                    Box(modifier = Modifier.weight(1f)) {
                        ToolCard(toolsList[i + 1], onClick = { onToolClick(toolsList[i + 1].id) })
                    }
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

data class ToolItem(val id: String, val title: String, val desc: String, val themeColor: Color)

fun getToolIcon(id: String): androidx.compose.ui.graphics.vector.ImageVector {
    return when (id) {
        "Cutter" -> Icons.Default.ContentCut
        "Merge" -> Icons.Default.CallMerge
        "Converter" -> Icons.Default.Sync
        "Extractor" -> Icons.Default.MovieFilter
        "VideoToMP3" -> Icons.Default.MusicVideo
        "Looper" -> Icons.Default.Loop
        "Recorder" -> Icons.Default.Mic
        "CombineVE" -> Icons.Default.Layers
        "AddBGM" -> Icons.Default.LibraryMusic
        "MusicPhoto" -> Icons.Default.AddPhotoAlternate
        "Ringtone" -> Icons.Default.NotificationsActive
        else -> Icons.Default.MusicNote
    }
}

@Composable
fun ToolCard(item: ToolItem, onClick: () -> Unit) {
    val descColor = Color(0xFFE1DDE1).copy(alpha = 0.7f)
    
    Card(
        colors = CardDefaults.cardColors(
            containerColor = Color(0xFF2B2930),
            contentColor = Color(0xFFE6E1E5)
        ),
        border = BorderStroke(1.dp, Color(0xFF49454F)),
        onClick = onClick,
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier
            .fillMaxWidth()
            .height(132.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .background(Color(0xFF49454F), shape = RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = getToolIcon(item.id),
                        contentDescription = item.title,
                        tint = Color(0xFFD0BCFF),
                        modifier = Modifier.size(20.dp)
                    )
                }
                
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .background(item.themeColor, shape = CircleShape)
                )
            }

            Column {
                Text(
                    text = item.title,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFFE6E1E5),
                    lineHeight = 16.sp
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = item.desc,
                    color = descColor,
                    fontSize = 11.sp,
                    maxLines = 2,
                    lineHeight = 14.sp,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun EmptyHistoryState() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = Icons.Default.MusicNote,
            contentDescription = "Empty History",
            tint = Color(0xFF49454F),
            modifier = Modifier.size(56.dp)
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "No processed files yet.",
            color = Color(0xFFE6E1E5),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = "Select any workspace tool above and start creating!",
            color = Color(0x99E6E1E5),
            fontSize = 11.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 4.dp)
        )
    }
}

@Composable
fun HistoryList(
    items: List<MediaItem>,
    onPlay: (MediaItem) -> Unit,
    onDelete: (MediaItem) -> Unit,
    onShare: (MediaItem) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items.forEach { item ->
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF2B2930)),
                border = BorderStroke(1.dp, Color(0xFF49454F)),
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Play circle trigger
                    IconButton(
                        onClick = { onPlay(item) },
                        modifier = Modifier
                            .size(40.dp)
                            .background(Color(0xFF49454F), shape = CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "Play historical audio file",
                            tint = Color(0xFFD0BCFF)
                        )
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.fileName,
                            color = Color(0xFFE6E1E5),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        Spacer(modifier = Modifier.height(4.dp))

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            // Chip/badge indicating tool origin
                            Box(
                                modifier = Modifier
                                    .background(getToolTagColor(item.toolType), shape = RoundedCornerShape(6.dp))
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = item.toolType.uppercase(),
                                    color = Color.Black,
                                    fontSize = 8.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Size: %s  |  Duration: %s".format(
                                    formatBytes(item.fileSize),
                                    formatSeconds(item.durationMs / 1000)
                                ),
                                color = Color(0x99E6E1E5),
                                fontSize = 10.sp
                            )
                        }
                    }

                    // Share
                    IconButton(onClick = { onShare(item) }) {
                        Icon(
                            imageVector = Icons.Default.Share,
                            contentDescription = "Share File",
                            tint = Color(0xFFE6E1E5),
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    // Delete
                    IconButton(onClick = { onDelete(item) }) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "Delete File",
                            tint = Color(0xFFEF5350),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

fun getToolTagColor(tool: String): Color {
    return when (tool) {
        "Cutter", "Ringtone" -> Color(0xFFD0BCFF)
        "Merge" -> Color(0xFF80DEEA)
        "Converter" -> Color(0xFF81C784)
        "Extractor", "VideoToMP3" -> Color(0xFFFFB74D)
        "Recorder" -> Color(0xFFC5E1A5)
        else -> Color(0xFF90CAF9)
    }
}

// 2. STICKY PLAYBACK FOOTER
@Composable
fun StickyAudioPlayer(viewModel: MediaViewModel) {
    val playProgress by viewModel.playbackProgress.collectAsStateWithLifecycle()
    val playingPath by viewModel.currentPlayingPath.collectAsStateWithLifecycle()
    val isPlaying by viewModel.isPlaying.collectAsStateWithLifecycle()
    val timeText by viewModel.playbackTimeText.collectAsStateWithLifecycle()

    val fileName = playingPath?.let { File(it).name } ?: ""

    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF25232A)),
        border = BorderStroke(1.dp, Color(0xFF333138)),
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .background(Color(0xFF49454F), shape = CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.MusicNote,
                        contentDescription = "Playing Music",
                        tint = Color(0xFFD0BCFF),
                        modifier = Modifier.size(18.dp)
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "NOW PLAYING",
                        color = Color(0xFFD0BCFF),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                    Text(
                        text = fileName,
                        color = Color(0xFFE6E1E5),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Text(
                    text = timeText,
                    color = Color(0x99E6E1E5),
                    fontSize = 11.sp
                )

                Spacer(modifier = Modifier.width(12.dp))

                IconButton(
                    onClick = {
                        if (isPlaying) viewModel.pauseMedia() else viewModel.resumeMedia()
                    },
                    modifier = Modifier
                        .size(36.dp)
                        .background(Color(0xFFD0BCFF), shape = CircleShape)
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = "Play Pause trigger",
                        tint = Color(0xFF381E72),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Progress slider
            LinearProgressIndicator(
                progress = { playProgress },
                color = Color(0xFFD0BCFF),
                trackColor = Color(0xFF49454F),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape)
            )
        }
    }
}

// 3. WORKSPACE: AUDIO CUTTER / TRIMMER
@Composable
fun CutterWorkspace(viewModel: MediaViewModel) {
    val context = LocalContext.current
    val uri by viewModel.pickedAudioCutter.collectAsStateWithLifecycle()
    val startMs by viewModel.cutterStartMs.collectAsStateWithLifecycle()
    val endMs by viewModel.cutterEndMs.collectAsStateWithLifecycle()
    val totalDurationMs by viewModel.cutterFileDurationMs.collectAsStateWithLifecycle()
    
    val isPlaying by viewModel.isCutterPlaying.collectAsStateWithLifecycle()
    val playbackPosition by viewModel.cutterPlaybackPositionMs.collectAsStateWithLifecycle()

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { pickedUri ->
        if (pickedUri != null) {
            viewModel.pickedAudioCutter.value = pickedUri
            viewModel.updateCutterDuration(context, pickedUri)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (uri == null) {
            SelectAssetPlaceholder(
                title = "Pick Source Audio",
                desc = "Select any .m4a, .mp3, or .wav file from device storage to trim.",
                icon = Icons.Default.MusicNote,
                onPick = { filePicker.launch(arrayOf("audio/*")) }
            )
        } else {
            AssetSelectedSummaryCard(
                name = getFileNameFromUri(context, uri!!) ?: "audio_source_file",
                size = getFileSizeFromUri(context, uri!!),
                durationMs = totalDurationMs,
                onRePick = { filePicker.launch(arrayOf("audio/*")) }
            )

            InteractiveRangeSliders(
                startMs = startMs,
                endMs = endMs,
                totalMs = totalDurationMs,
                onStartChange = { viewModel.cutterStartMs.value = it },
                onEndChange = { viewModel.cutterEndMs.value = it }
            )

            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF2B2930)),
                border = BorderStroke(1.dp, Color(0xFF49454F)),
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("PREVIEW TRIM", color = Color(0xFFE6E1E5), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Text(
                            text = if (isPlaying) "Playing: ${formatSeconds(playbackPosition / 1000)}" else "Ready to play",
                            color = Color(0x99E6E1E5),
                            fontSize = 10.sp
                        )
                    }
                    
                    IconButton(
                        onClick = { viewModel.toggleCutterPlayback(context, uri!!, startMs, endMs) },
                        modifier = Modifier.background(Color(0xFFD0BCFF), CircleShape)
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Default.Stop else Icons.Default.PlayArrow,
                            contentDescription = "Play/Stop Cut segment",
                            tint = Color(0xFF381E72)
                        )
                    }
                }
            }

            InteractiveSpectrumWave(isRecording = isPlaying)

            Button(
                onClick = { viewModel.executeTrim() },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD0BCFF)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = "Trim Audio Button",
                    tint = Color.Black
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("CROP & OUT EXPORT", color = Color.Black, fontWeight = FontWeight.Bold)
            }
        }
    }
}

// 4. WORKSPACE: AUDIO MERGER
@Composable
fun MergeWorkspace(viewModel: MediaViewModel) {
    val context = LocalContext.current
    val uris by viewModel.mergeUris.collectAsStateWithLifecycle()

    val multiFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { pickedUris ->
        if (!pickedUris.isNullOrEmpty()) {
            viewModel.mergeUris.value = uris + pickedUris
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "CONCAT FILES LIST",
                color = Color.Gray,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.2.sp
            )

            Button(
                onClick = { multiFilePicker.launch(arrayOf("audio/*")) },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4DB6AC)),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Icon(imageVector = Icons.Default.Add, contentDescription = "Add Audio", tint = Color.Black)
                Spacer(modifier = Modifier.width(4.dp))
                Text("ADD TRACK", color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }

        if (uris.isEmpty()) {
            SelectAssetPlaceholder(
                title = "Append Multiple Audios",
                desc = "Select 2 or more audio soundtracks. The app joins them seamlessly sequentially.",
                icon = Icons.Default.Add,
                onPick = { multiFilePicker.launch(arrayOf("audio/*")) }
            )
        } else {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF131317)),
                border = BorderStroke(1.dp, Color(0xFF1E1E24)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    uris.forEachIndexed { idx, u ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .background(Color(0xFF2C2C35), shape = CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = (idx + 1).toString(),
                                    color = Color.White,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            Spacer(modifier = Modifier.width(12.dp))

                            Text(
                                text = getFileNameFromUri(context, u) ?: "imported_track",
                                color = Color.White,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )

                            IconButton(
                                onClick = {
                                    viewModel.mergeUris.value = uris.toMutableList().apply { removeAt(idx) }
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Remove element",
                                    tint = Color.Gray,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        if (idx < uris.size - 1) {
                            HorizontalDivider(color = Color(0xFF1F1F24))
                        }
                    }
                }
            }

            AnimatedVisibility(visible = uris.size >= 2) {
                Button(
                    onClick = { viewModel.executeMerge() },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF80DEEA)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Icon(imageVector = Icons.Default.Check, contentDescription = "Merge Check", tint = Color.Black)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("MERGE ALL SECTIONS", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

// 5. WORKSPACE: AUDIO CONVERTER
@Composable
fun ConverterWorkspace(viewModel: MediaViewModel) {
    val context = LocalContext.current
    val uri by viewModel.convertUri.collectAsStateWithLifecycle()
    val targetFormat by viewModel.convertTarget.collectAsStateWithLifecycle()

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { pickedUri ->
        if (pickedUri != null) {
            viewModel.convertUri.value = pickedUri
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (uri == null) {
            SelectAssetPlaceholder(
                title = "Choose Audio Source",
                desc = "Select any audio track to transcode into WAV format (or M4A intermediate).",
                icon = Icons.Default.Refresh,
                onPick = { filePicker.launch(arrayOf("audio/*")) }
            )
        } else {
            AssetSelectedSummaryCard(
                name = getFileNameFromUri(context, uri!!) ?: "audio_track",
                size = getFileSizeFromUri(context, uri!!),
                durationMs = 0L,
                onRePick = { filePicker.launch(arrayOf("audio/*")) }
            )

            Text(
                text = "SELECT EXPORT FORMAT",
                color = Color.Gray,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.2.sp,
                modifier = Modifier.align(Alignment.Start)
            )

            // Segmented format row select
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                listOf("WAV", "M4A").forEach { f ->
                    val isSelected = targetFormat == f
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = if (isSelected) Color(0xFF332D41) else Color(0xFF131317)
                        ),
                        border = BorderStroke(
                            1.dp,
                            if (isSelected) Color(0xFFD0BCFF) else Color(0xFF1E1E24)
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .clickable { viewModel.convertTarget.value = f }
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = f,
                                color = if (isSelected) Color(0xFFD0BCFF) else Color.Gray,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Button(
                onClick = { viewModel.executeConvert() },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD0BCFF)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Icon(imageVector = Icons.Default.Check, contentDescription = "Convert button", tint = Color.Black)
                Spacer(modifier = Modifier.width(8.dp))
                Text("TRANSCODE & EXPORT", color = Color.Black, fontWeight = FontWeight.Bold)
            }
        }
    }
}

// 6. WORKSPACE: AUDIO EXTRACT / VIDEO TO MP3
@Composable
fun ExtractorWorkspace(viewModel: MediaViewModel, title: String, type: String = "Extractor") {
    val context = LocalContext.current
    val uri by viewModel.extractVideoUri.collectAsStateWithLifecycle()

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { pickedUri ->
        if (pickedUri != null) {
            viewModel.extractVideoUri.value = pickedUri
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (uri == null) {
            SelectAssetPlaceholder(
                title = "Select Source Video",
                desc = "Select any .mp4 file. We will extract the high-quality soundtrack as audio.",
                icon = Icons.Default.VideoLibrary,
                onPick = { filePicker.launch(arrayOf("video/*")) }
            )
        } else {
            AssetSelectedSummaryCard(
                name = getFileNameFromUri(context, uri!!) ?: "video_file.mp4",
                size = getFileSizeFromUri(context, uri!!),
                durationMs = 0L,
                label = "SOURCE VIDEO DETECTED",
                iconColor = Color(0xFFFFB74D),
                onRePick = { filePicker.launch(arrayOf("video/*")) }
            )

            Spacer(modifier = Modifier.height(12.dp))

            Button(
                onClick = { viewModel.executeExtract(type) },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFB74D)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Icon(imageVector = Icons.Default.Download, contentDescription = "Extract button", tint = Color.Black)
                Spacer(modifier = Modifier.width(8.dp))
                Text("EXTRACT AUDIO STREAM", color = Color.Black, fontWeight = FontWeight.Bold)
            }
        }
    }
}

// 7. WORKSPACE: AUDIO LOOPER
@Composable
fun LooperWorkspace(viewModel: MediaViewModel) {
    val context = LocalContext.current
    val uri by viewModel.looperUri.collectAsStateWithLifecycle()
    val counts by viewModel.loopCount.collectAsStateWithLifecycle()

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { pickedUri ->
        if (pickedUri != null) {
            viewModel.looperUri.value = pickedUri
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (uri == null) {
            SelectAssetPlaceholder(
                title = "Pick Target Audio Track",
                desc = "Select any audio track. Loop repeats the media file seamlessly multiple times.",
                icon = Icons.Default.Loop,
                onPick = { filePicker.launch(arrayOf("audio/*")) }
            )
        } else {
            AssetSelectedSummaryCard(
                name = getFileNameFromUri(context, uri!!) ?: "audio_loop_source",
                size = getFileSizeFromUri(context, uri!!),
                durationMs = 0L,
                onRePick = { filePicker.launch(arrayOf("audio/*")) }
            )

            Text(
                text = "LOOP MULTIPLIER",
                color = Color.Gray,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.2.sp,
                modifier = Modifier.align(Alignment.Start)
            )

            // Dynamic repeat count row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(2, 3, 5, 10).forEach { c ->
                    val isSelected = counts == c
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = if (isSelected) Color(0xFF23393B) else Color(0xFF131317)
                        ),
                        border = BorderStroke(
                            1.dp,
                            if (isSelected) Color(0xFF80DEEA) else Color(0xFF1E1E24)
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .clickable { viewModel.loopCount.value = c }
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "${c}x",
                                color = if (isSelected) Color(0xFF80DEEA) else Color.Gray,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Button(
                onClick = { viewModel.executeLoop() },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF80DEEA)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Icon(imageVector = Icons.Default.Check, contentDescription = "Run Loop", tint = Color.Black)
                Spacer(modifier = Modifier.width(8.dp))
                Text("APPLY LOOP & CONVERT", color = Color.Black, fontWeight = FontWeight.Bold)
            }
        }
    }
}

// 8. WORKSPACE: RECORD WITH BACKGROUND MUSIC (Multi-track recording module)
@Composable
fun RecorderWorkspace(viewModel: MediaViewModel) {
    val context = LocalContext.current
    val bgmUri by viewModel.recordBgmUri.collectAsStateWithLifecycle()
    val isRecording by viewModel.isRecording.collectAsStateWithLifecycle()
    val secondCount by viewModel.recordingDurationSeconds.collectAsStateWithLifecycle()

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { pickedUri ->
        if (pickedUri != null) {
            viewModel.recordBgmUri.value = pickedUri
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xFF131317)),
            border = BorderStroke(1.dp, Color(0xFF1E1E24)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "OPTIONAL BACKGROUND MUSIC (BGM)",
                    color = Color.Gray,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
                Spacer(modifier = Modifier.height(10.dp))
                if (bgmUri == null) {
                    Button(
                        onClick = { filePicker.launch(arrayOf("audio/*")) },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E1E24)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(imageVector = Icons.Default.Add, contentDescription = "bgm icon", tint = Color.LightGray)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Add Background Soundtrack", color = Color.LightGray)
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(imageVector = Icons.Default.MusicNote, contentDescription = "bgm loaded", tint = Color(0xFF80DEEA))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = getFileNameFromUri(context, bgmUri!!) ?: "BGM Track",
                            color = Color.White,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { viewModel.recordBgmUri.value = null }) {
                            Icon(imageVector = Icons.Default.Close, contentDescription = "Remove music icon", tint = Color.Gray)
                        }
                    }
                }
            }
        }

        // Animated mic feedback container
        Box(
            modifier = Modifier
                .size(160.dp)
                .background(Color(0xFF131317), shape = CircleShape)
                .border(2.dp, if (isRecording) Color(0xFFEF5350) else Color(0xFF1E1E24), shape = CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = Icons.Default.Mic,
                    contentDescription = "Microphone tracker Icon",
                    tint = if (isRecording) Color(0xFFEF5350) else Color.LightGray,
                    modifier = Modifier.size(48.dp)
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "%02d:%02d".format(secondCount / 60, secondCount % 60),
                    color = Color.White,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold
                )
                if (isRecording) {
                    Text(
                        text = "LIVE MIX RECORDING",
                        color = Color(0xFFEF5350),
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        }

        InteractiveSpectrumWave(isRecording)

        if (!isRecording) {
            Button(
                onClick = { viewModel.startMicrophoneRecording() },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFAED581)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Icon(imageVector = Icons.Default.Mic, contentDescription = "Launch Mic", tint = Color.Black)
                Spacer(modifier = Modifier.width(8.dp))
                Text("START DYNAMIC RECPLAY", color = Color.Black, fontWeight = FontWeight.Bold)
            }
        } else {
            Button(
                onClick = { viewModel.stopAndProcessRecording() },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF5350)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Icon(imageVector = Icons.Default.Stop, contentDescription = "Halt Mic", tint = Color.White)
                Spacer(modifier = Modifier.width(8.dp))
                Text("HALT & COMPOSE MIX", color = Color.White, fontWeight = FontWeight.Bold)
            }
        }
    }
}

// 9. WORKSPACE: COMBINE VIDEO WITH AUDIO
@Composable
fun CombineVideoAudioWorkspace(viewModel: MediaViewModel) {
    val context = LocalContext.current
    val vidUri by viewModel.combineVideoUri.collectAsStateWithLifecycle()
    val audUri by viewModel.combineAudioUri.collectAsStateWithLifecycle()

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { pickedUri ->
        if (pickedUri != null) {
            viewModel.combineVideoUri.value = pickedUri
        }
    }

    val audioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { pickedUri ->
        if (pickedUri != null) {
            viewModel.combineAudioUri.value = pickedUri
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Video Picker
        if (vidUri == null) {
            SelectAssetPlaceholder(
                title = "Select Base Video File",
                desc = "Select any .mp4 file. The video track remains unchanged.",
                icon = Icons.Default.VideoLibrary,
                onPick = { videoPicker.launch(arrayOf("video/*")) }
            )
        } else {
            AssetSelectedSummaryCard(
                name = getFileNameFromUri(context, vidUri!!) ?: "video_base.mp4",
                size = getFileSizeFromUri(context, vidUri!!),
                durationMs = 0L,
                label = "BASE VIDEO TRACK LOADED",
                iconColor = Color(0xFFF06292),
                onRePick = { videoPicker.launch(arrayOf("video/*")) }
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        // Audio Picker
        if (audUri == null) {
            SelectAssetPlaceholder(
                title = "Select Custom Audio Track",
                desc = "Select any audio track (.mp3, .m4a, .wav) to combine into your video.",
                icon = Icons.Default.MusicNote,
                onPick = { audioPicker.launch(arrayOf("audio/*")) }
            )
        } else {
            AssetSelectedSummaryCard(
                name = getFileNameFromUri(context, audUri!!) ?: "bgm_soundtrack",
                size = getFileSizeFromUri(context, audUri!!),
                durationMs = 0L,
                label = "SOUNDTRACK MULTIPLEXED READY",
                iconColor = Color(0xFF64B5F6),
                onRePick = { audioPicker.launch(arrayOf("audio/*")) }
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        AnimatedVisibility(visible = vidUri != null && audUri != null) {
            Button(
                onClick = { viewModel.executeCombineVideoAudio() },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF06292)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Icon(imageVector = Icons.Default.MovieFilter, contentDescription = "Combine stream", tint = Color.Black)
                Spacer(modifier = Modifier.width(8.dp))
                Text("COMBINE & EXPORT TRACKS", color = Color.Black, fontWeight = FontWeight.Bold)
            }
        }
    }
}

// 10. WORKSPACE: MIX BACKGROUND MUSIC (Add bgm to voice)
@Composable
fun AddBgmWorkspace(viewModel: MediaViewModel) {
    val context = LocalContext.current
    val voice by viewModel.mixerVoiceUri.collectAsStateWithLifecycle()
    val music by viewModel.mixerMusicUri.collectAsStateWithLifecycle()
    val voiceVol by viewModel.mixerVoiceVol.collectAsStateWithLifecycle()
    val musicVol by viewModel.mixerMusicVol.collectAsStateWithLifecycle()

    val voicePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { pickedUri ->
        if (pickedUri != null) {
            viewModel.mixerVoiceUri.value = pickedUri
        }
    }

    val musicPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { pickedUri ->
        if (pickedUri != null) {
            viewModel.mixerMusicUri.value = pickedUri
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Voice input picker
        if (voice == null) {
            SelectAssetPlaceholder(
                title = "Select Primary Speech Voice",
                desc = "Select your main audio or voice message track. Volume is kept high by default.",
                icon = Icons.Default.RecordVoiceOver,
                onPick = { voicePicker.launch(arrayOf("audio/*")) }
            )
        } else {
            AssetSelectedSummaryCard(
                name = getFileNameFromUri(context, voice!!) ?: "primary_vocals",
                size = getFileSizeFromUri(context, voice!!),
                durationMs = 0L,
                label = "PRIMARY VOICE LOADED",
                iconColor = Color(0xFFAED581),
                onRePick = { voicePicker.launch(arrayOf("audio/*")) }
            )

            // Vocal Volume slider
            VolumeControllerSlider(
                label = "Primary Vocals Volume",
                value = voiceVol,
                onValueChange = { viewModel.mixerVoiceVol.value = it }
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        // Music input picker
        if (music == null) {
            SelectAssetPlaceholder(
                title = "Select Background Soundtrack",
                desc = "Select the instrumental BGM track. Recommended volume is 20-40%.",
                icon = Icons.Default.MusicNote,
                onPick = { musicPicker.launch(arrayOf("audio/*")) }
            )
        } else {
            AssetSelectedSummaryCard(
                name = getFileNameFromUri(context, music!!) ?: "bgm_soundtrack",
                size = getFileSizeFromUri(context, music!!),
                durationMs = 0L,
                label = "INSTRUMENTAL BGM LOADED",
                iconColor = Color(0xFF64B5F6),
                onRePick = { musicPicker.launch(arrayOf("audio/*")) }
            )

            // BGM Volume slider
            VolumeControllerSlider(
                label = "Background Soundtrack Volume",
                value = musicVol,
                onValueChange = { viewModel.mixerMusicVol.value = it }
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        AnimatedVisibility(visible = voice != null && music != null) {
            Button(
                onClick = { viewModel.executeMix() },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF64B5F6)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Icon(imageVector = Icons.Default.Tune, contentDescription = "tune slider", tint = Color.Black)
                Spacer(modifier = Modifier.width(8.dp))
                Text("MIX SOUNDTRACKS NOW", color = Color.Black, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun VolumeControllerSlider(label: String, value: Float, onValueChange: (Float) -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF131317)),
        border = BorderStroke(1.dp, Color(0xFF1E1E24)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(text = label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text(text = "${(value * 100).toInt()}%", color = Color(0xFF80DEEA), fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(modifier = Modifier.height(4.dp))
            Slider(
                value = value,
                onValueChange = onValueChange,
                valueRange = 0f..1.5f,
                colors = SliderDefaults.colors(
                    thumbColor = Color(0xFF80DEEA),
                    activeTrackColor = Color(0xFF2C565A),
                    inactiveTrackColor = Color(0xFF1E1E24)
                )
            )
        }
    }
}

// 11. WORKSPACE: ADD MUSIC TO PHOTO (Photo slide creator)
@Composable
fun AddMusicToPhotoWorkspace(viewModel: MediaViewModel) {
    val context = LocalContext.current
    val imgUris by viewModel.photoImageUris.collectAsStateWithLifecycle()
    val audUri by viewModel.photoAudioUri.collectAsStateWithLifecycle()

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { pickedUris ->
        if (pickedUris.isNotEmpty()) {
            viewModel.photoImageUris.value = pickedUris
        }
    }

    val audioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { pickedUri ->
        if (pickedUri != null) {
            viewModel.photoAudioUri.value = pickedUri
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Image Picker
        if (imgUris.isEmpty()) {
            SelectAssetPlaceholder(
                title = "Select Slideshow Photos",
                desc = "Select any .jpg or .png illustrations. They represent the video display.",
                icon = Icons.Default.InsertPhoto,
                onPick = { imagePicker.launch(arrayOf("image/*")) }
            )
        } else {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clickable { imagePicker.launch(arrayOf("image/*")) },
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF2B2930)),
                border = BorderStroke(1.dp, Color(0xFF49454F))
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxWidth()) {
                    AsyncImage(
                        model = imgUris.firstOrNull(),
                        contentDescription = "Selected Photo",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .fillMaxHeight()
                    )
                    
                    if (imgUris.size > 1) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = Color.Black.copy(alpha = 0.6f)),
                            modifier = Modifier.align(Alignment.TopEnd).padding(16.dp)
                        ) {
                            Text(
                                text = "+${imgUris.size - 1}",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        // Audio Picker
        if (audUri == null) {
            SelectAssetPlaceholder(
                title = "Select Background Music",
                desc = "Select the audio song. The video duration will match this song fully.",
                icon = Icons.Default.MusicNote,
                onPick = { audioPicker.launch(arrayOf("audio/*")) }
            )
        } else {
            AssetSelectedSummaryCard(
                name = com.example.getFileNameFromUri(context, audUri!!) ?: "soundtrack_audio",
                size = com.example.getFileSizeFromUri(context, audUri!!),
                durationMs = 0L,
                label = "AUDIO SOUNDTRACK DETECTED",
                iconColor = Color(0xFFD0BCFF),
                onRePick = { audioPicker.launch(arrayOf("audio/*")) }
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        AnimatedVisibility(visible = imgUris.isNotEmpty() && audUri != null) {
            Button(
                onClick = { viewModel.executePhotoMusicSlider() },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFD54F)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Icon(imageVector = Icons.Default.MovieFilter, contentDescription = "photo video stream icon", tint = Color.Black)
                Spacer(modifier = Modifier.width(8.dp))
                Text("COMPILE RENDER SLIDESHOW", color = Color.Black, fontWeight = FontWeight.Bold)
            }
        }
    }
}

// 12. RINGTONE MAKER WORKSPACE
@Composable
fun RingtoneWorkspace(viewModel: MediaViewModel) {
    val context = LocalContext.current
    val uri by viewModel.pickedAudioCutter.collectAsStateWithLifecycle()
    val startMs by viewModel.cutterStartMs.collectAsStateWithLifecycle()
    val endMs by viewModel.cutterEndMs.collectAsStateWithLifecycle()
    val totalDurationMs by viewModel.cutterFileDurationMs.collectAsStateWithLifecycle()

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { pickedUri ->
        if (pickedUri != null) {
            viewModel.pickedAudioCutter.value = pickedUri
            viewModel.updateCutterDuration(context, pickedUri)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Helpful ringtone making instructions tips
        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1B1424)),
            border = BorderStroke(1.dp, Color(0xFF322644)),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(imageVector = Icons.Default.Info, contentDescription = "Tip Icon", tint = Color(0xFFD0BCFF))
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "💡 Tip: Ringtones should generally be trimmed under 30 seconds to repeat seamlessly.",
                    color = Color(0xFFECE6F0),
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        if (uri == null) {
            SelectAssetPlaceholder(
                title = "Choose Calling Soundtrack",
                desc = "Select any audio track to trim, loop, and export seamlessly as your dynamic call alert.",
                icon = Icons.Default.Notifications,
                onPick = { filePicker.launch(arrayOf("audio/*")) }
            )
        } else {
            AssetSelectedSummaryCard(
                name = getFileNameFromUri(context, uri!!) ?: "calling_soundtrack",
                size = getFileSizeFromUri(context, uri!!),
                durationMs = totalDurationMs,
                onRePick = { filePicker.launch(arrayOf("audio/*")) }
            )

            InteractiveRangeSliders(
                startMs = startMs,
                endMs = endMs,
                totalMs = totalDurationMs,
                onStartChange = { viewModel.cutterStartMs.value = it },
                onEndChange = { viewModel.cutterEndMs.value = it }
            )

            InteractiveSpectrumWave()

            Button(
                onClick = { viewModel.executeTrim() },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFBA68C8)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Icon(imageVector = Icons.Default.NotificationsActive, contentDescription = "Alert active", tint = Color.Black)
                Spacer(modifier = Modifier.width(8.dp))
                Text("CROP & SAVE ALERTS", color = Color.Black, fontWeight = FontWeight.Bold)
            }
        }
    }
}

// 13. reusable utility modular designs
@Composable
fun SelectAssetPlaceholder(
    title: String,
    desc: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onPick: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF2B2930)),
        border = BorderStroke(1.dp, Color(0xFF49454F)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onPick),
        shape = RoundedCornerShape(24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 40.dp, horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color(0xFFD0BCFF),
                modifier = Modifier.size(44.dp)
            )

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = title,
                color = Color(0xFFE6E1E5),
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = desc,
                color = Color(0x99E6E1E5),
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
                lineHeight = 15.sp,
                modifier = Modifier.fillMaxWidth(0.85f)
            )
        }
    }
}

@Composable
fun AssetSelectedSummaryCard(
    name: String,
    size: Long,
    durationMs: Long = 0L,
    label: String = "AUDIO SOURCE LOADED",
    iconColor: Color = Color(0xFFD0BCFF),
    onRePick: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF2B2930)),
        border = BorderStroke(1.dp, Color(0xFF49454F)),
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .background(iconColor.copy(alpha = 0.15f), shape = CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.MusicNote,
                    contentDescription = null,
                    tint = iconColor,
                    modifier = Modifier.size(18.dp)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    color = iconColor,
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
                Text(
                    text = name,
                    color = Color(0xFFE6E1E5),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Size: %s %s".format(
                        formatBytes(size),
                        if (durationMs > 0) " | Duration: %s".format(formatSeconds(durationMs / 1000)) else ""
                    ),
                    color = Color(0x99E6E1E5),
                    fontSize = 10.sp
                )
            }

            Button(
                onClick = onRePick,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF49454F)),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text("CHANGE", color = Color(0xFFE6E1E5), fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun InteractiveRangeSliders(
    startMs: Long,
    endMs: Long,
    totalMs: Long,
    onStartChange: (Long) -> Unit,
    onEndChange: (Long) -> Unit
) {
    val durationS = totalMs.toFloat() / 1000f

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xFF2B2930)),
            border = BorderStroke(1.dp, Color(0xFF49454F)),
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(text = "Cutter Start Range", color = Color(0xFFE6E1E5), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Text(text = formatSeconds(startMs / 1000), color = Color(0xFFD0BCFF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(modifier = Modifier.height(4.dp))
                Slider(
                    value = startMs.toFloat() / 1000f,
                    onValueChange = { onStartChange((it * 1000).toLong().coerceIn(0, endMs - 100)) },
                    valueRange = 0f..durationS,
                    colors = SliderDefaults.colors(
                        thumbColor = Color(0xFFD0BCFF),
                        activeTrackColor = Color(0xFF332D41)
                    )
                )
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xFF2B2930)),
            border = BorderStroke(1.dp, Color(0xFF49454F)),
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(text = "Cutter End Range", color = Color(0xFFE6E1E5), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Text(text = formatSeconds(endMs / 1000), color = Color(0xFFD0BCFF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(modifier = Modifier.height(4.dp))
                Slider(
                    value = endMs.toFloat() / 1000f,
                    onValueChange = { onEndChange((it * 1000).toLong().coerceIn(startMs + 100, totalMs)) },
                    valueRange = 0f..durationS,
                    colors = SliderDefaults.colors(
                        thumbColor = Color(0xFFD0BCFF),
                        activeTrackColor = Color(0xFF332D41)
                    )
                )
            }
        }
    }
}

@Composable
fun InteractiveSpectrumWave(isRecording: Boolean = false) {
    var tick by remember { mutableStateOf(0f) }

    LaunchedEffect(isRecording) {
        if (isRecording) {
            while (true) {
                tick += 0.2f
                delay(70)
            }
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF2B2930)),
        border = BorderStroke(1.dp, Color(0xFF49454F)),
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier
            .fillMaxWidth()
            .height(72.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            SimulatedWaveform(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp),
                pulseFactor = tick
            )
        }
    }
}

@Composable
fun SimulatedWaveform(modifier: Modifier = Modifier, pulseFactor: Float = 0f) {
    Canvas(modifier = modifier) {
        val width = size.width
        val height = size.height
        val barCount = 42
        val barWidth = width / (barCount * 1.5f)
        val brush = Brush.linearGradient(
            colors = listOf(Color(0xFFD0BCFF), Color(0xFF80DEEA))
        )

        for (i in 0 until barCount) {
            val relativeX = i.toFloat() / barCount
            val sinVal = sin(relativeX * Math.PI * 2.5).toFloat().coerceAtLeast(0.12f)
            val barHeight = height * 0.75f * sinVal * (0.8f + 0.2f * sin(i * 0.8f + pulseFactor))

            val xPos = i * (barWidth * 1.5f) + barWidth / 2f
            val yStart = (height - barHeight) / 2f

            drawRoundRect(
                brush = brush,
                topLeft = androidx.compose.ui.geometry.Offset(xPos, yStart),
                size = androidx.compose.ui.geometry.Size(barWidth, barHeight),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}

// 14. EXPORT OR SHARE MEDIA HELPERS
fun shareMediaFile(context: Context, item: MediaItem) {
    try {
        val file = File(item.filePath)
        val authority = "${context.packageName}.fileprovider"
        val uri = FileProvider.getUriForFile(context, authority, file)

        val intent = Intent(Intent.ACTION_SEND).apply {
            type = if (item.fileName.endsWith(".mp4")) "video/*" else "audio/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share Media File"))
    } catch (e: Exception) {
        Toast.makeText(context, "Error sharing media file: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
    }
}

// Android Storage File Query Metadata Extractor helpers
fun getFileNameFromUri(context: Context, uri: Uri): String? {
    if (uri.scheme == "content") {
        val cursor = context.contentResolver.query(uri, null, null, null, null)
        cursor?.use {
            if (it.moveToFirst()) {
                val idx = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return it.getString(idx)
            }
        }
    }
    return uri.path?.let { File(it).name }
}

fun getFileSizeFromUri(context: Context, uri: Uri): Long {
    if (uri.scheme == "content") {
        val cursor = context.contentResolver.query(uri, null, null, null, null)
        cursor?.use {
            if (it.moveToFirst()) {
                val idx = it.getColumnIndex(OpenableColumns.SIZE)
                if (idx >= 0) return it.getLong(idx)
            }
        }
    }
    return uri.path?.let { File(it).length() } ?: 0L
}

fun formatBytes(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val units = arrayOf("B", "KB", "MB")
    val digitGroups = (Math.log10(bytes.toDouble()) / Math.log10(1024.0)).toInt().coerceIn(0, 2)
    return String.format("%.2f %s", bytes / Math.pow(1024.0, digitGroups.toDouble()), units[digitGroups])
}

fun formatSeconds(seconds: Long): String {
    val sec = seconds % 60
    val min = seconds / 60
    return "%d:%02d".format(min, sec)
}

suspend fun delay(timeMs: Long) {
    kotlinx.coroutines.delay(timeMs)
}
