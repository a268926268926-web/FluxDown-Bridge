package com.galbrena.fluxdownbridge

import java.util.UUID
import java.util.concurrent.TimeUnit

/** One listener lifetime. Never retain the submitted URLs, headers or credentials. */
internal class BridgeDeliveryReceipts(private val now: () -> Long = System::nanoTime) {
    companion object {
        const val MAX_LIVE_BATCHES = 12
        private const val MAX_RECEIPTS = 4096
        private val RETENTION = TimeUnit.MINUTES.toNanos(30)
        private val RETRY_WINDOW = TimeUnit.MINUTES.toNanos(1)
    }

    internal class Batch(val fingerprint: String, count: Int) {
        private val prefix = UUID.randomUUID().toString()
        val ids = List(count) { "$prefix-$it" }
        private val indexById = ids.withIndex().associate { it.value to it.index }
        var finishedAt: Long? = null
        var sent = 0
        var failure: String? = null

        fun status(id: String): String = when (val index = indexById[id]) {
            null -> "unknown"
            else -> when {
                index < sent -> "accepted"
                finishedAt == null -> "pending"
                index == sent -> failure ?: "unknown"
                else -> "failed" // Never attempted after a prior failure.
            }
        }
    }

    internal class Admission(val batch: Batch, val fresh: Boolean)

    // Linked in admission order. Evict only completed batches, never a live retry key.
    private val batches = LinkedHashSet<Batch>()
    private val byId = HashMap<String, Batch>()
    private val byBody = HashMap<String, Batch>()
    private var live = 0

    @Synchronized
    fun admit(fingerprint: String, count: Int): Admission? {
        val time = now()
        byBody[fingerprint]?.let { batch ->
            val end = batch.finishedAt
            if (end == null || time - end < RETRY_WINDOW) return Admission(batch, false)
        }
        // A replay consumes no delivery capacity, even at saturation.
        if (live >= MAX_LIVE_BATCHES) return null
        if (byId.size + count > MAX_RECEIPTS) {
            val needed = byId.size + count - MAX_RECEIPTS
            var reclaimed = 0
            val victims = ArrayList<Batch>()
            for (batch in batches) {
                val end = batch.finishedAt ?: continue
                if (time - end < RETRY_WINDOW) continue
                victims.add(batch)
                reclaimed += batch.ids.size
                if (reclaimed >= needed) break
            }
            if (reclaimed < needed) return null
            for (batch in victims) {
                batches.remove(batch)
                batch.ids.forEach(byId::remove)
                byBody.remove(batch.fingerprint, batch)
            }
        }
        val batch = Batch(fingerprint, count)
        batches.add(batch)
        live++
        byBody[fingerprint] = batch
        batch.ids.forEach { byId[it] = batch }
        return Admission(batch, true)
    }

    @Synchronized
    fun sent(batch: Batch) {
        if (batch.finishedAt != null) return
        batch.sent++
    }

    @Synchronized
    fun finish(batch: Batch, failure: String?, markSent: Boolean = false): Boolean {
        if (batch.finishedAt != null) return false
        if (markSent) batch.sent++
        batch.failure = failure
        batch.finishedAt = now()
        live--
        return true
    }

    @Synchronized
    fun status(id: String): String {
        val batch = byId[id] ?: return "unknown"
        val end = batch.finishedAt
        if (end != null && now() - end >= RETENTION) return "unknown"
        return batch.status(id)
    }
}
