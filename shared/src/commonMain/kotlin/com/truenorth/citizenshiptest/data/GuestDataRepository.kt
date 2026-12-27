package com.truenorth.citizenshiptest.data

import dev.gitlive.firebase.Firebase
import dev.gitlive.firebase.firestore.FieldValue
import dev.gitlive.firebase.firestore.Source
import dev.gitlive.firebase.firestore.firestore
import kotlinx.coroutines.withTimeoutOrNull

// Long enough for a slow connection, short enough not to hold up sign-in.
private const val MERGE_WRITE_TIMEOUT_MILLIS = 10_000L

/**
 * Reads a guest's study data and folds it into an existing account.
 *
 * Deliberately knows nothing about the free-test counter, the pass or the
 * processed purchase tokens. The account's own values for those always win.
 */
class GuestDataRepository(uid: String) {
    private val docRef = Firebase.firestore.collection("users").document(uid)

    suspend fun read(): GuestData {
        val snapshot = docRef.get()
        fun ids(field: String): Set<Int> =
            (snapshot.get<List<Long>?>(field) ?: emptyList()).map { it.toInt() }.toSet()
        return GuestData(
            favoriteQuestionIds = ids("favoriteQuestionIds"),
            reviewedFlashcardIds = ids("reviewedFlashcardIds"),
            reportedQuestionIds = ids("reportedQuestionIds"),
            testDateMillis = snapshot.get<Long?>("testDateMillis"),
            onboardingCompleted = snapshot.get<Boolean?>("onboardingCompleted") ?: false,
            privacyConsentGiven = snapshot.get<Boolean?>("privacyConsentGiven") ?: false
        )
    }

    suspend fun merge(guest: GuestData) {
        // The account is read before anything is written. Writing first would
        // leave a half-empty local copy of the document, and the screens would
        // briefly show an account with no pass and no finished onboarding.
        // Source.SERVER because a cached "no test date" is not proof of one.
        val account = try {
            docRef.get(Source.SERVER)
        } catch (e: Exception) {
            null
        }

        val updates = mutableMapOf<String, Any?>()
        fun union(field: String, ids: Set<Int>) {
            if (ids.isNotEmpty()) {
                updates[field] = FieldValue.arrayUnion(*ids.map { it.toLong() }.toTypedArray())
            }
        }
        union("favoriteQuestionIds", guest.favoriteQuestionIds)
        union("reviewedFlashcardIds", guest.reviewedFlashcardIds)
        union("reportedQuestionIds", guest.reportedQuestionIds)
        if (guest.onboardingCompleted) updates["onboardingCompleted"] = true
        if (guest.privacyConsentGiven) updates["privacyConsentGiven"] = true
        if (account != null) {
            testDateToCarryOver(guest.testDateMillis, account.get<Long?>("testDateMillis"))
                ?.let { updates["testDateMillis"] = it }
        }
        if (updates.isEmpty()) return

        // Firestore queues the write on the device the moment set() is called,
        // so giving up the wait does not give up the write.
        withTimeoutOrNull(MERGE_WRITE_TIMEOUT_MILLIS) { docRef.set(updates, merge = true) }
    }
}
