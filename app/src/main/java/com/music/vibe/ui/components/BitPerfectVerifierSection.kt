package com.music.vibe.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.vibe.R
import com.music.vibe.playback.AudioOutputStatus
import com.music.vibe.playback.audio.BitPerfectBadgeState
import com.music.vibe.playback.audio.FallbackReason
import com.music.vibe.playback.audio.TransportType
import java.util.Locale

private val VERIFIED_GREEN = Color(0xFF34D399)
private val FALLBACK_AMBER = Color(0xFFFBBF24)
private val MISMATCH_RED = Color(0xFFF87171)

/**
 * Live 3-state verdict banner pinned near the top of [AudioPipelineDialog] whenever
 * strict Bit-Perfect mode is engaged.
 */
@Composable
internal fun BitPerfectVerdictBanner(
    outputStatus: AudioOutputStatus.Snapshot,
    modifier: Modifier = Modifier,
) {
    val badgeState = outputStatus.badgeState
    if (badgeState == BitPerfectBadgeState.OFF) return

    val targetAccent = when (badgeState) {
        BitPerfectBadgeState.VERIFIED_BIT_PERFECT -> VERIFIED_GREEN
        BitPerfectBadgeState.APP_EXACT_OS_FALLBACK -> FALLBACK_AMBER
        BitPerfectBadgeState.MISMATCH_OR_INTERRUPTED -> MISMATCH_RED
        BitPerfectBadgeState.OFF -> Color.Transparent
    }
    val accent by animateColorAsState(
        targetValue = targetAccent,
        animationSpec = spring(),
        label = "bpVerdictAccent",
    )
    val bg by animateColorAsState(
        targetValue = targetAccent.copy(alpha = 0.14f),
        animationSpec = spring(),
        label = "bpVerdictBg",
    )
    val icon = when (badgeState) {
        BitPerfectBadgeState.VERIFIED_BIT_PERFECT -> Icons.Rounded.CheckCircle
        BitPerfectBadgeState.APP_EXACT_OS_FALLBACK -> Icons.Rounded.Warning
        BitPerfectBadgeState.MISMATCH_OR_INTERRUPTED -> Icons.Rounded.ErrorOutline
        BitPerfectBadgeState.OFF -> Icons.Rounded.Lock
    }
    val title = when (badgeState) {
        BitPerfectBadgeState.VERIFIED_BIT_PERFECT -> stringResource(R.string.bp_verdict_verified_title)
        BitPerfectBadgeState.APP_EXACT_OS_FALLBACK -> stringResource(R.string.bp_verdict_fallback_title)
        BitPerfectBadgeState.MISMATCH_OR_INTERRUPTED -> stringResource(R.string.bp_verdict_mismatch_title)
        BitPerfectBadgeState.OFF -> ""
    }
    val detail = when (badgeState) {
        BitPerfectBadgeState.VERIFIED_BIT_PERFECT -> when {
            outputStatus.isIsochronousUsbActive -> "Native USB isochronous stream active · 0 DSP · matching PCM hash"
            outputStatus.bitPerfectMixerActive -> "Android 14+ Bit-Perfect USB mixer active · 0 DSP · matching PCM hash"
            outputStatus.transportType == TransportType.AAUDIO_EXCLUSIVE -> "AAudio exclusive MMAP bypass active · 0 DSP · matching PCM hash"
            else -> "Direct hardware route active · 0 DSP · matching PCM hash"
        }
        BitPerfectBadgeState.APP_EXACT_OS_FALLBACK -> {
            outputStatus.fallbackDetail
                ?: outputStatus.fallbackReason.takeIf { it != FallbackReason.NONE }?.label
                ?: "App pipeline is bit-exact, but Android or this output route uses a shared mixer or conversion."
        }
        BitPerfectBadgeState.MISMATCH_OR_INTERRUPTED -> {
            if (outputStatus.pcmVerification.mismatchCount > 0L) {
                "Detected ${outputStatus.pcmVerification.mismatchCount} PCM hash mismatch(es) (${outputStatus.pcmVerification.wideningMode.label})."
            } else {
                outputStatus.outputExactDetail
                    ?: outputStatus.fallbackDetail
                    ?: "Bit-perfect lock interrupted or output format does not match source."
            }
        }
        BitPerfectBadgeState.OFF -> ""
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .border(1.dp, accent.copy(alpha = 0.32f), RoundedCornerShape(12.dp))
            .testTag("bp_verdict_banner")
            .semantics { contentDescription = "$title. $detail" }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = accent,
            modifier = Modifier
                .padding(top = 1.dp)
                .size(18.dp),
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = accent,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp,
                ),
                color = Color.White.copy(alpha = 0.84f),
            )
        }
    }
}

/**
 * Live PCM Hash Verifier & 8-item Lock Checklist panel with Copy Diagnostics & Reset actions.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BitPerfectVerifierSection(
    outputStatus: AudioOutputStatus.Snapshot,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val v = outputStatus.pcmVerification
    val locks = outputStatus.bitPerfectLocks
    val copiedToast = stringResource(R.string.bp_diagnostics_copied)
    val resetToast = stringResource(R.string.bp_counters_reset)

    val matchColor = when {
        !v.hasData -> Color.White.copy(alpha = 0.72f)
        v.hashesMatch -> VERIFIED_GREEN
        else -> MISMATCH_RED
    }
    val matchText = when {
        !v.hasData -> "Waiting for audio"
        v.hashesMatch -> "YES (bit-identical)"
        else -> "NO (${v.mismatchCount} mismatch)"
    }

    val routeLockLabel = when {
        outputStatus.isIsochronousUsbActive -> "USB Isoc" to true
        outputStatus.bitPerfectMixerActive -> "API 34+ USB" to true
        outputStatus.transportType == TransportType.AAUDIO_EXCLUSIVE -> "AAudio Excl" to true
        outputStatus.transportType == TransportType.DIRECT_USB -> "USB Direct" to true
        outputStatus.transportType == TransportType.AUDIO_TRACK_DIRECT && outputStatus.directPlaybackActual -> "Direct" to true
        else -> "Shared OS" to false
    }

    val lockChips = listOf(
        "Unity 1.0" to locks.unityVolumeLocked,
        "Speed 1.0x" to locks.speedLocked,
        "DSP Off" to locks.dspBypassed,
        "Crossfade Off" to locks.crossfadeDisabled,
        "Resampler Off" to locks.resamplerBypassed,
        "Skip-Silence Off" to locks.skipSilenceDisabled,
        "Aux Off" to locks.auxEffectsDetached,
        routeLockLabel,
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("bp_verifier_section"),
    ) {
        Text(
            text = stringResource(R.string.bp_verifier_section_title).uppercase(),
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 11.5.sp,
                fontWeight = FontWeight.W600,
                letterSpacing = 0.5.sp,
            ),
            color = Color.White.copy(alpha = 0.90f),
        )
        Spacer(Modifier.height(8.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Color.White.copy(alpha = 0.05f))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            MonoHashRow(stringResource(R.string.bp_verifier_input_hash), v.inputHashHex)
            MonoHashRow(stringResource(R.string.bp_verifier_output_hash), v.outputHashHex)
            MonoHashRow(stringResource(R.string.bp_verifier_sha256), v.windowSha256Short)
            MonoHashRow(stringResource(R.string.bp_verifier_widening), v.wideningMode.label)
            MonoHashRow(
                stringResource(R.string.bp_verifier_frames),
                String.format(Locale.ROOT, "%,d", v.verifiedFrames),
            )
            MonoHashRow(
                stringResource(R.string.bp_verifier_mismatches),
                String.format(Locale.ROOT, "%,d", v.mismatchCount),
                valueColor = if (v.mismatchCount > 0L) MISMATCH_RED else Color.White.copy(alpha = 0.88f),
            )
            MonoHashRow(
                stringResource(R.string.bp_verifier_match),
                matchText,
                valueColor = matchColor,
            )
        }

        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.bp_locks_title).uppercase(),
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.5.sp,
                fontWeight = FontWeight.W600,
                letterSpacing = 0.4.sp,
            ),
            color = Color.White.copy(alpha = 0.65f),
        )
        Spacer(Modifier.height(6.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            lockChips.forEach { (label, active) ->
                LockChip(label = label, active = active)
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            VerifierActionButton(
                label = stringResource(R.string.bp_copy_diagnostics),
                icon = Icons.Rounded.ContentCopy,
                tag = "bp_copy_diagnostics_button",
                modifier = Modifier.weight(1f),
                onClick = {
                    val report = buildDiagnosticsReport(outputStatus)
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    clipboard?.setPrimaryClip(ClipData.newPlainText("Vibe Music Audio Diagnostics", report))
                    Toast.makeText(context, copiedToast, Toast.LENGTH_SHORT).show()
                },
            )
            VerifierActionButton(
                label = stringResource(R.string.bp_reset_counters),
                icon = Icons.Rounded.Refresh,
                tag = "bp_reset_counters_button",
                modifier = Modifier.weight(1f),
                onClick = {
                    AudioOutputStatus.resetPcmVerification()
                    Toast.makeText(context, resetToast, Toast.LENGTH_SHORT).show()
                },
            )
        }
    }
}

@Composable
private fun MonoHashRow(
    label: String,
    value: String,
    valueColor: Color = Color.White.copy(alpha = 0.88f),
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall.copy(
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
            ),
            color = Color.White.copy(alpha = 0.62f),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(
                fontSize = 11.5.sp,
                fontFamily = FontFamily.Monospace,
                fontFeatureSettings = "tnum",
                fontWeight = FontWeight.SemiBold,
            ),
            color = valueColor,
            maxLines = 1,
        )
    }
}

@Composable
private fun LockChip(label: String, active: Boolean) {
    val dotColor = if (active) VERIFIED_GREEN else FALLBACK_AMBER.copy(alpha = 0.85f)
    val bgColor = if (active) VERIFIED_GREEN.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.06f)
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bgColor)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
            ),
            color = Color.White.copy(alpha = if (active) 0.92f else 0.68f),
            maxLines = 1,
        )
    }
}

@Composable
private fun VerifierActionButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .testTag(tag)
            .semantics { contentDescription = label }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(color = Color.White.copy(alpha = 0.2f)),
                onClick = onClick,
            )
            .padding(horizontal = 10.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.85f),
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
            ),
            color = Color.White.copy(alpha = 0.92f),
            maxLines = 1,
        )
    }
}

private fun buildDiagnosticsReport(s: AudioOutputStatus.Snapshot): String = buildString {
    val v = s.pcmVerification
    val l = s.bitPerfectLocks
    appendLine("Vibe Music Bit-Perfect Diagnostics")
    appendLine("Verdict: ${s.badgeState}")
    appendLine("Device: ${s.deviceName} (${s.routeKind})")
    appendLine("Transport: ${s.transportType} | USB Isoc: ${s.isIsochronousUsbActive} | API34+ Mixer: ${s.bitPerfectMixerActive}")
    appendLine("Source Rate: ${s.sourceSampleRateHz ?: "—"} Hz | Output Rate: ${s.actualSampleRateHz ?: "—"} Hz | Resampler: ${s.resamplerActive}")
    appendLine("Output Exact: ${s.outputExact} (${s.outputExactDetail ?: "—"})")
    if (s.fallbackReason != FallbackReason.NONE) {
        appendLine("Fallback: ${s.fallbackReason} — ${s.fallbackDetail ?: ""}")
    }
    appendLine("Input FNV-1a: ${v.inputHashHex}")
    appendLine("Output FNV-1a: ${v.outputHashHex}")
    appendLine("SHA-256 (256 KB): ${v.windowSha256Short}")
    appendLine("Widening Mode: ${v.wideningMode}")
    appendLine("Verified Frames: ${v.verifiedFrames} | Mismatches: ${v.mismatchCount} | Match: ${v.hashesMatch}")
    appendLine(
        "Locks: strict=${l.strictModeEnabled}, unity=${l.unityVolumeLocked}, speed=${l.speedLocked}, " +
            "dsp=${l.dspBypassed}, xfade=${l.crossfadeDisabled}, src=${l.resamplerBypassed}, " +
            "skipSilence=${l.skipSilenceDisabled}, aux=${l.auxEffectsDetached}",
    )
}
