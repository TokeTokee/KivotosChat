package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test

class NotificationLineTest {
    @Test fun completeLinesAndBoundedPartialLine() {
        val reader="first\r\nsecond".reader().buffered()
        assertEquals("first",readNotificationLine(reader))
        assertEquals("second",readNotificationLine(reader))
        assertNull(readNotificationLine(reader))
        assertThrows(IllegalArgumentException::class.java){
            readNotificationLine("a".repeat(65537).reader().buffered())
        }
    }
}
