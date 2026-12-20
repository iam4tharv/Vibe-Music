package com.music.vibe.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.vibe.R
import com.music.vibe.data.AppUpdateChecker
import com.music.vibe.data.LocalMediaRepository
import com.music.vibe.data.listentogether.ListenTogether
import com.music.vibe.data.model.Account
import com.music.vibe.data.settings.AppSettings

/**
 * Root directory displaying all 10 sorted [SettingsCategory] entries grouped into three
 * clean visual clusters.
 *
 * Each category row isolates its own live StateFlow collection and [derivedStateOf] summary
 * so updates to a live badge (such as network metered state, Listen Together party count, or
 * update availability) recompose only that single row rather than the entire directory.
 */
@Composable
internal fun SettingsCategoryDirectory(
    signedIn: Boolean,
    account: Account?,
    version: String,
    onSelectCategory: (SettingsCategory) -> Unit,
) {
    val groupedByCluster = remember {
        SettingsCluster.entries.map { cluster ->
            cluster to SettingsCategory.entries.filter { it.cluster == cluster }
        }
    }

    groupedByCluster.forEachIndexed { clusterIndex, (cluster, categories) ->
        key(cluster.name) {
            SettingsGroup(
                header = stringResource(cluster.headerRes),
                topSpacing = if (clusterIndex == 0) 14.dp else 22.dp,
            ) {
                categories.forEachIndexed { index, category ->
                    key(category.key) {
                        if (index > 0) RowDivider()
                        when (category) {
                            SettingsCategory.ACCOUNT_SOCIAL -> AccountSocialCategoryRow(
                                signedIn = signedIn,
                                account = account,
                                onClick = { onSelectCategory(category) },
                            )
                            SettingsCategory.AUDIO_SOURCES -> AudioSourcesCategoryRow(
                                onClick = { onSelectCategory(category) },
                            )
                            SettingsCategory.PLAYBACK_SOUND -> PlaybackSoundCategoryRow(
                                onClick = { onSelectCategory(category) },
                            )
                            SettingsCategory.APPEARANCE_LYRICS -> AppearanceLyricsCategoryRow(
                                onClick = { onSelectCategory(category) },
                            )
                            SettingsCategory.DOWNLOADS -> DownloadsCategoryRow(
                                onClick = { onSelectCategory(category) },
                            )
                            SettingsCategory.LOCAL_STORAGE -> LocalStorageCategoryRow(
                                onClick = { onSelectCategory(category) },
                            )
                            SettingsCategory.DATA_REPLAY -> StaticCategoryRow(
                                category = category,
                                onClick = { onSelectCategory(category) },
                            )
                            SettingsCategory.PLAYER_QUEUE -> StaticCategoryRow(
                                category = category,
                                onClick = { onSelectCategory(category) },
                            )
                            SettingsCategory.SYSTEM_PERFORMANCE -> SystemPerformanceCategoryRow(
                                onClick = { onSelectCategory(category) },
                            )
                            SettingsCategory.ABOUT_UPDATES -> AboutUpdatesCategoryRow(
                                version = version,
                                onClick = { onSelectCategory(category) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountSocialCategoryRow(
    signedIn: Boolean,
    account: Account?,
    onClick: () -> Unit,
) {
    val party by ListenTogether.state.collectAsStateWithLifecycle()
    val fallbackSubtitle = stringResource(if (signedIn) R.string.signed_in else R.string.not_signed_in)
    val partyCodeText = party.code?.let { stringResource(R.string.listen_together_in_party, it) }
    val subtitle by remember(account?.email, fallbackSubtitle, partyCodeText) {
        derivedStateOf {
            partyCodeText
                ?: account?.email?.takeIf { it.isNotBlank() }
                ?: fallbackSubtitle
        }
    }
    val badge by remember(party.inParty, party.members.size) {
        derivedStateOf {
            party.members.size.takeIf { party.inParty && it > 1 }?.toString()
        }
    }
    CategoryDirectoryRow(
        category = SettingsCategory.ACCOUNT_SOCIAL,
        subtitle = subtitle,
        badge = badge,
        onClick = onClick,
    )
}

@Composable
private fun AudioSourcesCategoryRow(
    onClick: () -> Unit,
) {
    val wifiQuality by AppSettings.audioQualityWifi.collectAsStateWithLifecycle()
    val cellularQuality by AppSettings.audioQualityCellular.collectAsStateWithLifecycle()
    val metered by AppSettings.meteredConnection.collectAsStateWithLifecycle()
    val wifiLabel = wifiQuality.settingsLabel()
    val cellularLabel = cellularQuality.settingsLabel()
    val wifiName = stringResource(R.string.wifi)
    val mobileName = stringResource(R.string.mobile_data)
    val subtitle by remember(metered, wifiLabel, cellularLabel, wifiName, mobileName) {
        derivedStateOf {
            when (metered) {
                false -> "$wifiName · $wifiLabel"
                true -> "$mobileName · $cellularLabel"
                null -> "$wifiName: $wifiLabel · $mobileName: $cellularLabel"
            }
        }
    }
    CategoryDirectoryRow(
        category = SettingsCategory.AUDIO_SOURCES,
        subtitle = subtitle,
        onClick = onClick,
    )
}

@Composable
private fun PlaybackSoundCategoryRow(
    onClick: () -> Unit,
) {
    val highFidelity by AppSettings.highFidelityOutput.collectAsStateWithLifecycle()
    val smartFade by AppSettings.smartFadeEnabled.collectAsStateWithLifecycle()
    val defaultSubtitle = stringResource(SettingsCategory.PLAYBACK_SOUND.defaultSubtitleRes)
    val highFidelityLabel = stringResource(R.string.high_fidelity_output)
    val automixLabel = stringResource(R.string.automix)
    val subtitle by remember(highFidelity, smartFade, defaultSubtitle, highFidelityLabel, automixLabel) {
        derivedStateOf {
            val active = buildList {
                if (highFidelity) add(highFidelityLabel)
                if (smartFade) add(automixLabel)
            }
            if (active.isEmpty()) defaultSubtitle else active.joinToString(" · ")
        }
    }
    CategoryDirectoryRow(
        category = SettingsCategory.PLAYBACK_SOUND,
        subtitle = subtitle,
        onClick = onClick,
    )
}

@Composable
private fun AppearanceLyricsCategoryRow(
    onClick: () -> Unit,
) {
    val theme by AppSettings.themeMode.collectAsStateWithLifecycle()
    val liquidGlass by AppSettings.liquidGlass.collectAsStateWithLifecycle()
    val themeLabel = theme.settingsLabel()
    val glassLabel = stringResource(R.string.liquid_glass)
    val lyricsLabel = stringResource(R.string.synced_lyrics)
    val subtitle by remember(themeLabel, liquidGlass, glassLabel, lyricsLabel) {
        derivedStateOf {
            if (liquidGlass) "$themeLabel · $glassLabel" else "$themeLabel · $lyricsLabel"
        }
    }
    CategoryDirectoryRow(
        category = SettingsCategory.APPEARANCE_LYRICS,
        subtitle = subtitle,
        onClick = onClick,
    )
}

@Composable
private fun DownloadsCategoryRow(
    onClick: () -> Unit,
) {
    val downloadQuality by AppSettings.downloadQuality.collectAsStateWithLifecycle()
    val wifiOnly by AppSettings.wifiOnlyDownloads.collectAsStateWithLifecycle()
    val metered by AppSettings.meteredConnection.collectAsStateWithLifecycle()
    val qualityLabel = downloadQuality.settingsLabel()
    val wifiOnlyLabel = stringResource(R.string.download_wifi_only)
    val blockingBadge = stringResource(R.string.blocking).takeIf { wifiOnly && metered == true }
    val subtitle by remember(qualityLabel, wifiOnly, wifiOnlyLabel) {
        derivedStateOf {
            if (wifiOnly) "$qualityLabel · $wifiOnlyLabel" else qualityLabel
        }
    }
    CategoryDirectoryRow(
        category = SettingsCategory.DOWNLOADS,
        subtitle = subtitle,
        badge = blockingBadge,
        onClick = onClick,
    )
}

@Composable
private fun LocalStorageCategoryRow(
    onClick: () -> Unit,
) {
    val cacheLimitBytes by AppSettings.audioCacheLimitBytes.collectAsStateWithLifecycle()
    val localFolderUri by AppSettings.localMusicFolderUri.collectAsStateWithLifecycle()
    val unlimitedLabel = stringResource(R.string.song_cache_unlimited)
    val cacheLabel by remember(cacheLimitBytes, unlimitedLabel) {
        derivedStateOf {
            if (cacheLimitBytes == AppSettings.UNLIMITED_CACHE_LIMIT_BYTES) {
                unlimitedLabel
            } else {
                formatCacheSize((cacheLimitBytes / (1024 * 1024)).toInt())
            }
        }
    }
    val folderLabel = remember(localFolderUri) {
        LocalMediaRepository.selectedFolderLabel(localFolderUri)
    }
    val allFoldersLabel = stringResource(R.string.all_audio_folders)
    val subtitle by remember(folderLabel, allFoldersLabel, cacheLabel) {
        derivedStateOf {
            "${folderLabel ?: allFoldersLabel} · $cacheLabel"
        }
    }
    CategoryDirectoryRow(
        category = SettingsCategory.LOCAL_STORAGE,
        subtitle = subtitle,
        onClick = onClick,
    )
}

@Composable
private fun SystemPerformanceCategoryRow(
    onClick: () -> Unit,
) {
    val highPerformance by AppSettings.highPerformanceMode.collectAsStateWithLifecycle()
    val refreshRate by AppSettings.performanceRefreshRate.collectAsStateWithLifecycle()
    val defaultSubtitle = stringResource(SettingsCategory.SYSTEM_PERFORMANCE.defaultSubtitleRes)
    val badge by remember(highPerformance, refreshRate) {
        derivedStateOf {
            if (highPerformance) "${refreshRate}Hz" else null
        }
    }
    CategoryDirectoryRow(
        category = SettingsCategory.SYSTEM_PERFORMANCE,
        subtitle = defaultSubtitle,
        badge = badge,
        onClick = onClick,
    )
}

@Composable
private fun AboutUpdatesCategoryRow(
    version: String,
    onClick: () -> Unit,
) {
    val updateAvailable by AppUpdateChecker.available.collectAsStateWithLifecycle()
    val updateText = updateAvailable?.let { stringResource(R.string.update_available, it.version) }
    val subtitle by remember(version, updateText) {
        derivedStateOf {
            updateText ?: "v$version · ${SettingsCategory.ABOUT_UPDATES.key.let { "Vibe Music" }}"
        }
    }
    val badge by remember(updateAvailable) {
        derivedStateOf { if (updateAvailable != null) "Update" else null }
    }
    CategoryDirectoryRow(
        category = SettingsCategory.ABOUT_UPDATES,
        subtitle = subtitle,
        badge = badge,
        onClick = onClick,
    )
}

@Composable
private fun StaticCategoryRow(
    category: SettingsCategory,
    onClick: () -> Unit,
) {
    CategoryDirectoryRow(
        category = category,
        subtitle = stringResource(category.defaultSubtitleRes),
        onClick = onClick,
    )
}

@Composable
private fun CategoryDirectoryRow(
    category: SettingsCategory,
    subtitle: String,
    badge: String? = null,
    onClick: () -> Unit,
) {
    val title = stringResource(category.titleRes)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(category.testTag)
            .clickable(onClick = onClick)
            .heightIn(min = 58.dp)
            .padding(horizontal = ROW_INSET, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = category.icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(14.dp))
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
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(10.dp))
        Chevron()
    }
}
