package com.music.vibe.ui.performance

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

/**
 * Helper for checking and requesting exemption from Android Doze / App Standby
 * battery optimizations so background audio playback is not throttled or killed
 * by OEM battery savers.
 */
object BatteryOptimizationHelper {

    private const val PREFS_NAME = "vibe_battery_opt_prefs"
    private const val KEY_PROMPTED_ONCE = "prompted_ignore_battery_optimizations"

    /**
     * Returns `true` if the app is already on the system's battery optimization
     * allowlist (or on API < 23 where Doze mode does not exist).
     */
    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        val pm = context.getSystemService(PowerManager::class.java) ?: return true
        return runCatching {
            pm.isIgnoringBatteryOptimizations(context.packageName)
        }.getOrDefault(false)
    }

    /**
     * Builds a permission-free intent opening the app's system details page (where the user
     * can set Battery usage to Unrestricted), falling back to the system battery optimization
     * settings list or general Settings if needed.
     */
    fun buildRequestIgnoreBatteryOptimizationsIntent(context: Context): Intent {
        val packageUri = Uri.fromParts("package", context.packageName, null)
        val appDetailsIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)
        if (appDetailsIntent.resolveActivity(context.packageManager) != null) {
            return appDetailsIntent
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val listIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            if (listIntent.resolveActivity(context.packageManager) != null) {
                return listIntent
            }
        }
        return Intent(Settings.ACTION_SETTINGS)
    }

    /**
     * Launches the [Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS] dialog if the
     * app is not currently ignoring battery optimizations.
     *
     * @param force If `false`, prompts at most once automatically per install so the user
     *   is not repeatedly interrupted on every cold start if they previously declined.
     *   If `true` (e.g. triggered from a user action in Settings), always launches when
     *   not yet exempted.
     */
    @SuppressLint("BatteryLife")
    fun requestIgnoreBatteryOptimizationsIfNeeded(
        context: Context,
        force: Boolean = false,
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return false
        if (isIgnoringBatteryOptimizations(context)) return false

        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!force && prefs.getBoolean(KEY_PROMPTED_ONCE, false)) {
            return false
        }
        prefs.edit().putBoolean(KEY_PROMPTED_ONCE, true).apply()

        val intent = buildRequestIgnoreBatteryOptimizationsIntent(context).apply {
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
