package com.example.sensors

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.provider.Settings
import android.view.Display
import android.view.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.abs

@Stable
data class TiltState(
  val pitchDeg: Float = 0f,
  val rollDeg: Float = 0f,
  val isSensorActive: Boolean = false,
)

object MotionEnvironment {
  fun hasOrientationSensor(context: Context): Boolean {
    val manager = context.getSystemService(SensorManager::class.java) ?: return false
    return manager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR) != null ||
      manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) != null ||
      (manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null &&
        manager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD) != null)
  }

  fun isSystemReducedMotionEnabled(context: Context): Boolean =
    runCatching {
        val scale =
          Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
          )
        scale == 0f
      }
      .getOrDefault(false)
}

/**
 * Lifecycle-aware orientation sensor controller.
 *
 * - Prefers TYPE_GAME_ROTATION_VECTOR -> TYPE_ROTATION_VECTOR -> ACCEL+MAG fallback.
 * - Remaps axes via DisplayManager rotation so portrait/landscape tilt stays physically aligned.
 * - Smooths jitter with exponential low-pass filtering and a dead-zone threshold.
 * - Unregisters immediately when paused/stopped, disabled in settings, or system reduced-motion is on.
 */
@Composable
fun rememberDeviceTiltState(
  enabled: Boolean,
  sensitivity: Float,
): State<TiltState> {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val tiltState = remember { mutableStateOf(TiltState()) }

  val clampedSensitivity = sensitivity.coerceIn(0.25f, 1.0f)

  DisposableEffect(context, lifecycleOwner, enabled, clampedSensitivity) {
    val reducedMotion = MotionEnvironment.isSystemReducedMotionEnabled(context)
    val sensorManager = context.getSystemService(SensorManager::class.java)
    if (!enabled || reducedMotion || sensorManager == null) {
      tiltState.value = TiltState(0f, 0f, isSensorActive = false)
      return@DisposableEffect onDispose {}
    }

    val displayManager = context.getSystemService(DisplayManager::class.java)
    val gameRot = sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
    val rotVec = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    val accel = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    val magnet = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

    val useRotVec = gameRot != null || rotVec != null
    val hasAccelMag = accel != null && magnet != null
    if (!useRotVec && !hasAccelMag) {
      tiltState.value = TiltState(0f, 0f, isSensorActive = false)
      return@DisposableEffect onDispose {}
    }

    val rotationMatrix = FloatArray(9)
    val remappedMatrix = FloatArray(9)
    val orientation = FloatArray(3)
    val accelValues = FloatArray(3)
    val magnetValues = FloatArray(3)
    var hasAccelSample = false
    var hasMagnetSample = false
    var baselinePitch = Float.NaN
    var baselineRoll = Float.NaN
    var smoothPitch = 0f
    var smoothRoll = 0f
    val maxAngleDeg = 13f * clampedSensitivity
    val alpha = 0.14f
    val deadZone = 0.25f
    var isRegistered = false

    fun remapAndPublish(matrix: FloatArray) {
      val displayRotation =
        displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
      val (axisX, axisY) =
        when (displayRotation) {
          Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
          Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
          Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
          else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
        }
      SensorManager.remapCoordinateSystem(matrix, axisX, axisY, remappedMatrix)
      SensorManager.getOrientation(remappedMatrix, orientation)
      val rawPitchDeg = Math.toDegrees(orientation[1].toDouble()).toFloat()
      val rawRollDeg = Math.toDegrees(orientation[2].toDouble()).toFloat()

      if (baselinePitch.isNaN() || baselineRoll.isNaN()) {
        baselinePitch = rawPitchDeg
        baselineRoll = rawRollDeg
      }
      val relPitch = ((rawPitchDeg - baselinePitch) * 0.5f).coerceIn(-maxAngleDeg, maxAngleDeg)
      val relRoll = ((rawRollDeg - baselineRoll) * 0.55f).coerceIn(-maxAngleDeg, maxAngleDeg)

      val nextPitch = smoothPitch + alpha * (relPitch - smoothPitch)
      val nextRoll = smoothRoll + alpha * (relRoll - smoothRoll)
      if (abs(nextPitch - smoothPitch) >= deadZone || abs(nextRoll - smoothRoll) >= deadZone) {
        smoothPitch = nextPitch
        smoothRoll = nextRoll
        tiltState.value =
          TiltState(
            pitchDeg = smoothPitch,
            rollDeg = smoothRoll,
            isSensorActive = true,
          )
      }
    }

    val listener =
      object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent?) {
          if (event == null) return
          when (event.sensor.type) {
            Sensor.TYPE_GAME_ROTATION_VECTOR,
            Sensor.TYPE_ROTATION_VECTOR -> {
              SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
              remapAndPublish(rotationMatrix)
            }
            Sensor.TYPE_ACCELEROMETER -> {
              System.arraycopy(event.values, 0, accelValues, 0, 3)
              hasAccelSample = true
              if (hasMagnetSample &&
                SensorManager.getRotationMatrix(rotationMatrix, null, accelValues, magnetValues)
              ) {
                remapAndPublish(rotationMatrix)
              }
            }
            Sensor.TYPE_MAGNETIC_FIELD -> {
              System.arraycopy(event.values, 0, magnetValues, 0, 3)
              hasMagnetSample = true
              if (hasAccelSample &&
                SensorManager.getRotationMatrix(rotationMatrix, null, accelValues, magnetValues)
              ) {
                remapAndPublish(rotationMatrix)
              }
            }
          }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
      }

    fun registerSensors() {
      if (isRegistered) return
      baselinePitch = Float.NaN
      baselineRoll = Float.NaN
      if (useRotVec) {
        val sensor = gameRot ?: rotVec
        if (sensor != null) {
          sensorManager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
          isRegistered = true
        }
      } else {
        sensorManager.registerListener(listener, accel, SensorManager.SENSOR_DELAY_GAME)
        sensorManager.registerListener(listener, magnet, SensorManager.SENSOR_DELAY_GAME)
        isRegistered = true
      }
      if (isRegistered) {
        tiltState.value = tiltState.value.copy(isSensorActive = true)
      }
    }

    fun unregisterSensors() {
      if (!isRegistered) return
      sensorManager.unregisterListener(listener)
      isRegistered = false
      tiltState.value = TiltState(0f, 0f, isSensorActive = false)
    }

    val observer = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_RESUME -> registerSensors()
        Lifecycle.Event.ON_PAUSE,
        Lifecycle.Event.ON_STOP -> unregisterSensors()
        else -> Unit
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
      registerSensors()
    }

    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
      unregisterSensors()
    }
  }

  return tiltState
}
