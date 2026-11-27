package com.mrfeng.kivotoschat
import org.junit.Assert.*
import org.junit.Test

class OutreachTest {
    @Test fun daytimeWindowExcludesEndHour() {
        assertTrue(inContactWindow(9, 9, 22))
        assertTrue(inContactWindow(21, 9, 22))
        assertFalse(inContactWindow(22, 9, 22))
        assertFalse(inContactWindow(8, 9, 22))
    }
    @Test fun overnightWindowCrossesMidnight() {
        assertTrue(inContactWindow(23, 22, 8))
        assertTrue(inContactWindow(0, 22, 8))
        assertTrue(inContactWindow(7, 22, 8))
        assertFalse(inContactWindow(8, 22, 8))
        assertFalse(inContactWindow(12, 22, 8))
    }
    @Test fun invalidIntervalsAndLimitsAreRejected() {
        listOf(OutreachSettings(minMinutes = 0), OutreachSettings(minMinutes = 10, maxMinutes = 1),
            OutreachSettings(startHour = 24), OutreachSettings(startHour = 9, endHour = 9),
            OutreachSettings(dailyLimit = 0), OutreachSettings(dailyLimit = 101)).forEach {
            try { validateOutreach(it); fail("Expected rejection") } catch (_: IllegalArgumentException) { }
        }
    }
    @Test fun equalIntervalSupportsDeterministicTesting() {
        validateOutreach(OutreachSettings(minMinutes = 1, maxMinutes = 1, startHour = 22, endHour = 8))
    }
}

