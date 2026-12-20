package com.music.vibe.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.halilibo.richtext.markdown.Markdown
import com.halilibo.richtext.ui.RichTextStyle
import com.halilibo.richtext.ui.material3.RichText
import com.music.vibe.BuildConfig
import com.music.vibe.R
import com.music.vibe.data.AppUpdateChecker
import com.music.vibe.data.settings.AppSettings
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.materials.ExperimentalHazeMaterialsApi
import dev.chrisbanes.haze.materials.HazeMaterials

/**
 * Light-black Liquid Glass modal dialog displaying the GitHub release changelog for a
 * downloaded/updated version.
 *
 * Fetches full Markdown release notes from GitHub Releases for [versionName] (unless
 * [initialNotes] is already provided), renders them with [RichText], and falls back
 * gracefully with retry & GitHub link controls when offline.
 */
@OptIn(ExperimentalHazeMaterialsApi::class)
@Composable
fun ReleaseChangelogDialog(
    visible: Boolean,
    versionName: String,
    hazeState: HazeState,
    onDismiss: () -> Unit,
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
    initialNotes: String? = null,
    initialReleaseUrl: String? = null,
) {
    val cleanVersion = remember(versionName) { versionName.removePrefix("v").trim() }
    var retainedVersion by remember { mutableStateOf(cleanVersion) }
    if (visible && cleanVersion.isNotEmpty()) {
        retainedVersion = cleanVersion
    }

    var retryNonce by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(false) }
    var changelog by remember { mutableStateOf<AppUpdateChecker.ReleaseChangelog?>(null) }
    var fetchFailed by remember { mutableStateOf(false) }

    LaunchedEffect(visible, cleanVersion, initialNotes, retryNonce) {
        if (!visible || cleanVersion.isEmpty()) return@LaunchedEffect
        val presetNotes = initialNotes?.trim().orEmpty()
        if (presetNotes.isNotEmpty()) {
            changelog = AppUpdateChecker.ReleaseChangelog(
                version = cleanVersion,
                title = null,
                markdownBody = presetNotes,
                bullets = AppUpdateChecker.parseReleaseBodyToBullets(presetNotes),
                releaseUrl = initialReleaseUrl ?: AppUpdateChecker.releaseTagUrl(cleanVersion),
            )
            isLoading = false
            fetchFailed = false
            return@LaunchedEffect
        }

        isLoading = true
        fetchFailed = false
        val fetched = AppUpdateChecker.fetchReleaseChangelog(cleanVersion)
        changelog = fetched
        fetchFailed = fetched == null
        isLoading = false
    }

    if (visible) {
        BackHandler(onBack = onDismiss)
    }

    AnimatedVisibility(
        visible = visible && retainedVersion.isNotEmpty(),
        enter = fadeIn(tween(200)),
        exit = fadeOut(tween(170)),
        modifier = modifier.fillMaxSize(),
    ) {
        val displayVersion = changelog?.version?.takeIf { it.isNotBlank() } ?: retainedVersion
        val reduceDynamicBlur by AppSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
        val isLightSurface = MaterialTheme.colorScheme.surface.luminance() > 0.5f

        val primaryTextColor = if (isLightSurface) Color(0xFF111114) else Color.White
        val secondaryTextColor = if (isLightSurface) {
            Color(0xFF111114).copy(alpha = 0.68f)
        } else {
            Color.White.copy(alpha = 0.72f)
        }
        val groupContainerColor = if (isLightSurface) {
            Color.Black.copy(alpha = 0.05f)
        } else {
            Color(0xFF282830).copy(alpha = 0.88f)
        }
        val groupBorderColor = if (isLightSurface) {
            Color.Black.copy(alpha = 0.08f)
        } else {
            Color.White.copy(alpha = 0.12f)
        }
        val outerBorderColor = if (isLightSurface) {
            Color.Black.copy(alpha = 0.10f)
        } else {
            Color.White.copy(alpha = 0.16f)
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.64f))
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                    onClick = onDismiss,
                )
                .windowInsetsPadding(WindowInsets.safeDrawing),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .animateEnterExit(
                        enter = scaleIn(
                            initialScale = 0.94f,
                            animationSpec = spring(dampingRatio = 0.82f, stiffness = 420f),
                        ) + fadeIn(tween(180)),
                        exit = scaleOut(
                            targetScale = 0.94f,
                            animationSpec = tween(160),
                        ) + fadeOut(tween(160)),
                    )
                    .padding(horizontal = 20.dp, vertical = 20.dp)
                    .widthIn(max = 420.dp)
                    .fillMaxWidth()
                    .clip(POPUP_CORNER_SHAPE)
                    .then(
                        when {
                            isGlassSupported() -> Modifier.popupLiquidGlass(
                                shape = POPUP_CORNER_SHAPE,
                                isLightSurface = isLightSurface,
                            )
                            reduceDynamicBlur -> Modifier.background(
                                if (isLightSurface) Color(0xFFF2F2F7) else Color(0xFF1C1C22),
                            )
                            else -> Modifier
                                .optimizedHazeEffect(
                                    state = hazeState,
                                    style = HazeMaterials.regular(
                                        if (isLightSurface) Color(0xFFF2F2F7) else Color(0xFF1C1C22),
                                    ),
                                )
                                .background(
                                    if (isLightSurface) {
                                        Color(0xFFF2F2F7).copy(alpha = 0.90f)
                                    } else {
                                        Color(0xFF1C1C22).copy(alpha = 0.90f)
                                    },
                                )
                        },
                    )
                    .border(0.75.dp, outerBorderColor, POPUP_CORNER_SHAPE)
                    .clickable(
                        indication = null,
                        interactionSource = remember { MutableInteractionSource() },
                        onClick = {},
                    ),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 22.dp, vertical = 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    ReleaseHeroBanner(
                        versionLabel = displayVersion,
                        isLightSurface = isLightSurface,
                    )

                    Spacer(Modifier.height(14.dp))

                    Text(
                        text = stringResource(R.string.whats_new_in_vibe_music, "v$displayVersion"),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = primaryTextColor,
                        textAlign = TextAlign.Center,
                    )

                    Spacer(Modifier.height(4.dp))

                    Text(
                        text = stringResource(R.string.changelog_github_source),
                        style = MaterialTheme.typography.labelMedium,
                        color = secondaryTextColor,
                        textAlign = TextAlign.Center,
                    )

                    Spacer(Modifier.height(16.dp))

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(GROUP_CORNER_SHAPE)
                            .background(groupContainerColor)
                            .border(0.5.dp, groupBorderColor, GROUP_CORNER_SHAPE)
                            .heightIn(min = 140.dp, max = 320.dp)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                    ) {
                        val activeChangelog = changelog
                        when {
                            isLoading -> {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 28.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(28.dp),
                                        strokeWidth = 2.5.dp,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Spacer(Modifier.height(12.dp))
                                    Text(
                                        text = stringResource(R.string.changelog_loading),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = secondaryTextColor,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                            activeChangelog != null && activeChangelog.markdownBody.isNotBlank() -> {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .verticalScroll(rememberScrollState()),
                                ) {
                                    CompositionLocalProvider(LocalContentColor provides primaryTextColor) {
                                        RichText(style = RichTextStyle.Default) {
                                            Markdown(activeChangelog.markdownBody)
                                        }
                                    }
                                }
                            }
                            else -> {
                                val fallbackHighlights = stringArrayResource(R.array.release_highlights)
                                val showBuiltInHighlights =
                                    cleanVersion == BuildConfig.VERSION_NAME.removePrefix("v").trim() &&
                                        fallbackHighlights.isNotEmpty()
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .verticalScroll(rememberScrollState()),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    if (fetchFailed) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.Center,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.CloudOff,
                                                contentDescription = null,
                                                tint = secondaryTextColor,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                text = stringResource(
                                                    R.string.changelog_unavailable,
                                                    "v$retainedVersion",
                                                ),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = secondaryTextColor,
                                            )
                                        }
                                        Spacer(Modifier.height(6.dp))
                                        TextButton(
                                            onClick = { retryNonce++ },
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .testTag("changelog_retry_button"),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Refresh,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                text = stringResource(R.string.retry),
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                        }
                                    }
                                    if (showBuiltInHighlights) {
                                        Spacer(Modifier.height(8.dp))
                                        Text(
                                            text = stringResource(R.string.changelog_fallback_header),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = secondaryTextColor,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                        Spacer(Modifier.height(8.dp))
                                        fallbackHighlights.forEach { item ->
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(vertical = 4.dp),
                                                verticalAlignment = Alignment.Top,
                                            ) {
                                                Text(
                                                    text = "•",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.padding(end = 8.dp),
                                                )
                                                Text(
                                                    text = item,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = primaryTextColor,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    val releaseUrl = changelog?.releaseUrl
                        ?: initialReleaseUrl
                        ?: AppUpdateChecker.releaseTagUrl(displayVersion)
                    TextButton(
                        onClick = { onOpenUrl(releaseUrl) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("changelog_open_github_button"),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.release_view_github_releases),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }

                    Spacer(Modifier.height(8.dp))

                    Button(
                        onClick = onDismiss,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("changelog_close_button"),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    ) {
                        Text(
                            text = stringResource(R.string.close),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}
