package com.naxs.player

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

enum class MediaKind { AUDIO, VIDEO }
enum class SortMode { TITLE_ASC, TITLE_DESC, DURATION_DESC }
enum class AppTab { LIBRARY, PLAYLISTS, FEED }

data class MediaTrack(
    val id: Long,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val uri: Uri,
    val kind: MediaKind
)

data class NaxsPlaylist(
    val id: String,
    val name: String,
    val trackIds: List<Long>
)

private val NaxsDarkBg = Color(0xFF060B14)
private val NaxsCardBg = Color(0xFF0D172A)
private val NaxsBluePrimary = Color(0xFF1D63FF)
private val NaxsBlueGlow = Color(0xFF38BDF8)
private val NaxsTextPrimary = Color(0xFFF8FAFC)
private val NaxsTextMuted = Color(0xFF94A3B8)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            NaxsApp()
        }
    }
}

@Composable
fun NaxsApp() {
    val context = LocalContext.current
    var isArabic by remember { mutableStateOf(true) }
    var activeTab by remember { mutableStateOf(AppTab.LIBRARY) }
    var mediaMode by remember { mutableStateOf(MediaKind.AUDIO) }
    var sortMode by remember { mutableStateOf(SortMode.TITLE_ASC) }
    var isShuffleEnabled by remember { mutableStateOf(false) }

    var allTracks by remember { mutableStateOf<List<MediaTrack>>(emptyList()) }
    var activeQueue by remember { mutableStateOf<List<MediaTrack>>(emptyList()) }
    var currentTrack by remember { mutableStateOf<MediaTrack?>(null) }
    var isPlaying by remember { mutableStateOf(false) }

    var playlists by remember {
        mutableStateOf(
            listOf(
                NaxsPlaylist("pl_1", if (isArabic) "مختارات naxs" else "naxs Picks", emptyList()),
                NaxsPlaylist("pl_2", if (isArabic) "فيديوهات سريعة" else "Quick Reels", emptyList())
            )
        )
    }
    var selectedPlaylistId by remember { mutableStateOf<String?>(null) }
    var newPlaylistName by remember { mutableStateOf("") }
    var showCreatePlaylistDialog by remember { mutableStateOf(false) }

    var multiSelectMode by remember { mutableStateOf(false) }
    val selectedTrackIds = remember { mutableStateListOf<Long>() }
    var showAddToPlaylistSheet by remember { mutableStateOf(false) }

    val exoPlayer = remember {
        ExoPlayer.Builder(context).build().apply {
            repeatMode = Player.REPEAT_MODE_ALL
        }
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val mediaIdLong = mediaItem?.mediaId?.toLongOrNull()
                if (mediaIdLong != null) {
                    currentTrack = activeQueue.find { it.id == mediaIdLong } ?: currentTrack
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    val requiredPermissions = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(
                Manifest.permission.READ_MEDIA_AUDIO,
                Manifest.permission.READ_MEDIA_VIDEO
            )
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    fun hasMediaPermissions(): Boolean {
        return requiredPermissions.all { perm ->
            ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }
    }

    var permissionsGranted by remember { mutableStateOf(hasMediaPermissions()) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        permissionsGranted = result.values.all { it }
    }

    LaunchedEffect(permissionsGranted) {
        if (permissionsGranted) {
            allTracks = loadDeviceMedia(context)
        }
    }

    fun playTracks(tracks: List<MediaTrack>, startIndex: Int = 0) {
        if (tracks.isEmpty()) return
        val ordered = if (isShuffleEnabled) tracks.shuffled() else tracks
        val safeIndex = startIndex.coerceIn(0, ordered.lastIndex)
        activeQueue = ordered
        currentTrack = ordered[safeIndex]

        exoPlayer.shuffleModeEnabled = isShuffleEnabled
        exoPlayer.setMediaItems(
            ordered.map { track ->
                MediaItem.Builder()
                    .setUri(track.uri)
                    .setMediaId(track.id.toString())
                    .build()
            },
            safeIndex,
            0L
        )
        exoPlayer.prepare()
        exoPlayer.play()
    }

    val filteredTracks = remember(allTracks, mediaMode, sortMode) {
        val base = allTracks.filter { it.kind == mediaMode }
        when (sortMode) {
            SortMode.TITLE_ASC -> base.sortedBy { it.title.lowercase(Locale.getDefault()) }
            SortMode.TITLE_DESC -> base.sortedByDescending { it.title.lowercase(Locale.getDefault()) }
            SortMode.DURATION_DESC -> base.sortedByDescending { it.durationMs }
        }
    }

    val layoutDirection = if (isArabic) LayoutDirection.Rtl else LayoutDirection.Ltr

    CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = NaxsDarkBg
        ) {
            Scaffold(
                containerColor = NaxsDarkBg,
                topBar = {
                    NaxsTopBar(
                        isArabic = isArabic,
                        mediaMode = mediaMode,
                        isShuffleEnabled = isShuffleEnabled,
                        multiSelectMode = multiSelectMode,
                        selectedCount = selectedTrackIds.size,
                        onToggleLanguage = { isArabic = !isArabic },
                        onSelectMode = { mode ->
                            mediaMode = mode
                            if (mode == MediaKind.VIDEO && activeTab == AppTab.LIBRARY) {
                                activeTab = AppTab.FEED
                            } else if (mode == MediaKind.AUDIO && activeTab == AppTab.FEED) {
                                activeTab = AppTab.LIBRARY
                            }
                        },
                        onCycleSort = {
                            sortMode = when (sortMode) {
                                SortMode.TITLE_ASC -> SortMode.TITLE_DESC
                                SortMode.TITLE_DESC -> SortMode.DURATION_DESC
                                SortMode.DURATION_DESC -> SortMode.TITLE_ASC
                            }
                        },
                        onToggleShuffle = {
                            isShuffleEnabled = !isShuffleEnabled
                            exoPlayer.shuffleModeEnabled = isShuffleEnabled
                        },
                        onToggleMultiSelect = {
                            multiSelectMode = !multiSelectMode
                            if (!multiSelectMode) selectedTrackIds.clear()
                        },
                        onOpenAddToPlaylist = {
                            if (selectedTrackIds.isNotEmpty()) {
                                showAddToPlaylistSheet = true
                            }
                        }
                    )
                },
                bottomBar = {
                    Column(modifier = Modifier.background(NaxsCardBg)) {
                        currentTrack?.let { track ->
                            MiniPlayerBar(
                                track = track,
                                isPlaying = isPlaying,
                                isArabic = isArabic,
                                onTogglePlay = {
                                    if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                                },
                                onNext = {
                                    if (exoPlayer.hasNextMediaItem()) exoPlayer.seekToNextMediaItem()
                                },
                                onPrev = {
                                    if (exoPlayer.hasPreviousMediaItem()) exoPlayer.seekToPreviousMediaItem()
                                }
                            )
                        }
                        NavigationBar(
                            containerColor = NaxsCardBg,
                            contentColor = NaxsTextPrimary
                        ) {
                            NavigationBarItem(
                                selected = activeTab == AppTab.LIBRARY,
                                onClick = { activeTab = AppTab.LIBRARY },
                                icon = { Icon(Icons.Rounded.LibraryMusic, contentDescription = null) },
                                label = { Text(if (isArabic) "المكتبة" else "Library") },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = NaxsBlueGlow,
                                    selectedTextColor = NaxsBlueGlow,
                                    unselectedIconColor = NaxsTextMuted,
                                    unselectedTextColor = NaxsTextMuted,
                                    indicatorColor = NaxsBluePrimary.copy(alpha = 0.2f)
                                )
                            )
                            NavigationBarItem(
                                selected = activeTab == AppTab.PLAYLISTS,
                                onClick = { activeTab = AppTab.PLAYLISTS },
                                icon = { Icon(Icons.AutoMirrored.Rounded.QueueMusic, contentDescription = null) },
                                label = { Text(if (isArabic) "القوائم" else "Playlists") },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = NaxsBlueGlow,
                                    selectedTextColor = NaxsBlueGlow,
                                    unselectedIconColor = NaxsTextMuted,
                                    unselectedTextColor = NaxsTextMuted,
                                    indicatorColor = NaxsBluePrimary.copy(alpha = 0.2f)
                                )
                            )
                            NavigationBarItem(
                                selected = activeTab == AppTab.FEED,
                                onClick = {
                                    mediaMode = MediaKind.VIDEO
                                    activeTab = AppTab.FEED
                                },
                                icon = { Icon(Icons.Rounded.SmartDisplay, contentDescription = null) },
                                label = { Text(if (isArabic) "الفيديو" else "Reels") },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = NaxsBlueGlow,
                                    selectedTextColor = NaxsBlueGlow,
                                    unselectedIconColor = NaxsTextMuted,
                                    unselectedTextColor = NaxsTextMuted,
                                    indicatorColor = NaxsBluePrimary.copy(alpha = 0.2f)
                                )
                            )
                        }
                    }
                }
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (!permissionsGranted) {
                        PermissionPromptCard(
                            isArabic = isArabic,
                            onRequestPermission = {
                                permissionLauncher.launch(requiredPermissions)
                            }
                        )
                    } else {
                        when (activeTab) {
                            AppTab.LIBRARY -> {
                                TrackListView(
                                    tracks = filteredTracks,
                                    currentTrackId = currentTrack?.id,
                                    isArabic = isArabic,
                                    multiSelectMode = multiSelectMode,
                                    selectedIds = selectedTrackIds,
                                    onTrackClick = { track, index ->
                                        if (multiSelectMode) {
                                            if (selectedTrackIds.contains(track.id)) {
                                                selectedTrackIds.remove(track.id)
                                            } else {
                                                selectedTrackIds.add(track.id)
                                            }
                                        } else {
                                            playTracks(filteredTracks, index)
                                        }
                                    },
                                    onQuickAddToPlaylist = { track ->
                                        selectedTrackIds.clear()
                                        selectedTrackIds.add(track.id)
                                        showAddToPlaylistSheet = true
                                    }
                                )
                            }

                            AppTab.PLAYLISTS -> {
                                PlaylistsView(
                                    playlists = playlists,
                                    allTracks = allTracks,
                                    selectedPlaylistId = selectedPlaylistId,
                                    isArabic = isArabic,
                                    onSelectPlaylist = { selectedPlaylistId = it },
                                    onOpenCreateDialog = { showCreatePlaylistDialog = true },
                                    onPlayPlaylist = { plTracks -> playTracks(plTracks, 0) }
                                )
                            }

                            AppTab.FEED -> {
                                val videoTracks = allTracks.filter { it.kind == MediaKind.VIDEO }
                                TikTokVideoFeed(
                                    videos = videoTracks,
                                    exoPlayer = exoPlayer,
                                    isArabic = isArabic,
                                    onVideoSelected = { video ->
                                        currentTrack = video
                                    }
                                )
                            }
                        }
                    }
                }
            }

            if (showCreatePlaylistDialog) {
                AlertDialog(
                    onDismissRequest = { showCreatePlaylistDialog = false },
                    containerColor = NaxsCardBg,
                    titleContentColor = NaxsTextPrimary,
                    textContentColor = NaxsTextPrimary,
                    title = {
                        Text(if (isArabic) "قائمة تشغيل جديدة" else "New Playlist")
                    },
                    text = {
                        OutlinedTextField(
                            value = newPlaylistName,
                            onValueChange = { newPlaylistName = it },
                            singleLine = true,
                            placeholder = {
                                Text(if (isArabic) "اسم القائمة..." else "Playlist name...")
                            }
                        )
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                val cleanName = newPlaylistName.trim()
                                if (cleanName.isNotEmpty()) {
                                    playlists = playlists + NaxsPlaylist(
                                        id = "pl_${System.currentTimeMillis()}",
                                        name = cleanName,
                                        trackIds = selectedTrackIds.toList()
                                    )
                                    newPlaylistName = ""
                                    selectedTrackIds.clear()
                                    multiSelectMode = false
                                    showCreatePlaylistDialog = false
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = NaxsBluePrimary)
                        ) {
                            Text(if (isArabic) "إنشاء" else "Create")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showCreatePlaylistDialog = false }) {
                            Text(if (isArabic) "إلغاء" else "Cancel", color = NaxsTextMuted)
                        }
                    }
                )
            }

            if (showAddToPlaylistSheet) {
                AlertDialog(
                    onDismissRequest = { showAddToPlaylistSheet = false },
                    containerColor = NaxsCardBg,
                    titleContentColor = NaxsTextPrimary,
                    textContentColor = NaxsTextPrimary,
                    title = {
                        Text(
                            if (isArabic) "إضافة (${selectedTrackIds.size}) إلى قائمة"
                            else "Add (${selectedTrackIds.size}) to Playlist"
                        )
                    },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            playlists.forEach { playlist ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(NaxsDarkBg)
                                        .clickable {
                                            playlists = playlists.map { item ->
                                                if (item.id == playlist.id) {
                                                    item.copy(
                                                        trackIds = (item.trackIds + selectedTrackIds).distinct()
                                                    )
                                                } else {
                                                    item
                                                }
                                            }
                                            selectedTrackIds.clear()
                                            multiSelectMode = false
                                            showAddToPlaylistSheet = false
                                        }
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Rounded.QueueMusic,
                                        contentDescription = null,
                                        tint = NaxsBlueGlow
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(playlist.name, color = NaxsTextPrimary)
                                }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { showAddToPlaylistSheet = false }) {
                            Text(if (isArabic) "إغلاق" else "Close", color = NaxsTextMuted)
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun NaxsTopBar(
    isArabic: Boolean,
    mediaMode: MediaKind,
    isShuffleEnabled: Boolean,
    multiSelectMode: Boolean,
    selectedCount: Int,
    onToggleLanguage: () -> Unit,
    onSelectMode: (MediaKind) -> Unit,
    onCycleSort: () -> Unit,
    onToggleShuffle: () -> Unit,
    onToggleMultiSelect: () -> Unit,
    onOpenAddToPlaylist: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(NaxsBluePrimary.copy(alpha = 0.28f), NaxsDarkBg)
                )
            )
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(NaxsBluePrimary),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "N",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "naxs",
                    color = NaxsTextPrimary,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 22.sp
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (multiSelectMode && selectedCount > 0) {
                    IconButton(onClick = onOpenAddToPlaylist) {
                        Icon(
                            Icons.AutoMirrored.Rounded.PlaylistAdd,
                            contentDescription = null,
                            tint = NaxsBlueGlow
                        )
                    }
                }
                IconButton(onClick = onToggleMultiSelect) {
                    Icon(
                        Icons.Rounded.Checklist,
                        contentDescription = null,
                        tint = if (multiSelectMode) NaxsBlueGlow else NaxsTextPrimary
                    )
                }
                IconButton(onClick = onToggleShuffle) {
                    Icon(
                        Icons.Rounded.Shuffle,
                        contentDescription = null,
                        tint = if (isShuffleEnabled) NaxsBlueGlow else NaxsTextPrimary
                    )
                }
                IconButton(onClick = onCycleSort) {
                    Icon(
                        Icons.AutoMirrored.Rounded.Sort,
                        contentDescription = null,
                        tint = NaxsTextPrimary
                    )
                }
                TextButton(onClick = onToggleLanguage) {
                    Text(
                        text = if (isArabic) "EN" else "عربي",
                        color = NaxsBlueGlow,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ModePill(
                label = if (isArabic) "وضع الصوت" else "Audio Mode",
                selected = mediaMode == MediaKind.AUDIO,
                onClick = { onSelectMode(MediaKind.AUDIO) },
                modifier = Modifier.weight(1f)
            )
            ModePill(
                label = if (isArabic) "وضع الفيديو" else "Video Mode",
                selected = mediaMode == MediaKind.VIDEO,
                onClick = { onSelectMode(MediaKind.VIDEO) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun ModePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bgColor = if (selected) NaxsBluePrimary else NaxsCardBg
    val borderColor = if (selected) NaxsBlueGlow else Color.White.copy(alpha = 0.08f)

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) Color.White else NaxsTextMuted,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp
        )
    }
}

@Composable
private fun TrackListView(
    tracks: List<MediaTrack>,
    currentTrackId: Long?,
    isArabic: Boolean,
    multiSelectMode: Boolean,
    selectedIds: List<Long>,
    onTrackClick: (MediaTrack, Int) -> Unit,
    onQuickAddToPlaylist: (MediaTrack) -> Unit
) {
    if (tracks.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = if (isArabic) "لا توجد ملفات أوفلاين متاحة حالياً" else "No offline media files found",
                color = NaxsTextMuted
            )
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(tracks.size) { index ->
            val track = tracks[index]
            val isCurrent = track.id == currentTrackId
            val isSelected = selectedIds.contains(track.id)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (isCurrent) NaxsBluePrimary.copy(alpha = 0.22f) else NaxsCardBg)
                    .border(
                        width = 1.dp,
                        color = if (isCurrent) NaxsBlueGlow.copy(alpha = 0.6f) else Color.Transparent,
                        shape = RoundedCornerShape(14.dp)
                    )
                    .clickable { onTrackClick(track, index) }
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (multiSelectMode) {
                    Checkbox(
                        checked = isSelected,
                        onCheckedChange = { onTrackClick(track, index) },
                        colors = CheckboxDefaults.colors(checkedColor = NaxsBluePrimary)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                } else {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(NaxsBluePrimary.copy(alpha = 0.25f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (track.kind == MediaKind.AUDIO) Icons.Rounded.MusicNote else Icons.Rounded.Videocam,
                            contentDescription = null,
                            tint = NaxsBlueGlow
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        color = NaxsTextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${track.artist} • ${formatDuration(track.durationMs)}",
                        color = NaxsTextMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                IconButton(onClick = { onQuickAddToPlaylist(track) }) {
                    Icon(
                        Icons.AutoMirrored.Rounded.PlaylistAdd,
                        contentDescription = null,
                        tint = NaxsTextMuted
                    )
                }
            }
        }
    }
}

@Composable
private fun PlaylistsView(
    playlists: List<NaxsPlaylist>,
    allTracks: List<MediaTrack>,
    selectedPlaylistId: String?,
    isArabic: Boolean,
    onSelectPlaylist: (String?) -> Unit,
    onOpenCreateDialog: () -> Unit,
    onPlayPlaylist: (List<MediaTrack>) -> Unit
) {
    val activePlaylist = playlists.find { it.id == selectedPlaylistId }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (activePlaylist != null) {
                TextButton(onClick = { onSelectPlaylist(null) }) {
                    Icon(Icons.Rounded.ArrowBack, contentDescription = null, tint = NaxsBlueGlow)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(activePlaylist.name, color = NaxsTextPrimary, fontWeight = FontWeight.Bold)
                }
            } else {
                Text(
                    text = if (isArabic) "قوائم التشغيل" else "Playlists",
                    color = NaxsTextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp
                )
            }

            Button(
                onClick = onOpenCreateDialog,
                colors = ButtonDefaults.buttonColors(containerColor = NaxsBluePrimary)
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null)
                Spacer(modifier = Modifier.width(4.dp))
                Text(if (isArabic) "جديدة" else "New")
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (activePlaylist == null) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(playlists.size) { idx ->
                    val playlist = playlists[idx]
                    val plTracks = allTracks.filter { playlist.trackIds.contains(it.id) }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(NaxsCardBg)
                            .clickable { onSelectPlaylist(playlist.id) }
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(playlist.name, color = NaxsTextPrimary, fontWeight = FontWeight.Bold)
                            Text(
                                text = if (isArabic) "${plTracks.size} عنصر" else "${plTracks.size} items",
                                color = NaxsTextMuted,
                                fontSize = 12.sp
                            )
                        }
                        IconButton(onClick = { onPlayPlaylist(plTracks) }) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = NaxsBlueGlow)
                        }
                    }
                }
            }
        } else {
            val plTracks = allTracks.filter { activePlaylist.trackIds.contains(it.id) }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(plTracks.size) { idx ->
                    val track = plTracks[idx]
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(NaxsCardBg)
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = NaxsBlueGlow)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(track.title, color = NaxsTextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun TikTokVideoFeed(
    videos: List<MediaTrack>,
    exoPlayer: ExoPlayer,
    isArabic: Boolean,
    onVideoSelected: (MediaTrack) -> Unit
) {
    if (videos.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = if (isArabic) "لا توجد مقاطع فيديو على الجهاز" else "No videos found on device",
                color = NaxsTextMuted
            )
        }
        return
    }

    val pagerState = rememberPagerState(pageCount = { videos.size })

    LaunchedEffect(pagerState.currentPage, videos) {
        val currentVideo = videos.getOrNull(pagerState.currentPage) ?: return@LaunchedEffect
        onVideoSelected(currentVideo)
        exoPlayer.setMediaItem(
            MediaItem.Builder()
                .setUri(currentVideo.uri)
                .setMediaId(currentVideo.id.toString())
                .build()
        )
        exoPlayer.repeatMode = Player.REPEAT_MODE_ONE
        exoPlayer.prepare()
        exoPlayer.play()
    }

    VerticalPager(
        state = pagerState,
        modifier = Modifier.fillMaxSize()
    ) { page ->
        val video = videos[page]
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            if (page == pagerState.currentPage) {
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

            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f))
                        )
                    )
                    .padding(16.dp)
            ) {
                Text(
                    text = video.title,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (isArabic) "اسحب للأعلى للتنقل بين الفيديوهات" else "Swipe up for next reel",
                    color = NaxsBlueGlow,
                    fontSize = 12.sp
                )
            }
        }
    }
}

@Composable
private fun MiniPlayerBar(
    track: MediaTrack,
    isPlaying: Boolean,
    isArabic: Boolean,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onPrev: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(NaxsBluePrimary.copy(alpha = 0.18f))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                color = NaxsTextPrimary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = if (isArabic) "يعمل دون اتصال • naxs" else "Offline Playback • naxs",
                color = NaxsBlueGlow,
                fontSize = 11.sp
            )
        }
        IconButton(onClick = onPrev) {
            Icon(Icons.Rounded.SkipPrevious, contentDescription = null, tint = NaxsTextPrimary)
        }
        IconButton(onClick = onTogglePlay) {
            Icon(
                imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = null,
                tint = NaxsBlueGlow
            )
        }
        IconButton(onClick = onNext) {
            Icon(Icons.Rounded.SkipNext, contentDescription = null, tint = NaxsTextPrimary)
        }
    }
}

@Composable
private fun PermissionPromptCard(
    isArabic: Boolean,
    onRequestPermission: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            Icons.Rounded.FolderOpen,
            contentDescription = null,
            tint = NaxsBlueGlow,
            modifier = Modifier.size(56.dp)
        )
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = if (isArabic) "مطلوب إذن الوصول للملفات" else "Media Access Required",
            color = NaxsTextPrimary,
            fontWeight = FontWeight.Bold,
            fontSize = 18.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = if (isArabic)
                "اسمح لتطبيق naxs بقراءة الصوتيات والفيديوهات لتشغيلها أوفلاين وإنشاء قوائم التشغيل."
            else
                "Allow naxs to read audio and video files for offline playback and playlists.",
            color = NaxsTextMuted,
            fontSize = 14.sp
        )
        Spacer(modifier = Modifier.height(18.dp))
        Button(
            onClick = onRequestPermission,
            colors = ButtonDefaults.buttonColors(containerColor = NaxsBluePrimary)
        ) {
            Text(if (isArabic) "منح الإذن" else "Grant Permission")
        }
    }
}

private suspend fun loadDeviceMedia(context: Context): List<MediaTrack> = withContext(Dispatchers.IO) {
    val result = mutableListOf<MediaTrack>()
    val resolver = context.contentResolver

    val audioCollection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    } else {
        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    }

    val audioProjection = arrayOf(
        MediaStore.Audio.Media._ID,
        MediaStore.Audio.Media.TITLE,
        MediaStore.Audio.Media.ARTIST,
        MediaStore.Audio.Media.DURATION
    )

    resolver.query(
        audioCollection,
        audioProjection,
        "${MediaStore.Audio.Media.DURATION} > 0",
        null,
        "${MediaStore.Audio.Media.TITLE} ASC"
    )?.use { cursor ->
        val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
        val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
        val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
        val durCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)

        while (cursor.moveToNext()) {
            val id = cursor.getLong(idCol)
            val title = cursor.getString(titleCol) ?: "Audio #$id"
            val artist = cursor.getString(artistCol) ?: "Unknown"
            val duration = cursor.getLong(durCol)
            val uri = ContentUris.withAppendedId(audioCollection, id)
            result.add(MediaTrack(id, title, artist, duration, uri, MediaKind.AUDIO))
        }
    }

    val videoCollection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    } else {
        MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    }

    val videoProjection = arrayOf(
        MediaStore.Video.Media._ID,
        MediaStore.Video.Media.TITLE,
        MediaStore.Video.Media.DURATION
    )

    resolver.query(
        videoCollection,
        videoProjection,
        null,
        null,
        "${MediaStore.Video.Media.DATE_ADDED} DESC"
    )?.use { cursor ->
        val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
        val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.TITLE)
        val durCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)

        while (cursor.moveToNext()) {
            val id = cursor.getLong(idCol)
            val title = cursor.getString(titleCol) ?: "Video #$id"
            val duration = cursor.getLong(durCol)
            val uri = ContentUris.withAppendedId(videoCollection, id)
            result.add(MediaTrack(id + 1_000_000_000L, title, "naxs Reel", duration, uri, MediaKind.VIDEO))
        }
    }

    result
}

private fun formatDuration(durationMs: Long): String {
    val totalSeconds = (durationMs / 1000).coerceAtLeast(0)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format(Locale.US, "%d:%02d", minutes, seconds)
}
