package com.huanhren.deltaharmonica.input

internal enum class RootPointerPhase { CREATED, DOWN_PENDING, DOWN_CONFIRMED, UP_PENDING, UP_CONFIRMED, FAILED, UNKNOWN }

internal data class RootPointerRecord(
    val sessionId: String?,
    val operation: Long,
    val pointerId: Int,
    val downEventId: Long,
    val createdAtMs: Long,
    val latestEventId: Long = downEventId,
    val phase: RootPointerPhase = RootPointerPhase.CREATED,
    val release: RootTouchKind? = null,
)

/** One record per pointer slot, confined to the dispatcher watchdog's lock. */
internal class RootPointerLedger(private val sessionId: String?) {
    private data class Injection(val kind: RootTouchKind, val id: Int, val affected: Set<Int>)

    private val records = mutableMapOf<Int, RootPointerRecord>()
    private var eventId = 0L
    private var pending: Injection? = null

    fun unresolved(): Set<Int> = records.values.mapNotNullTo(mutableSetOf()) { pointer ->
        pointer.pointerId.takeUnless { pointer.phase == RootPointerPhase.UP_CONFIRMED || pointer.phase == RootPointerPhase.FAILED }
    }

    fun begin(operation: Long, kind: RootTouchKind, id: Int, pointers: Set<Int>, time: Long): Boolean {
        if (pending != null || id !in pointers || pointers.any { it !in 0..31 }) return false
        val active = unresolved()
        if (kind == RootTouchKind.DOWN) {
            if (id in active || pointers != active + id || records.values.any { it.phase == RootPointerPhase.UNKNOWN }) return false
        } else if (pointers != active) return false
        val affected = if (kind == RootTouchKind.CANCEL) pointers.toSet() else setOf(id)
        eventId++
        if (kind == RootTouchKind.DOWN) records[id] = RootPointerRecord(sessionId, operation, id, eventId, time)
        val phase = if (kind == RootTouchKind.DOWN) RootPointerPhase.DOWN_PENDING else RootPointerPhase.UP_PENDING
        affected.forEach { pointer ->
            records[pointer] = records.getValue(pointer).copy(latestEventId = eventId, phase = phase)
        }
        pending = Injection(kind, id, affected)
        return true
    }

    fun finish(kind: RootTouchKind, id: Int, accepted: Boolean, denied: Boolean): Boolean {
        val injection = pending?.takeIf { it.kind == kind && it.id == id } ?: return false
        val phase = when {
            kind == RootTouchKind.DOWN && accepted -> RootPointerPhase.DOWN_CONFIRMED
            kind == RootTouchKind.DOWN && denied -> RootPointerPhase.FAILED
            kind != RootTouchKind.DOWN && accepted -> RootPointerPhase.UP_CONFIRMED
            else -> RootPointerPhase.UNKNOWN
        }
        val release = kind.takeIf { phase == RootPointerPhase.UP_CONFIRMED }
        injection.affected.forEach { pointer ->
            records[pointer] = records.getValue(pointer).copy(phase = phase, release = release)
        }
        pending = null
        return true
    }

    fun loseNativeResult() {
        val injection = pending ?: return
        injection.affected.forEach { id -> records[id] = records.getValue(id).copy(phase = RootPointerPhase.UNKNOWN) }
        pending = null
    }
}
