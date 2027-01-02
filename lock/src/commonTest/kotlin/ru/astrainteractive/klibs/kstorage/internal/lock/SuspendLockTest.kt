package ru.astrainteractive.klibs.kstorage.internal.lock

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

internal class SuspendLockTest {
    @Test
    fun GIVEN_fresh_suspend_lock_WHEN_idle_THEN_is_not_locked() {
        val lock = SuspendLock()
        assertFalse(lock.isLocked)
    }

    @Test
    fun GIVEN_suspend_lock_WHEN_executing_block_THEN_returns_value_and_updates_isLocked(): TestResult {
        return runTest {
            val lock = SuspendLock()
            var lockedInside: Boolean? = null

            val actual = lock.withSuspendLock {
                lockedInside = lock.isLocked
                42
            }

            assertEquals(42, actual)
            assertEquals(true, lockedInside)
            assertFalse(lock.isLocked)
        }
    }

    @Test
    fun GIVEN_suspend_lock_WHEN_block_returns_null_THEN_returns_null_and_unlocks(): TestResult {
        return runTest {
            val lock = SuspendLock()

            val actual: String? = lock.withSuspendLock { null }

            assertNull(actual)
            assertFalse(lock.isLocked)
        }
    }

    @Test
    fun GIVEN_suspend_lock_WHEN_block_throws_THEN_propagates_exception_and_remains_usable(): TestResult {
        return runTest {
            val lock = SuspendLock()

            val exception = runCatching {
                lock.withSuspendLock { error("suspend failure") }
            }.exceptionOrNull()

            assertNotNull(exception)
            assertTrue(exception is IllegalStateException)
            assertEquals("suspend failure", exception.message)
            assertFalse(lock.isLocked)

            val recovered = lock.withSuspendLock { "recovered" }
            assertEquals("recovered", recovered)
            assertFalse(lock.isLocked)
        }
    }

    @Test
    fun GIVEN_suspend_lock_WHEN_nested_two_levels_THEN_stays_locked_until_outer_returns(): TestResult {
        return runTest {
            val lock = SuspendLock()
            var lockedBeforeInner: Boolean? = null
            var lockedInsideInner: Boolean? = null
            var lockedAfterInner: Boolean? = null

            val actual = lock.withSuspendLock {
                lockedBeforeInner = lock.isLocked
                val inner = lock.withSuspendLock {
                    lockedInsideInner = lock.isLocked
                    "inner"
                }
                lockedAfterInner = lock.isLocked
                inner
            }

            assertEquals("inner", actual)
            assertEquals(true, lockedBeforeInner)
            assertEquals(true, lockedInsideInner)
            assertEquals(true, lockedAfterInner)
            assertFalse(lock.isLocked)
        }
    }

    @Test
    fun GIVEN_suspend_lock_WHEN_nested_three_levels_THEN_executes_in_order_and_unlocks_on_exit(): TestResult {
        return runTest {
            val lock = SuspendLock()
            val order = mutableListOf<Int>()

            lock.withSuspendLock {
                order.add(1)
                lock.withSuspendLock {
                    order.add(2)
                    lock.withSuspendLock {
                        order.add(3)
                    }
                }
            }

            assertEquals(listOf(1, 2, 3), order)
            assertFalse(lock.isLocked)
        }
    }

    @Test
    fun GIVEN_suspend_lock_WHEN_nested_inner_block_throws_THEN_unlocks_after_unwinding(): TestResult {
        return runTest {
            val lock = SuspendLock()

            val exception = runCatching {
                lock.withSuspendLock {
                    lock.withSuspendLock { error("inner failure") }
                }
            }.exceptionOrNull()

            assertNotNull(exception)
            assertEquals("inner failure", exception.message)
            assertFalse(lock.isLocked)
            assertEquals("ok", lock.withSuspendLock { "ok" })
        }
    }

    @Test
    fun GIVEN_suspend_lock_WHEN_many_concurrent_increments_suspend_inside_THEN_no_updates_are_lost(): TestResult {
        return runTest {
            val lock = SuspendLock()
            var counter = 0
            val totalIncrements = 50

            coroutineScope {
                (1..totalIncrements).map {
                    async {
                        lock.withSuspendLock {
                            val current = counter
                            delay(1.milliseconds)
                            counter = current + 1
                        }
                    }
                }.awaitAll()
            }

            assertEquals(totalIncrements, counter)
            assertFalse(lock.isLocked)
        }
    }

    @Test
    fun GIVEN_waiting_coroutine_WHEN_waiter_is_cancelled_THEN_lock_unlocks_and_remains_usable(): TestResult {
        return runTest {
            val lock = SuspendLock()
            val holderEntered = CompletableDeferred<Unit>()
            val allowHolderFinish = CompletableDeferred<Unit>()

            val holderJob = launch {
                lock.withSuspendLock {
                    holderEntered.complete(Unit)
                    allowHolderFinish.await()
                }
            }
            holderEntered.await()
            assertTrue(lock.isLocked)

            val waiterJob = launch {
                lock.withSuspendLock { Unit }
            }
            delay(1.milliseconds)

            waiterJob.cancel()
            waiterJob.join()
            assertTrue(lock.isLocked)

            allowHolderFinish.complete(Unit)
            holderJob.join()
            assertFalse(lock.isLocked)

            val result = lock.withSuspendLock { "after-cancel" }
            assertEquals("after-cancel", result)
            assertFalse(lock.isLocked)
        }
    }

    @Test
    fun GIVEN_holder_coroutine_WHEN_holder_is_cancelled_THEN_lock_unlocks_and_remains_usable(): TestResult {
        return runTest {
            val lock = SuspendLock()
            val holderEntered = CompletableDeferred<Unit>()

            val holderJob = launch {
                lock.withSuspendLock {
                    holderEntered.complete(Unit)
                    CompletableDeferred<Unit>().await()
                }
            }
            holderEntered.await()
            assertTrue(lock.isLocked)

            holderJob.cancel()
            holderJob.join()
            assertFalse(lock.isLocked)

            val result = lock.withSuspendLock { "usable" }
            assertEquals("usable", result)
            assertFalse(lock.isLocked)
        }
    }
}
