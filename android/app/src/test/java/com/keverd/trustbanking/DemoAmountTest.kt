package com.keverd.trustbanking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoAmountTest {
    @Test
    fun `keypad appends cents and removes leading zeroes`() {
        assertEquals("1005", nextAmountDigits("100", "5"))
        assertEquals("1", nextAmountDigits("0", "1"))
        assertEquals("25", nextAmountDigits("", "2").let { nextAmountDigits(it, "5") })
    }

    @Test
    fun `keypad rejects non digits overflow and integer overflow without changing amount`() {
        assertEquals("100", nextAmountDigits("100", "x"))
        assertEquals("10000", nextAmountDigits("10000", "0"))
        assertEquals("9999", nextAmountDigits("9999", "9").let { nextAmountDigits(it, "9") })
    }

    @Test
    fun `backspace is safe when empty`() {
        assertEquals("10", backspaceAmountDigits("100"))
        assertEquals("", backspaceAmountDigits(""))
    }

    @Test
    fun `demo range is one through one hundred dollars`() {
        assertFalse(isDemoAmountValid(""))
        assertFalse(isDemoAmountValid("99"))
        assertTrue(isDemoAmountValid("100"))
        assertTrue(isDemoAmountValid("10000"))
        assertFalse(isDemoAmountValid("10001"))
        assertFalse(isDemoAmountValid("not-a-number"))
        assertEquals(0, demoAmountCents("not-a-number"))
    }
}
