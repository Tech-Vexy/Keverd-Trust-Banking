package com.keverd.trustbanking

internal fun nextAmountDigits(current: String, key: String): String {
    if (key.length != 1 || !key[0].isDigit()) return current
    val proposed = (current.trimStart('0') + key).toIntOrNull() ?: return current
    return if (proposed <= 10_000) proposed.toString() else current
}

internal fun backspaceAmountDigits(current: String): String = current.dropLast(1)

internal fun demoAmountCents(digits: String): Int = digits.toIntOrNull() ?: 0

internal fun isDemoAmountValid(digits: String): Boolean = demoAmountCents(digits) in 100..10_000
