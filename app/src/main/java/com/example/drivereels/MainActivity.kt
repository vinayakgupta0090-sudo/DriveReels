package com.example.drivereels

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shuffle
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
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

private fun readRecentQueue(raw: String?): List<String> {
    return try {
        val array = JSONArray(raw ?: "[]")
        (0 until array.length()).mapNotNull { index ->
            array.optString(index).takeIf { it.isNotBlank() }
        }.take(100)
    } catch (_: Exception) {
        emptyList()
    }
}

private fun writeRecentQueue(items: List<String>): String {
    val array = JSONArray()
    items.take(100).forEach { array.put(it) }
    return array.toString()
}

private suspend fun scanDriveFolder(context: Context, uri: Uri): List<ReelVideo> = withContext(Dispatchers.IO) {
    val root = DocumentFile.fromTreeUri(context, uri)
        ?: throw IllegalStateException("The selected folder is no longer accessible. Please select it again.")
    if (!root.isDirectory) throw IllegalStateException("The selected location is not a folder.")

    val results = LinkedHashMap<String, ReelVideo>()
    val visited = HashSet<String>()
    val pending = ArrayDeque<DocumentFile>()
    pending.add(root)
    val extensions = setOf("mp4", "mkv", "webm", "mov", "m4v", "3gp", "3gpp", "avi", "mpeg", "mpg", "ts", "m2ts", "mts", "flv", "wmv", "ogv")

    while (pending.isNotEmpty()) {
        val directory = pending.removeFirst()
        if (!visited.add(directory.uri.toString())) continue
        val children = directory.listFiles() // SAF provider call is deliberately off the UI thread.
        for (file in children) {
            try {
                when {
                    file.isDirectory -> pending.add(file)
                    file.isFile -> {
                        val name = file.name.orEmpty()
                        val extension = name.substringAfterLast('.', "").lowercase()
                        val isVideo = file.type?.startsWith("video/", ignoreCase = true) == true || extension in extensions
                        if (isVideo) results[file.uri.toString()] = ReelVideo(file.uri, name.ifBlank { "Video" })
                    }
                }
            } catch (_: Exception) {
                // Ignore an individual inaccessible item and continue scanning.
            }
        }
    }
    results.values.sortedBy { it.name.lowercase() }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { DriveReelsApp() }
    }
}

data class ReelVideo(val uri: Uri, val name: String)

private enum class FeedMode { NORMAL, FLAGGED }

@Composable
fun DriveReelsApp() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("drive_reels", Context.MODE_PRIVATE) }
    var folderUri by remember { mutableStateOf(prefs.getString("folder", null)?.let(Uri::parse)) }
    var videos by remember { mutableStateOf<List<ReelVideo>>(emptyList()) }
    var favourites by remember { mutableStateOf(prefs.getStringSet("favourites", emptySet())?.toSet() ?: emptySet()) }
    var bookmarks by remember { mutableStateOf(prefs.getStringSet("bookmarks", emptySet())?.toSet() ?: emptySet()) }
    var flags by remember { mutableStateOf(prefs.getStringSet("flags", emptySet())?.toSet() ?: emptySet()) }
    var history by remember { mutableStateOf(prefs.getStringSet("history", emptySet())?.toList() ?: emptyList()) }
    // Separate 100-reel cooldowns for Normal and Flagged feeds; stored as ordered JSON arrays.
    var recentNormal by remember {
        mutableStateOf(readRecentQueue(prefs.getString("recent_normal", "[]")))
    }
    var recentFlagged by remember {
        mutableStateOf(readRecentQueue(prefs.getString("recent_flagged", "[]")))
    }
    var feedVideos by remember { mutableStateOf<List<ReelVideo>>(emptyList()) }
    var shuffle by remember { mutableStateOf(true) }
    var loopVideo by remember { mutableStateOf(true) }
    var muted by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showLibrary by remember { mutableStateOf(false) }
    var feedMode by remember { mutableStateOf(FeedMode.NORMAL) }
    var error by remember { mutableStateOf<String?>(null) }
    var isScanning by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<ReelVideo?>(null) }
    var renameText by remember { mutableStateOf("") }
    var refreshKey by remember { mutableIntStateOf(0) }
    var scanNonce by remember { mutableIntStateOf(0) }

    fun persistSet(key: String, value: Set<String>) {
        prefs.edit().putStringSet(key, value.toSet()).apply()
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } catch (_: Exception) {
                try { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
            }
            folderUri = uri
            prefs.edit().putString("folder", uri.toString()).apply()
            videos = emptyList()
            error = null
            scanNonce++
        }
    }

    LaunchedEffect(folderUri, scanNonce) {
        val selected = folderUri
        if (selected != null) {
            isScanning = true
            error = null
            try {
                val scanned = scanDriveFolder(context, selected)
                videos = scanned
                error = if (scanned.isEmpty()) "No videos were returned by the selected folder provider. Check that Drive access is still granted, then try selecting the folder again." else null
                refreshKey++
            } catch (e: Exception) {
                videos = emptyList()
                error = "Could not scan folder: ${e.localizedMessage ?: "Unknown error"}"
            } finally {
                isScanning = false
            }
        } else {
            videos = emptyList()
        }
    }

    fun makeNextFeedCycle(): List<ReelVideo> {
        val base = if (feedMode == FeedMode.FLAGGED) {
            videos.filter { flags.contains(it.uri.toString()) }
        } else {
            videos
        }
        val recent = if (feedMode == FeedMode.FLAGGED) recentFlagged else recentNormal
        val eligible = base.filterNot { it.uri.toString() in recent }
        // If the collection has 100 or fewer items, repeats are eventually unavoidable.
        // Still avoid immediately replaying the most recently watched item where possible.
        val fallback = if (eligible.isEmpty()) {
            base.filterNot { it.uri.toString() == recent.firstOrNull() }
        } else eligible
        return if (shuffle) fallback.shuffled() else fallback
    }

    LaunchedEffect(videos, flags, feedMode, shuffle, refreshKey) {
        feedVideos = makeNextFeedCycle()
    }

    val pagerState = rememberPagerState(pageCount = { feedVideos.size })
    val currentIndex = pagerState.currentPage.coerceIn(0, (feedVideos.size - 1).coerceAtLeast(0))
    val currentVideo = feedVideos.getOrNull(currentIndex)

    // Count a reel when it becomes the active page. A single visit is counted once.
    LaunchedEffect(currentVideo?.uri, feedMode) {
        currentVideo?.let { v ->
            val id = v.uri.toString()
            history = (listOf(id) + history.filterNot { it == id }).take(500)
            prefs.edit().putStringSet("history", history.toSet()).apply()

            if (feedMode == FeedMode.FLAGGED) {
                recentFlagged = (listOf(id) + recentFlagged.filterNot { it == id }).take(100)
                prefs.edit().putString("recent_flagged", writeRecentQueue(recentFlagged)).apply()
            } else {
                recentNormal = (listOf(id) + recentNormal.filterNot { it == id }).take(100)
                prefs.edit().putString("recent_normal", writeRecentQueue(recentNormal)).apply()
            }
        }
    }

    // When the shuffled deck is exhausted, create another deck excluding the last 100
    // watched reels, then return to its first item.
    LaunchedEffect(pagerState.currentPage, feedVideos.size, feedMode) {
        if (feedVideos.isNotEmpty() && pagerState.currentPage >= feedVideos.lastIndex) {
            val nextCycle = makeNextFeedCycle()
            if (nextCycle.isNotEmpty()) {
                feedVideos = nextCycle
                pagerState.scrollToPage(0)
            }
        }
    }

    LaunchedEffect(feedVideos, currentIndex) {
        if (feedVideos.isNotEmpty()) RollingPrefetcher.update(context, feedVideos, currentIndex)
    }

    MaterialTheme(colorScheme = darkColorScheme()) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            when {
                showSettings -> SettingsScreen(loopVideo, { loopVideo = it }, muted, { muted = it }, { showSettings = false }, { folderPicker.launch(null) })
                showLibrary -> LibraryScreen(videos, favourites, bookmarks, flags, history.toSet(), { showLibrary = false }) { selected ->
                    val idx = feedVideos.indexOfFirst { it.uri == selected.uri }
                    if (idx >= 0) { /* feed remains available when library closes */ }
                    showLibrary = false
                }
                isScanning -> LoadingScreen()
                feedVideos.isEmpty() -> EmptyScreen(error, folderUri != null, { folderPicker.launch(null) }, { showLibrary = true })
                else -> {
                    VerticalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
                        val video = feedVideos[page]
                        val id = video.uri.toString()
                        ReelPage(
                            video = video,
                            isCurrent = page == pagerState.currentPage,
                            loopVideo = loopVideo,
                            muted = muted,
                            isFavourite = favourites.contains(id),
                            isBookmarked = bookmarks.contains(id),
                            isFlagged = flags.contains(id),
                            onFavourite = { favourites = if (id in favourites) favourites - id else favourites + id; persistSet("favourites", favourites) },
                            onBookmark = { bookmarks = if (id in bookmarks) bookmarks - id else bookmarks + id; persistSet("bookmarks", bookmarks) },
                            onFlag = { flags = if (id in flags) flags - id else flags + id; persistSet("flags", flags); refreshKey++ },
                            onRename = { renameTarget = video; renameText = video.name }
                        )
                    }
                    Column(Modifier.align(Alignment.TopStart).fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("DRIVEREELS", color = Color.White, style = MaterialTheme.typography.titleLarge)
                            Spacer(Modifier.weight(1f))
                            IconButton(onClick = { shuffle = true; refreshKey++ }) { Icon(Icons.Default.Shuffle, "Shuffle", tint = Color.Cyan) }
                            IconButton(onClick = { feedMode = if (feedMode == FeedMode.NORMAL) FeedMode.FLAGGED else FeedMode.NORMAL; refreshKey++ }) {
                                Icon(Icons.Default.Flag, "Switch feed", tint = if (feedMode == FeedMode.FLAGGED) Color.Red else Color.White)
                            }
                            IconButton(onClick = { showLibrary = true }) { Icon(Icons.Default.FolderOpen, "Library", tint = Color.White) }
                            IconButton(onClick = { showSettings = true }) { Icon(Icons.Default.Settings, "Settings", tint = Color.White) }
                        }
                        Text(if (feedMode == FeedMode.FLAGGED) "FLAGGED FEED" else "NORMAL FEED · RANDOM", color = Color.LightGray, style = MaterialTheme.typography.labelSmall)
                    }
                    currentVideo?.let { Text(it.name, Modifier.align(Alignment.BottomStart).padding(start = 16.dp, bottom = 25.dp, end = 90.dp), color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                }
            }
        }

        if (renameTarget != null) {
            AlertDialog(
                onDismissRequest = { renameTarget = null },
                title = { Text("Rename video") },
                text = { OutlinedTextField(value = renameText, onValueChange = { renameText = it }, singleLine = true, label = { Text("File name") }) },
                confirmButton = {
                    TextButton(onClick = {
                        val target = renameTarget
                        if (target != null && renameText.isNotBlank()) {
                            val doc = DocumentFile.fromSingleUri(context, target.uri)
                            val renamed = doc?.renameTo(renameText.trim()) ?: false
                            if (renamed) { error = null; videos = emptyList(); scanNonce++ } else error = "Rename failed. This Drive provider may not allow renaming this file."
                        }
                        renameTarget = null
                    }) { Text("Save") }
                },
                dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Cancel") } }
            )
        }
    }
}

@Composable
private fun ReelPage(
    video: ReelVideo, isCurrent: Boolean, loopVideo: Boolean, muted: Boolean,
    isFavourite: Boolean, isBookmarked: Boolean, isFlagged: Boolean,
    onFavourite: () -> Unit, onBookmark: () -> Unit, onFlag: () -> Unit, onRename: () -> Unit
) {
    val context = LocalContext.current
    val cache = remember { VideoCache.get(context) }
    val player = remember(video.uri) {
        val upstream = DefaultDataSource.Factory(context)
        val cacheFactory = CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(upstream).setCacheKeyFactory { it.key ?: it.uri.toString() }
        ExoPlayer.Builder(context).build().apply {
            setMediaSource(ProgressiveMediaSource.Factory(cacheFactory).createMediaSource(MediaItem.fromUri(video.uri)))
            repeatMode = if (loopVideo) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            volume = if (muted) 0f else 1f
            prepare()
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    LaunchedEffect(isCurrent) { if (isCurrent) player.playWhenReady = true else player.pause() }
    LaunchedEffect(loopVideo, muted) { player.repeatMode = if (loopVideo) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF; player.volume = if (muted) 0f else 1f }
    var paused by remember(video.uri) { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(factory = { ctx -> PlayerView(ctx).apply { useController = false; this.player = player } }, modifier = Modifier.fillMaxSize().pointerInput(video.uri) {
            detectTapGestures(onTap = { paused = !paused; if (paused) player.pause() else player.play() })
        })
        Column(Modifier.align(Alignment.CenterEnd).padding(end = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            SideAction(Icons.Default.Favorite, if (isFavourite) Color.Red else Color.White, "Like", onFavourite)
            SideAction(Icons.Default.Bookmark, if (isBookmarked) Color.Yellow else Color.White, "Bookmark", onBookmark)
            SideAction(Icons.Default.Flag, if (isFlagged) Color.Red else Color.White, "Flag", onFlag)
            SideAction(Icons.Default.Edit, Color.White, "Rename", onRename)
        }
        if (paused) Text("Ⅱ", Modifier.align(Alignment.Center), color = Color.White, style = MaterialTheme.typography.displayLarge)
    }
}

@Composable
private fun SideAction(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color, description: String, action: () -> Unit) {
    IconButton(onClick = action, modifier = Modifier.size(50.dp).background(Color(0x55000000), CircleShape)) {
        Icon(icon, description, tint = tint)
    }
    Spacer(Modifier.height(9.dp))
}

@Composable
private fun LoadingScreen() {
    Column(
        Modifier.fillMaxSize().background(Color.Black).padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        CircularProgressIndicator(color = Color.White)
        Spacer(Modifier.height(20.dp))
        Text("Loading your videos…", color = Color.White, style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text("Scanning the selected Drive folder. Large folders may take a little while.", color = Color.LightGray)
    }
}

@Composable
private fun EmptyScreen(error: String?, hasFolder: Boolean, onChoose: () -> Unit, onLibrary: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(28.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Default.FolderOpen, null, tint = Color.White, modifier = Modifier.size(64.dp))
        Spacer(Modifier.height(18.dp))
        Text("Your videos. Your feed.", style = MaterialTheme.typography.headlineSmall, color = Color.White)
        Spacer(Modifier.height(8.dp))
        Text(error ?: if (hasFolder) "No videos found. Try selecting the folder again." else "Choose a Google Drive folder to start watching.", color = Color.LightGray)
        Spacer(Modifier.height(20.dp))
        Button(onClick = onChoose) { Text(if (hasFolder) "Choose another folder" else "Choose Drive folder") }
        TextButton(onClick = onLibrary) { Text("Library", color = Color.White) }
        Text("In the folder picker, open the navigation menu and select Google Drive.", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun LibraryScreen(videos: List<ReelVideo>, favourites: Set<String>, bookmarks: Set<String>, flags: Set<String>, history: Set<String>, onBack: () -> Unit, onPick: (ReelVideo) -> Unit) {
    Column(Modifier.fillMaxSize().background(Color(0xFF101010)).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Library", color = Color.White, style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.weight(1f)); TextButton(onClick = onBack) { Text("Close") }
        }
        Text("${videos.size} videos · ${favourites.size} likes · ${bookmarks.size} bookmarks · ${flags.size} flagged · ${history.size} watched", color = Color.LightGray)
        LazyColumn {
            items(videos, key = { it.uri.toString() }) { video ->
                val id = video.uri.toString()
                TextButton(onClick = { onPick(video) }, modifier = Modifier.fillMaxWidth()) {
                    Text(video.name, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.weight(1f))
                    if (id in favourites) Text("♥", color = Color.Red)
                    if (id in bookmarks) Text(" 🔖 ")
                    if (id in flags) Text(" ⚑", color = Color.Red)
                    if (id in history) Text(" ✓", color = Color.Gray)
                }
            }
        }
    }
}

@Composable
private fun SettingsScreen(loop: Boolean, onLoop: (Boolean) -> Unit, muted: Boolean, onMuted: (Boolean) -> Unit, onBack: () -> Unit, onChooseFolder: () -> Unit) {
    Column(Modifier.fillMaxSize().background(Color(0xFF101010)).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { Text("Settings", color = Color.White, style = MaterialTheme.typography.headlineSmall); Spacer(Modifier.weight(1f)); TextButton(onClick = onBack) { Text("Done") } }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text("Loop current video", color = Color.White); Spacer(Modifier.weight(1f)); Switch(loop, onLoop) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text("Mute videos", color = Color.White); Spacer(Modifier.weight(1f)); Switch(muted, onMuted) }
        Button(onClick = onChooseFolder, modifier = Modifier.padding(top = 18.dp)) { Text("Change Drive folder") }
        Text("Smart cache: keeps a rolling window of nearby videos within a 500 MB cache limit. Upcoming videos are preloaded in small chunks where the Drive provider supports ranged reads.", color = Color.LightGray, modifier = Modifier.padding(top = 16.dp))
    }
}

private object VideoCache {
    @Volatile private var instance: SimpleCache? = null
    fun get(context: Context): SimpleCache = instance ?: synchronized(this) {
        instance ?: SimpleCache(File(context.cacheDir, "video_cache"), LeastRecentlyUsedCacheEvictor(500L * 1024L * 1024L)).also { instance = it }
    }
}

/** Preloads a small prefix of the five upcoming videos. Cache remains bounded by the 500 MB LRU evictor. */
private object RollingPrefetcher {
    private val executor = Executors.newSingleThreadExecutor()
    private const val PREFETCH_BYTES = 8L * 1024L * 1024L // approximate 15–30 seconds, bitrate-dependent
    private val scheduled = mutableSetOf<String>()

    @Synchronized fun update(context: Context, videos: List<ReelVideo>, currentIndex: Int) {
        if (videos.isEmpty()) return
        val cache = VideoCache.get(context)
        val keepFrom = (currentIndex - 5).coerceAtLeast(0)
        val keepTo = (currentIndex + 5).coerceAtMost(videos.lastIndex)
        val keepUris = videos.subList(keepFrom, keepTo + 1).map { it.uri.toString() }.toSet()
        videos.filter { it.uri.toString() !in keepUris }.forEach { cache.removeResource(it.uri.toString()) }
        val upcoming = ((currentIndex + 1)..(currentIndex + 5).coerceAtMost(videos.lastIndex)).mapNotNull { videos.getOrNull(it) }
        upcoming.forEach { video ->
            val key = video.uri.toString()
            if (scheduled.add(key)) {
                executor.execute {
                    try {
                        val upstream = DefaultDataSource.Factory(context.applicationContext)
                        val cacheDataSource = CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(upstream).setCacheKeyFactory { it.key ?: it.uri.toString() }.createDataSource()
                        val spec = DataSpec.Builder().setUri(video.uri).setPosition(0).setLength(PREFETCH_BYTES).setKey(key).build()
                        CacheWriter(cacheDataSource, spec, null, null).cache()
                    } catch (_: Exception) {
                        // Playback will stream normally if prefetch is unsupported or the file is shorter.
                    } finally {
                        synchronized(this) { scheduled.remove(key) }
                    }
                }
            }
        }
    }
}
