package com.truenorth.citizenshiptest.ui.screens

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScoreLineChartTest {

    @Test
    fun aDateIsShownOnceForSeveralTestsOnTheSameDay() {
        assertEquals(
            listOf("Dec 26", "", "Dec 27", "", "", "Jan 2"),
            chartDateLabels(listOf("Dec 26", "Dec 26", "Dec 27", "Dec 27", "Dec 27", "Jan 2"))
        )
    }

    @Test
    fun aScoreInADipGoesUnderItsDot() {
        assertEquals(
            listOf(false, true, false),
            listOf(90, 60, 80).let { scores -> scores.indices.map { scoreGoesBelow(scores, it) } }
        )
    }

    @Test
    fun aVeryLowScoreStaysAboveSoItDoesNotCoverTheDates() {
        assertFalse(scoreGoesBelow(listOf(80, 10, 80), 1))
    }

    @Test
    fun aFlatLineKeepsScoresAbove() {
        assertFalse(scoreGoesBelow(listOf(80, 80, 80), 1))
    }

    @Test
    fun theCaptionSaysWhenOlderTestsAreLeftOut() {
        assertFalse(scoreChartCaption(MAX_CHART_POINTS).contains("last"))
        assertTrue(scoreChartCaption(MAX_CHART_POINTS + 1).contains("Your last 30 tests"))
    }
}
