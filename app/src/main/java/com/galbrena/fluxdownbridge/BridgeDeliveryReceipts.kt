package com.galbrena.fluxdownbridge

import java.util.UUID
import java.util.concurrent.TimeUnit

/** One listener lifetime. Never retain the submitted URLs, headers or credentials. */
internal class BridgeDeliveryReceipts(private val now: () -> Long = System::nanoTime) {
    private companion object {
        const val MAX_RECEIPTS = 4096
        val RETENTION = TimeUnit.MINUTES.toNanos(30)
        val RETRY_WINDOW = TimeUnit.MINUTES.toNanos(1)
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
                else -> "rejected" // Never attempted after a prior failure.
            }
        }
    }

    internal class Admission(val batch: Batch, val fresh: Boolean)

    // Linked in admission order. Evict only completed batches, never a live retry key.
    private val batches = LinkedHashSet<Batch>()
    private val byId = HashMap<String, Batch>()
    private val byBody = HashMap<String, Batch>()

    @Synchronized
    fun admit(fingerprint: String, count: Int): Admission? {
        val time = now()
        byBody[fingerprint]?.let { batch ->
            val end = batch.finishedAt
            if (end == null || time - end < RETRY_WINDOW) return Admission(batch, false)
        }
        val iterator = batches.iterator()
        while (byId.size + count > MAX_RECEIPTS && iterator.hasNext()) {
            val batch = iterator.next()
            val end = batch.finishedAt ?: continue
            if (time - end < RETRY_WINDOW) continue
            iterator.remove()
            batch.ids.forEach(byId::remove)
            byBody.remove(batch.fingerprint, batch)
        }
        if (byId.size + count > MAX_RECEIPTS) return null
        val batch = Batch(fingerprint, count)
        batches.add(batch)
        byBody[fingerprint] = batch
        batch.ids.forEach { byId[it] = batch }
        return Admission(batch, true)
    }

    @Synchronized
    fun sent(batch: Batch) {
        batch.sent++
    }

    @Synchronized
    fun finish(batch: Batch, failure: String?) {
        batch.failure = failure
        batch.finishedAt = now()
    }

    @Synchronized
    fun status(id: String): String {
        val batch = byId[id] ?: return "unknown"
        val end = batch.finishedAt
        if (end != null && now() - end >= RETENTION) return "unknown"
        return batch.status(id)
    }
}
