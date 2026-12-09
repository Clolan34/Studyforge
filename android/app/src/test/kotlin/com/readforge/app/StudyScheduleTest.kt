package com.readforge.app

import org.junit.Assert.assertEquals
import org.junit.Test

class StudyScheduleTest {
    @Test fun conservativeIntervalsGrowAndAgainReturnsInTenMinutes() {
        val now = 2_000_000L
        assertEquals(0 to now + 600_000L, StudyStore.schedule(45, "again", now))
        assertEquals(1 to now + 86_400_000L, StudyStore.schedule(0, "good", now))
        assertEquals(3 to now + 3 * 86_400_000L, StudyStore.schedule(1, "good", now))
        assertEquals(4 to now + 4 * 86_400_000L, StudyStore.schedule(1, "easy", now))
        assertEquals(6 to now + 6 * 86_400_000L, StudyStore.schedule(5, "hard", now))
    }
    @Test fun longIntervalIsCappedToOneYear() {
        assertEquals(365 to 365 * 86_400_000L, StudyStore.schedule(1_000, "easy", 0))
    }
    @Test(expected = IllegalArgumentException::class)
    fun unknownRatingIsNeverSilentlyAccepted() {
        StudyStore.schedule(1, "stored", 0)
    }
}
