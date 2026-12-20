package com.music.vibe.ui.screens

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.audiofx.AudioEffect
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.mapSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.music.vibe.data.model.ROW_ART_PX
import com.music.vibe.ui.components.rememberSizedArtworkRequest
import com.music.vibe.R
import com.music.vibe.data.LocalMediaRepository
import com.music.vibe.data.logging.LogExporter
import com.music.vibe.data.model.Account
import com.music.vibe.data.scrobbling.LastFM
import com.music.vibe.data.settings.AppSettings
import com.music.vibe.data.settings.AudioQuality
import com.music.vibe.data.settings.AutomixPerformanceMode
import com.music.vibe.data.settings.DownloadQuality
import com.music.vibe.data.settings.ThemeMode
import com.music.vibe.data.stats.Backup
import com.music.vibe.download.DownloadStore
import com.music.vibe.download.Downloads
import com.music.vibe.download.ExportState
import com.music.vibe.playback.AudioCache
import com.music.vibe.ui.components.SearchField
import com.music.vibe.ui.components.thumbnailBorder
import com.music.vibe.ui.performance.resolvePerformanceRefreshRate
import com.music.vibe.ui.performance.supportedPerformanceRefreshRates
import kotlinx.coroutines.launch
import java.util.Locale

private const val SCROLL_KEY_ROOT = "__settings_root__"
private const val SCROLL_KEY_SEARCH = "__settings_search__"

/**
 * Saveable map of scroll offsets keyed by [SCROLL_KEY_ROOT], [SCROLL_KEY_SEARCH], and each
 * [SettingsCategory.key]. Hoisted above [AnimatedContent] (and in [MainActivity]) so scroll
 * positions survive category transitions, deep overlays, and Activity recreation.
 */
internal val settingsScrollOffsetsSaver: Saver<MutableMap<String, Int>, Any> = mapSaver(
    save = { it.toMap() },
    restore = { restored ->
        mutableMapOf<String, Int>().apply {
            restored.forEach { (key, value) ->
                (value as? Int)?.let { put(key, it) }
            }
        }
    },
)

/**
 * Encapsulates saveable navigation, search, and per-category scroll state for [SettingsScreen]
 * so callers (such as [MainActivity]) can hoist all Settings state in a single compact object.
 */
@androidx.compose.runtime.Stable
class SettingsNavigationState internal constructor(
    selectedCategoryKeyState: androidx.compose.runtime.MutableState<String?>,
    searchQueryState: androidx.compose.runtime.MutableState<String>,
    val scrollOffsets: MutableMap<String, Int>,
) {
    var selectedCategoryKey: String? by selectedCategoryKeyState
    var searchQuery: String by searchQueryState

    val selectedCategory: SettingsCategory?
        get() = SettingsCategory.fromKey(selectedCategoryKey)

    val hasSelectedCategory: Boolean
        get() = selectedCategoryKey != null

    val isSearchActive: Boolean
        get() = searchQuery.isNotBlank()

    fun selectCategory(category: SettingsCategory?) {
        selectedCategoryKey = category?.key
    }

    fun dismissCategory() {
        selectedCategoryKey = null
    }

    fun clearSearch() {
        searchQuery = ""
    }

    fun reset() {
        selectedCategoryKey = null
        searchQuery = ""
    }
}

@Composable
fun rememberSettingsNavigationState(): SettingsNavigationState {
    val selectedCategoryKeyState = rememberSaveable { mutableStateOf<String?>(null) }
    val searchQueryState = rememberSaveable { mutableStateOf("") }
    val scrollOffsets = rememberSaveable(saver = settingsScrollOffsetsSaver) {
        mutableMapOf()
    }
    return remember(selectedCategoryKeyState, searchQueryState, scrollOffsets) {
        SettingsNavigationState(
            selectedCategoryKeyState = selectedCategoryKeyState,
            searchQueryState = searchQueryState,
            scrollOffsets = scrollOffsets,
        )
    }
}

/**
 * Categorized settings host.
 *
 * All SAF launchers, permission launchers, modal bottom sheets, confirmation dialogs, and
 * hoisted scroll offsets live strictly ABOVE [AnimatedContent] so transitioning between the
 * 10-category root directory and category sub-screens never disposes pending activity results
 * or resets scroll state.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    /** The window's width, for the gates that depend on it. */
    windowWidth: Dp,
    signedIn: Boolean,
    account: Account?,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onAccountScrobbling: () -> Unit,
    onEqualizer: () -> Unit,
    onOpenReplay: () -> Unit,
    onLyricsSources: () -> Unit,
    onTranslationLanguage: () -> Unit,
    onSources: () -> Unit,
    onListenTogether: () -> Unit,
    onSpotifyCanvasAuth: () -> Unit,
    onAppLanguage: () -> Unit,
    onOpenUpdateDialog: () -> Unit = {},
    onShowWhatsNew: (() -> Unit)? = null,
    onBackupRestored: ((Backup.Summary) -> Unit)? = null,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    navState: SettingsNavigationState = rememberSettingsNavigationState(),
) {
    val selectedCategoryKey = navState.selectedCategoryKey
    val onSelectCategory: (SettingsCategory?) -> Unit = navState::selectCategory
    val searchQuery = navState.searchQuery
    val onSearchQueryChange: (String) -> Unit = { navState.searchQuery = it }
    val scrollOffsets = navState.scrollOffsets
    val context = LocalContext.current

    // Minimal host-level states needed by modals, launchers, refresh-rate validation, and
    // reactive AnimatedContent transitions. Individual rows collect their own flows only when
    // a category sub-screen or live search is active; root directory rows isolate their own flows.
    val wifiQuality by AppSettings.audioQualityWifi.collectAsStateWithLifecycle()
    val cellularQuality by AppSettings.audioQualityCellular.collectAsStateWithLifecycle()
    val automixPerformance by AppSettings.automixPerformanceMode.collectAsStateWithLifecycle()
    val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    val downloadQuality by AppSettings.downloadQuality.collectAsStateWithLifecycle()
    val exportDownloads by AppSettings.exportDownloads.collectAsStateWithLifecycle()
    val downloadFolderUri by AppSettings.downloadFolderUri.collectAsStateWithLifecycle()
    val downloadFolderWarning by AppSettings.downloadFolderWarning.collectAsStateWithLifecycle()
    val performanceRefreshRate by AppSettings.performanceRefreshRate.collectAsStateWithLifecycle()
    val listenBrainzToken by AppSettings.listenBrainzToken.collectAsStateWithLifecycle()

    val currentDisplay = LocalView.current.display
    val supportedRefreshRates = remember(currentDisplay) {
        currentDisplay.supportedPerformanceRefreshRates()
    }
    val selectedPerformanceRefreshRate = remember(currentDisplay, performanceRefreshRate) {
        currentDisplay.resolvePerformanceRefreshRate(performanceRefreshRate)
    }

    LaunchedEffect(selectedPerformanceRefreshRate, performanceRefreshRate) {
        if (selectedPerformanceRefreshRate != performanceRefreshRate) {
            AppSettings.setPerformanceRefreshRate(selectedPerformanceRefreshRate)
        }
    }

    var picking by remember { mutableStateOf<QualityTarget?>(null) }
    var pickingDownloadQuality by remember { mutableStateOf(false) }
    var pickingDownloadLocation by remember { mutableStateOf(false) }
    var confirmExportDownloadsDialog by remember { mutableStateOf(false) }
    var pickingAutomixPerformance by remember { mutableStateOf(false) }
    var exportStatus by remember { mutableStateOf<String?>(null) }
    var importStatus by remember { mutableStateOf<String?>(null) }
    var confirmImport by remember { mutableStateOf(false) }
    var confirmClearSongCache by remember { mutableStateOf(false) }
    var showPerformanceWarning by remember { mutableStateOf(false) }
    var showPerformanceConfirmation by remember { mutableStateOf(false) }
    var isExportingLogs by remember { mutableStateOf(false) }
    var showListenBrainzTokenDialog by remember { mutableStateOf(false) }
    var showLastfmLoginDialog by remember { mutableStateOf(false) }
    val backupScope = rememberCoroutineScope()
    val scrobbleScope = rememberCoroutineScope()

    // --- All ActivityResult launchers live strictly ABOVE AnimatedContent ---
    val batterySettingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        if (com.music.vibe.ui.performance.BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context)) {
            AppSettings.setHighPerformanceMode(true)
        } else {
            showPerformanceConfirmation = true
        }
    }
    val localMusicFolderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { folder ->
        if (folder == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                folder,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
        AppSettings.setLocalMusicFolderUri(folder.toString())
    }
    val exportNotifyPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { _ -> }
    val downloadFolderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { folder ->
        if (folder == null) return@rememberLauncherForActivityResult
        if (!DownloadStore.isLocalSafProvider(folder)) {
            Toast.makeText(
                context,
                context.getString(R.string.download_location_cloud_rejected),
                Toast.LENGTH_LONG,
            ).show()
            return@rememberLauncherForActivityResult
        }
        val granted = runCatching {
            context.contentResolver.takePersistableUriPermission(
                folder,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
            true
        }.getOrDefault(false)
        if (!granted) {
            Toast.makeText(
                context,
                context.getString(R.string.download_location_permission_failed),
                Toast.LENGTH_SHORT,
            ).show()
            return@rememberLauncherForActivityResult
        }
        AppSettings.setDownloadFolderUri(folder.toString())
        DownloadStore.markSafIndexDirty()
        Downloads.scheduleFolderValidation(context, allowReset = false)
        Downloads.releaseUnusedSafTreeGrants(context)
        confirmExportDownloadsDialog = true
    }

    LaunchedEffect(Unit) {
        Downloads.validateDownloadFolder(context, allowReset = true)
    }

    LaunchedEffect(downloadFolderWarning) {
        val warning = downloadFolderWarning ?: return@LaunchedEffect
        Toast.makeText(context, warning, Toast.LENGTH_LONG).show()
        AppSettings.setDownloadFolderWarning(null)
    }

    val exportPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { target ->
        if (target == null) return@rememberLauncherForActivityResult
        backupScope.launch {
            exportStatus = Backup.exportTo(context, target).fold(
                onSuccess = { months ->
                    context.getString(R.string.export_succeeded, context.countOfMonths(months))
                },
                onFailure = {
                    context.getString(R.string.export_failed, it.message ?: context.getString(R.string.unknown_error))
                },
            )
        }
    }
    val importPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { source ->
        if (source == null) return@rememberLauncherForActivityResult
        backupScope.launch {
            importStatus = Backup.importFrom(context, source).fold(
                onSuccess = { summary ->
                    onBackupRestored?.invoke(summary)
                    context.getString(R.string.import_succeeded, context.countOfMonths(summary.months), summary.from)
                },
                onFailure = {
                    context.getString(R.string.import_failed, it.message ?: context.getString(R.string.unknown_error))
                },
            )
        }
    }

    val version = remember(context) {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "1.0"
    }

    val openWebUrl: (String) -> Unit = remember(context) {
        { rawUrl ->
            val fullUrl = if (!rawUrl.startsWith("http://") && !rawUrl.startsWith("https://") && !rawUrl.contains("://")) {
                "https://$rawUrl"
            } else {
                rawUrl
            }
            runCatching {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(fullUrl)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            }.onFailure {
                Toast.makeText(context, "Could not open link", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val shareLogsSubject = stringResource(R.string.share_logs_subject)
    val shareLogsChooserTitle = stringResource(R.string.share_logs_chooser_title)
    val shareLogsPartialWarning = stringResource(R.string.share_logs_partial_warning)
    val shareLogsError = stringResource(R.string.share_logs_error)
    val shareLogsNoApp = stringResource(R.string.share_logs_no_app)

    val onExportLogs: () -> Unit = {
        if (!isExportingLogs) {
            isExportingLogs = true
            backupScope.launch {
                try {
                    val result = LogExporter.exportLogsWithResult(context)
                    if (result.warnings.isNotEmpty()) {
                        Toast.makeText(context, shareLogsPartialWarning, Toast.LENGTH_SHORT).show()
                    }
                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_STREAM, result.uri)
                        putExtra(Intent.EXTRA_SUBJECT, shareLogsSubject)
                        clipData = ClipData.newRawUri(shareLogsSubject, result.uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    val chooser = Intent.createChooser(sendIntent, shareLogsChooserTitle).apply {
                        if (context !is Activity) {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                    }
                    runCatching {
                        context.startActivity(chooser)
                    }.onFailure {
                        Toast.makeText(context, shareLogsNoApp, Toast.LENGTH_SHORT).show()
                    }
                } catch (_: Throwable) {
                    Toast.makeText(context, shareLogsError, Toast.LENGTH_SHORT).show()
                } finally {
                    isExportingLogs = false
                }
            }
        }
    }

    val hostActions = remember(
        onAccountScrobbling,
        onEqualizer,
        onOpenReplay,
        onLyricsSources,
        onTranslationLanguage,
        onSources,
        onListenTogether,
        onAppLanguage,
        onOpenUpdateDialog,
        onShowWhatsNew,
        openWebUrl,
    ) {
        SettingsHostActions(
            onAccountScrobbling = onAccountScrobbling,
            onEqualizer = onEqualizer,
            onOpenReplay = onOpenReplay,
            onLyricsSources = onLyricsSources,
            onTranslationLanguage = onTranslationLanguage,
            onSources = onSources,
            onListenTogether = onListenTogether,
            onAppLanguage = onAppLanguage,
            onOpenUpdateDialog = onOpenUpdateDialog,
            onShowWhatsNew = onShowWhatsNew,
            onPickQuality = { target -> picking = target },
            onPickDownloadQuality = { pickingDownloadQuality = true },
            onPickDownloadLocation = { pickingDownloadLocation = true },
            onConfirmExportDownloads = { confirmExportDownloadsDialog = true },
            onPickAutomixPerformance = { pickingAutomixPerformance = true },
            onPickLocalMusicFolder = { localMusicFolderPicker.launch(null) },
            onConfirmClearSongCache = { confirmClearSongCache = true },
            onExportBackup = { exportPicker.launch(Backup.suggestedName()) },
            onConfirmImportBackup = { confirmImport = true },
            onRequestHighPerformanceWarning = {
                if (com.music.vibe.ui.performance.BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context)) {
                    AppSettings.setHighPerformanceMode(true)
                } else {
                    showPerformanceWarning = true
                }
            },
            onOpenWebUrl = openWebUrl,
        )
    }

    // Hoisted scroll states survive AnimatedContent transitions and deep overlays.
    val rootScrollState = remember { ScrollState(scrollOffsets[SCROLL_KEY_ROOT] ?: 0) }
    LaunchedEffect(rootScrollState) {
        snapshotFlow { rootScrollState.value }.collect { offset ->
            scrollOffsets[SCROLL_KEY_ROOT] = offset
        }
    }
    val searchScrollState = remember { ScrollState(scrollOffsets[SCROLL_KEY_SEARCH] ?: 0) }
    LaunchedEffect(searchScrollState) {
        snapshotFlow { searchScrollState.value }.collect { offset ->
            scrollOffsets[SCROLL_KEY_SEARCH] = offset
        }
    }
    var lastObservedQuery by remember { mutableStateOf(searchQuery) }
    LaunchedEffect(searchQuery) {
        if (searchQuery != lastObservedQuery) {
            lastObservedQuery = searchQuery
            searchScrollState.scrollTo(0)
            scrollOffsets[SCROLL_KEY_SEARCH] = 0
        }
    }

    val selectedCategory = remember(selectedCategoryKey) {
        SettingsCategory.fromKey(selectedCategoryKey)
    }

    AnimatedContent(
        targetState = selectedCategory,
        transitionSpec = {
            if (reduceAnimation) {
                fadeIn(tween(90)) togetherWith fadeOut(tween(90))
            } else {
                when {
                    targetState != null && initialState == null -> {
                        (slideInHorizontally(tween(220)) { it / 5 } + fadeIn(tween(220))) togetherWith
                            (slideOutHorizontally(tween(200)) { -it / 10 } + fadeOut(tween(180)))
                    }
                    targetState == null && initialState != null -> {
                        (slideInHorizontally(tween(220)) { -it / 5 } + fadeIn(tween(220))) togetherWith
                            (slideOutHorizontally(tween(200)) { it / 10 } + fadeOut(tween(180)))
                    }
                    else -> {
                        fadeIn(tween(180)) togetherWith fadeOut(tween(150))
                    }
                }
            }
        },
        contentKey = { it?.key ?: SCROLL_KEY_ROOT },
        label = "settingsCategoryTransition",
        modifier = modifier.fillMaxWidth(),
    ) { category ->
        if (category == null) {
            val activeScroll = if (searchQuery.isBlank()) rootScrollState else searchScrollState
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(activeScroll)
                    .padding(contentPadding),
            ) {
                Text(
                    text = stringResource(R.string.settings),
                    style = MaterialTheme.typography.displayLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 14.dp),
                )
                SearchField(
                    query = searchQuery,
                    onQueryChange = onSearchQueryChange,
                    onSubmit = {},
                    placeholder = stringResource(R.string.settings_search_hint),
                    modifier = Modifier
                        .padding(start = 20.dp, end = 20.dp, bottom = 4.dp)
                        .testTag("settings_search_field"),
                )

                if (searchQuery.isBlank()) {
                    SettingsCategoryDirectory(
                        signedIn = signedIn,
                        account = account,
                        version = version,
                        onSelectCategory = { tapped -> onSelectCategory(tapped) },
                    )
                    SettingsVersionColophon(version = version)
                } else {
                    val bindings = rememberSettingRowBindings(
                        windowWidth = windowWidth,
                        signedIn = signedIn,
                        account = account,
                        version = version,
                        supportedRefreshRates = supportedRefreshRates,
                        selectedPerformanceRefreshRate = selectedPerformanceRefreshRate,
                        exportStatus = exportStatus,
                        importStatus = importStatus,
                        isExportingLogs = isExportingLogs,
                        onExportLogs = onExportLogs,
                        actions = hostActions,
                    )
                    SettingsLiveSearchResultsBody(
                        query = searchQuery,
                        bindings = bindings,
                    )
                }
            }
        } else {
            val categoryScroll = remember(category.key) {
                ScrollState(scrollOffsets[category.key] ?: 0)
            }
            LaunchedEffect(category.key, categoryScroll) {
                snapshotFlow { categoryScroll.value }.collect { offset ->
                    scrollOffsets[category.key] = offset
                }
            }
            val bindings = rememberSettingRowBindings(
                windowWidth = windowWidth,
                signedIn = signedIn,
                account = account,
                version = version,
                supportedRefreshRates = supportedRefreshRates,
                selectedPerformanceRefreshRate = selectedPerformanceRefreshRate,
                exportStatus = exportStatus,
                importStatus = importStatus,
                isExportingLogs = isExportingLogs,
                onExportLogs = onExportLogs,
                actions = hostActions,
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(categoryScroll)
                    .padding(contentPadding)
                    .testTag("settings_subscreen_${category.key}"),
            ) {
                SettingsCategorySubScreenBody(
                    category = category,
                    bindings = bindings,
                    version = version,
                )
            }
        }
    }

    // --- All modal bottom sheets & dialogs live strictly OUTSIDE AnimatedContent ---
    picking?.let { target ->
        ModalBottomSheet(
            onDismissRequest = { picking = null },
            containerColor = MaterialTheme.colorScheme.background,
        ) {
            QualitySheet(
                target = target,
                selected = when (target) {
                    QualityTarget.WIFI -> wifiQuality
                    QualityTarget.CELLULAR -> cellularQuality
                },
                onSelect = { quality ->
                    when (target) {
                        QualityTarget.WIFI -> AppSettings.setAudioQualityWifi(quality)
                        QualityTarget.CELLULAR -> AppSettings.setAudioQualityCellular(quality)
                    }
                    picking = null
                },
            )
        }
    }

    if (pickingDownloadQuality) {
        ModalBottomSheet(
            onDismissRequest = { pickingDownloadQuality = false },
            containerColor = MaterialTheme.colorScheme.background,
        ) {
            DownloadQualitySheet(
                selected = downloadQuality,
                onSelect = { quality ->
                    AppSettings.setDownloadQuality(quality)
                    pickingDownloadQuality = false
                },
            )
        }
    }

    if (pickingDownloadLocation) {
        ModalBottomSheet(
            onDismissRequest = { pickingDownloadLocation = false },
            containerColor = MaterialTheme.colorScheme.background,
        ) {
            DownloadLocationSheet(
                exportDownloads = exportDownloads,
                downloadFolderUri = downloadFolderUri,
                onSelectPrivate = {
                    AppSettings.setDownloadLocationPrivate()
                    Downloads.releaseUnusedSafTreeGrants(context)
                    pickingDownloadLocation = false
                },
                onSelectDefaultMusic = {
                    val wasPrivate = !exportDownloads
                    AppSettings.setDownloadLocationDefaultMusic()
                    Downloads.releaseUnusedSafTreeGrants(context)
                    pickingDownloadLocation = false
                    if (wasPrivate) {
                        confirmExportDownloadsDialog = true
                    }
                },
                onPickCustomFolder = {
                    pickingDownloadLocation = false
                    downloadFolderPicker.launch(null)
                },
            )
        }
    }

    if (confirmExportDownloadsDialog) {
        val targetFolderDisplay = remember(downloadFolderUri) {
            if (downloadFolderUri.isNotBlank()) {
                LocalMediaRepository.downloadFolderLabel(downloadFolderUri) ?: "Custom folder"
            } else {
                "Music/Vibe Music"
            }
        }
        val requestNotificationIfNeeded = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                exportNotifyPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        AlertDialog(
            onDismissRequest = { confirmExportDownloadsDialog = false },
            title = { Text(stringResource(R.string.export_existing_downloads_dialog_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.export_existing_downloads_dialog_body,
                        targetFolderDisplay,
                    ),
                )
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = {
                            confirmExportDownloadsDialog = false
                            requestNotificationIfNeeded()
                            Downloads.startExport(context, moveMode = false)
                        },
                        modifier = Modifier.testTag("export_copy_button"),
                    ) {
                        Text(stringResource(R.string.export_action_copy))
                    }
                    TextButton(
                        onClick = {
                            confirmExportDownloadsDialog = false
                            requestNotificationIfNeeded()
                            Downloads.startExport(context, moveMode = true)
                        },
                        modifier = Modifier.testTag("export_move_button"),
                    ) {
                        Text(stringResource(R.string.export_action_move))
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmExportDownloadsDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    if (pickingAutomixPerformance) {
        ModalBottomSheet(
            onDismissRequest = { pickingAutomixPerformance = false },
            containerColor = MaterialTheme.colorScheme.background,
        ) {
            AutomixPerformanceSheet(
                selected = automixPerformance,
                onSelect = { mode ->
                    AppSettings.setAutomixPerformanceMode(mode)
                    pickingAutomixPerformance = false
                },
            )
        }
    }

    if (confirmClearSongCache) {
        AlertDialog(
            onDismissRequest = { confirmClearSongCache = false },
            title = { Text(stringResource(R.string.clear_song_cache_title)) },
            text = { Text(stringResource(R.string.clear_song_cache_warning)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClearSongCache = false
                    AudioCache.clear {
                        Toast.makeText(context, context.getString(R.string.song_cache_cleared), Toast.LENGTH_SHORT).show()
                    }
                }) {
                    Text(stringResource(R.string.clear))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearSongCache = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    if (confirmImport) {
        AlertDialog(
            onDismissRequest = { confirmImport = false },
            title = { Text(stringResource(R.string.import_backup_title)) },
            text = {
                Text(stringResource(R.string.import_backup_warning))
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmImport = false
                    importPicker.launch(arrayOf("application/json", "text/plain", "*/*"))
                }) {
                    Text(stringResource(R.string.choose_file))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmImport = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    if (showPerformanceWarning) {
        AlertDialog(
            onDismissRequest = { showPerformanceWarning = false },
            title = { Text(stringResource(R.string.high_performance_before_enabling)) },
            text = { Text(stringResource(R.string.high_performance_battery_warning)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showPerformanceWarning = false
                        val settingsIntent = com.music.vibe.ui.performance.BatteryOptimizationHelper
                            .buildRequestIgnoreBatteryOptimizationsIntent(context)
                        batterySettingsLauncher.launch(settingsIntent)
                    },
                ) {
                    Text(stringResource(R.string.open_battery_settings))
                }
            },
            dismissButton = {
                TextButton(onClick = { showPerformanceWarning = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    if (showPerformanceConfirmation) {
        AlertDialog(
            onDismissRequest = { showPerformanceConfirmation = false },
            title = { Text(stringResource(R.string.enable_high_performance_title)) },
            text = { Text(stringResource(R.string.enable_high_performance_confirmation)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showPerformanceConfirmation = false
                        AppSettings.setHighPerformanceMode(true)
                    },
                ) {
                    Text(stringResource(R.string.enable))
                }
            },
            dismissButton = {
                TextButton(onClick = { showPerformanceConfirmation = false }) {
                    Text(stringResource(R.string.not_yet))
                }
            },
        )
    }

    if (showListenBrainzTokenDialog) {
        var tokenInput by remember { mutableStateOf(listenBrainzToken) }
        AlertDialog(
            onDismissRequest = { showListenBrainzTokenDialog = false },
            title = { Text(stringResource(R.string.listenbrainz_token)) },
            text = {
                OutlinedTextField(
                    value = tokenInput,
                    onValueChange = { tokenInput = it },
                    label = { Text(stringResource(R.string.api_token)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    AppSettings.setListenBrainzToken(tokenInput.trim())
                    showListenBrainzTokenDialog = false
                }) {
                    Text(stringResource(R.string.save))
                }
            },
            dismissButton = {
                TextButton(onClick = { showListenBrainzTokenDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    if (showLastfmLoginDialog) {
        var usernameInput by remember { mutableStateOf("") }
        var passwordInput by remember { mutableStateOf("") }
        var lastfmError by remember { mutableStateOf<String?>(null) }
        var lastfmLoading by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { if (!lastfmLoading) showLastfmLoginDialog = false },
            title = { Text(stringResource(R.string.lastfm_login)) },
            text = {
                Column {
                    lastfmError?.let { errorMsg ->
                        Text(
                            text = errorMsg,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                    OutlinedTextField(
                        value = usernameInput,
                        onValueChange = { usernameInput = it },
                        label = { Text(stringResource(R.string.username)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = passwordInput,
                        onValueChange = { passwordInput = it },
                        label = { Text(stringResource(R.string.password)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        lastfmLoading = true
                        lastfmError = null
                        scrobbleScope.launch {
                            try {
                                LastFM.initialize(
                                    apiKey = AppSettings.lastfmApiKey.value,
                                    secret = AppSettings.lastfmSecret.value,
                                )
                                LastFM.getMobileSession(usernameInput.trim(), passwordInput)
                                    .onSuccess { auth ->
                                        AppSettings.setLastfmSessionKey(auth.session.key)
                                        AppSettings.setLastfmUsername(auth.session.name)
                                        AppSettings.setLastfmEnabled(true)
                                        showLastfmLoginDialog = false
                                    }
                                    .onFailure { e ->
                                        lastfmError = e.message ?: context.getString(R.string.login_failed)
                                    }
                            } catch (e: Exception) {
                                lastfmError = e.message ?: context.getString(R.string.login_failed)
                            } finally {
                                lastfmLoading = false
                            }
                        }
                    },
                    enabled = !lastfmLoading && usernameInput.isNotBlank() && passwordInput.isNotBlank(),
                ) {
                    Text(stringResource(if (lastfmLoading) R.string.signing_in else R.string.sign_in))
                }
            },
            dismissButton = {
                TextButton(onClick = { showLastfmLoginDialog = false }, enabled = !lastfmLoading) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

/** "3 months of listening" — the unit a backup is actually measured in. */
private fun Context.countOfMonths(months: Int): String = if (months == 0) {
    getString(R.string.no_listening_history)
} else {
    resources.getQuantityString(R.plurals.listening_month_count, months, months)
}

/** Which ceiling the open picker is editing. */
internal enum class QualityTarget(val icon: ImageVector) {
    WIFI(Icons.Rounded.Wifi),
    CELLULAR(Icons.Rounded.SignalCellularAlt),
}

@Composable
private fun QualityTarget.localizedTitle(): String = stringResource(
    if (this == QualityTarget.WIFI) R.string.wifi else R.string.mobile_data,
)

@Composable
internal fun AudioQuality.settingsLabel(): String = localizedLabel()

@Composable
private fun AudioQuality.localizedLabel(): String = stringResource(
    when (this) {
        AudioQuality.LOW -> R.string.low
        AudioQuality.MEDIUM -> R.string.medium
        AudioQuality.HIGH -> R.string.high
        AudioQuality.LOSSLESS -> R.string.lossless
    },
)

@Composable
internal fun DownloadQuality.settingsLabel(): String = localizedLabel()

@Composable
private fun DownloadQuality.localizedLabel(): String = stringResource(
    when (this) {
        DownloadQuality.STANDARD -> R.string.standard
        DownloadQuality.HIGH -> R.string.high
        DownloadQuality.LOSSLESS -> R.string.lossless
    },
)

@Composable
internal fun ThemeMode.settingsLabel(): String = localizedLabel()

@Composable
private fun ThemeMode.localizedLabel(): String = stringResource(
    when (this) {
        ThemeMode.SYSTEM -> R.string.system
        ThemeMode.LIGHT -> R.string.light
        ThemeMode.DARK -> R.string.dark
    },
)

@Composable
internal fun AutomixPerformanceMode.settingsLabel(): String = localizedLabel()

@Composable
private fun AutomixPerformanceMode.localizedLabel(): String = stringResource(
    when (this) {
        AutomixPerformanceMode.EFFICIENT -> R.string.automix_mode_efficient
        AutomixPerformanceMode.BALANCED -> R.string.automix_mode_balanced
        AutomixPerformanceMode.PERFORMANCE -> R.string.automix_mode_performance
    },
)

/**
 * Hands the device's own effect panel this app's audio session.
 *
 * Shared with [EqualizerScreen], which offers the same escape hatch a second
 * time next to the equaliser it might be an alternative to.
 */
internal fun openEqualizer(context: Context, sessionId: Int) {
    runCatching {
        val pm = context.packageManager

        val intent = Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL).apply {
            putExtra(AudioEffect.EXTRA_AUDIO_SESSION, sessionId)
            putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
            putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
        }
        if (context !is Activity) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        val canResolve = runCatching { intent.resolveActivity(pm) != null }.getOrDefault(false)
        if (canResolve) {
            val success = runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (success) return
        }

        val fallbackIntents = listOf(
            Intent("android.media.action.DISPLAY_AUDIO_EFFECT_CONTROL_PANEL"),
            Intent().setClassName("com.android.musicfx", "com.android.musicfx.ControlPanelActivity"),
            Intent().setClassName("org.lineageos.audiofx", "org.lineageos.audiofx.Activity"),
            Intent().setClassName("com.realtek.hardware.audioeffect", "com.realtek.hardware.audioeffect.AudioEffectActivity"),
        )

        for (fallback in fallbackIntents) {
            fallback.putExtra(AudioEffect.EXTRA_AUDIO_SESSION, sessionId)
            fallback.putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
            fallback.putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
            if (context !is Activity) {
                fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val fallbackResolves = runCatching { fallback.resolveActivity(pm) != null }.getOrDefault(false)
            if (fallbackResolves) {
                val success = runCatching {
                    context.startActivity(fallback)
                    true
                }.getOrDefault(false)
                if (success) return
            }
        }
    }

    Toast.makeText(context, context.getString(R.string.no_equalizer), Toast.LENGTH_SHORT).show()
}

/** Above this, the cache limit slider's subtitle warns rather than reassures. */
internal const val CACHE_WARNING_MB = 2048

/**
 * Where the cache limit slider's "Unlimited" stop sits: one 512MB step past
 * [AppSettings.MAX_CACHE_LIMIT_BYTES], so the fixed sizes keep their positions.
 */
internal const val CACHE_UNLIMITED_STOP_MB = 10 * 1024 + 512

/** "512 MB", "2 GB", "2.5 GB" — whichever reads more naturally at that size. */
internal fun formatCacheSize(mb: Int): String {
    if (mb < 1024) return "$mb MB"
    val gb = mb / 1024f
    return if (gb == gb.toInt().toFloat()) "${gb.toInt()} GB" else "%.1f GB".format(Locale.ROOT, gb)
}

/** Who you're signed in as, straight from YouTube Music's account menu. */
@Composable
internal fun AccountCard(
    signedIn: Boolean,
    account: Account?,
    onSignIn: () -> Unit,
    onClick: (() -> Unit)? = null,
    /** Sits inside a [SettingsGroup] that already supplies the card, so draws none of its own. */
    grouped: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (grouped) {
                    Modifier
                } else {
                    Modifier
                        .padding(horizontal = GROUP_INSET)
                        .clip(GroupShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                },
            )
            .then(
                when {
                    signedIn && onClick != null -> Modifier.clickable(onClick = onClick)
                    !signedIn -> Modifier.clickable(onClick = onSignIn)
                    else -> Modifier
                },
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (account?.thumbnailUrl != null) {
            AsyncImage(
                model = rememberSizedArtworkRequest(account.thumbnailUrl, ROW_ART_PX),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(52.dp).clip(CircleShape).thumbnailBorder(CircleShape),
            )
        } else {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.outline),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.Person,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = account?.name
                    ?: stringResource(if (signedIn) R.string.signed_in else R.string.not_signed_in),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = account?.email?.takeIf { it.isNotBlank() }
                    ?: stringResource(
                        if (signedIn) R.string.youtube_music_account else R.string.tap_to_sign_in_google,
                    ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!signedIn) {
            Spacer(Modifier.width(8.dp))
            Chevron()
        }
    }
}

/** The quality options for one connection, with what each costs in data. */
@Composable
private fun QualitySheet(
    target: QualityTarget,
    selected: AudioQuality,
    onSelect: (AudioQuality) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
        Row(
            modifier = Modifier.padding(start = 22.dp, end = 22.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = target.icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(14.dp))
            Column {
                Text(
                    text = stringResource(R.string.audio_quality),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = stringResource(
                        R.string.audio_quality_connection,
                        target.localizedTitle().lowercase(Locale.getDefault()),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline)

        AudioQuality.entries.reversed().forEach { quality ->
            val chosen = quality == selected
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSelect(quality)
                    }
                    .padding(horizontal = 22.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = quality.localizedLabel(),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = stringResource(R.string.quality_hourly, quality.detail, quality.hourly),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (chosen) {
                    Spacer(Modifier.width(12.dp))
                    Icon(
                        Icons.Rounded.Check,
                        contentDescription = stringResource(R.string.selected),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}

/** CPU budget picker for the background models that prepare Automix. */
@Composable
private fun AutomixPerformanceSheet(
    selected: AutomixPerformanceMode,
    onSelect: (AutomixPerformanceMode) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
        Row(
            modifier = Modifier.padding(start = 22.dp, end = 22.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.Tune,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(14.dp))
            Column {
                Text(
                    text = stringResource(R.string.automix_performance),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = stringResource(R.string.automix_performance_warning),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline)
        AutomixPerformanceMode.entries.forEach { mode ->
            val chosen = mode == selected
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSelect(mode)
                    }
                    .padding(horizontal = 22.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = mode.localizedLabel(),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = stringResource(
                            when (mode) {
                                AutomixPerformanceMode.EFFICIENT -> R.string.automix_mode_efficient_subtitle
                                AutomixPerformanceMode.BALANCED -> R.string.automix_mode_balanced_subtitle
                                AutomixPerformanceMode.PERFORMANCE -> R.string.automix_mode_performance_subtitle
                            },
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (chosen) {
                    Spacer(Modifier.width(12.dp))
                    Icon(
                        Icons.Rounded.Check,
                        contentDescription = stringResource(R.string.selected),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun DownloadQualitySheet(
    selected: DownloadQuality,
    onSelect: (DownloadQuality) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
        Row(
            modifier = Modifier.padding(start = 22.dp, end = 22.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.Download,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(14.dp))
            Column {
                Text(
                    text = stringResource(R.string.download_quality),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = stringResource(R.string.download_quality_dialog_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline)

        DownloadQuality.entries.reversed().forEach { quality ->
            val chosen = quality == selected
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSelect(quality)
                    }
                    .padding(horizontal = 22.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = quality.localizedLabel(),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = stringResource(R.string.quality_per_track, quality.detail, quality.perTrack),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (chosen) {
                    Spacer(Modifier.width(12.dp))
                    Icon(
                        Icons.Rounded.Check,
                        contentDescription = stringResource(R.string.selected),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}

internal fun formatExportSummary(state: ExportState.Completed): String {
    val parts = mutableListOf<String>()
    val verb = if (state.moveMode) "Moved" else "Exported"
    if (state.exported > 0) {
        parts.add("$verb ${state.exported}")
    }
    if (state.skippedAlreadyThere > 0) {
        parts.add("${state.skippedAlreadyThere} already in folder")
    }
    if (state.copiedFallback > 0) {
        parts.add("${state.copiedFallback} copied (original kept)")
    }
    if (state.skippedConflicts > 0) {
        parts.add("${state.skippedConflicts} skipped (name conflict)")
    }
    if (state.failed > 0) {
        parts.add("${state.failed} failed")
    }
    return if (parts.isEmpty()) "All downloads are already in this folder" else parts.joinToString(" · ")
}

@Composable
private fun DownloadLocationSheet(
    exportDownloads: Boolean,
    downloadFolderUri: String,
    onSelectPrivate: () -> Unit,
    onSelectDefaultMusic: () -> Unit,
    onPickCustomFolder: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val customLabel = remember(downloadFolderUri) {
        LocalMediaRepository.downloadFolderLabel(downloadFolderUri)
    }
    val isPrivate = !exportDownloads
    val isDefaultMusic = exportDownloads && downloadFolderUri.isBlank()
    val isCustom = exportDownloads && downloadFolderUri.isNotBlank()

    Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
        Row(
            modifier = Modifier.padding(start = 22.dp, end = 22.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.Folder,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(14.dp))
            Column {
                Text(
                    text = stringResource(R.string.download_location),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = stringResource(R.string.download_location_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline)

        DownloadLocationOptionRow(
            title = stringResource(R.string.download_location_private),
            subtitle = stringResource(R.string.download_location_private_subtitle),
            chosen = isPrivate,
            tag = "download_location_private_option",
            onClick = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onSelectPrivate()
            },
        )
        DownloadLocationOptionRow(
            title = stringResource(R.string.download_location_default_music),
            subtitle = stringResource(R.string.download_location_default_music_subtitle),
            chosen = isDefaultMusic,
            tag = "download_location_default_option",
            onClick = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onSelectDefaultMusic()
            },
        )
        DownloadLocationOptionRow(
            title = stringResource(R.string.download_location_custom),
            subtitle = if (isCustom && customLabel != null) {
                "$customLabel · ${stringResource(R.string.download_location_custom_subtitle)}"
            } else {
                stringResource(R.string.download_location_custom_subtitle)
            },
            chosen = isCustom,
            tag = "download_location_custom_option",
            onClick = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onPickCustomFolder()
            },
        )
    }
}

@Composable
private fun DownloadLocationOptionRow(
    title: String,
    subtitle: String,
    chosen: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag)
            .clickable(onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (chosen) {
            Spacer(Modifier.width(12.dp))
            Icon(
                Icons.Rounded.Check,
                contentDescription = stringResource(R.string.selected),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

// ---- Building blocks --------------------------------------------------------

internal val GroupShape = RoundedCornerShape(14.dp)
internal val GROUP_INSET = 16.dp
internal val ROW_INSET = 16.dp
internal val ICON_SIZE = 22.dp
internal val ICON_GAP = 14.dp

/** Where a row's text starts — dividers are inset to match, as on iOS. */
internal val TEXT_INSET = ROW_INSET + ICON_SIZE + ICON_GAP

/**
 * One inset card of rows, with an uppercase header above and an optional
 * plain-language [footer] below. Rows are separated by [RowDivider].
 */
@Composable
internal fun SettingsGroup(
    header: String? = null,
    footer: String? = null,
    /** Room above the card, where there is no [header] to provide it. */
    topSpacing: Dp = 26.dp,
    content: @Composable () -> Unit,
) {
    if (header != null) {
        Text(
            text = header.uppercase(Locale.ROOT),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(
                start = GROUP_INSET + 4.dp,
                end = GROUP_INSET,
                top = 26.dp,
                bottom = 8.dp,
            ),
        )
    } else {
        Spacer(Modifier.height(topSpacing))
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = GROUP_INSET)
            .clip(GroupShape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        content()
    }
    if (footer != null) {
        Text(
            text = footer,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(
                start = GROUP_INSET + 4.dp,
                end = GROUP_INSET + 4.dp,
                top = 8.dp,
            ),
        )
    }
}

@Composable
internal fun RowDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = TEXT_INSET),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outline,
    )
}

/**
 * The standard row: glyph, title, optional subtitle, and on the right either
 * [trailing] (a switch, say) or the current [value] followed by a chevron.
 */
@Composable
internal fun SettingsRow(
    icon: ImageVector? = null,
    title: String,
    subtitle: String? = null,
    subtitleContent: (@Composable () -> Unit)? = null,
    value: String? = null,
    badge: String? = null,
    enabled: Boolean = true,
    iconPainter: Painter? = null,
    leading: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null && enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .alpha(if (enabled) 1f else 0.45f)
            .heightIn(min = 52.dp)
            .padding(horizontal = ROW_INSET, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
        } else if (iconPainter != null) {
            Icon(
                painter = iconPainter,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.size(ICON_SIZE),
            )
        } else if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.size(ICON_SIZE),
            )
        }
        Spacer(Modifier.width(ICON_GAP))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (badge != null) {
                    Spacer(Modifier.width(8.dp))
                    Badge(badge)
                }
            }
            if (subtitleContent != null) {
                subtitleContent()
            } else if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 5,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        if (trailing != null) {
            trailing()
        } else if (value != null || onClick != null) {
            if (value != null) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
                Spacer(Modifier.width(4.dp))
            }
            Chevron()
        }
    }
}

/**
 * A toggle that reads as part of the option above it rather than a setting
 * of its own: no icon, no divider, and pulled up close against its parent
 * instead of getting the same breathing room a full [SettingsRow] gets.
 */
@Composable
internal fun SettingsSubRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    badge: String? = null,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(start = ROW_INSET, end = ROW_INSET, top = 0.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (badge != null) {
                    Spacer(Modifier.width(8.dp))
                    Badge(badge)
                }
            }
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 5,
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedTrackColor = MaterialTheme.colorScheme.primary,
                checkedBorderColor = MaterialTheme.colorScheme.primary,
            ),
        )
    }
}

/** Marks the connection whose ceiling is actually in force right now. */
@Composable
internal fun Badge(text: String) {
    Text(
        text = text.uppercase(Locale.ROOT),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
internal fun Chevron() {
    Icon(
        Icons.Rounded.ChevronRight,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
        modifier = Modifier.size(20.dp),
    )
}

/** A continuous setting: label and current value on one line, track beneath. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SliderRow(
    icon: ImageVector,
    title: String,
    value: String,
    sliderValue: Float,
    onSliderValue: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    subtitle: String? = null,
) {
    val colors = SliderDefaults.colors(
        thumbColor = MaterialTheme.colorScheme.primary,
        activeTrackColor = MaterialTheme.colorScheme.primary,
        inactiveTrackColor = MaterialTheme.colorScheme.outline,
    )
    Column(Modifier.padding(start = ROW_INSET, end = ROW_INSET, top = 12.dp, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.size(ICON_SIZE),
            )
            Spacer(Modifier.width(ICON_GAP))
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Slider(
            value = sliderValue,
            onValueChange = onSliderValue,
            valueRange = valueRange,
            steps = steps,
            colors = colors,
            track = { state ->
                SliderDefaults.Track(
                    sliderState = state,
                    colors = colors,
                    drawStopIndicator = null,
                    drawTick = { _, _ -> },
                )
            },
            modifier = Modifier.padding(start = ICON_SIZE + ICON_GAP),
        )
    }
}

/** Sign out: centered, accent-coloured, no glyph — the shape of a real one. */
@Composable
internal fun DestructiveRow(
    label: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 15.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

/** Sliding pill selector, for the handful of settings with two or three states. */
@Composable
internal fun SegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.outline)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEachIndexed { index, label ->
            val chosen = index == selectedIndex
            val pill by animateColorAsState(
                targetValue = if (chosen) {
                    MaterialTheme.colorScheme.primary
                } else {
                    Color.Transparent
                },
                animationSpec = tween(160),
                label = "segmentPill",
            )
            val labelColor by animateColorAsState(
                targetValue = if (chosen) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                animationSpec = tween(160),
                label = "segmentLabel",
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(pill)
                    .clickable(enabled = enabled) {
                        if (!chosen) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelect(index)
                        }
                    }
                    .padding(vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = labelColor,
                    maxLines = 1,
                )
            }
        }
    }
}
