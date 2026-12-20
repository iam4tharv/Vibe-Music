package com.music.vibe.ui.screens

import android.media.AudioFormat
import android.widget.Toast
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.rounded.Animation
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.BlurOff
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.Brightness4
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Cached
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.FilterAlt
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Gradient
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.LocalOffer
import androidx.compose.material.icons.rounded.MotionPhotosOff
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.SurroundSound
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Upgrade
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Waves
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.SingletonImageLoader
import com.music.vibe.R
import com.music.vibe.data.AppUpdateChecker
import com.music.vibe.data.LocalMediaRepository
import com.music.vibe.data.NerdStats
import com.music.vibe.data.listentogether.ListenTogether
import com.music.vibe.data.lyrics.translationLanguageName
import com.music.vibe.data.model.Account
import com.music.vibe.data.settings.AppSettings
import com.music.vibe.data.settings.OutputPcmMode
import com.music.vibe.data.settings.ThemeMode
import com.music.vibe.data.settings.UsbTransportMode
import com.music.vibe.data.sources.DeviceCodecs
import com.music.vibe.download.Downloads
import com.music.vibe.download.ExportState
import com.music.vibe.playback.AudioOutputStatus
import com.music.vibe.ui.components.MessageState
import com.music.vibe.ui.components.isGlassSupported
import com.music.vibe.ui.components.languageDisplayNameRes
import com.music.vibe.ui.icons.VibeMusicIcons
import com.music.vibe.ui.player.fullBleedArtworkAvailable
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Callbacks into the persistent Settings host (mounted strictly above `AnimatedContent`)
 * so every dialog, SAF launcher, and deep overlay works identically from category sub-screens
 * and direct live search results.
 */
internal class SettingsHostActions(
    val onAccountScrobbling: () -> Unit,
    val onEqualizer: () -> Unit,
    val onOpenReplay: () -> Unit,
    val onLyricsSources: () -> Unit,
    val onTranslationLanguage: () -> Unit,
    val onSources: () -> Unit,
    val onListenTogether: () -> Unit,
    val onAppLanguage: () -> Unit,
    val onOpenUpdateDialog: () -> Unit,
    val onShowWhatsNew: (() -> Unit)?,
    val onPickQuality: (QualityTarget) -> Unit,
    val onPickDownloadQuality: () -> Unit,
    val onPickDownloadLocation: () -> Unit,
    val onConfirmExportDownloads: () -> Unit,
    val onPickAutomixPerformance: () -> Unit,
    val onPickLocalMusicFolder: () -> Unit,
    val onConfirmClearSongCache: () -> Unit,
    val onExportBackup: () -> Unit,
    val onConfirmImportBackup: () -> Unit,
    val onRequestHighPerformanceWarning: () -> Unit,
    val onOpenWebUrl: (String) -> Unit,
)

/**
 * Builds the canonical single-source-of-truth list of [SettingRowBinding] entries matching
 * [SettingRowId.entries] exhaustively. Both category sub-screens and live cross-category
 * search consume this exact list so the two views never drift apart.
 */
@Composable
internal fun rememberSettingRowBindings(
    windowWidth: Dp,
    signedIn: Boolean,
    account: Account?,
    version: String,
    supportedRefreshRates: List<Int>,
    selectedPerformanceRefreshRate: Int,
    exportStatus: String?,
    importStatus: String?,
    isExportingLogs: Boolean,
    onExportLogs: () -> Unit,
    actions: SettingsHostActions,
): List<SettingRowBinding> {
    val context = LocalContext.current

    val wifiQuality by AppSettings.audioQualityWifi.collectAsStateWithLifecycle()
    val cellularQuality by AppSettings.audioQualityCellular.collectAsStateWithLifecycle()
    val metered by AppSettings.meteredConnection.collectAsStateWithLifecycle()
    val crossfade by AppSettings.crossfadeSeconds.collectAsStateWithLifecycle()
    val smartFade by AppSettings.smartFadeEnabled.collectAsStateWithLifecycle()
    val automixPerformance by AppSettings.automixPerformanceMode.collectAsStateWithLifecycle()
    val skipSilence by AppSettings.skipSilence.collectAsStateWithLifecycle()
    val dolbyAtmos by AppSettings.dolbyAtmos.collectAsStateWithLifecycle()
    val dolbyAtmosSupported = DeviceCodecs.playsDolbyAtmos
    val spatialAudio by AppSettings.spatialAudio.collectAsStateWithLifecycle()
    val nerdStats by AppSettings.showNerdStats.collectAsStateWithLifecycle()
    val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    val reduceDynamicBlur by AppSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
    val liquidGlass by AppSettings.liquidGlass.collectAsStateWithLifecycle()
    val liquidGlassBlurDp by AppSettings.liquidGlassBlurDp.collectAsStateWithLifecycle()
    val liquidGlassRefraction by AppSettings.liquidGlassRefraction.collectAsStateWithLifecycle()
    val liquidGlassDispersion by AppSettings.liquidGlassDispersion.collectAsStateWithLifecycle()
    val liquidGlassTiltHighlight by AppSettings.liquidGlassTiltHighlight.collectAsStateWithLifecycle()
    val liquidGlassSupported = isGlassSupported()
    val lyricsBlur by AppSettings.lyricsBlur.collectAsStateWithLifecycle()
    val animatedCanvas by AppSettings.animatedCanvas.collectAsStateWithLifecycle()
    val canvasOverCellular by AppSettings.canvasOverCellular.collectAsStateWithLifecycle()
    val prioritizeSpotifyCanvas by AppSettings.prioritizeSpotifyCanvas.collectAsStateWithLifecycle()
    val fullBleedArtwork by AppSettings.fullBleedArtwork.collectAsStateWithLifecycle()
    val legacyMeshGradient by AppSettings.legacyMeshGradient.collectAsStateWithLifecycle()
    val syncedLyrics by AppSettings.syncedLyrics.collectAsStateWithLifecycle()
    val lyricsSources by AppSettings.lyricsSources.collectAsStateWithLifecycle()
    val translationLanguage by AppSettings.translationLanguage.collectAsStateWithLifecycle()
    val theme by AppSettings.themeMode.collectAsStateWithLifecycle()
    val outputPcmMode by AppSettings.outputPcmMode.collectAsStateWithLifecycle()
    val highFidelityOutput by AppSettings.highFidelityOutput.collectAsStateWithLifecycle()
    val preferUsbDac by AppSettings.preferUsbDac.collectAsStateWithLifecycle()
    val usbTransportMode by AppSettings.usbTransportMode.collectAsStateWithLifecycle()
    val loudnessNormalization by AppSettings.loudnessNormalization.collectAsStateWithLifecycle()
    val loudnessOffOnSpeaker by AppSettings.loudnessOffOnSpeaker.collectAsStateWithLifecycle()
    val outputStatus by AudioOutputStatus.current.collectAsStateWithLifecycle()
    val playingFormat by NerdStats.current.collectAsStateWithLifecycle()
    val playingDolbyAtmos = playingFormat?.isDolbyAtmos == true
    val cacheLimitBytes by AppSettings.audioCacheLimitBytes.collectAsStateWithLifecycle()
    val showCacheFolder by AppSettings.showCacheFolder.collectAsStateWithLifecycle()
    val downloadQuality by AppSettings.downloadQuality.collectAsStateWithLifecycle()
    val wifiOnlyDownloads by AppSettings.wifiOnlyDownloads.collectAsStateWithLifecycle()
    val exportDownloads by AppSettings.exportDownloads.collectAsStateWithLifecycle()
    val downloadFolderUri by AppSettings.downloadFolderUri.collectAsStateWithLifecycle()
    val downloadFolderUnavailable by AppSettings.downloadFolderUnavailable.collectAsStateWithLifecycle()
    val downloadsExportState by Downloads.exportState.collectAsStateWithLifecycle()
    val hideVolumeBar by AppSettings.hideVolumeBar.collectAsStateWithLifecycle()
    val hideSongStatus by AppSettings.hideSongStatus.collectAsStateWithLifecycle()
    val bestPartButton by AppSettings.bestPartButton.collectAsStateWithLifecycle()
    val swipeToPlayNext by AppSettings.swipeToPlayNext.collectAsStateWithLifecycle()
    val podcastsEnabled by AppSettings.podcastsEnabled.collectAsStateWithLifecycle()
    val podcastVideoEnabled by AppSettings.podcastVideoEnabled.collectAsStateWithLifecycle()
    val dontRepeatSuggestions by AppSettings.dontRepeatSuggestions.collectAsStateWithLifecycle()
    val preferMusicOnly by AppSettings.preferMusicOnly.collectAsStateWithLifecycle()
    val smartVersionAlignment by AppSettings.smartVersionAlignment.collectAsStateWithLifecycle()
    val filterNonMusicAudio by AppSettings.filterNonMusicAudio.collectAsStateWithLifecycle()
    val localMusicFolderUri by AppSettings.localMusicFolderUri.collectAsStateWithLifecycle()
    val highPerformanceMode by AppSettings.highPerformanceMode.collectAsStateWithLifecycle()
    val replayGenres by AppSettings.replayGenres.collectAsStateWithLifecycle()
    val party by ListenTogether.state.collectAsStateWithLifecycle()
    val updateAvailable by AppUpdateChecker.available.collectAsStateWithLifecycle()

    var checkingUpdate by remember { mutableStateOf(false) }
    val updateScope = rememberCoroutineScope()

    val customFolderLabel = remember(downloadFolderUri) {
        LocalMediaRepository.downloadFolderLabel(downloadFolderUri)
    }
    val cacheUnlimited = cacheLimitBytes == AppSettings.UNLIMITED_CACHE_LIMIT_BYTES
    val cacheLimitMb = if (cacheUnlimited) CACHE_UNLIMITED_STOP_MB else (cacheLimitBytes / (1024 * 1024)).toInt()
    val unlimitedLabel = stringResource(R.string.song_cache_unlimited)
    val cacheLimitLabel = if (cacheUnlimited) unlimitedLabel else formatCacheSize(cacheLimitMb)

    return SettingRowId.entries.map { spec ->
        val title = stringResource(spec.titleRes)
        when (spec) {
            SettingRowId.ACCOUNT_INTEGRATIONS -> {
                val subtitle = account?.email?.takeIf { it.isNotBlank() }
                    ?: stringResource(if (signedIn) R.string.signed_in else R.string.not_signed_in)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.Person,
                        title = title,
                        subtitle = subtitle,
                        onClick = actions.onAccountScrobbling,
                    )
                }
            }

            SettingRowId.LISTEN_TOGETHER -> {
                val subtitle = party.code?.let {
                    stringResource(R.string.listen_together_in_party, it)
                } ?: stringResource(R.string.listen_together_subtitle)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.Groups,
                        title = title,
                        subtitle = subtitle,
                        badge = party.members.size.takeIf { party.inParty && it > 1 }?.toString(),
                        onClick = actions.onListenTogether,
                    )
                }
            }

            SettingRowId.SOURCES -> {
                val subtitle = stringResource(R.string.sources_subtitle)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.Extension,
                        title = title,
                        subtitle = subtitle,
                        onClick = actions.onSources,
                    )
                }
            }

            SettingRowId.ON_WIFI -> {
                val valueLabel = wifiQuality.settingsLabel()
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, valueLabel),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.Wifi,
                        title = title,
                        badge = stringResource(R.string.in_use).takeIf { metered == false },
                        value = valueLabel,
                        onClick = { actions.onPickQuality(QualityTarget.WIFI) },
                    )
                }
            }

            SettingRowId.ON_MOBILE_DATA -> {
                val valueLabel = cellularQuality.settingsLabel()
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, valueLabel),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.SignalCellularAlt,
                        title = title,
                        badge = stringResource(R.string.in_use).takeIf { metered == true },
                        value = valueLabel,
                        onClick = { actions.onPickQuality(QualityTarget.CELLULAR) },
                    )
                }
            }

            SettingRowId.DOLBY_ATMOS -> {
                val subtitle = stringResource(
                    if (dolbyAtmosSupported) R.string.dolby_atmos_subtitle else R.string.dolby_atmos_unavailable,
                )
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        iconPainter = painterResource(R.drawable.ic_dolby_atmos),
                        title = title,
                        subtitle = subtitle,
                        enabled = dolbyAtmosSupported,
                        trailing = {
                            Switch(
                                checked = dolbyAtmos && dolbyAtmosSupported,
                                onCheckedChange = AppSettings::setDolbyAtmos,
                                enabled = dolbyAtmosSupported,
                                colors = settingsSwitchColors(),
                            )
                        },
                        onClick = { AppSettings.setDolbyAtmos(!dolbyAtmos) },
                    )
                }
            }

            SettingRowId.OUTPUT_PRECISION -> {
                val subtitle = buildString {
                    append(outputStatus.sink)
                    append(" · ")
                    append(outputStatus.deviceName)
                    (outputStatus.actualSampleRateHz ?: outputStatus.sampleRatesHz.firstOrNull())
                        ?.let { append(" · ${it / 1000.0} kHz") }
                    append(" · ")
                    append(AudioOutputStatus.encodingLabel(outputStatus))
                }
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.GraphicEq,
                        title = title,
                        subtitle = subtitle,
                    )
                    SegmentedControl(
                        options = OutputPcmMode.entries.map(OutputPcmMode::label),
                        selectedIndex = OutputPcmMode.entries.indexOf(outputPcmMode),
                        onSelect = { AppSettings.setOutputPcmMode(OutputPcmMode.entries[it]) },
                        modifier = Modifier.padding(start = TEXT_INSET, end = ROW_INSET, bottom = 14.dp),
                    )
                }
            }

            SettingRowId.PREFER_USB_DAC -> {
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title),
                ) {
                    SettingsSubRow(
                        title = title,
                        checked = preferUsbDac,
                        onCheckedChange = AppSettings::setPreferUsbDac,
                        badge = stringResource(R.string.connected).takeIf { outputStatus.isUsb },
                    )
                    SegmentedControl(
                        options = UsbTransportMode.entries.map { it.label },
                        selectedIndex = UsbTransportMode.entries.indexOf(usbTransportMode),
                        onSelect = { AppSettings.setUsbTransportMode(UsbTransportMode.entries[it]) },
                        modifier = Modifier.padding(start = TEXT_INSET, end = ROW_INSET, bottom = 14.dp),
                    )
                }
            }

            SettingRowId.HIGH_FIDELITY_OUTPUT -> {
                val subtitle = stringResource(R.string.high_fidelity_output_subtitle)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.GraphicEq,
                        title = title,
                        subtitle = subtitle,
                        trailing = {
                            Switch(
                                checked = highFidelityOutput,
                                onCheckedChange = AppSettings::setHighFidelityOutput,
                                colors = settingsSwitchColors(),
                            )
                        },
                        onClick = { AppSettings.setHighFidelityOutput(!highFidelityOutput) },
                    )
                }
            }

            SettingRowId.LOUDNESS_NORMALIZATION -> {
                val subtitle = stringResource(R.string.loudness_normalization_subtitle)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.VolumeUp,
                        title = title,
                        subtitle = subtitle,
                        trailing = {
                            Switch(
                                checked = loudnessNormalization,
                                onCheckedChange = AppSettings::setLoudnessNormalization,
                                colors = settingsSwitchColors(),
                            )
                        },
                        onClick = { AppSettings.setLoudnessNormalization(!loudnessNormalization) },
                    )
                }
            }

            SettingRowId.LOUDNESS_OFF_ON_SPEAKER -> {
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title),
                ) {
                    SettingsSubRow(
                        title = title,
                        checked = loudnessOffOnSpeaker,
                        onCheckedChange = AppSettings::setLoudnessOffOnSpeaker,
                    )
                }
            }

            SettingRowId.CROSSFADE -> {
                val subtitle = stringResource(R.string.crossfade_subtitle)
                SettingRowBinding(
                    spec = spec,
                    visible = !smartFade,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SliderRow(
                        icon = Icons.Rounded.Waves,
                        title = title,
                        subtitle = subtitle,
                        value = if (crossfade == 0) stringResource(R.string.off) else "${crossfade}s",
                        sliderValue = crossfade.toFloat(),
                        onSliderValue = { AppSettings.setCrossfadeSeconds(it.roundToInt()) },
                        valueRange = 0f..12f,
                        steps = 11,
                    )
                }
            }

            SettingRowId.AUTOMIX -> {
                val subtitle = stringResource(
                    if (smartFade) R.string.automix_enabled_subtitle else R.string.automix_disabled_subtitle,
                )
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.AutoAwesome,
                        title = title,
                        subtitle = subtitle,
                        trailing = {
                            Switch(
                                checked = smartFade,
                                onCheckedChange = AppSettings::setSmartFadeEnabled,
                                colors = settingsSwitchColors(),
                            )
                        },
                        onClick = { AppSettings.setSmartFadeEnabled(!smartFade) },
                    )
                }
            }

            SettingRowId.AUTOMIX_PERFORMANCE -> {
                val subtitle = stringResource(R.string.automix_performance_subtitle)
                val valueLabel = automixPerformance.settingsLabel()
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle, valueLabel),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.Tune,
                        title = title,
                        subtitle = subtitle,
                        value = valueLabel,
                        onClick = actions.onPickAutomixPerformance,
                    )
                }
            }

            SettingRowId.SKIP_SILENCE -> {
                val subtitle = if (outputStatus.actualEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
                    stringResource(R.string.skip_silence_float_subtitle)
                } else {
                    stringResource(R.string.skip_silence_subtitle)
                }
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.AutoMirrored.Rounded.VolumeOff,
                        title = title,
                        subtitle = subtitle,
                        trailing = {
                            Switch(
                                checked = skipSilence,
                                onCheckedChange = AppSettings::setSkipSilence,
                                colors = settingsSwitchColors(),
                            )
                        },
                        onClick = { AppSettings.setSkipSilence(!skipSilence) },
                    )
                }
            }

            SettingRowId.EQUALIZER -> {
                val subtitle = stringResource(R.string.equalizer_subtitle)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.Tune,
                        title = title,
                        subtitle = subtitle,
                        onClick = actions.onEqualizer,
                    )
                }
            }

            SettingRowId.SPATIAL_AUDIO -> {
                val subtitle = stringResource(
                    if (playingDolbyAtmos) R.string.spatial_audio_atmos_subtitle else R.string.spatial_audio_subtitle,
                )
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.SurroundSound,
                        title = title,
                        subtitle = subtitle,
                        trailing = {
                            Switch(
                                checked = spatialAudio,
                                onCheckedChange = AppSettings::setSpatialAudio,
                                colors = settingsSwitchColors(),
                            )
                        },
                        onClick = { AppSettings.setSpatialAudio(!spatialAudio) },
                    )
                }
            }

            SettingRowId.PREFER_MUSIC_ONLY -> {
                val subtitle = stringResource(R.string.prefer_music_only_subtitle)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.SmartDisplay,
                        title = title,
                        subtitle = subtitle,
                        trailing = {
                            Switch(
                                checked = preferMusicOnly,
                                onCheckedChange = AppSettings::setPreferMusicOnly,
                                colors = settingsSwitchColors(),
                            )
                        },
                        onClick = { AppSettings.setPreferMusicOnly(!preferMusicOnly) },
                    )
                }
            }

            SettingRowId.THEME -> {
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title),
                ) {
                    SettingsRow(icon = Icons.Rounded.Brightness4, title = title)
                    SegmentedControl(
                        options = ThemeMode.entries.map { it.settingsLabel() },
                        selectedIndex = ThemeMode.entries.indexOf(theme),
                        onSelect = { AppSettings.setThemeMode(ThemeMode.entries[it]) },
                        modifier = Modifier.padding(start = ROW_INSET, end = ROW_INSET, bottom = 14.dp),
                    )
                }
            }

            SettingRowId.REDUCE_ANIMATION -> {
                val subtitle = stringResource(R.string.reduce_animation_subtitle)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.MotionPhotosOff,
                        title = title,
                        subtitle = subtitle,
                        trailing = {
                            Switch(
                                checked = reduceAnimation,
                                onCheckedChange = AppSettings::setReduceAnimation,
                                colors = settingsSwitchColors(),
                            )
                        },
                        onClick = { AppSettings.setReduceAnimation(!reduceAnimation) },
                    )
                }
            }

            SettingRowId.REDUCE_DYNAMIC_BLUR -> {
                val subtitle = stringResource(R.string.reduce_dynamic_blur_subtitle)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.BlurOff,
                        title = title,
                        subtitle = subtitle,
                        trailing = {
                            Switch(
                                checked = reduceDynamicBlur,
                                onCheckedChange = AppSettings::setReduceDynamicBlur,
                                colors = settingsSwitchColors(),
                            )
                        },
                        onClick = { AppSettings.setReduceDynamicBlur(!reduceDynamicBlur) },
                    )
                }
            }

            SettingRowId.LIQUID_GLASS -> {
                val subtitle = stringResource(
                    if (liquidGlassSupported) R.string.liquid_glass_subtitle else R.string.liquid_glass_unavailable,
                )
                val blurTitle = stringResource(R.string.liquid_glass_blur)
                val refractionTitle = stringResource(R.string.liquid_glass_refraction)
                val dispersionTitle = stringResource(R.string.liquid_glass_dispersion)
                val tiltTitle = stringResource(R.string.liquid_glass_tilt_highlight)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle, blurTitle, refractionTitle, dispersionTitle, tiltTitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.AutoAwesome,
                        title = title,
                        subtitle = subtitle,
                        enabled = liquidGlassSupported,
                        trailing = {
                            Switch(
                                checked = liquidGlass,
                                onCheckedChange = AppSettings::setLiquidGlass,
                                enabled = liquidGlassSupported,
                                modifier = Modifier.testTag("liquid_glass_switch"),
                                colors = settingsSwitchColors(),
                            )
                        },
                        onClick = { AppSettings.setLiquidGlass(!liquidGlass) },
                    )
                    if (liquidGlassSupported) {
                        val isModified = liquidGlassBlurDp != AppSettings.DEFAULT_LIQUID_GLASS_BLUR_DP ||
                            liquidGlassRefraction != AppSettings.DEFAULT_LIQUID_GLASS_REFRACTION ||
                            liquidGlassDispersion != AppSettings.DEFAULT_LIQUID_GLASS_DISPERSION ||
                            liquidGlassTiltHighlight != AppSettings.DEFAULT_LIQUID_GLASS_TILT_HIGHLIGHT
                        AnimatedVisibility(
                            visible = liquidGlass,
                            enter = fadeIn(tween(180)) + expandVertically(tween(220)),
                            exit = fadeOut(tween(150)) + shrinkVertically(tween(180)),
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                val roundedBlur = liquidGlassBlurDp.roundToInt()
                                Box(Modifier.testTag("liquid_glass_blur_slider")) {
                                    SliderRow(
                                        icon = Icons.Rounded.BlurOn,
                                        title = blurTitle,
                                        value = if (roundedBlur == 0) {
                                            stringResource(R.string.liquid_glass_blur_clear)
                                        } else {
                                            stringResource(R.string.liquid_glass_blur_value, roundedBlur)
                                        },
                                        sliderValue = liquidGlassBlurDp,
                                        onSliderValue = { AppSettings.setLiquidGlassBlurDp(it.roundToInt().toFloat()) },
                                        valueRange = 0f..AppSettings.MAX_LIQUID_GLASS_BLUR_DP,
                                        steps = AppSettings.MAX_LIQUID_GLASS_BLUR_DP.toInt() - 1,
                                    )
                                }
                                Box(Modifier.testTag("liquid_glass_refraction_slider")) {
                                    SliderRow(
                                        icon = Icons.Rounded.Waves,
                                        title = refractionTitle,
                                        value = "${(liquidGlassRefraction * 100f).roundToInt()}%",
                                        sliderValue = liquidGlassRefraction,
                                        onSliderValue = { AppSettings.setLiquidGlassRefraction(it) },
                                        valueRange = 0f..1f,
                                        steps = 19,
                                    )
                                }
                                Box(Modifier.testTag("liquid_glass_dispersion_slider")) {
                                    SliderRow(
                                        icon = Icons.Rounded.Gradient,
                                        title = dispersionTitle,
                                        value = "${(liquidGlassDispersion * 100f).roundToInt()}%",
                                        sliderValue = liquidGlassDispersion,
                                        onSliderValue = { AppSettings.setLiquidGlassDispersion(it) },
                                        valueRange = 0f..1f,
                                        steps = 19,
                                    )
                                }
                                SettingsRow(
                                    icon = Icons.Rounded.AutoAwesome,
                                    title = tiltTitle,
                                    subtitle = stringResource(R.string.liquid_glass_tilt_highlight_subtitle),
                                    trailing = {
                                        Switch(
                                            checked = liquidGlassTiltHighlight,
                                            onCheckedChange = AppSettings::setLiquidGlassTiltHighlight,
                                            modifier = Modifier.testTag("liquid_glass_tilt_switch"),
                                            colors = settingsSwitchColors(),
                                        )
                                    },
                                    onClick = { AppSettings.setLiquidGlassTiltHighlight(!liquidGlassTiltHighlight) },
                                )
                                if (isModified) {
                                    Box(Modifier.testTag("liquid_glass_reset_button")) {
                                        SettingsRow(
                                            icon = Icons.Rounded.Cached,
                                            title = stringResource(R.string.liquid_glass_reset),
                                            onClick = { AppSettings.resetLiquidGlassDefaults() },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            SettingRowId.FULL_SCREEN_COVER_ART -> {
                val subtitle = stringResource(R.string.full_screen_cover_art_subtitle)
                SettingRowBinding(
                    spec = spec,
                    visible = fullBleedArtworkAvailable(windowWidth),
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.Fullscreen,
                        title = title,
                        subtitle = subtitle,
                        trailing = {
                            Switch(
                                checked = fullBleedArtwork,
                                onCheckedChange = AppSettings::setFullBleedArtwork,
                                colors = settingsSwitchColors(),
                            )
                        },
                        onClick = { AppSettings.setFullBleedArtwork(!fullBleedArtwork) },
                    )
                }
            }

            SettingRowId.LEGACY_MESH_GRADIENT -> {
                val subtitle = stringResource(R.string.legacy_mesh_gradient_subtitle)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.Gradient,
                        title = title,
                        subtitle = subtitle,
                        trailing = {
                            Switch(
                                checked = legacyMeshGradient,
                                onCheckedChange = AppSettings::setLegacyMeshGradient,
                                colors = settingsSwitchColors(),
                            )
                        },
                        onClick = { AppSettings.setLegacyMeshGradient(!legacyMeshGradient) },
                    )
                }
            }

            SettingRowId.ANIMATED_COVER_ART -> {
                val subtitle = stringResource(R.string.animated_cover_art_subtitle)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.Animation,
                        title = title,
                        subtitle = subtitle,
                        trailing = {
                            Switch(
                                checked = animatedCanvas,
                                onCheckedChange = AppSettings::setAnimatedCanvas,
                                colors = settingsSwitchColors(),
                            )
                        },
                        onClick = { AppSettings.setAnimatedCanvas(!animatedCanvas) },
                    )
                }
            }

            SettingRowId.ANIMATED_COVER_CELLULAR -> {
                SettingRowBinding(
                    spec = spec,
                    visible = animatedCanvas,
                    dynamicTokens = listOf(title),
                ) {
                    SettingsSubRow(
                        title = title,
                        checked = canvasOverCellular,
                        onCheckedChange = AppSettings::setCanvasOverCellular,
                    )
                }
            }

            SettingRowId.SPOTIFY_CANVAS -> {
                SettingRowBinding(
                    spec = spec,
                    visible = animatedCanvas,
                    dynamicTokens = listOf(title),
                ) {
                    SettingsSubRow(
                        title = title,
                        checked = prioritizeSpotifyCanvas,
                        onCheckedChange = AppSettings::setPrioritizeSpotifyCanvas,
                        modifier = Modifier.testTag("spotify_canvas_toggle"),
                    )
                }
            }

            SettingRowId.SYNCED_LYRICS -> {
                val subtitle = stringResource(R.string.synced_lyrics_subtitle)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.AutoMirrored.Rounded.Notes,
                        title = title,
                        subtitle = subtitle,
                        trailing = {
                            Switch(
                                checked = syncedLyrics,
                                onCheckedChange = AppSettings::setSyncedLyrics,
                                colors = settingsSwitchColors(),
                            )
                        },
                        onClick = { AppSettings.setSyncedLyrics(!syncedLyrics) },
                    )
                }
            }

            SettingRowId.BLUR_UNFOCUSED_LYRICS -> {
                val subtitle = stringResource(R.string.blur_unfocused_lyrics_subtitle)
                SettingRowBinding(
                    spec = spec,
                    visible = syncedLyrics,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.BlurOn,
                        title = title,
                        subtitle = subtitle,
                        trailing = {
                            Switch(
                                checked = lyricsBlur,
                                onCheckedChange = AppSettings::setLyricsBlur,
                                colors = settingsSwitchColors(),
                            )
                        },
                        onClick = { AppSettings.setLyricsBlur(!lyricsBlur) },
                    )
                }
            }

            SettingRowId.LYRICS_SOURCES -> {
                val subtitle = lyricsSources
                    .sortedBy { it.ordinal }
                    .joinToString(", ") { it.label }
                    .ifEmpty { stringResource(R.string.no_lyrics_sources_enabled) }
                SettingRowBinding(
                    spec = spec,
                    visible = syncedLyrics,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.Language,
                        title = title,
                        subtitle = subtitle,
                        trailing = { Chevron() },
                        onClick = actions.onLyricsSources,
                    )
                }
            }

            SettingRowId.TRANSLATION_LANGUAGE -> {
                val subtitle = if (translationLanguage.isBlank()) {
                    stringResource(R.string.translation_language_subtitle)
                } else {
                    translationLanguageName(
                        translationLanguage,
                        AppCompatDelegate.getApplicationLocales().get(0) ?: Locale.getDefault(),
                    )
                }
                SettingRowBinding(
                    spec = spec,
                    visible = syncedLyrics,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.Translate,
                        title = title,
                        subtitle = subtitle,
                        trailing = { Chevron() },
                        onClick = actions.onTranslationLanguage,
                    )
                }
            }

            SettingRowId.DOWNLOAD_QUALITY -> {
                val subtitle = stringResource(R.string.download_quality_subtitle, downloadQuality.perTrack)
                val valueLabel = downloadQuality.settingsLabel()
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle, valueLabel),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.Download,
                        title = title,
                        subtitle = subtitle,
                        value = valueLabel,
                        onClick = actions.onPickDownloadQuality,
                    )
                }
            }

            SettingRowId.DOWNLOAD_WIFI_ONLY -> {
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title),
                ) {
                    SettingsSubRow(
                        title = title,
                        checked = wifiOnlyDownloads,
                        onCheckedChange = AppSettings::setWifiOnlyDownloads,
                        badge = stringResource(R.string.blocking).takeIf { wifiOnlyDownloads && metered == true },
                    )
                }
            }

            SettingRowId.DOWNLOAD_LOCATION -> {
                val activeLocationSubtitle = when {
                    !exportDownloads -> stringResource(R.string.download_location_private)
                    downloadFolderUri.isNotBlank() -> {
                        val folderLabel = customFolderLabel ?: stringResource(R.string.download_location_custom)
                        if (downloadFolderUnavailable) {
                            stringResource(R.string.download_location_unmounted, folderLabel)
                        } else {
                            folderLabel
                        }
                    }
                    else -> "Music/Vibe Music"
                }
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(
                        title,
                        activeLocationSubtitle,
                        stringResource(R.string.export_compatible_downloads),
                    ),
                ) {
                    Box(Modifier.testTag("download_location_row")) {
                        SettingsRow(
                            icon = Icons.Rounded.Folder,
                            title = title,
                            subtitle = activeLocationSubtitle,
                            onClick = actions.onPickDownloadLocation,
                        )
                    }
                }
            }

            SettingRowId.EXPORT_EXISTING_DOWNLOADS -> {
                val targetFolderDisplay = if (downloadFolderUri.isNotBlank()) {
                    customFolderLabel ?: "Custom folder"
                } else {
                    "Music/Vibe Music"
                }
                val isRunning = downloadsExportState is ExportState.Running
                val subtitle = when (val state = downloadsExportState) {
                    is ExportState.Idle -> stringResource(
                        R.string.export_existing_downloads_subtitle,
                        targetFolderDisplay,
                    )
                    is ExportState.Running -> stringResource(
                        if (state.moveMode) {
                            R.string.move_existing_downloads_running
                        } else {
                            R.string.export_existing_downloads_running
                        },
                        state.completed,
                        state.total,
                        state.currentTitle,
                    )
                    is ExportState.Completed -> formatExportSummary(state)
                    is ExportState.Failed -> state.reason
                }
                SettingRowBinding(
                    spec = spec,
                    visible = exportDownloads,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    Box(Modifier.testTag("export_existing_downloads_row")) {
                        SettingsRow(
                            icon = Icons.Rounded.FileUpload,
                            title = title,
                            subtitle = subtitle,
                            badge = stringResource(R.string.cancel).takeIf { isRunning },
                            enabled = !downloadFolderUnavailable || downloadFolderUri.isBlank(),
                            onClick = {
                                if (isRunning) {
                                    Downloads.cancelExport()
                                } else {
                                    Downloads.dismissExportState()
                                    actions.onConfirmExportDownloads()
                                }
                            },
                        )
                    }
                }
            }

            SettingRowId.LOCAL_MUSIC_FOLDER -> {
                val subtitle = LocalMediaRepository.selectedFolderLabel(localMusicFolderUri)
                    ?: stringResource(R.string.all_audio_folders)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.Folder,
                        title = title,
                        subtitle = subtitle,
                        onClick = actions.onPickLocalMusicFolder,
                    )
                }
            }

            SettingRowId.USE_ALL_AUDIO_FOLDERS -> {
                val subtitle = stringResource(R.string.use_all_audio_folders_subtitle)
                SettingRowBinding(
                    spec = spec,
                    visible = localMusicFolderUri.isNotBlank(),
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.LibraryMusic,
                        title = title,
                        subtitle = subtitle,
                        onClick = { AppSettings.setLocalMusicFolderUri("") },
                    )
                }
            }

            SettingRowId.FILTER_NON_MUSIC_AUDIO -> {
                val subtitle = stringResource(R.string.filter_non_music_audio_subtitle)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.FilterAlt,
                        title = title,
                        subtitle = subtitle,
                        trailing = {
                            Switch(
                                checked = filterNonMusicAudio,
                                onCheckedChange = AppSettings::setFilterNonMusicAudio,
                                colors = settingsSwitchColors(),
                            )
                        },
                        onClick = { AppSettings.setFilterNonMusicAudio(!filterNonMusicAudio) },
                    )
                }
            }

            SettingRowId.SHOW_CACHE_FOLDER -> {
                val subtitle = stringResource(R.string.show_cache_folder_subtitle)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.Cached,
                        title = title,
                        subtitle = subtitle,
                        trailing = {
                            Switch(
                                checked = showCacheFolder,
                                onCheckedChange = AppSettings::setShowCacheFolder,
                                colors = settingsSwitchColors(),
                            )
                        },
                        onClick = { AppSettings.setShowCacheFolder(!showCacheFolder) },
                    )
                }
            }

            SettingRowId.SONG_CACHE_LIMIT -> {
                val subtitle = when {
                    cacheUnlimited -> stringResource(R.string.song_cache_unlimited_subtitle)
                    cacheLimitMb > CACHE_WARNING_MB ->
                        stringResource(R.string.song_cache_large_subtitle, cacheLimitLabel)
                    else -> stringResource(R.string.song_cache_limit_subtitle)
                }
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle, cacheLimitLabel),
                ) {
                    SliderRow(
                        icon = Icons.Rounded.Storage,
                        title = title,
                        subtitle = subtitle,
                        value = cacheLimitLabel,
                        sliderValue = cacheLimitMb.toFloat(),
                        onSliderValue = {
                            AppSettings.setAudioCacheLimitBytes(it.roundToInt().toLong() * 1024 * 1024)
                        },
                        valueRange = (AppSettings.DEFAULT_CACHE_LIMIT_BYTES / (1024 * 1024)).toFloat()..
                            CACHE_UNLIMITED_STOP_MB.toFloat(),
                        steps = 19,
                    )
                }
            }

            SettingRowId.CLEAR_SONG_CACHE -> {
                val subtitle = stringResource(R.string.clear_song_cache_subtitle)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.DeleteSweep,
                        title = title,
                        subtitle = subtitle,
                        onClick = actions.onConfirmClearSongCache,
                    )
                }
            }

            SettingRowId.CLEAR_IMAGE_CACHE -> {
                val subtitle = stringResource(R.string.clear_image_cache_subtitle)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.DeleteSweep,
                        title = title,
                        subtitle = subtitle,
                        onClick = {
                            val loader = SingletonImageLoader.get(context)
                            loader.memoryCache?.clear()
                            loader.diskCache?.clear()
                            Toast.makeText(
                                context,
                                context.getString(R.string.image_cache_cleared),
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                    )
                }
            }

            SettingRowId.REPLAY -> {
                val subtitle = stringResource(R.string.replay_subtitle)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.BarChart,
                        title = title,
                        subtitle = subtitle,
                        onClick = actions.onOpenReplay,
                    )
                }
            }

            SettingRowId.WORK_OUT_GENRES -> {
                val subtitle = stringResource(
                    if (replayGenres) {
                        R.string.replay_genres_enabled_subtitle
                    } else {
                        R.string.replay_genres_disabled_subtitle
                    },
                )
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.LocalOffer,
                        title = title,
                        subtitle = subtitle,
                        trailing = {
                            Switch(
                                checked = replayGenres,
                                onCheckedChange = AppSettings::setReplayGenres,
                                colors = settingsSwitchColors(),
                            )
                        },
                        onClick = { AppSettings.setReplayGenres(!replayGenres) },
                    )
                }
            }

            SettingRowId.EXPORT_DATA -> {
                val subtitle = exportStatus ?: stringResource(R.string.export_data_subtitle)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.FileUpload,
                        title = title,
                        subtitle = subtitle,
                        onClick = actions.onExportBackup,
                    )
                }
            }

            SettingRowId.IMPORT_DATA -> {
                val subtitle = importStatus ?: stringResource(R.string.import_data_subtitle)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.FileDownload,
                        title = title,
                        subtitle = subtitle,
                        onClick = actions.onConfirmImportBackup,
                    )
                }
            }

            SettingRowId.PODCASTS_ENABLED -> {
                val subtitle = stringResource(R.string.podcasts_enabled_subtitle)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = VibeMusicIcons.TabExplore,
                        title = title,
                        subtitle = subtitle,
                        trailing = {
                            Switch(
                                checked = podcastsEnabled,
                                onCheckedChange = AppSettings::setPodcastsEnabled,
                                colors = settingsSwitchColors(),
                            )
                        },
                        onClick = { AppSettings.setPodcastsEnabled(!podcastsEnabled) },
                    )
                }
            }

            SettingRowId.PODCAST_VIDEO_ENABLED -> {
                val subtitle = stringResource(R.string.podcast_video_enabled_subtitle)
                SettingRowBinding(
                    spec = spec,
                    visible = podcastsEnabled,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.SmartDisplay,
                        title = title,
                        subtitle = subtitle,
                        trailing = {
                            Switch(
                                checked = podcastVideoEnabled,
                                onCheckedChange = AppSettings::setPodcastVideoEnabled,
                                modifier = Modifier.testTag("podcast_video_switch"),
                                colors = settingsSwitchColors(),
                            )
                        },
                        onClick = { AppSettings.setPodcastVideoEnabled(!podcastVideoEnabled) },
                    )
                }
            }

            SettingRowId.PLAY_NEXT_ON_SWIPE -> {
                val subtitle = stringResource(
                    if (swipeToPlayNext) R.string.swipe_plays_next else R.string.swipe_adds_to_queue,
                )
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.PlaylistPlay,
                        title = title,
                        subtitle = subtitle,
                        trailing = {
                            Switch(
                                checked = swipeToPlayNext,
                                onCheckedChange = AppSettings::setSwipeToPlayNext,
                                colors = settingsSwitchColors(),
                            )
                        },
                        onClick = { AppSettings.setSwipeToPlayNext(!swipeToPlayNext) },
                    )
                }
            }

            SettingRowId.DONT_REPEAT_SONGS -> {
                val subtitle = stringResource(R.string.dont_repeat_songs_subtitle)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.History,
                        title = title,
                        subtitle = subtitle,
                        trailing = {
                            Switch(
                                checked = dontRepeatSuggestions,
                                onCheckedChange = AppSettings::setDontRepeatSuggestions,
                                colors = settingsSwitchColors(),
                            )
                        },
                        onClick = { AppSettings.setDontRepeatSuggestions(!dontRepeatSuggestions) },
                    )
                }
            }

            SettingRowId.HIDE_VOLUME_BAR -> {
                val subtitle = stringResource(R.string.hide_volume_bar_subtitle)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.VolumeOff,
                        title = title,
                        subtitle = subtitle,
                        trailing = {
                            Switch(
                                checked = hideVolumeBar,
                                onCheckedChange = AppSettings::setHideVolumeBar,
                                colors = settingsSwitchColors(),
                            )
                        },
                        onClick = { AppSettings.setHideVolumeBar(!hideVolumeBar) },
                    )
                }
            }

            SettingRowId.HIDE_SONG_STATUS -> {
                val subtitle = stringResource(R.string.hide_song_status_subtitle)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.VisibilityOff,
                        title = title,
                        subtitle = subtitle,
                        trailing = {
                            Switch(
                                checked = hideSongStatus,
                                onCheckedChange = AppSettings::setHideSongStatus,
                                colors = settingsSwitchColors(),
                            )
                        },
                        onClick = { AppSettings.setHideSongStatus(!hideSongStatus) },
                    )
                }
            }

            SettingRowId.BEST_PART_BUTTON -> {
                val subtitle = stringResource(R.string.settings_best_part_subtitle)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.LocalFireDepartment,
                        title = title,
                        subtitle = subtitle,
                        trailing = {
                            Switch(
                                checked = bestPartButton,
                                onCheckedChange = AppSettings::setBestPartButton,
                                colors = settingsSwitchColors(),
                            )
                        },
                        onClick = { AppSettings.setBestPartButton(!bestPartButton) },
                    )
                }
            }

            SettingRowId.HIGH_PERFORMANCE_MODE -> {
                val subtitle = if (highPerformanceMode) {
                    stringResource(R.string.high_performance_active, selectedPerformanceRefreshRate)
                } else {
                    stringResource(R.string.high_performance_subtitle)
                }
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = VibeMusicIcons.Performance,
                        title = title,
                        subtitle = subtitle,
                        trailing = {
                            Switch(
                                checked = highPerformanceMode,
                                onCheckedChange = { enabled ->
                                    if (enabled) {
                                        actions.onRequestHighPerformanceWarning()
                                    } else {
                                        AppSettings.setHighPerformanceMode(false)
                                    }
                                },
                                colors = settingsSwitchColors(),
                            )
                        },
                        onClick = {
                            if (highPerformanceMode) {
                                AppSettings.setHighPerformanceMode(false)
                            } else {
                                actions.onRequestHighPerformanceWarning()
                            }
                        },
                    )
                }
            }

            SettingRowId.REFRESH_RATE -> {
                SettingRowBinding(
                    spec = spec,
                    visible = highPerformanceMode,
                    dynamicTokens = listOf(title),
                ) {
                    SettingsRow(
                        icon = VibeMusicIcons.FrameRate,
                        title = title,
                    )
                    SegmentedControl(
                        options = supportedRefreshRates.map { "$it Hz" },
                        selectedIndex = supportedRefreshRates.indexOf(selectedPerformanceRefreshRate),
                        onSelect = { index ->
                            AppSettings.setPerformanceRefreshRate(supportedRefreshRates[index])
                        },
                        modifier = Modifier.padding(
                            start = TEXT_INSET,
                            end = ROW_INSET,
                            bottom = 14.dp,
                        ),
                    )
                }
            }

            SettingRowId.APP_LANGUAGE -> {
                val selectedLanguage = AppCompatDelegate.getApplicationLocales().get(0)?.toLanguageTag()
                    ?: Locale.getDefault().toLanguageTag()
                val subtitle = stringResource(languageDisplayNameRes(selectedLanguage))
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.Language,
                        title = title,
                        subtitle = subtitle,
                        onClick = actions.onAppLanguage,
                    )
                }
            }

            SettingRowId.SMART_VERSION_ALIGNMENT -> {
                val subtitle = stringResource(R.string.smart_version_alignment_subtitle)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.GraphicEq,
                        title = title,
                        subtitle = subtitle,
                        trailing = {
                            Switch(
                                checked = smartVersionAlignment,
                                onCheckedChange = AppSettings::setSmartVersionAlignment,
                                colors = settingsSwitchColors(),
                            )
                        },
                        onClick = { AppSettings.setSmartVersionAlignment(!smartVersionAlignment) },
                    )
                }
            }

            SettingRowId.SHOW_NERD_STATS -> {
                val subtitle = stringResource(R.string.show_nerd_stats_subtitle)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.BarChart,
                        title = title,
                        subtitle = subtitle,
                        trailing = {
                            Switch(
                                checked = nerdStats,
                                onCheckedChange = AppSettings::setShowNerdStats,
                                colors = settingsSwitchColors(),
                            )
                        },
                        onClick = { AppSettings.setShowNerdStats(!nerdStats) },
                    )
                }
            }

            SettingRowId.SHARE_LOGS -> {
                val subtitle = stringResource(R.string.share_logs_subtitle)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    Box(modifier = Modifier.testTag("share_logs_row")) {
                        SettingsRow(
                            icon = Icons.Rounded.BugReport,
                            title = title,
                            subtitle = subtitle,
                            enabled = !isExportingLogs,
                            trailing = if (isExportingLogs) {
                                {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            } else {
                                null
                            },
                            onClick = onExportLogs,
                        )
                    }
                }
            }

            SettingRowId.ABOUT_HERO -> {
                val whatsNewBadgeText = stringResource(R.string.whats_new_badge)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, whatsNewBadgeText, "v$version"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (actions.onShowWhatsNew != null) {
                                    Modifier.clickable(onClick = actions.onShowWhatsNew)
                                } else {
                                    Modifier
                                },
                            )
                            .padding(horizontal = ROW_INSET, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Image(
                            painter = painterResource(R.drawable.ic_vibe_logo),
                            contentDescription = title,
                            modifier = Modifier
                                .size(52.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentScale = ContentScale.Crop,
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "v$version · Lossless Audio Player",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (actions.onShowWhatsNew != null) {
                            Spacer(Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                            ) {
                                Text(
                                    text = whatsNewBadgeText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Chevron()
                        }
                    }
                }
            }

            SettingRowId.CHECK_FOR_UPDATES -> {
                val updateSubtitle = if (checkingUpdate) {
                    stringResource(R.string.checking_for_updates)
                } else if (updateAvailable != null) {
                    stringResource(R.string.update_available, updateAvailable?.version.orEmpty())
                } else {
                    "v$version"
                }
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, updateSubtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.Upgrade,
                        title = title,
                        subtitle = updateSubtitle,
                        badge = if (updateAvailable != null) "Update" else null,
                        onClick = {
                            if (checkingUpdate) return@SettingsRow
                            if (updateAvailable != null) {
                                actions.onOpenUpdateDialog()
                            } else {
                                checkingUpdate = true
                                updateScope.launch {
                                    val result = AppUpdateChecker.check()
                                    checkingUpdate = false
                                    result.fold(
                                        onSuccess = { info ->
                                            if (info != null) {
                                                actions.onOpenUpdateDialog()
                                            } else {
                                                Toast.makeText(
                                                    context,
                                                    context.getString(R.string.app_up_to_date, version),
                                                    Toast.LENGTH_SHORT,
                                                ).show()
                                            }
                                        },
                                        onFailure = {
                                            Toast.makeText(
                                                context,
                                                context.getString(R.string.update_check_failed),
                                                Toast.LENGTH_SHORT,
                                            ).show()
                                        },
                                    )
                                }
                            }
                        },
                    )
                }
            }

            SettingRowId.ABOUT_DEVELOPER -> {
                val subtitle = stringResource(R.string.about_developer_subtitle)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        leading = {
                            Image(
                                painter = painterResource(R.drawable.img_developer_avatar),
                                contentDescription = title,
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape),
                                contentScale = ContentScale.Crop,
                            )
                        },
                        title = title,
                        subtitle = subtitle,
                        value = "iam4tharv",
                        onClick = { actions.onOpenWebUrl("https://iam4tharv.cyou") },
                    )
                }
            }

            SettingRowId.ABOUT_COMMUNITY -> {
                val subtitle = stringResource(R.string.about_community_subtitle)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.Groups,
                        title = title,
                        subtitle = subtitle,
                        value = "Telegram",
                        onClick = { actions.onOpenWebUrl("https://t.me/vibemusicupdates") },
                    )
                }
            }

            SettingRowId.ABOUT_DONATE -> {
                val subtitle = stringResource(R.string.about_donate_subtitle)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.Favorite,
                        title = title,
                        subtitle = subtitle,
                        badge = "UPI",
                        onClick = {
                            actions.onOpenWebUrl(
                                "upi://pay?pa=dev.atharv@fam&pn=Atharv&cu=INR&tn=Donation%20to%20Vibe%20Music",
                            )
                        },
                    )
                }
            }

            SettingRowId.ABOUT_SOURCE_CODE -> {
                val subtitle = stringResource(R.string.about_source_code_subtitle)
                SettingRowBinding(
                    spec = spec,
                    dynamicTokens = listOf(title, subtitle),
                ) {
                    SettingsRow(
                        icon = Icons.Rounded.Code,
                        title = title,
                        subtitle = subtitle,
                        value = "GitHub",
                        onClick = { actions.onOpenWebUrl("https://github.com/iam4tharv/vibe-music") },
                    )
                }
            }
        }
    }
}

/**
 * Renders the dedicated sub-screen for one [SettingsCategory], grouping its visible rows
 * into labeled [SettingsSubType] inset cards.
 */
@Composable
internal fun SettingsCategorySubScreenBody(
    category: SettingsCategory,
    bindings: List<SettingRowBinding>,
    version: String,
) {
    val subTypes = remember(category) {
        SettingsSubType.entries.filter { it.category == category }
    }
    val visibleBySubType = remember(category, bindings) {
        bindings.filter { it.spec.category == category && it.visible }
            .groupBy { it.spec.subType }
    }

    subTypes.forEachIndexed { groupIndex, subType ->
        val rows = visibleBySubType[subType].orEmpty()
        if (rows.isEmpty()) return@forEachIndexed
        key(subType.key) {
            SettingsGroup(
                header = stringResource(subType.headerRes),
                topSpacing = if (groupIndex == 0) 12.dp else 22.dp,
            ) {
                RenderGroupedRowBindings(rows)
            }
        }
    }

    if (category == SettingsCategory.ABOUT_UPDATES) {
        SettingsVersionColophon(version = version)
    }
}

/**
 * Renders live search results across ALL 10 categories from the exact same [bindings] registry,
 * grouped by `Category · Sub-type` so every matching control is directly interactive inline.
 */
@Composable
internal fun SettingsLiveSearchResultsBody(
    query: String,
    bindings: List<SettingRowBinding>,
) {
    val matchedBySubType = LinkedHashMap<SettingsSubType, MutableList<SettingRowBinding>>()
    for (binding in bindings) {
        if (!binding.visible) continue
        val categoryTitle = stringResource(binding.spec.category.titleRes)
        val subTypeTitle = stringResource(binding.spec.subType.headerRes)
        val extraTokens = buildList {
            add(categoryTitle)
            add(subTypeTitle)
            addAll(binding.dynamicTokens)
        }
        if (SettingsCatalogSearch.matchesRow(binding.spec, query, extraTokens)) {
            matchedBySubType.getOrPut(binding.spec.subType) { mutableListOf() }.add(binding)
        }
    }

    if (matchedBySubType.isEmpty()) {
        MessageState(stringResource(R.string.settings_search_empty, query))
        return
    }

    var groupIndex = 0
    matchedBySubType.forEach { (subType, rows) ->
        key(subType.key) {
            val header = "${stringResource(subType.category.titleRes)} · ${stringResource(subType.headerRes)}"
            SettingsGroup(
                header = header,
                topSpacing = if (groupIndex == 0) 12.dp else 22.dp,
            ) {
                RenderGroupedRowBindings(rows)
            }
        }
        groupIndex++
    }
}

@Composable
private fun RenderGroupedRowBindings(rows: List<SettingRowBinding>) {
    rows.forEachIndexed { index, binding ->
        key(binding.spec.key) {
            when {
                index > 0 && binding.spec.divided -> RowDivider()
                index == 0 && !binding.spec.divided -> Spacer(Modifier.height(10.dp))
            }
            binding.content()
        }
    }
}

@Composable
internal fun SettingsVersionColophon(version: String) {
    Text(
        text = buildAnnotatedString {
            append("vibemusic $version  ")
            val linkStyles = TextLinkStyles(
                style = SpanStyle(
                    color = MaterialTheme.colorScheme.primary,
                    textDecoration = TextDecoration.Underline,
                ),
            )
            withLink(LinkAnnotation.Url("https://github.com/iam4tharv/vibe-music", linkStyles)) {
                append("GitHub")
            }
            append("  ")
            withLink(LinkAnnotation.Url("https://github.com/iam4tharv", linkStyles)) {
                append("Developer")
            }
            append("  ")
            withLink(LinkAnnotation.Url("https://t.me/vibemusicupdates", linkStyles)) {
                append("Telegram")
            }
            append("  ")
            withLink(LinkAnnotation.Url("https://iam4tharv.cyou", linkStyles)) {
                append("Website")
            }
            append("\n~YouTube Music & Listen Together Backend")
        },
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 24.dp, bottom = 8.dp),
    )
}

@Composable
private fun settingsSwitchColors() = SwitchDefaults.colors(
    checkedTrackColor = MaterialTheme.colorScheme.primary,
    checkedBorderColor = MaterialTheme.colorScheme.primary,
)
