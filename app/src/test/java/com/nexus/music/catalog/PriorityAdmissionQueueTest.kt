package com.nexus.music.catalog

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext

class PriorityAdmissionQueueTest {
    @Test
    fun downloaderIsInitializedOncePerIdentityAndSwitchesOnlyWhenRequired() {
        val initialized = mutableListOf<Any>()
        val state = DownloaderInitializationState<Any> { initialized += it }
        val normal = Any()
        val diagnostic = Any()

        state.ensureInitialized(normal)
        state.ensureInitialized(normal)
        state.ensureInitialized(diagnostic)
        state.ensureInitialized(diagnostic)
        state.ensureInitialized(normal)

        assertEquals(listOf(normal, diagnostic, normal), initialized)
    }

    @Test
    fun foregroundPreemptsActiveBackgroundAndRunsBeforeQueuedBackground() = runBlocking {
        val queue = PriorityAdmissionQueue()
        val backgroundStarted = CompletableDeferred<Unit>()
        val order = Collections.synchronizedList(mutableListOf<String>())
        val activeBackground = launch {
            queue.withLease(ExtractorWorkPriority.BACKGROUND) {
                backgroundStarted.complete(Unit)
                kotlinx.coroutines.awaitCancellation()
            }
        }
        backgroundStarted.await()

        val queuedBackground = launch {
            queue.withLease(ExtractorWorkPriority.BACKGROUND) {
                order += "background"
            }
        }
        awaitQueued(queue, 1)

        val foreground = launch {
            queue.withLease(ExtractorWorkPriority.FOREGROUND) {
                order += "foreground"
            }
        }

        withTimeout(2_000) {
            foreground.join()
            queuedBackground.join()
        }
        assertTrue(activeBackground.isCancelled)
        assertEquals(listOf("foreground", "background"), order)
    }

    @Test
    fun foregroundJumpsAheadOfQueuedDiagnosticWork(): Unit = runBlocking {
        val queue = PriorityAdmissionQueue()
        val activeStarted = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val order = Collections.synchronizedList(mutableListOf<String>())

        val activeForeground = launch {
            queue.withLease(ExtractorWorkPriority.FOREGROUND) {
                activeStarted.complete(Unit)
                release.await()
            }
        }
        activeStarted.await()

        val diagnostic = launch {
            queue.withLease(ExtractorWorkPriority.DIAGNOSTIC) { order += "diagnostic" }
        }
        awaitQueued(queue, 1)

        val foreground = launch {
            queue.withLease(ExtractorWorkPriority.FOREGROUND) { order += "foreground" }
        }
        awaitQueued(queue, 2)
        release.complete(Unit)

        withTimeout(2_000) {
            activeForeground.join()
            foreground.join()
            diagnostic.join()
        }
        assertTrue(activeForeground.isCompleted)
        assertEquals(listOf("foreground", "diagnostic"), order)
    }

    @Test
    fun recommendationWorkRunsAheadOfQueuedShelfWorkButPlaybackStillWins() = runBlocking {
        val queue = PriorityAdmissionQueue()
        val activeStarted = CompletableDeferred<Unit>()
        val order = Collections.synchronizedList(mutableListOf<String>())
        val activeShelf = launch {
            queue.withLease(ExtractorWorkPriority.BACKGROUND) {
                activeStarted.complete(Unit)
                kotlinx.coroutines.awaitCancellation()
            }
        }
        activeStarted.await()

        val queuedShelf = launch {
            queue.withLease(ExtractorWorkPriority.BACKGROUND) { order += "shelf" }
        }
        awaitQueued(queue, 1)
        val recommendation = launch {
            queue.withLease(ExtractorWorkPriority.RECOMMENDATION) { order += "recommendation" }
        }
        withTimeout(2_000L) {
            recommendation.join()
            queuedShelf.join()
        }
        assertTrue(activeShelf.isCancelled)
        assertEquals(listOf("recommendation", "shelf"), order)

        val secondHolderStarted = CompletableDeferred<Unit>()
        val secondHolder = launch {
            queue.withLease(ExtractorWorkPriority.RECOMMENDATION) {
                secondHolderStarted.complete(Unit)
                kotlinx.coroutines.awaitCancellation()
            }
        }
        secondHolderStarted.await()
        val playback = launch {
            queue.withLease(ExtractorWorkPriority.FOREGROUND) { order += "playback" }
        }
        withTimeout(2_000L) { playback.join() }
        assertTrue(secondHolder.isCancelled)
        assertEquals("playback", order.last())
    }

    @Test
    fun cancellingQueuedWaiterDoesNotConsumeTheNextLease() = runBlocking {
        val queue = PriorityAdmissionQueue()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val holder = launch {
            queue.withLease(ExtractorWorkPriority.FOREGROUND) {
                entered.complete(Unit)
                release.await()
            }
        }
        entered.await()

        val cancelledWaiter = launch {
            queue.withLease(ExtractorWorkPriority.BACKGROUND) { error("Cancelled waiter entered") }
        }
        awaitQueued(queue, 1)
        cancelledWaiter.cancelAndJoin()
        assertEquals(0, queue.queuedCount)

        val nextEntered = CompletableDeferred<Unit>()
        val next = launch {
            queue.withLease(ExtractorWorkPriority.FOREGROUND) {
                nextEntered.complete(Unit)
            }
        }
        awaitQueued(queue, 1)
        release.complete(Unit)
        withTimeout(2_000) { nextEntered.await() }
        holder.join()
        next.join()
        assertTrue(next.isCompleted)
    }

    @Test
    fun samePriorityWaitersRemainFifoAndLeasesNeverOverlap() = runBlocking {
        val queue = PriorityAdmissionQueue()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val order = Collections.synchronizedList(mutableListOf<Int>())
        val active = AtomicInteger()
        val maximumActive = AtomicInteger()

        val holder = launch {
            queue.withLease(ExtractorWorkPriority.FOREGROUND) {
                entered.complete(Unit)
                release.await()
            }
        }
        entered.await()

        val first = launch {
            queue.withLease(ExtractorWorkPriority.BACKGROUND) {
                val count = active.incrementAndGet()
                maximumActive.updateAndGet { old -> maxOf(old, count) }
                order += 1
                delay(10)
                active.decrementAndGet()
            }
        }
        awaitQueued(queue, 1)
        val second = launch {
            queue.withLease(ExtractorWorkPriority.BACKGROUND) {
                val count = active.incrementAndGet()
                maximumActive.updateAndGet { old -> maxOf(old, count) }
                order += 2
                delay(10)
                active.decrementAndGet()
            }
        }
        awaitQueued(queue, 2)

        release.complete(Unit)
        withTimeout(2_000) {
            holder.join()
            first.join()
            second.join()
        }
        assertEquals(listOf(1, 2), order)
        assertEquals(1, maximumActive.get())
    }

    @Test
    fun matchingBackgroundOwnerCanBePromotedWithoutCancellation() = runBlocking {
        val queue = PriorityAdmissionQueue()
        val activeStarted = CompletableDeferred<Unit>()
        val releaseActive = CompletableDeferred<Unit>()
        val order = Collections.synchronizedList(mutableListOf<String>())

        val activeForeground = launch {
            queue.withLease(ExtractorWorkPriority.FOREGROUND) {
                activeStarted.complete(Unit)
                releaseActive.await()
            }
        }
        activeStarted.await()

        val matchingPrefetch = launch {
            queue.withLease(ExtractorWorkPriority.BACKGROUND) {
                order += "matching"
            }
        }
        awaitQueued(queue, 1)
        assertTrue(queue.promote(matchingPrefetch))

        val urgentForeground = launch {
            queue.withLease(ExtractorWorkPriority.FOREGROUND) {
                order += "urgent"
            }
        }
        awaitQueued(queue, 2)
        releaseActive.complete(Unit)

        withTimeout(2_000) {
            activeForeground.join()
            urgentForeground.join()
            matchingPrefetch.join()
        }
        assertTrue(matchingPrefetch.isCompleted)
        assertEquals(listOf("matching", "urgent"), order)
    }

    @Test
    fun promotionBeforeAdmissionIsRemembered() = runBlocking {
        val queue = PriorityAdmissionQueue()
        val holderEntered = CompletableDeferred<Unit>()
        val releaseHolder = CompletableDeferred<Unit>()
        val order = Collections.synchronizedList(mutableListOf<String>())

        val holder = launch {
            queue.withLease(ExtractorWorkPriority.FOREGROUND) {
                holderEntered.complete(Unit)
                releaseHolder.await()
            }
        }
        holderEntered.await()

        val ownerReady = CompletableDeferred<kotlinx.coroutines.Job>()
        val allowAdmission = CompletableDeferred<Unit>()
        val matching = launch {
            ownerReady.complete(coroutineContext[kotlinx.coroutines.Job]!!)
            allowAdmission.await()
            queue.withLease(ExtractorWorkPriority.BACKGROUND) { order += "matching" }
        }
        val matchingJob = ownerReady.await()

        val olderBackground = launch {
            queue.withLease(ExtractorWorkPriority.BACKGROUND) { order += "older-background" }
        }
        awaitQueued(queue, 1)

        assertTrue(queue.promote(matchingJob))
        allowAdmission.complete(Unit)
        awaitQueued(queue, 2)
        releaseHolder.complete(Unit)

        withTimeout(2_000) {
            holder.join()
            matching.join()
            olderBackground.join()
        }
        assertEquals(listOf("matching", "older-background"), order)
    }

    @OptIn(InternalCoroutinesApi::class)
    @Test
    fun foregroundStartsPromptlyWhenFakeDownloaderCallIsCancelled() = runBlocking {
        val queue = PriorityAdmissionQueue()
        val activeCall = ActiveCallCancellation()
        val callStarted = CompletableDeferred<Unit>()
        val callCancelled = CompletableDeferred<Unit>()
        val foregroundStarted = CompletableDeferred<Unit>()

        val background = launch {
            queue.withLease(ExtractorWorkPriority.BACKGROUND) {
                val owner = currentCoroutineContext()[kotlinx.coroutines.Job]!!
                val cancellation = owner.invokeOnCompletion(onCancelling = true) { cause ->
                    if (cause != null) activeCall.cancel()
                }
                try {
                    activeCall.register { callCancelled.complete(Unit) }.use {
                        callStarted.complete(Unit)
                        callCancelled.await()
                    }
                } finally {
                    cancellation.dispose()
                }
            }
        }
        callStarted.await()

        val foreground = launch {
            queue.withLease(ExtractorWorkPriority.FOREGROUND) {
                foregroundStarted.complete(Unit)
            }
        }
        withTimeout(2_000L) { foregroundStarted.await() }
        foreground.join()

        assertTrue(callCancelled.isCompleted)
        assertTrue(background.isCancelled)
    }

    private suspend fun awaitQueued(queue: PriorityAdmissionQueue, count: Int) {
        withTimeout(2_000) {
            while (queue.queuedCount != count) delay(1)
        }
    }
}
