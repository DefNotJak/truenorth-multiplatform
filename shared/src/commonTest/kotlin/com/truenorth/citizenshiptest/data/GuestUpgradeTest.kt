package com.truenorth.citizenshiptest.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** Kept identical in both TrueNorth repositories, apart from the test imports. */
class GuestUpgradeTest {

    private class AlreadyInUse : Exception()
    private class NoNetwork : Exception()

    // --- Linking versus signing in to an existing account ---

    @Test
    fun newCredential_isLinkedToTheGuest_andNothingElseHappens() = runSuspend {
        val calls = mutableListOf<String>()

        val outcome = linkOrSignIn(
            link = { calls += "link" },
            isAlreadyInUse = { it is AlreadyInUse },
            signInToExisting = { calls += "signIn" }
        )

        assertEquals(SignInOutcome.LINKED, outcome)
        assertEquals(listOf("link"), calls)
    }

    @Test
    fun credentialOfAnExistingAccount_signsInToThatAccount() = runSuspend {
        val calls = mutableListOf<String>()

        val outcome = linkOrSignIn(
            link = { calls += "link"; throw AlreadyInUse() },
            isAlreadyInUse = { it is AlreadyInUse },
            signInToExisting = { calls += "signIn" }
        )

        assertEquals(SignInOutcome.EXISTING_ACCOUNT, outcome)
        assertEquals(listOf("link", "signIn"), calls)
    }

    @Test
    fun anyOtherLinkFailure_isReported_andNeverSwitchesAccount() {
        var signedIn = false

        assertFailsWith<NoNetwork> {
            runSuspend {
                linkOrSignIn(
                    link = { throw NoNetwork() },
                    isAlreadyInUse = { it is AlreadyInUse },
                    signInToExisting = { signedIn = true }
                )
            }
        }

        assertFalse(signedIn)
    }

    // --- Taking the guest's data along ---

    @Test
    fun guestDataIsReadBeforeLeaving_andMergedAfterArriving() = runSuspend {
        val calls = mutableListOf<String>()
        val guest = GuestData(favoriteQuestionIds = setOf(1, 2), reviewedFlashcardIds = setOf(3))
        var merged: GuestData? = null

        moveGuestIntoAccount(
            readGuestData = { calls += "read"; guest },
            signIn = { calls += "signIn" },
            mergeIntoAccount = { calls += "merge"; merged = it }
        )

        assertEquals(listOf("read", "signIn", "merge"), calls)
        assertEquals(guest, merged)
    }

    @Test
    fun ifGuestDataCannotBeRead_theGuestStaysAGuest() {
        var signedIn = false

        assertFailsWith<NoNetwork> {
            runSuspend {
                moveGuestIntoAccount(
                    readGuestData = { throw NoNetwork() },
                    signIn = { signedIn = true },
                    mergeIntoAccount = {}
                )
            }
        }

        assertFalse(signedIn)
    }

    @Test
    fun ifSigningInFails_nothingIsMerged() {
        var merged = false

        assertFailsWith<NoNetwork> {
            runSuspend {
                moveGuestIntoAccount(
                    readGuestData = { GuestData() },
                    signIn = { throw NoNetwork() },
                    mergeIntoAccount = { merged = true }
                )
            }
        }

        assertFalse(merged)
    }

    @Test
    fun aFailedMerge_doesNotFailTheSignIn() = runSuspend {
        moveGuestIntoAccount(
            readGuestData = { GuestData() },
            signIn = {},
            mergeIntoAccount = { throw NoNetwork() }
        )
    }

    @Test
    fun testDate_isOnlyCarriedOverWhenTheAccountHasNone() {
        assertEquals(100L, testDateToCarryOver(guestTestDateMillis = 100L, accountTestDateMillis = null))
        assertNull(testDateToCarryOver(guestTestDateMillis = 100L, accountTestDateMillis = 200L))
        assertNull(testDateToCarryOver(guestTestDateMillis = null, accountTestDateMillis = 200L))
        assertNull(testDateToCarryOver(guestTestDateMillis = null, accountTestDateMillis = null))
    }

    // --- Signing in before a purchase ---

    @Test
    fun guestTappingAPass_mustSignInFirst() {
        assertEquals(PlanTapAction.SIGN_IN_FIRST, actionForPlanTap(isGuest = true))
    }

    @Test
    fun accountTappingAPass_goesStraightToTheStore() {
        assertEquals(PlanTapAction.OPEN_STORE, actionForPlanTap(isGuest = false))
    }

    @Test
    fun pendingPurchase_waitsWhileStillAGuest_orWithoutPrices() = runSuspend {
        val mustNotAsk: suspend () -> Boolean? = { error("must not ask the server yet") }
        assertEquals(PendingPurchaseAction.WAIT, actionForPendingPurchase(isGuest = true, pricesLoaded = true, mustNotAsk))
        assertEquals(PendingPurchaseAction.WAIT, actionForPendingPurchase(isGuest = false, pricesLoaded = false, mustNotAsk))
    }

    @Test
    fun pendingPurchase_continuesIntoTheStoreOnceSignedIn() = runSuspend {
        assertEquals(
            PendingPurchaseAction.OPEN_STORE,
            actionForPendingPurchase(isGuest = false, pricesLoaded = true) { false }
        )
    }

    @Test
    fun pendingPurchase_neverChargesSomeoneWhoHasAPass_orMight() = runSuspend {
        assertEquals(
            PendingPurchaseAction.ALREADY_HAS_PASS,
            actionForPendingPurchase(isGuest = false, pricesLoaded = true) { true }
        )
        assertEquals(
            PendingPurchaseAction.ASK_TO_TAP_AGAIN,
            actionForPendingPurchase(isGuest = false, pricesLoaded = true) { null }
        )
    }
}
