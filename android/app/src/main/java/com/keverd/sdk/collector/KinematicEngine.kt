package com.keverd.sdk.collector

import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

internal class KinematicEngine {
    private data class PointerPoint(
        val x: Float,
        val y: Float,
        val timestamp: Long,
        val pressure: Float,
        val size: Float,
        val type: PointType,
    )

    private enum class PointType { Down, Move, Up }

    private val points = ArrayDeque<PointerPoint>()
    private var lastTapTime: Long? = null
    private val tapIntervals = mutableListOf<Long>()
    private val pressures = mutableListOf<Float>()
    private val sizes = mutableListOf<Float>()
    private var tapCount = 0
    private var multiTouchCount = 0
    private var maxSwipeVelocity = 0f
    private val curvatures = mutableListOf<Double>()
    private val eventTimestamps = mutableListOf<Long>()

    fun onTouchEvent(event: MotionEvent): Boolean {
        val now = System.currentTimeMillis()
        eventTimestamps.add(now)

        when (event.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.pointerCount > 1) multiTouchCount++
            }
            MotionEvent.ACTION_DOWN -> {
                tapCount++
                lastTapTime?.let { prev ->
                    tapIntervals.add(now - prev)
                }
                lastTapTime = now
                addPoint(event, PointType.Down, now)
            }
            MotionEvent.ACTION_MOVE -> {
                addPoint(event, PointType.Move, now)
                updateKinematics()
            }
            MotionEvent.ACTION_UP -> {
                addPoint(event, PointType.Up, now)
            }
        }
        return false
    }

    fun createTouchListener(): View.OnTouchListener = View.OnTouchListener { _, event ->
        onTouchEvent(event)
        false
    }

    fun collect(): Map<String, Any?> {
        val result = mutableMapOf<String, Any?>()
        if (tapCount > 0) result["tap_count"] = tapCount
        if (tapIntervals.isNotEmpty()) {
            val mean = tapIntervals.average()
            result["tap_inter_arrival_mean_ms"] = mean
            val variance = tapIntervals.map { (it - mean) * (it - mean) }.average()
            result["tap_inter_arrival_std_ms"] = sqrt(variance)
        }
        if (pressures.isNotEmpty()) {
            result["touch_pressure_mean"] = pressures.average()
            result["touch_pressure_variance"] = variance(pressures)
        }
        if (sizes.isNotEmpty()) {
            result["touch_size_mean"] = sizes.average()
            result["touch_size_variance"] = variance(sizes)
        }
        if (maxSwipeVelocity > 0f) {
            result["swipe_max_velocity"] = maxSwipeVelocity.toDouble()
            result["suspicious_swipe_velocity"] = maxSwipeVelocity > VELOCITY_SPIKE_THRESHOLD
        }
        if (curvatures.isNotEmpty()) {
            result["swipe_mean_curvature"] = curvatures.average()
        }
        if (multiTouchCount > 0) result["multi_touch_count"] = multiTouchCount
        val entropy = sessionEntropy()
        if (entropy != null) result["session_entropy"] = entropy
        return result
    }

    fun mergeTypingSignals(typing: Map<String, Any?>): Map<String, Any?> {
        val base = collect().toMutableMap()
        base.putAll(typing)
        return base
    }

    private fun addPoint(event: MotionEvent, type: PointType, timestamp: Long) {
        val pressure = event.pressure
        val size = event.size
        if (pressure > 0f) pressures.add(pressure)
        if (size > 0f) sizes.add(size)
        points.addLast(
            PointerPoint(
                x = event.x,
                y = event.y,
                timestamp = timestamp,
                pressure = pressure,
                size = size,
                type = type,
            ),
        )
        while (points.size > MAX_POINTS) points.removeFirst()
    }

    private fun updateKinematics() {
        if (points.size < 2) return
        val a = points.elementAt(points.size - 2)
        val b = points.last()
        val dt = (b.timestamp - a.timestamp).coerceAtLeast(1L)
        val dx = b.x - a.x
        val dy = b.y - a.y
        val dist = sqrt(dx * dx + dy * dy)
        val velocity = dist / dt
        if (velocity > maxSwipeVelocity) maxSwipeVelocity = velocity

        if (points.size >= 3) {
            val c = points.elementAt(points.size - 3)
            val angle1 = atan2((a.y - c.y).toDouble(), (a.x - c.x).toDouble())
            val angle2 = atan2((b.y - a.y).toDouble(), (b.x - a.x).toDouble())
            var delta = abs(angle2 - angle1)
            if (delta > Math.PI) delta = 2 * Math.PI - delta
            curvatures.add(delta)
        }
    }

    private fun sessionEntropy(): Double? {
        if (eventTimestamps.size < 2) return null
        val intervals = eventTimestamps.zipWithNext { a, b -> (b - a).toDouble() }
        val buckets = intervals.groupBy { (it / 50).toLong() }
        val total = intervals.size.toDouble()
        return buckets.values.sumOf { group ->
            val p = group.size / total
            if (p <= 0) 0.0 else -p * kotlin.math.ln(p)
        }
    }

    private fun variance(values: List<Float>): Double {
        if (values.isEmpty()) return 0.0
        val mean = values.average()
        return values.map { (it - mean) * (it - mean) }.average()
    }

    companion object {
        private const val MAX_POINTS = 200
        private const val VELOCITY_SPIKE_THRESHOLD = 2.5f
    }
}
