package com.nexus.music.catalog

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.downloader.Downloader
import com.nexus.music.performance.NexusPerformance
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal enum class ExtractorWorkPriority { FOREGROUND, RECOMMENDATION, DIAGNOSTIC, BACKGROUND }

/** Cancellation used only when higher-priority extractor work preempts background work. */
internal class ExtractorWorkPreemptedException(message: String) : CancellationException(message)

internal class ExtractorPriorityContext(
    val priority: ExtractorWorkPriority,
    val ownerJob: Job?,
    val operationTimeoutMs: Long? = null
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ExtractorPriorityContext>
}

private class ExtractorLeaseContext(
    var downloader: Downloader
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ExtractorLeaseContext>
}


/** Exposes the active blocking OkHttp call so coroutine cancellation closes its socket promptly. */
internal class ActiveCallCancellation {
    private val cancelActive = AtomicReference<(() -> Unit)?>(null)
    private val cancelled = AtomicBoolean(false)

    fun register(cancel: () -> Unit): AutoCloseable {
        cancelActive.set(cancel)
        if (cancelled.get()) cancel()
        return AutoCloseable { cancelActive.compareAndSet(cancel, null) }
    }

    fun cancel() {
        cancelled.set(true)
        cancelActive.get()?.invoke()
    }
}

/** Exclusive, priority-aware admission for NewPipe's process-wide mutable runtime. */
internal class PriorityAdmissionQueue {
    private data class Waiter(
        var priority: ExtractorWorkPriority,
        val ownerJob: Job?,
        val cancellationJob: Job?,
        val signal: CompletableDeferred<Unit> = CompletableDeferred(),
        var granted: Boolean = false
    )

    private val monitor = Any()
    private val waiters = mutableListOf<Waiter>()
    private val promotedJobs = mutableSetOf<Job>()
    private var occupied = false
    private var activePriority = ExtractorWorkPriority.BACKGROUND
    private var activeOwnerJob: Job? = null
    private var activeCancellationJob: Job? = null

    internal val activePriorityForTest: ExtractorWorkPriority
        get() = synchronized(monitor) { activePriority }

    internal val queuedCount: Int
        get() = synchronized(monitor) { waiters.size }

    /** Promote one matching speculative owner without cancelling or duplicating its extraction. */
    fun promote(ownerJob: Job): Boolean = synchronized(monitor) {
        if (activeOwnerJob === ownerJob) {
            activePriority = ExtractorWorkPriority.FOREGROUND
            return@synchronized true
        }
        val waiter = waiters.firstOrNull { it.ownerJob === ownerJob }
        if (waiter != null) {
            waiter.priority = ExtractorWorkPriority.FOREGROUND
            waiters.remove(waiter)
            val insertion = waiters.indexOfFirst {
                it.priority.ordinal > ExtractorWorkPriority.FOREGROUND.ordinal
            }
            if (insertion < 0) waiters.add(waiter) else waiters.add(insertion, waiter)
            return@synchronized true
        }
        // The user can tap between enqueue and the background coroutine entering this gate.
        // Remember promotion so its eventual admission is FOREGROUND rather than losing the tap.
        promotedJobs.add(ownerJob)
        ownerJob.invokeOnCompletion { synchronized(monitor) { promotedJobs.remove(ownerJob) } }
        true
    }

    suspend fun <T> withLease(
        priority: ExtractorWorkPriority,
        ownerJob: Job? = null,
        block: suspend () -> T
    ): T {
        // Promotion follows the caller/shared-worker identity. Cancellation targets a child
        // lease scope for ordinary callers, so preemption cannot cancel a Home page sequencer.
        val callerOwner = ownerJob ?: currentCoroutineContext()[Job]
        return kotlinx.coroutines.supervisorScope {
            val cancellationOwner = ownerJob ?: currentCoroutineContext()[Job]
            acquire(priority, callerOwner, cancellationOwner)
            try {
                currentCoroutineContext().ensureActive()
                block()
            } finally {
                release()
            }
        }
    }

    private suspend fun acquire(
        priority: ExtractorWorkPriority,
        ownerJob: Job?,
        cancellationJob: Job?
    ) {
        val waiter = synchronized(monitor) {
            val effectivePriority = if (ownerJob != null && promotedJobs.remove(ownerJob)) {
                ExtractorWorkPriority.FOREGROUND
            } else {
                priority
            }
            if (!occupied && waiters.isEmpty()) {
                occupied = true
                activePriority = effectivePriority
                activeOwnerJob = ownerJob
                activeCancellationJob = cancellationJob
                return
            }
            Waiter(effectivePriority, ownerJob, cancellationJob).also { candidate ->
                val insertion = waiters.indexOfFirst {
                    it.priority.ordinal > candidate.priority.ordinal
                }
                if (insertion < 0) waiters.add(candidate) else waiters.add(insertion, candidate)
            }
        }

        // Cancellation handlers can release the lease, so never cancel while holding the monitor.
        val preemptedJob = synchronized(monitor) {
            activeCancellationJob.takeIf { waiter.priority.ordinal < activePriority.ordinal }
        }
        preemptedJob?.cancel(
            ExtractorWorkPreemptedException("NewPipe work preempted by ${priority.name.lowercase()} request")
        )

        try {
            waiter.signal.await()
        } catch (cancelled: CancellationException) {
            val next = synchronized(monitor) {
                if (waiter.granted) grantNextLocked() else {
                    waiters.remove(waiter)
                    null
                }
            }
            next?.signal?.complete(Unit)
            throw cancelled
        }
    }

    private fun release() {
        val next = synchronized(monitor) {
            check(occupied) { "NewPipe coordinator lease released without ownership." }
            grantNextLocked()
        }
        // Resume outside the monitor so an Unconfined continuation cannot run user work under it.
        next?.signal?.complete(Unit)
    }

    /** Called with monitor held; ownership transfers before the next waiter is resumed. */
    private fun grantNextLocked(): Waiter? {
        val next = waiters.firstOrNull()
        if (next == null) {
            occupied = false
            activeOwnerJob = null
            activeCancellationJob = null
            activePriority = ExtractorWorkPriority.BACKGROUND
            return null
        }
        waiters.removeAt(0)
        next.granted = true
        activePriority = next.priority
        activeOwnerJob = next.ownerJob
        activeCancellationJob = next.cancellationJob
        occupied = true
        return next
    }
}

/** Identity-based downloader switching; callers must hold the exclusive admission lease. */
internal class DownloaderInitializationState<T : Any>(
    private val initialize: (T) -> Unit
) {
    private var active: T? = null

    fun ensureInitialized(downloader: T) {
        if (active !== downloader) {
            initialize(downloader)
            active = downloader
        }
    }
}

internal object ExtractorRuntime {
    internal val normalDownloader: OkHttpDownloader by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        OkHttpDownloader()
    }

    private val admission = PriorityAdmissionQueue()
    private val downloaderState = DownloaderInitializationState<Downloader> { NewPipe.init(it) }
    private val activeCallSlot = ThreadLocal<ActiveCallCancellation?>()
    private val activeTrace = ThreadLocal<NexusPerformance.Trace?>()

    fun currentTrace(): NexusPerformance.Trace? = activeTrace.get()

    internal fun registerActiveCall(cancel: () -> Unit): AutoCloseable? =
        activeCallSlot.get()?.register(cancel)

    suspend fun <T> withDownloader(downloader: Downloader, block: () -> T): T {
        val lease = currentCoroutineContext()[ExtractorLeaseContext]
        if (lease != null) {
            if (lease.downloader !== downloader) {
                initializeDownloader(downloader)
                lease.downloader = downloader
            }
            return runExtraction(block)
        }

        val priorityContext = currentCoroutineContext()[ExtractorPriorityContext]
        val priority = priorityContext?.priority ?: ExtractorWorkPriority.FOREGROUND
        val ownerJob = priorityContext?.ownerJob ?: currentCoroutineContext()[Job]
        val trace = currentCoroutineContext()[NexusPerformance.TraceContext]?.trace
        return withExclusiveDownloader(downloader, priority, ownerJob, trace) {
            val timeoutMs = priorityContext?.operationTimeoutMs
            if (timeoutMs != null) withTimeout(timeoutMs) { runExtraction(block) }
            else runExtraction(block)
        }
    }

    /** Holds the exclusive lease across the complete Provider Lab diagnostic run. */
    suspend fun <T> withExclusiveDownloader(
        downloader: Downloader,
        priority: ExtractorWorkPriority,
        ownerJob: Job? = null,
        trace: NexusPerformance.Trace? = null,
        block: suspend () -> T
    ): T {
        val activeTrace = trace ?: currentCoroutineContext()[NexusPerformance.TraceContext]?.trace
        val queuedAt = if (NexusPerformance.isEnabled()) NexusPerformance.nowMs() else 0L
        return admission.withLease(priority, ownerJob ?: currentCoroutineContext()[Job]) {
            val acquiredAt = if (NexusPerformance.isEnabled()) NexusPerformance.nowMs() else 0L
            if (NexusPerformance.isEnabled()) {
                val detail = "queue_wait_ms=" + (acquiredAt - queuedAt) + " priority=" + priority
                if (activeTrace != null) NexusPerformance.event(activeTrace, "newpipe_lease_acquired", detail)
                else NexusPerformance.logEvent("newpipe_lease_acquired", detail)
            }
            try {
                initializeDownloader(downloader)
                withContext(ExtractorLeaseContext(downloader)) { block() }
            } finally {
                if (NexusPerformance.isEnabled()) {
                    val detail = "lease_hold_ms=" + (NexusPerformance.nowMs() - acquiredAt) + " priority=" + priority
                    if (activeTrace != null) NexusPerformance.event(activeTrace, "newpipe_lease_released", detail)
                    else NexusPerformance.logEvent("newpipe_lease_released", detail)
                }
            }
        }
    }

    /** Called when the user taps the exact track currently being prefetched. */
    internal fun promote(ownerJob: Job): Boolean = admission.promote(ownerJob)

    private suspend fun initializeDownloader(downloader: Downloader) {
        runInterruptible(Dispatchers.IO) { downloaderState.ensureInitialized(downloader) }
    }

    @OptIn(InternalCoroutinesApi::class)
    private suspend fun <T> runExtraction(block: () -> T): T {
        val trace = currentCoroutineContext()[NexusPerformance.TraceContext]?.trace
        val activeCall = ActiveCallCancellation()
        val job = currentCoroutineContext()[Job]
        val cancellationHandle: DisposableHandle? = job?.invokeOnCompletion(
            onCancelling = true,
            invokeImmediately = true
        ) { cause -> if (cause != null) activeCall.cancel() }
        return try {
            runInterruptible(Dispatchers.IO) {
                activeCallSlot.set(activeCall)
                if (trace != null) activeTrace.set(trace) else activeTrace.remove()
                try { block() } finally {
                    activeCallSlot.remove()
                    activeTrace.remove()
                }
            }
        } finally {
            cancellationHandle?.dispose()
        }
    }
}
