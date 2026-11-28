
package com.example.drivereels

import android.net.Uri
import android.os.Bundle
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.documentfile.provider.DocumentFile
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            DriveReelsApp()
        }
    }
}

data class ReelVideo(
    val uri: Uri,
    val name: String
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DriveReelsApp() {

    val context = LocalContext.current

    val prefs = remember {
        context.getSharedPreferences("drive_reels", 0)
    }

    var folderUri by remember {
        mutableStateOf(
            prefs.getString("folder", null)?.let { Uri.parse(it) }
        )
    }

    var videos by remember {
        mutableStateOf<List<ReelVideo>>(emptyList())
    }

    var favourites by remember {
        mutableStateOf<Set<String>>(
            prefs.getStringSet("favourites", emptySet())
                ?.toSet() ?: emptySet()
        )
    }

    var bookmarks by remember {
        mutableStateOf<Set<String>>(
            prefs.getStringSet("bookmarks", emptySet())
                ?.toSet() ?: emptySet()
        )
    }

    var history by remember {
        mutableStateOf<Set<String>>(
            prefs.getStringSet("history", emptySet())
                ?.toSet() ?: emptySet()
        )
    }

    var shuffle by remember { mutableStateOf(false) }
    var loopVideo by remember { mutableStateOf(true) }
    var muted by remember { mutableStateOf(false) }

    var showLibrary by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var onlyFavourites by remember { mutableStateOf(false) }

    var error by remember { mutableStateOf<String?>(null) }

    fun scanFolder(uri: Uri) {
        try {
            val root = DocumentFile.fromTreeUri(context, uri)

            videos = root?.listFiles()
                ?.filter { file ->
                    file.isFile &&
                    (
                        file.type?.startsWith("video/") == true ||
                        file.name?.matches(
                            Regex("(?i).*\\.(mp4|mkv|webm|mov|m4v|3gp)$")
                        ) == true
                    )
                }
                ?.map { file ->
                    ReelVideo(
                        uri = file.uri,
                        name = file.name ?: "Video"
                    )
                }
                ?.sortedBy { it.name.lowercase() }
                ?: emptyList()

            error = if (videos.isEmpty()) {
                "No videos found. Check your selected folder."
            } else {
                null
            }

        } catch (e: Exception) {
            error = "Could not read folder: ${e.localizedMessage}"
        }
    }

    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->

        if (uri != null) {

            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {
            }

            folderUri = uri

            prefs.edit()
                .putString("folder", uri.toString())
                .apply()

            scanFolder(uri)
        }
    }

    LaunchedEffect(folderUri) {
        folderUri?.let { scanFolder(it) }
    }

    val visibleVideos = remember(
        videos,
        onlyFavourites,
        favourites,
        shuffle
    ) {
        val filtered = if (onlyFavourites) {
            videos.filter {
                favourites.contains(it.uri.toString())
            }
        } else {
            videos
        }

        if (shuffle) filtered.shuffled() else filtered
    }

    val pagerState = rememberPagerState(
        pageCount = { visibleVideos.size }
    )

    MaterialTheme(
        colorScheme = darkColorScheme()
    ) {

        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {

            when {

                showSettings -> {

                    SettingsScreen(
                        loop = loopVideo,
                        onLoop = { loopVideo = it },
                        muted = muted,
                        onMuted = { muted = it },
                        onBack = { showSettings = false },
                        onChooseFolder = {
                            folderPicker.launch(null)
                        }
                    )
                }

                showLibrary -> {

                    LibraryScreen(
                        videos = videos,
                        favourites = favourites,
                        bookmarks = bookmarks,
                        history = history,
                        onBack = {
                            showLibrary = false
                        },
                        onPick = {
                            showLibrary = false
                        }
                    )
                }

                visibleVideos.isEmpty() -> {

                    EmptyScreen(
                        error = error,
                        hasFolder = folderUri != null,
                        onChoose = {
                            folderPicker.launch(null)
                        },
                        onLibrary = {
                            showLibrary = true
                        }
                    )
                }

                else -> {

                    val current = visibleVideos.getOrNull(
                        pagerState.currentPage
                    )

                    LaunchedEffect(current?.uri) {
                        current?.let { video ->

                            val id = video.uri.toString()

                            history = history + id

                            prefs.edit()
                                .putStringSet(
                                    "history",
                                    history.toSet()
                                )
                                .apply()
                        }
                    }

                    VerticalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize()
                    ) { page ->

                        val video = visibleVideos[page]

                        val videoId = video.uri.toString()

                        ReelPage(
                            video = video,
                            isCurrent = page == pagerState.currentPage,
                            loopVideo = loopVideo,
                            muted = muted,

                            isFavourite = favourites.contains(videoId),

                            isBookmarked = bookmarks.contains(videoId),

                            onFavourite = {

                                favourites = if (
                                    favourites.contains(videoId)
                                ) {
                                    favourites - videoId
                                } else {
                                    favourites + videoId
                                }

                                prefs.edit()
                                    .putStringSet(
                                        "favourites",
                                        favourites.toSet()
                                    )
                                    .apply()
                            },

                            onBookmark = {

                                bookmarks = if (
                                    bookmarks.contains(videoId)
                                ) {
                                    bookmarks - videoId
                                } else {
                                    bookmarks + videoId
                                }

                                prefs.edit()
                                    .putStringSet(
                                        "bookmarks",
                                        bookmarks.toSet()
                                    )
                                    .apply()
                            }
                        )
                    }

                    Column(
                        Modifier
                            .align(Alignment.TopStart)
                            .fillMaxWidth()
                            .padding(12.dp)
                    ) {

                        Row(
                            verticalAlignment = Alignment.CenterVertically
                        ) {

                            Text(
                                "DRIVEREELS",
                                style = MaterialTheme.typography.titleLarge,
                                color = Color.White
                            )

                            Spacer(Modifier.weight(1f))

                            IconButton(
                                onClick = {
                                    shuffle = !shuffle
                                }
                            ) {
                                Icon(
                                    Icons.Default.Shuffle,
                                    "Shuffle",
                                    tint = if (shuffle) {
                                        Color.Cyan
                                    } else {
                                        Color.White
                                    }
                                )
                            }

                            IconButton(
                                onClick = {
                                    onlyFavourites = !onlyFavourites
                                }
                            ) {
                                Icon(
                                    Icons.Default.Favorite,
                                    "Favourites feed",
                                    tint = if (onlyFavourites) {
                                        Color.Red
                                    } else {
                                        Color.White
                                    }
                                )
                            }

                            IconButton(
                                onClick = {
                                    showLibrary = true
                                }
                            ) {
                                Icon(
                                    Icons.Default.FolderOpen,
                                    "Library",
                                    tint = Color.White
                                )
                            }

                            IconButton(
                                onClick = {
                                    showSettings = true
                                }
                            ) {
                                Icon(
                                    Icons.Default.Settings,
                                    "Settings",
                                    tint = Color.White
                                )
                            }
                        }
                    }

                    current?.let { video ->

                        Text(
                            video.name,
                            Modifier
                                .align(Alignment.BottomStart)
                                .padding(
                                    start = 18.dp,
                                    bottom = 28.dp,
                                    end = 90.dp
                                ),
                            color = Color.White,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ReelPage(
    video: ReelVideo,
    isCurrent: Boolean,
    loopVideo: Boolean,
    muted: Boolean,
    isFavourite: Boolean,
    isBookmarked: Boolean,
    onFavourite: () -> Unit,
    onBookmark: () -> Unit
) {

    val context = LocalContext.current

    val cache = remember {
        VideoCache.get(context)
    }

    val player = remember(video.uri) {

        val upstream = DefaultDataSource.Factory(context)

        val cacheFactory = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstream)

        ExoPlayer.Builder(context)
            .build()
            .apply {

                setMediaSource(
                    ProgressiveMediaSource.Factory(cacheFactory)
                        .createMediaSource(
                            MediaItem.fromUri(video.uri)
                        )
                )

                repeatMode = if (loopVideo) {
                    Player.REPEAT_MODE_ONE
                } else {
                    Player.REPEAT_MODE_OFF
                }

                volume = if (muted) 0f else 1f

                prepare()
            }
    }

    DisposableEffect(player) {
        onDispose {
            player.release()
        }
    }

    LaunchedEffect(isCurrent) {
        if (isCurrent) {
            player.playWhenReady = true
        } else {
            player.pause()
        }
    }

    LaunchedEffect(loopVideo, muted) {

        player.repeatMode = if (loopVideo) {
            Player.REPEAT_MODE_ONE
        } else {
            Player.REPEAT_MODE_OFF
        }

        player.volume = if (muted) 0f else 1f
    }

    var paused by remember(video.uri) {
        mutableStateOf(false)
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {

        AndroidView(
            factory = { ctx ->

                PlayerView(ctx).apply {
                    useController = false
                    this.player = player
                }
            },

            modifier = Modifier
                .fillMaxSize()
                .pointerInput(video.uri) {

                    detectTapGestures(
                        onTap = {

                            paused = !paused

                            if (paused) {
                                player.pause()
                            } else {
                                player.play()
                            }
                        }
                    )
                }
        )

        Column(
            Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 12.dp),

            horizontalAlignment = Alignment.CenterHorizontally
        ) {

            IconButton(
                onClick = onFavourite,
                modifier = Modifier
                    .size(52.dp)
                    .background(
                        Color(0x55000000),
                        CircleShape
                    )
            ) {

                Icon(
                    Icons.Default.Favorite,
                    "Like",
                    tint = if (isFavourite) {
                        Color.Red
                    } else {
                        Color.White
                    }
                )
            }

            Spacer(Modifier.height(14.dp))

            IconButton(
                onClick = onBookmark,
                modifier = Modifier
                    .size(52.dp)
                    .background(
                        Color(0x55000000),
                        CircleShape
                    )
            ) {

                Icon(
                    Icons.Default.Bookmark,
                    "Bookmark",
                    tint = if (isBookmarked) {
                        Color.Yellow
                    } else {
                        Color.White
                    }
                )
            }
        }

        if (paused) {

            Text(
                "Ⅱ",
                Modifier.align(Alignment.Center),
                color = Color.White,
                style = MaterialTheme.typography.displayLarge
            )
        }
    }
}

@Composable
fun EmptyScreen(
    error: String?,
    hasFolder: Boolean,
    onChoose: () -> Unit,
    onLibrary: () -> Unit
) {

    Column(
        Modifier
            .fillMaxSize()
            .padding(28.dp),

        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {

        Icon(
            Icons.Default.FolderOpen,
            null,
            tint = Color.White,
            modifier = Modifier.size(64.dp)
        )

        Spacer(Modifier.height(18.dp))

        Text(
            "Your videos. Your feed.",
            style = MaterialTheme.typography.headlineSmall,
            color = Color.White
        )

        Spacer(Modifier.height(8.dp))

        Text(
            error ?: "Choose a Google Drive folder to start watching.",
            color = Color.LightGray
        )

        Spacer(Modifier.height(20.dp))

        Button(onClick = onChoose) {
            Text(
                if (hasFolder) {
                    "Choose another folder"
                } else {
                    "Connect Google Drive folder"
                }
            )
        }

        TextButton(onClick = onLibrary) {
            Text("Library", color = Color.White)
        }

        Text(
            "Open the navigation menu in the folder picker and select Google Drive.",
            color = Color.Gray,
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
fun LibraryScreen(
    videos: List<ReelVideo>,
    favourites: Set<String>,
    bookmarks: Set<String>,
    history: Set<String>,
    onBack: () -> Unit,
    onPick: (ReelVideo) -> Unit
) {

    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF101010))
            .padding(16.dp)
    ) {

        Row(
            verticalAlignment = Alignment.CenterVertically
        ) {

            Text(
                "Your library",
                color = Color.White,
                style = MaterialTheme.typography.headlineSmall
            )

            Spacer(Modifier.weight(1f))

            TextButton(onClick = onBack) {
                Text("Close")
            }
        }

        Text(
            "${videos.size} videos · ${favourites.size} likes · ${bookmarks.size} bookmarks · ${history.size} watched",
            color = Color.LightGray
        )

        Spacer(Modifier.height(12.dp))

        videos.forEach { video ->

            val id = video.uri.toString()

            TextButton(
                onClick = {
                    onPick(video)
                },
                modifier = Modifier.fillMaxWidth()
            ) {

                Text(
                    video.name,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(Modifier.weight(1f))

                if (favourites.contains(id)) {
                    Text("♥", color = Color.Red)
                }

                if (bookmarks.contains(id)) {
                    Text(" 🔖 ")
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(
    loop: Boolean,
    onLoop: (Boolean) -> Unit,
    muted: Boolean,
    onMuted: (Boolean) -> Unit,
    onBack: () -> Unit,
    onChooseFolder: () -> Unit
) {

    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF101010))
            .padding(20.dp)
    ) {

        Row(
            verticalAlignment = Alignment.CenterVertically
        ) {

            Text(
                "Settings",
                color = Color.White,
                style = MaterialTheme.typography.headlineSmall
            )

            Spacer(Modifier.weight(1f))

            TextButton(onClick = onBack) {
                Text("Done")
            }
        }

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {

            Text(
                "Loop current video",
                color = Color.White
            )

            Spacer(Modifier.weight(1f))

            Switch(loop, onLoop)
        }

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {

            Text(
                "Mute videos",
                color = Color.White
            )

            Spacer(Modifier.weight(1f))

            Switch(muted, onMuted)
        }

        Button(
            onClick = onChooseFolder,
            modifier = Modifier.padding(top = 18.dp)
        ) {
            Text("Change Drive folder")
        }

        Text(
            "Offline cache: up to 500 MB of recently played video data may be cached automatically. This is temporary cache, not a permanent offline download.",
            color = Color.LightGray,
            modifier = Modifier.padding(top = 16.dp)
        )
    }
}

private object VideoCache {

    @Volatile
    private var instance: SimpleCache? = null

    fun get(context: android.content.Context): SimpleCache {

        return instance ?: synchronized(this) {

            instance ?: SimpleCache(
                File(context.cacheDir, "video_cache"),
                LeastRecentlyUsedCacheEvictor(
                    500L * 1024L * 1024L
                )
            ).also {
                instance = it
            }
        }
    }
}
