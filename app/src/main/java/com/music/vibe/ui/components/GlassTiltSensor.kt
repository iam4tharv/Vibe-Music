package com.music.vibe.ui.components

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Smoothed physical device-tilt lighting state shared by all Liquid Glass surfaces
 * in the composition tree. Emits zero invalidations when resting flat/still or
 * when the app leaves the foreground.
 */
@Stable
class GlassTiltState {
    /** Primary specular rim highlight angle in degrees (rests at 45° top-left/bottom-right). */
    var angleDegrees by mutableFloatStateOf(DEFAULT_ANGLE_DEGREES)
        internal set

    /** Additional grazing Fresnel sheen boost (0..0.35) when tilted at steeper angles. */
    var fresnelBoost by mutableFloatStateOf(0f)
        internal set

    internal fun reset() {
        angleDegrees = DEFAULT_ANGLE_DEGREES
        fresnelBoost = 0f
    }

    internal companion object {
        const val DEFAULT_ANGLE_DEGREES = 45f
    }
}

/** Provides the app-wide smoothed tilt lighting state for Liquid Glass rim highlights. */
val LocalGlassTiltState = staticCompositionLocalOf<GlassTiltState?> { null }

/**
 * Registers a lifecycle-bound low-pass filtered gravity/accelerometer listener
 * while [enabled] is true and the host is resumed.
 */
@Composable
fun rememberGlassTiltState(enabled: Boolean): GlassTiltState {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val tiltState = remember { GlassTiltState() }

    DisposableEffect(context, lifecycleOwner, enabled) {
        if (!enabled) {
            tiltState.reset()
            return@DisposableEffect onDispose {}
        }

        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (sensorManager == null || sensor == null) {
            tiltState.reset()
            return@DisposableEffect onDispose {}
        }

        var registered = false
        var filteredX = 0f
        var filteredY = 0f
        var initialized = false

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val gx = event.values.getOrNull(0) ?: return
                val gy = event.values.getOrNull(1) ?: return
                val gz = event.values.getOrNull(2) ?: SensorManager.GRAVITY_EARTH

                if (!initialized) {
                    filteredX = gx
                    filteredY = gy
                    initialized = true
                } else {
                    filteredX += (gx - filteredX) * LOW_PASS_ALPHA
                    filteredY += (gy - filteredY) * LOW_PASS_ALPHA
                }

                // Map normalized lateral/vertical tilt into a smooth highlight orbit around 45°.
                val normX = (filteredX / SensorManager.GRAVITY_EARTH).coerceIn(-1f, 1f)
                val normY = ((filteredY - 3.5f) / SensorManager.GRAVITY_EARTH).coerceIn(-1f, 1f)
                val tiltMagnitude = hypot(normX, normY).coerceIn(0f, 1f)

                val targetAngle = if (tiltMagnitude > 0.04f) {
                    val rawDeg = Math.toDegrees(atan2(-normY.toDouble(), normX.toDouble())).toFloat()
                    // Blend natural 45° ambient angle with physical tilt azimuth for grounded realism.
                    val delta = shortestAngleDelta(GlassTiltState.DEFAULT_ANGLE_DEGREES, rawDeg)
                    GlassTiltState.DEFAULT_ANGLE_DEGREES + delta * (0.65f * tiltMagnitude)
                } else {
                    GlassTiltState.DEFAULT_ANGLE_DEGREES
                }

                val grazingTarget = (abs(gz / SensorManager.GRAVITY_EARTH).let { 1f - it.coerceIn(0f, 1f) } * 0.35f)
                    .coerceIn(0f, 0.35f)

                if (abs(targetAngle - tiltState.angleDegrees) > 0.25f) {
                    tiltState.angleDegrees = (targetAngle * 10f).roundToInt() / 10f
                }
                if (abs(grazingTarget - tiltState.fresnelBoost) > 0.01f) {
                    tiltState.fresnelBoost = grazingTarget
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        fun registerIfNeeded() {
            if (!registered && lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                registered = sensorManager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
            }
        }

        fun unregisterIfNeeded() {
            if (registered) {
                sensorManager.unregisterListener(listener)
                registered = false
            }
        }

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> registerIfNeeded()
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> unregisterIfNeeded()
                else -> Unit
            }
        }

        lifecycleOwner.lifecycle.addObserver(observer)
        registerIfNeeded()

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            unregisterIfNeeded()
        }
    }

    return tiltState
}

private fun shortestAngleDelta(fromDeg: Float, toDeg: Float): Float {
    var diff = (toDeg - fromDeg) % 360f
    if (diff > 180f) diff -= 360f
    if (diff < -180f) diff += 360f
    return diff
}

private const val LOW_PASS_ALPHA = 0.14f
