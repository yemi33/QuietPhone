package com.quietphone.app

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.logging.Logger

fun interface Telemetry {
    fun record(event: TelemetryEvent)
}

object ProcessTelemetry : Telemetry {
    @Volatile private var dispatcher: TelemetryDispatcher? = null

    @Synchronized
    internal fun initialize(consentStore: TelemetryConsentStore, sink: TelemetrySink?) {
        check(dispatcher == null) { "Telemetry is already initialized" }
        dispatcher = TelemetryDispatcher(consentStore, sink)
    }

    internal fun setConsent(consent: TelemetryConsent): Boolean = dispatcher?.setConsent(consent) ?: false

    override fun record(event: TelemetryEvent) {
        dispatcher?.record(event)
    }
}

internal fun interface TelemetrySink {
    fun send(payload: TelemetryPayload)
    fun reconcileConsent(consent: TelemetryConsent): Boolean = true
}

internal class TelemetryDispatcher(
    private val consentStore: TelemetryConsentStore,
    private val sink: TelemetrySink?,
    private val nowMillis: () -> Long = { TimeUnit.NANOSECONDS.toMillis(System.nanoTime()) },
    worker: CoroutineDispatcher = Dispatchers.IO,
) : Telemetry {
    private class Generation {
        val queue = Channel<TelemetryEvent>(128)
        val throttles = Throttles()
    }

    private val sendLock = Any()
    // The queue itself stamps each entry with its generation; cancelling it also rejects stale producers.
    @Volatile private var active = sink?.let {
        val consent = consentStore.read()
        if (it.reconcileConsent(consent) && consent == TelemetryConsent.GRANTED) Generation() else null
    }
    private val wakeup = Channel<Unit>(Channel.CONFLATED)
    private val overflow = AtomicLong()
    internal val overflowDrops: Long get() = overflow.get()
    private val attempts = ArrayDeque<Long>(200)

    init {
        if (sink != null) CoroutineScope(worker).launch {
            for (signal in wakeup) drain(sink)
        }
    }

    override fun record(event: TelemetryEvent) {
        val generation = active ?: return
        val offered = generation.queue.trySend(event)
        if (offered.isSuccess) wakeup.trySend(Unit)
        else if (!offered.isClosed) overflow.incrementAndGet()
    }

    @Synchronized
    fun setConsent(consent: TelemetryConsent): Boolean {
        if (consent == TelemetryConsent.GRANTED) {
            if (sink == null) return false
            if (active != null) return true
        }
        val previous = active
        active = null
        previous?.queue?.cancel()
        // Only a send already admitted by the worker can be in flight; wait for it before returning.
        return synchronized(sendLock) {
            if (consent == TelemetryConsent.GRANTED) {
                if (!consentStore.write(consent) || sink?.reconcileConsent(consent) != true) return@synchronized false
                active = Generation()
                true
            } else {
                val stopped = sink?.reconcileConsent(consent) != false
                consentStore.write(consent) && stopped
            }
        }
    }

    private fun drain(sink: TelemetrySink) {
        val generation = active ?: return
        while (active === generation) {
            val event = generation.queue.tryReceive().getOrNull() ?: return
            synchronized(sendLock) {
                if (active !== generation) return
                val now = nowMillis()
                while (attempts.isNotEmpty() && now - attempts.first() >= 60 * MINUTE) attempts.removeFirst()
                if (attempts.size < 200 && generation.throttles.allow(event, now)) {
                    val payload = event.toPayload()
                    if (active !== generation) return
                    attempts.addLast(now)
                    try {
                        sink.send(payload)
                    } catch (_: Exception) {
                        log.warning("Telemetry sink failed")
                    }
                }
            }
        }
    }

    private class Throttles {
        private val covers = mutableMapOf<Pair<TelemetryEvent.CoverReason, TelemetryEvent.CoverSurface>, Long>()
        private val payments = mutableMapOf<TelemetryEvent.PaymentSource, Long>()
        private val guardFailures = mutableMapOf<Pair<TelemetryEvent.GuardOperation, TelemetryEvent.GuardFailureCode>, Long>()
        private val errors = mutableMapOf<Pair<TelemetryEvent.ErrorComponent, TelemetryEvent.ErrorCode>, Long>()
        private val suppressed = mutableMapOf<Pair<TelemetryEvent.AlertKind, TelemetryEvent.AlertResult>, Long>()

        fun allow(event: TelemetryEvent, now: Long): Boolean = when (event) {
            is TelemetryEvent.CoverShown -> covers.allow(event.reason to event.surface, now, 30_000)
            is TelemetryEvent.PaymentDetected -> payments.allow(event.source, now, 10 * MINUTE)
            is TelemetryEvent.GuardFailure -> guardFailures.allow(event.operation to event.code, now, 5 * MINUTE)
            is TelemetryEvent.Error -> errors.allow(event.component to event.code, now, 5 * MINUTE)
            is TelemetryEvent.AlertOutcome -> event.stage != TelemetryEvent.AlertStage.SUPPRESSED ||
                suppressed.allow(event.kind to event.result, now, 10 * MINUTE)
            else -> true
        }

        private fun <K> MutableMap<K, Long>.allow(key: K, now: Long, interval: Long): Boolean {
            val previous = this[key]
            if (previous != null && now - previous < interval) return false
            this[key] = now
            return true
        }
    }

    private companion object {
        const val MINUTE = 60_000L
        val log = Logger.getLogger("QuietPhone")
    }
}
