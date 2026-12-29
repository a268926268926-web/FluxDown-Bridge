package com.galbrena.fluxdownbridge

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal enum class RequestKind { PING, READY, AUTH_FAILED, DOWNLOAD, UNKNOWN }

internal data class BridgeEvent(
    val atMillis: Long,
    val request: RequestKind? = null,
    val result: BridgeDispatchResult? = null,
)

internal data class BridgeActivitySnapshot(
    val lastRequestAtMillis: Long? = null,
    val request: RequestKind? = null,
    val lastResult: BridgeDispatchResult? = null,
    val requestCount: Long = 0,
    val sentCount: Long = 0,
    val events: List<BridgeEvent> = emptyList(),
)

internal data class BridgeDispatchResult(
    val atMillis: Long,
    val outcome: BridgeDispatchOutcome,
    val sent: Int = 0,
    val total: Int = 0,
)

internal enum class BridgeDispatchOutcome { SENT, AUTH_FAILED, INVALID_REQUEST, LAUNCH_FAILED, LAUNCH_UNCERTAIN }

/** Bounded process-local history, without URLs, credentials, or launcher output. */
internal object BridgeActivityState {
    private val mutableSnapshot = MutableStateFlow(BridgeActivitySnapshot())
    val snapshot: StateFlow<BridgeActivitySnapshot> = mutableSnapshot.asStateFlow()

    fun requestReceived(kind: RequestKind) {
        mutableSnapshot.update {
            val time = System.currentTimeMillis()
            it.copy(
                requestCount = it.requestCount + 1, request = kind, lastRequestAtMillis = time,
                events = prependEvent(BridgeEvent(time, request = kind), it.events),
            )
        }
    }

    fun dispatchFinished(outcome: BridgeDispatchOutcome, sent: Int = 0, total: Int = 0) {
        mutableSnapshot.update {
            val result = BridgeDispatchResult(System.currentTimeMillis(), outcome, sent, total)
            it.copy(
                sentCount = it.sentCount + sent, lastResult = result,
                events = prependEvent(BridgeEvent(result.atMillis, result = result), it.events),
            )
        }
    }

    fun reset() {
        mutableSnapshot.value = BridgeActivitySnapshot()
    }

    private fun prependEvent(event: BridgeEvent, events: List<BridgeEvent>): List<BridgeEvent> {
        val retainedOldCount = minOf(events.size, 49)
        return ArrayList<BridgeEvent>(retainedOldCount + 1).apply {
            add(event)
            for (index in 0 until retainedOldCount) add(events[index])
        }
    }
}
