package com.mrfeng.kivotoschat
import org.junit.Assert.*
import org.junit.Test

class BackgroundSchedulingTest {
    private fun due(s: OutreachSettings = OutreachSettings(enabled = true, background = true),
        bg: Boolean = true, hour: Int = 12, now: Long = 10000000, next: Long = 1,
        count: Int = 0, last: Long? = null, awaiting: Boolean = false, proactive: Boolean = false, draft: Boolean = false) =
        outreachIsDue(s, bg, hour, now, next, count, last, awaiting, proactive, draft)
    @Test fun backgroundNeedsExplicitOptIn() {
        assertFalse(due(OutreachSettings(enabled = true)))
        assertTrue(due(OutreachSettings(enabled = true), bg = false))
    }
    @Test fun lateSystemWakeupDoesNotDeferForever() { assertTrue(due(now = 100000000, next = 100)) }
    @Test fun scheduleAndQuietHoursAreRespected() {
        assertFalse(due(next = 10000001)); assertFalse(due(hour = 23)); assertTrue(due())
    }
    @Test fun dailyCapAndUnansweredMessagesBlockAnotherAttempt() {
        assertFalse(due(count = OutreachSettings().dailyLimit)); assertFalse(due(awaiting = true)); assertFalse(due(proactive = true))
    }
    @Test fun cooldownAndDraftPreventInterruptingConversation() {
        assertFalse(due(last = 9999999)); assertFalse(due(draft = true)); assertTrue(due(last = 1))
    }
    @Test fun disabledScheduleNeverRuns() { assertFalse(due(OutreachSettings(enabled = false, background = true))) }
}
