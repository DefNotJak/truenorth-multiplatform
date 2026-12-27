package com.truenorth.citizenshiptest.data

/**
 * The rules for turning a guest into an account holder, kept free of Firebase
 * so they can be unit tested. This file is a literal copy in both TrueNorth
 * repositories. Change one side, change the other.
 *
 * A guest is a Firebase anonymous user. They have a real uid, which is why
 * every feature that stores something under `users/{uid}` works for them.
 */

/** Who is using the app right now, guest or not. */
data class AppUser(
    val uid: String,
    val email: String?,
    val isGuest: Boolean,
    val isEmailVerified: Boolean
)

enum class SignInOutcome {
    /** The guest became an account. Same uid, so nothing had to move. */
    LINKED,

    /** The credential already had an account, and that account is now signed in. */
    EXISTING_ACCOUNT
}

/**
 * Links the credential to the guest, or signs in to the account that already
 * owns it.
 *
 * Linking is tried first and always, because it keeps the uid and therefore
 * loses nothing. The fallback is for a returning user on a new or reset phone:
 * they are a guest here, but the account they are signing in to already exists.
 */
suspend fun linkOrSignIn(
    link: suspend () -> Unit,
    isAlreadyInUse: (Exception) -> Boolean,
    signInToExisting: suspend () -> Unit
): SignInOutcome {
    try {
        link()
        return SignInOutcome.LINKED
    } catch (e: Exception) {
        if (!isAlreadyInUse(e)) throw e
    }
    signInToExisting()
    return SignInOutcome.EXISTING_ACCOUNT
}

/** What a guest may have collected in `users/{uid}` that is worth carrying over. */
data class GuestData(
    val favoriteQuestionIds: Set<Int> = emptySet(),
    val reviewedFlashcardIds: Set<Int> = emptySet(),
    val reportedQuestionIds: Set<Int> = emptySet(),
    val testDateMillis: Long? = null,
    val onboardingCompleted: Boolean = false,
    val privacyConsentGiven: Boolean = false
)

/**
 * Leaves the guest for an account that already exists, taking the guest's
 * study data along.
 *
 * The order is the point. The guest's document can only be read while the
 * guest is still signed in, because the security rules authorise by uid, so it
 * is read first. If that read fails nothing has changed yet and the user can
 * simply try again.
 *
 * A failed merge does not undo or fail the sign-in. By then the user is in
 * their account, and telling them it went wrong would be false.
 */
suspend fun moveGuestIntoAccount(
    readGuestData: suspend () -> GuestData,
    signIn: suspend () -> Unit,
    mergeIntoAccount: suspend (GuestData) -> Unit
) {
    val guestData = readGuestData()
    signIn()
    try {
        mergeIntoAccount(guestData)
    } catch (e: Exception) {
        // The account's own data is untouched and still wins.
    }
}

/**
 * The guest's test date, only where the account has none of its own.
 *
 * Null means leave the account alone.
 */
fun testDateToCarryOver(guestTestDateMillis: Long?, accountTestDateMillis: Long?): Long? =
    if (accountTestDateMillis == null) guestTestDateMillis else null

/** What tapping a pass on the paywall should do. */
enum class PlanTapAction { SIGN_IN_FIRST, OPEN_STORE }

/**
 * A guest signs in before the store sheet opens, never after. A pass is
 * written to `users/{uid}` and consumed in the store, so a pass bought by a
 * guest would be gone for good the day they changed phone.
 */
fun actionForPlanTap(isGuest: Boolean): PlanTapAction =
    if (isGuest) PlanTapAction.SIGN_IN_FIRST else PlanTapAction.OPEN_STORE

/** What to do with a purchase that was waiting for the user to sign in. */
enum class PendingPurchaseAction { WAIT, OPEN_STORE, ALREADY_HAS_PASS, ASK_TO_TAP_AGAIN }

/**
 * @param accountHasPass asks the server, or returns null when it could not be
 *   asked. Null never opens the store: a returning user may already own a
 *   pass, and charging them again because the network blinked is worse than
 *   making them tap the button a second time.
 */
suspend fun actionForPendingPurchase(
    isGuest: Boolean,
    pricesLoaded: Boolean,
    accountHasPass: suspend () -> Boolean?
): PendingPurchaseAction {
    if (isGuest || !pricesLoaded) return PendingPurchaseAction.WAIT
    return when (accountHasPass()) {
        null -> PendingPurchaseAction.ASK_TO_TAP_AGAIN
        true -> PendingPurchaseAction.ALREADY_HAS_PASS
        false -> PendingPurchaseAction.OPEN_STORE
    }
}
