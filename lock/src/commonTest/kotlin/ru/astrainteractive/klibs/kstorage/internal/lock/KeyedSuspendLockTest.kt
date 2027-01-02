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
import kotlin.test.assertFailsWith
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.time.Duration.Companion.milliseconds

internal class KeyedSuspendLockTest {
    @Test
    fun GIVEN_same_key_WHEN_concurrent_updates_run_THEN_serializes_and_cleans_up(): TestResult {
        return runTest {
            val keyedLock = KeyedSuspendLock()
            var counter = 0
            val totalUpdates = 40

            coroutineScope {
                (1..totalUpdates).map {
                    async {
                        keyedLock.withKeyLock("counter") {
                            val current = counter
                            delay(1.milliseconds)
                            counter = current + 1
                        }
                    }
                }.awaitAll()
            }

            assertEquals(totalUpdates, counter)
            assertEquals(0, keyedLock.activeLockCount)
        }
    }

    @Test
    fun GIVEN_different_keys_WHEN_concurrent_blocks_run_THEN_execute_in_parallel_and_clean_up(): TestResult {
        return runTest {
            val keyedLock = KeyedSuspendLock()
            val keyAEntered = CompletableDeferred<Unit>()
            val keyBEntered = CompletableDeferred<Unit>()

            coroutineScope {
                val first = async {
                    keyedLock.withKeyLock("key-a") {
                        keyAEntered.complete(Unit)
                        keyBEntered.await()
                        "a"
                    }
                }
                val second = async {
                    keyedLock.withKeyLock("key-b") {
                        keyBEntered.complete(Unit)
                        keyAEntered.await()
                        "b"
                    }
                }
                assertEquals("a", first.await())
                assertEquals("b", second.await())
            }

            assertEquals(0, keyedLock.activeLockCount)
        }
    }

    @Test
    fun GIVEN_same_key_WHEN_withKeyLock_is_nested_THEN_reenters_without_deadlock_and_cleans_up(): TestResult {
        return runTest {
            val keyedLock = KeyedSuspendLock()
            var activeCountInOuter = 0
            var activeCountInInner = 0
            var activeCountAfterInner = 0

            val actual = keyedLock.withKeyLock("same") {
                activeCountInOuter = keyedLock.activeLockCount
                val nested = keyedLock.withKeyLock("same") {
                    activeCountInInner = keyedLock.activeLockCount
                    keyedLock.withKeyLock("same") { "deep" }
                }
                activeCountAfterInner = keyedLock.activeLockCount
                nested
            }

            assertEquals("deep", actual)
            assertEquals(1, activeCountInOuter)
            assertEquals(1, activeCountInInner)
            assertEquals(1, activeCountAfterInner)
            assertEquals(0, keyedLock.activeLockCount)
        }
    }

    @Test
    fun GIVEN_keyed_lock_WHEN_block_throws_THEN_entry_is_removed_and_lock_stays_usable(): TestResult {
        return runTest {
            val keyedLock = KeyedSuspendLock()

            assertFailsWith<IllegalStateException> {
                keyedLock.withKeyLock("failing") {
                    error("boom")
                }
            }
            assertEquals(0, keyedLock.activeLockCount)

            assertFailsWith<IllegalStateException> {
                keyedLock.withKeyLock("failing") {
                    keyedLock.withKeyLock("failing") {
                        error("nested boom")
                    }
                }
            }
            assertEquals(0, keyedLock.activeLockCount)

            val recovered = keyedLock.withKeyLock("failing") { "recovered" }
            assertEquals("recovered", recovered)
            assertEquals(0, keyedLock.activeLockCount)
        }
    }

    @Test
    fun GIVEN_in_flight_locks_WHEN_waiter_and_holder_cancelled_THEN_lock_count_returns_to_zero(): TestResult {
        return runTest {
            val keyedLock = KeyedSuspendLock()
            val holderEntered = CompletableDeferred<Unit>()

            val holderJob = launch {
                keyedLock.withKeyLock("cancel-key") {
                    holderEntered.complete(Unit)
                    CompletableDeferred<Unit>().await()
                }
            }
            holderEntered.await()
            assertEquals(1, keyedLock.activeLockCount)

            val waiterJob = launch {
                keyedLock.withKeyLock("cancel-key") { Unit }
            }
            delay(1.milliseconds)

            waiterJob.cancel()
            waiterJob.join()
            assertEquals(1, keyedLock.activeLockCount)

            holderJob.cancel()
            holderJob.join()
            assertEquals(0, keyedLock.activeLockCount)

            val recovered = keyedLock.withKeyLock("cancel-key") { "usable" }
            assertEquals("usable", recovered)
            assertEquals(0, keyedLock.activeLockCount)
        }
    }

    @Test
    fun GIVEN_null_key_WHEN_withKeyLock_is_used_concurrently_and_nested_THEN_serializes_and_cleans_up(): TestResult {
        return runTest {
            val keyedLock = KeyedSuspendLock()
            var counter = 0

            coroutineScope {
                (1..20).map {
                    async {
                        keyedLock.withKeyLock(null) {
                            keyedLock.withKeyLock(null) {
                                val current = counter
                                delay(1.milliseconds)
                                counter = current + 1
                            }
                        }
                    }
                }.awaitAll()
            }

            assertEquals(20, counter)
            assertEquals(0, keyedLock.activeLockCount)
        }
    }

    @Test
    fun GIVEN_keyed_suspend_lock_owner_WHEN_reusable_is_constructed_THEN_reuses_same_instance_or_creates_new() {
        val defaultOwner = KeyedSuspendLockOwner.Default()
        val reusedOwner = KeyedSuspendLockOwner.Reusable(defaultOwner)
        val unrelatedOwner = KeyedSuspendLockOwner.Reusable("not-an-owner")

        assertSame(defaultOwner.keyedLock, reusedOwner.keyedLock)
        assertNotSame(defaultOwner.keyedLock, unrelatedOwner.keyedLock)
    }
}
