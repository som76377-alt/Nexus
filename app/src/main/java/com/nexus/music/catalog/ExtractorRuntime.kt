    suspend fun <T> withLease(
        priority: ExtractorWorkPriority,
        ownerJob: Job? = null,
        block: suspend () -> T
    ): T = kotlinx.coroutines.supervisorScope {
        // Preemption must cancel only this lease operation, not the caller that is
        // sequencing Home shelves. Explicit owners (shared extractor workers) remain
        // authoritative so promotion and cancellation still target the shared worker.
        val leaseOwner = ownerJob ?: currentCoroutineContext()[Job]
        acquire(priority, leaseOwner)
        try {
            currentCoroutineContext().ensureActive()
            block()
        } finally {
            release()
        }
    }
