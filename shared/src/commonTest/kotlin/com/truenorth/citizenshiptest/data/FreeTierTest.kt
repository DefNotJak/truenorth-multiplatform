package com.truenorth.citizenshiptest.data

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock

class FreeTierTest {

    private val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date.toString()

    private fun state(used: Int, date: String? = today, passUntil: Long? = null) =
        UsageState(freeTestsUsedToday = used, freeTestDate = date, subscriptionExpiresAtMillis = passUntil)

    @Test
    fun theFreeLimit_isThreeTestsADay() {
        assertEquals(3, UsageState.DAILY_LIMIT)
    }

    @Test
    fun theCounter_allowsThreeTests_andBlocksTheFourth() {
        assertEquals(listOf(3, 2, 1, 0), (0..3).map { state(used = it).freeTestsRemainingToday })
        assertTrue(state(used = 2).hasFreeTestsRemaining)
        assertFalse(state(used = 3).hasFreeTestsRemaining)
    }

    @Test
    fun theCounter_startsOverTheNextDay() {
        val yesterday = state(used = 3, date = "2020-01-01")
        assertEquals(3, yesterday.freeTestsRemainingToday)
        assertTrue(yesterday.hasFreeTestsRemaining)
    }

    @Test
    fun aPass_ignoresTheCounter() {
        val inAnHour = Clock.System.now().toEpochMilliseconds() + 3_600_000L
        assertTrue(state(used = 50, passUntil = inAnHour).hasFreeTestsRemaining)
    }

    @Test
    fun remainingTests_readCorrectlyInSingularAndPlural() {
        assertEquals("3 free tests left today", freeTestsLeftLabel(3))
        assertEquals("1 free test left today", freeTestsLeftLabel(1))
        assertEquals("No free tests left today", freeTestsLeftLabel(0))
    }

    @Test
    fun paywallIntro_onlySaysTheTestsAreUsedUpWhenTheyAre() {
        assertTrue(paywallIntro(remaining = 2, dailyLimit = 3).startsWith("2 free tests left today."))
        assertTrue(paywallIntro(remaining = 0, dailyLimit = 3).startsWith("You've used all 3 free practice tests for today."))
        assertTrue(paywallIntro(remaining = 0, dailyLimit = 1).startsWith("You've used today's free practice test."))
    }
}
