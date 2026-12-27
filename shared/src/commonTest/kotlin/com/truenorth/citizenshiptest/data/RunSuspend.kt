package com.truenorth.citizenshiptest.data

import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

/**
 * Runs a suspend test body that never really suspends, which is all these fakes
 * do. Saves adding a coroutines test library for three test classes.
 */
fun <T> runSuspend(block: suspend () -> T): T {
    var result: Result<T>? = null
    block.startCoroutine(Continuation(EmptyCoroutineContext) { result = it })
    return checkNotNull(result) { "The test body suspended" }.getOrThrow()
}
