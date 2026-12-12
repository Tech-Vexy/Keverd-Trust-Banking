package com.keverd.sdk.collector

import android.app.Activity
import android.view.View
import android.widget.EditText

internal class BehavioralCollector {
    private val kinematicEngine = KinematicEngine()
    private val keystrokeMonitor = KeystrokeMonitor()

    suspend fun collect(): Map<String, Any?> =
        kinematicEngine.mergeTypingSignals(keystrokeMonitor.collect())

    fun createTouchListener(): View.OnTouchListener = kinematicEngine.createTouchListener()

    fun attachToActivity(activity: Activity) {
        activity.window.decorView.setOnTouchListener(kinematicEngine.createTouchListener())
    }

    fun attachToEditText(editText: EditText) {
        keystrokeMonitor.attach(editText)
    }
}
