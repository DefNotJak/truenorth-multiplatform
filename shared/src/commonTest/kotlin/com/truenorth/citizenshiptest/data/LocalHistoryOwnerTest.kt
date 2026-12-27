package com.truenorth.citizenshiptest.data

import com.truenorth.citizenshiptest.data.db.CategoryStatEntity
import com.truenorth.citizenshiptest.data.db.QuestionResultEntity
import com.truenorth.citizenshiptest.data.db.SyncStateEntity
import com.truenorth.citizenshiptest.data.db.TestAttemptDao
import com.truenorth.citizenshiptest.data.db.TestAttemptEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Kept identical in both TrueNorth repositories, apart from the test imports. */
class LocalHistoryOwnerTest {

    @Test
    fun guestSigningInToAnExistingAccount_keepsHistory_andUploadsAllOfIt() = runSuspend {
        val dao = FakeDao(owner = localHistoryOwnerKey("guest1", isGuest = true))
        dao.attempts += attempt(id = 1, syncedAtMillis = 500L) // already in the guest's own cloud history
        dao.attempts += attempt(id = 2, syncedAtMillis = null)

        claimLocalHistory(dao, uid = "account1", isGuest = false)

        assertEquals(listOf(1L, 2L), dao.getUnsyncedAttempts().map { it.id })
        assertEquals(1, dao.results.size)
        assertEquals(1, dao.stats.size)
        assertEquals("account1", dao.owner)
    }

    @Test
    fun guestWhoLinks_keepsTheirUid_soNothingIsUploadedTwice() = runSuspend {
        val dao = FakeDao(owner = localHistoryOwnerKey("same", isGuest = true))
        dao.attempts += attempt(id = 1, syncedAtMillis = 500L)

        claimLocalHistory(dao, uid = "same", isGuest = false)

        assertEquals(500L, dao.attempts.single().syncedAtMillis)
        // And from here on it counts as a real account's history.
        assertEquals("same", dao.owner)
    }

    @Test
    fun anotherAccountsHistory_isStillWiped() = runSuspend {
        val dao = FakeDao(owner = "account1")
        dao.attempts += attempt(id = 1, syncedAtMillis = 500L)

        claimLocalHistory(dao, uid = "account2", isGuest = false)

        assertWiped(dao)
        assertEquals("account2", dao.owner)
    }

    @Test
    fun signingOut_startsAGuestWithoutTheAccountsHistory() = runSuspend {
        val dao = FakeDao(owner = "account1")
        dao.attempts += attempt(id = 1, syncedAtMillis = 500L)

        claimLocalHistory(dao, uid = "guest1", isGuest = true)

        assertWiped(dao)
    }

    @Test
    fun aGuestWhoLinkedAndSignedOut_isWipedLikeAnyAccount() = runSuspend {
        val dao = FakeDao(owner = localHistoryOwnerKey("u1", isGuest = true))
        dao.attempts += attempt(id = 1, syncedAtMillis = null)

        claimLocalHistory(dao, uid = "u1", isGuest = false)
        claimLocalHistory(dao, uid = "guest2", isGuest = true)

        assertWiped(dao)
    }

    @Test
    fun historyFromBeforeOwnersWereRecorded_isKept() = runSuspend {
        val dao = FakeDao(owner = null)
        dao.attempts += attempt(id = 1, syncedAtMillis = null)

        claimLocalHistory(dao, uid = "account1", isGuest = false)

        assertEquals(1, dao.attempts.size)
        assertEquals("account1", dao.owner)
    }

    @Test
    fun aClaimInterruptedBeforeTheOwnerIsWritten_canBeRepeated() = runSuspend {
        val dao = FakeDao(owner = localHistoryOwnerKey("guest1", isGuest = true))
        dao.attempts += attempt(id = 1, syncedAtMillis = 500L)
        dao.failOnSetOwner = true

        assertFailsWith<IllegalStateException> {
            runSuspend { claimLocalHistory(dao, uid = "account1", isGuest = false) }
        }
        dao.failOnSetOwner = false
        claimLocalHistory(dao, uid = "account1", isGuest = false)

        assertEquals(listOf(1L), dao.getUnsyncedAttempts().map { it.id })
        assertEquals("account1", dao.owner)
    }

    @Test
    fun onlyARealAccountsHistory_isProtectedFromAnAutomaticGuest() {
        assertTrue(isAccountOwnerKey("account1"))
        assertFalse(isAccountOwnerKey(localHistoryOwnerKey("guest1", isGuest = true)))
        assertFalse(isAccountOwnerKey(null))
    }

    private fun assertWiped(dao: FakeDao) {
        assertEquals(0, dao.attempts.size)
        assertEquals(0, dao.stats.size)
        assertEquals(0, dao.results.size)
    }

    private fun attempt(id: Long, syncedAtMillis: Long?) = TestAttemptEntity(
        id = id,
        timestampMillis = 1_000L * id,
        correctCount = 15,
        totalQuestions = 20,
        syncedAtMillis = syncedAtMillis
    )

    private class FakeDao(var owner: String?) : TestAttemptDao {
        val attempts = mutableListOf<TestAttemptEntity>()
        val stats = mutableListOf(CategoryStatEntity(attemptId = 1, category = "HISTORY", correctCount = 3, totalCount = 4))
        val results = mutableListOf(QuestionResultEntity(questionId = 7, wasCorrect = false, lastAttemptMillis = 1_000L))
        var failOnSetOwner = false

        override suspend fun deleteAllAttempts() = attempts.clear()
        override suspend fun deleteAllCategoryStats() = stats.clear()
        override suspend fun deleteAllQuestionResults() = results.clear()
        override suspend fun getUnsyncedAttempts() = attempts.filter { it.syncedAtMillis == null }
        override suspend fun getOwnerUid() = owner
        override suspend fun markAllAttemptsUnsynced() = run {
            for (i in attempts.indices) attempts[i] = attempts[i].copy(syncedAtMillis = null)
        }
        override suspend fun setSyncState(state: SyncStateEntity) {
            check(!failOnSetOwner)
            owner = state.ownerUid
        }

        // Claiming touches nothing below this line.
        override suspend fun insertAttempt(attempt: TestAttemptEntity): Long = error("unused")
        override suspend fun insertCategoryStats(stats: List<CategoryStatEntity>) = error("unused")
        override suspend fun upsertQuestionResults(results: List<QuestionResultEntity>) = error("unused")
        override fun observeAttempts(): Flow<List<TestAttemptEntity>> = emptyFlow()
        override fun observeCategoryStats(): Flow<List<CategoryStatEntity>> = emptyFlow()
        override fun observeMissedQuestionIds(): Flow<List<Int>> = emptyFlow()
        override suspend fun getAllAttempts(): List<TestAttemptEntity> = error("unused")
        override suspend fun markAttemptSynced(id: Long, syncedAtMillis: Long) = error("unused")
        override suspend fun getCategoryStatsForAttempt(attemptId: Long): List<CategoryStatEntity> = error("unused")
        override suspend fun getMissedQuestionIds(): List<Int> = error("unused")
        override suspend fun getAllQuestionResultIds(): List<Int> = error("unused")
    }
}
