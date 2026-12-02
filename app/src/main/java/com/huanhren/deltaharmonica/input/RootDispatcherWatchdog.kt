package com.huanhren.deltaharmonica.input

internal data class RootDispatcherFailure(
    val operation: Long,
    val reason: RootDispatcherFault,
    val possiblePointerIds: Set<Int>,
)

/** Shared by the owner of the native calls and an independent helper thread. Never holds a lock across injection. */
internal class RootDispatcherWatchdog(
    private val now: () -> Long,
    private val nativeBudgetMs: Long = 1_200,
    private val stopBudgetMs: Long = 800,
    private val transportBudgetMs: Long = 1_000,
    private val leaseBudgetMs: Long = 4_000,
    sessionId: String? = null,
) {
    private val pointers = RootPointerLedger(sessionId)
    private var operation = 0L
    private var nativeStartedAt: Long? = null
    private var stopStartedAt: Long? = null
    private var stopCause: Exception? = null
    private var transportStartedAt: Long? = null
    private var leaseDeadline: Long? = null
    private var failure: RootDispatcherFailure? = null

    @Synchronized
    fun start(id: Long): Boolean {
        if (failure != null || operation != 0L || transportStartedAt != null || !releasesConfirmed()) return false
        operation = id
        return true
    }

    @Synchronized
    fun requestStop(cause: Exception) {
        if (operation == 0L || stopStartedAt != null) return
        stopStartedAt = now()
        stopCause = cause
    }

    @Synchronized
    fun endTransport() {
        if (transportStartedAt != null) return
        transportStartedAt = now()
        requestStop(RootTransportInterrupted())
    }

    @Synchronized
    fun renewLease(): Boolean {
        if (transportStartedAt != null || expireLease()) return false
        leaseDeadline = now() + leaseBudgetMs
        return true
    }

    @Synchronized
    fun expireLease(): Boolean {
        if (leaseDeadline?.let { now() >= it } != true) return false
        endTransport()
        return true
    }

    @Synchronized
    fun stopReason(): Exception? = stopCause

    @Synchronized
    fun transportExpired(): Boolean = transportStartedAt?.let { now() - it >= transportBudgetMs } == true

    @Synchronized
    fun canReportCleanup(): Boolean = operation == 0L && nativeStartedAt == null && failure == null

    @Synchronized
    fun canConfirmRelease(): Boolean = canReportCleanup() && releasesConfirmed()

    @Synchronized
    fun releasesConfirmed(): Boolean = nativeStartedAt == null && failure == null && pointers.unresolved().isEmpty()

    @Synchronized
    fun unresolvedPointers(): Set<Int> = pointers.unresolved()

    @Synchronized
    fun beginNative(kind: RootTouchKind, id: Int, activePointers: Set<Int>, eventTime: Long = now()) {
        expireLease()
        if (checkDeadline() != null) throw RootDispatchSuppressed(RootTransportInterrupted())
        if (kind == RootTouchKind.DOWN) stopCause?.let { throw RootDispatchSuppressed(it) }
        if (operation == 0L || nativeStartedAt != null || !pointers.begin(operation, kind, id, activePointers, eventTime)) {
            throw RootDispatchSuppressed(RootTransportInterrupted())
        }
        nativeStartedAt = now()
    }

    @Synchronized
    fun endNative(kind: RootTouchKind, id: Int, accepted: Boolean, denied: Boolean): Boolean {
        if (checkDeadline() != null) return false
        if (!pointers.finish(kind, id, accepted, denied)) {
            fail(RootDispatcherFault.WORKER_FAILED)
            return false
        }
        nativeStartedAt = null
        return true
    }

    @Synchronized
    fun finish(id: Long): Boolean {
        if (checkDeadline() != null || operation != id || nativeStartedAt != null) return false
        operation = 0
        stopStartedAt = null
        stopCause = null
        return true
    }

    @Synchronized
    fun fault(workerAlive: Boolean): RootDispatcherFailure? = checkDeadline() ?: if (workerAlive) null else {
        fail(RootDispatcherFault.WORKER_FAILED)
    }

    private fun checkDeadline(): RootDispatcherFailure? = failure ?: when {
        stopStartedAt?.let { now() - it >= stopBudgetMs } == true -> fail(RootDispatcherFault.STOP_TIMEOUT)
        nativeStartedAt?.let { now() - it >= nativeBudgetMs } == true -> fail(RootDispatcherFault.NATIVE_TIMEOUT)
        else -> null
    }

    private fun fail(reason: RootDispatcherFault): RootDispatcherFailure {
        pointers.loseNativeResult()
        return RootDispatcherFailure(operation, reason, pointers.unresolved()).also { failure = it }
    }
}
