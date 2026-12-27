package com.truenorth.citizenshiptest.data

/**
 * Every sentence that mentions the free limit, built from the limit itself.
 * The owner changes that number, so no screen may spell it out. This file is a
 * literal copy in both TrueNorth repositories.
 */

fun freeTestsLeftLabel(remaining: Int): String = when {
    remaining <= 0 -> "No free tests left today"
    remaining == 1 -> "1 free test left today"
    else -> "$remaining free tests left today"
}

fun paywallIntro(remaining: Int, dailyLimit: Int): String = when {
    remaining > 0 -> "${freeTestsLeftLabel(remaining)}. Get unlimited practice tests with a prepaid pass."
    dailyLimit == 1 -> "You've used today's free practice test. Come back tomorrow for another, " +
        "or get unlimited access with a prepaid pass."
    else -> "You've used all $dailyLimit free practice tests for today. Come back tomorrow for more, " +
        "or get unlimited access with a prepaid pass."
}
