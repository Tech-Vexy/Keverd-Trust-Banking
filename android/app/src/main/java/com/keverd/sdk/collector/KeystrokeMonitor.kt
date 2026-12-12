package com.keverd.sdk.collector

import android.text.Editable
import android.text.TextWatcher
import android.view.KeyEvent
import android.widget.EditText
import kotlin.math.sqrt

internal class KeystrokeMonitor {
    private val dwellTimes = mutableListOf<Long>()
    private val flightTimes = mutableListOf<Long>()
    private var keyDownTime: Long? = null
    private var lastKeyUpTime: Long? = null
    private var backspaceCount = 0

    fun attach(editText: EditText) {
        editText.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_DEL && event.action == KeyEvent.ACTION_DOWN) {
                backspaceCount++
            }
            if (event.action == KeyEvent.ACTION_DOWN) {
                keyDownTime = System.currentTimeMillis()
                lastKeyUpTime?.let { prev ->
                    flightTimes.add(System.currentTimeMillis() - prev)
                }
            } else if (event.action == KeyEvent.ACTION_UP && keyDownTime != null) {
                dwellTimes.add(System.currentTimeMillis() - keyDownTime!!)
                lastKeyUpTime = System.currentTimeMillis()
                keyDownTime = null
            }
            false
        }
        editText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    fun collect(): Map<String, Any?> {
        val result = mutableMapOf<String, Any?>()
        if (dwellTimes.isNotEmpty()) {
            result["typing_dwell_mean_ms"] = dwellTimes.average()
        }
        if (flightTimes.isNotEmpty()) {
            result["typing_flight_mean_ms"] = flightTimes.average()
            val mean = flightTimes.average()
            result["typing_flight_std_ms"] = sqrt(
                flightTimes.map { (it - mean) * (it - mean) }.average(),
            )
        }
        if (backspaceCount > 0) result["backspace_count"] = backspaceCount
        return result
    }
}
