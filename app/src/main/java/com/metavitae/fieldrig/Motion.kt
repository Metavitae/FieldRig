package com.metavitae.fieldrig

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import java.util.ArrayDeque
import kotlin.math.sqrt

/** One motion report: what this phone thinks its holder is doing right now (last 2 seconds). */
data class MotionReport(val state: String, val steps: Int, val shake: Float, val turn: Float, val gpsSpeed: Float, val stillMs: Long) {
    fun encode() = "$state|$steps|${"%.3f".format(java.util.Locale.US, shake)}|${"%.3f".format(java.util.Locale.US, turn)}|${"%.2f".format(java.util.Locale.US, gpsSpeed)}|$stillMs"
    companion object {
        fun decode(f: List<String>): MotionReport? = try {
            MotionReport(f[0], f[1].toInt(), f[2].toFloat(), f[3].toFloat(), f[4].toFloat(), f[5].toLong())
        } catch (_: Exception) { null }
    }
}

/** Pure rules, unit-tested: how shake, steps and GPS become still / walking / running. A raw accelerometer gives no speed. */
object MotionRules {
    const val STILL_SHAKE = 0.18f   // m/s² spread of acceleration size
    const val RUN_SHAKE = 3.2f
    fun classify(steps2s: Int, shake: Float, gpsSpeed: Float): String = when {
        steps2s == 0 && shake < STILL_SHAKE && (gpsSpeed < 0 || gpsSpeed < 0.4f) -> "still"
        steps2s >= 5 || shake > RUN_SHAKE || gpsSpeed > 2.4f -> "running"
        else -> "walking"
    }
    /** Standard deviation of acceleration magnitude: about 0 when the phone is still. */
    fun spread(mags: List<Float>): Float {
        if (mags.size < 2) return 0f
        val m = mags.average().toFloat()
        return sqrt(mags.map { (it - m) * (it - m) }.average().toFloat())
    }
}

class Motion(private val ctx: Context) : SensorEventListener, LocationListener {
    private val sm = ctx.getSystemService(SensorManager::class.java)
    private val acc = ArrayDeque<Pair<Long, Float>>()
    private val gyr = ArrayDeque<Pair<Long, Float>>()
    private val steps = ArrayDeque<Long>()
    @Volatile private var gps = -1f
    @Volatile private var gpsAt = 0L
    @Volatile private var stillSince = -1L
    @Volatile var hasStepSensor = false; private set

    @SuppressLint("MissingPermission")
    fun start() {
        sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        val stepOk = android.os.Build.VERSION.SDK_INT < 29 || ctx.checkSelfPermission(android.Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED
        sm.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)?.takeIf { stepOk }?.let { hasStepSensor = true; sm.registerListener(this, it, SensorManager.SENSOR_DELAY_FASTEST) }
        try {
            if (ctx.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED)
                ctx.getSystemService(LocationManager::class.java).requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, Looper.getMainLooper())
        } catch (_: Exception) {}
    }

    fun stop() {
        sm.unregisterListener(this)
        try { ctx.getSystemService(LocationManager::class.java).removeUpdates(this) } catch (_: Exception) {}
    }

    override fun onSensorChanged(e: SensorEvent) {
        val now = SystemClock.elapsedRealtime()
        when (e.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> synchronized(acc) { acc.addLast(now to sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2])); trim(acc, now) }
            Sensor.TYPE_GYROSCOPE -> synchronized(gyr) { gyr.addLast(now to sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2])); trim(gyr, now) }
            Sensor.TYPE_STEP_DETECTOR -> synchronized(steps) { steps.addLast(now); while (steps.isNotEmpty() && now - steps.first > 2000) steps.removeFirst() }
        }
    }
    private fun <T> trim(q: ArrayDeque<Pair<Long, T>>, now: Long) { while (q.isNotEmpty() && now - q.first.first > 2000) q.removeFirst() }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    override fun onLocationChanged(l: Location) { gps = if (l.hasSpeed()) l.speed else -1f; gpsAt = SystemClock.elapsedRealtime() }
    @Deprecated("Deprecated in Java") override fun onStatusChanged(p: String?, s: Int, b: android.os.Bundle?) {}
    override fun onProviderEnabled(p: String) {}
    override fun onProviderDisabled(p: String) {}

    /** Gyroscope turning rate right now (rad/s, averaged over the last 0.3 s): the shooter's own swing. */
    fun turnNow(): Float = synchronized(gyr) { val now = SystemClock.elapsedRealtime(); gyr.filter { now - it.first < 300 }.map { it.second }.average().toFloat().takeIf { !it.isNaN() } ?: 0f }

    fun report(): MotionReport {
        val now = SystemClock.elapsedRealtime()
        val shake = synchronized(acc) { MotionRules.spread(acc.map { it.second }) }
        val turn = synchronized(gyr) { gyr.map { it.second }.average().toFloat().takeIf { !it.isNaN() } ?: 0f }
        val st = synchronized(steps) { while (steps.isNotEmpty() && now - steps.first > 2000) steps.removeFirst(); steps.size }
        val g = if (now - gpsAt < 4000) gps else -1f
        val state = MotionRules.classify(st, shake, g)
        if (state == "still") { if (stillSince < 0) stillSince = now } else stillSince = -1
        return MotionReport(state, st, shake, turn, g, if (stillSince < 0) 0 else now - stillSince)
    }
}
