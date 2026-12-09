package com.zivperry.surround.recording

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import com.zivperry.surround.core.RecordingFiles
import java.io.BufferedWriter
import java.io.File

/**
 * Writes the phone's motion sensors to `motion.csv` at the highest rate the phone gives:
 * accelerometer, gyroscope and game rotation vector, one row per event, with the sensor's own
 * timestamp. Those timestamps are on the boot-time clock, the same clock the audio timestamps use.
 */
class MotionCapture(context: Context) : SensorEventListener {
    private val manager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    private class Channel(val name: String, val sensor: Sensor) {
        var events = 0
        var first = 0L
        var last = 0L
        var largestGap = 0L
    }

    private val channels = HashMap<Int, Channel>()
    private var thread: HandlerThread? = null
    private var writer: BufferedWriter? = null
    private val line = StringBuilder(128)
    private var lagMin = Long.MAX_VALUE
    private var lagMax = Long.MIN_VALUE

    @Volatile var eventCount = 0
        private set

    /** Starts writing to [file]. Sensors the phone lacks are left out and reported by [stop]. */
    fun start(file: File) {
        check(thread == null) { "motion capture is already running" }
        channels.clear()
        eventCount = 0
        lagMin = Long.MAX_VALUE
        lagMax = Long.MIN_VALUE
        writer = file.bufferedWriter(Charsets.US_ASCII, 1 shl 16).also { it.write(RecordingFiles.MOTION_HEADER + "\n") }
        val t = HandlerThread("surround-motion").also { it.start() }
        thread = t
        val handler = Handler(t.looper)
        for ((type, name) in SENSORS) {
            val sensor = manager.getDefaultSensor(type) ?: continue
            channels[type] = Channel(name, sensor)
            // No batching: every event is delivered as it happens.
            manager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_FASTEST, 0, handler)
        }
    }

    /** Stops, closes the file and returns the motion group of `meta.json`. */
    fun stop(): Map<String, Any?> {
        manager.unregisterListener(this)
        thread?.let {
            it.quitSafely()
            it.join(2_000)
        }
        thread = null
        runCatching { writer?.close() }
        writer = null
        return linkedMapOf(
            "clock" to "boot time, nanoseconds, as stamped by each sensor",
            "arrival_lag_ms" to if (eventCount > 0) listOf(lagMin / 1e6, lagMax / 1e6) else null,
            "missing_sensors" to SENSORS.filter { it.first !in channels }.map { it.second },
            "sensors" to channels.values.sortedBy { it.name }.map { c ->
                val span = c.last - c.first
                linkedMapOf(
                    "name" to c.name,
                    "part" to c.sensor.name,
                    "vendor" to c.sensor.vendor,
                    "events" to c.events,
                    "rate_hz" to if (c.events > 1 && span > 0) (c.events - 1) * 1e9 / span else null,
                    "largest_gap_ms" to c.largestGap / 1e6,
                    "fastest_period_us" to c.sensor.minDelay,
                    "resolution" to c.sensor.resolution,
                    "maximum_range" to c.sensor.maximumRange,
                )
            },
        )
    }

    override fun onSensorChanged(event: SensorEvent) {
        val c = channels[event.sensor.type] ?: return
        val w = writer ?: return
        val t = event.timestamp
        if (c.events == 0) c.first = t else c.largestGap = maxOf(c.largestGap, t - c.last)
        c.last = t
        c.events++
        eventCount++
        // How long the event took to arrive. A small positive lag confirms the sensor's clock.
        val lag = SystemClock.elapsedRealtimeNanos() - t
        if (lag < lagMin) lagMin = lag
        if (lag > lagMax) lagMax = lag

        line.setLength(0)
        line.append(t).append(',').append(c.name)
        val v = event.values
        for (i in 0 until 4) {
            line.append(',')
            if (i < v.size) line.append(v[i])
        }
        line.append('\n')
        w.append(line)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private companion object {
        val SENSORS = listOf(
            Sensor.TYPE_ACCELEROMETER to "accelerometer",
            Sensor.TYPE_GYROSCOPE to "gyroscope",
            Sensor.TYPE_GAME_ROTATION_VECTOR to "game_rotation_vector",
        )
    }
}
