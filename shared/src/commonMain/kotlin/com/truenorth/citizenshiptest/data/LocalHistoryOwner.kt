package com.truenorth.citizenshiptest.data

import com.truenorth.citizenshiptest.data.db.SyncStateEntity
import com.truenorth.citizenshiptest.data.db.TestAttemptDao

/**
 * Marks an owner in `sync_state.ownerUid` as a guest.
 *
 * Stored inside the existing column rather than in a new one, so recording it
 * needs no Room schema change and therefore no migration that could go wrong.
 * It also lives and dies with the rows it describes, which a flag in platform
 * preferences would not: a restored backup could bring back one without the
 * other. Firebase uids are alphanumeric, so the colon cannot clash.
 */
private const val GUEST_OWNER_PREFIX = "guest:"

fun localHistoryOwnerKey(uid: String, isGuest: Boolean): String =
    if (isGuest) GUEST_OWNER_PREFIX + uid else uid

/**
 * True when the history on this device belongs to a real account.
 *
 * Finding one of these with nobody signed in, and without the user having
 * signed out, means the session was lost (a password changed elsewhere, a
 * restored backup). Starting a guest there would trigger the wipe below, so
 * the app asks them to sign back in first.
 */
fun isAccountOwnerKey(ownerKey: String?): Boolean =
    ownerKey != null && !ownerKey.startsWith(GUEST_OWNER_PREFIX)

enum class LocalHistoryClaim { KEEP, KEEP_AND_REUPLOAD, WIPE }

/**
 * What to do with the test history on this device when [uid] takes over.
 *
 * - Nobody recorded, or the same uid: keep it. A guest who signed up keeps
 *   their uid, so linking lands here.
 * - A guest's history: keep it. Same person, same phone, now signed in.
 * - A different real account's history: wipe it, or it would be uploaded into
 *   someone else's account for good.
 */
fun claimForLocalHistory(previousOwnerKey: String?, uid: String): LocalHistoryClaim = when {
    previousOwnerKey == null -> LocalHistoryClaim.KEEP
    previousOwnerKey.removePrefix(GUEST_OWNER_PREFIX) == uid -> LocalHistoryClaim.KEEP
    previousOwnerKey.startsWith(GUEST_OWNER_PREFIX) -> LocalHistoryClaim.KEEP_AND_REUPLOAD
    else -> LocalHistoryClaim.WIPE
}

/**
 * Applies [claimForLocalHistory] and records the new owner.
 *
 * Keeping a guest's rows is not enough on its own. The ones already uploaded
 * went to the guest's own cloud history and are marked synced, so without
 * clearing that mark they would never reach the account. Uploading twice is
 * harmless, because attempt documents have deterministic ids.
 *
 * The owner is written last on purpose. If the process dies half way, the old
 * owner is still recorded and the next launch simply does this again.
 */
suspend fun claimLocalHistory(dao: TestAttemptDao, uid: String, isGuest: Boolean) {
    when (claimForLocalHistory(dao.getOwnerUid(), uid)) {
        LocalHistoryClaim.KEEP -> Unit
        LocalHistoryClaim.KEEP_AND_REUPLOAD -> dao.markAllAttemptsUnsynced()
        LocalHistoryClaim.WIPE -> {
            dao.deleteAllCategoryStats()
            dao.deleteAllAttempts()
            dao.deleteAllQuestionResults()
        }
    }
    dao.setSyncState(SyncStateEntity(ownerUid = localHistoryOwnerKey(uid, isGuest)))
}
