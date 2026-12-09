package com.quietphone.app

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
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

    internal val consentGranted get() = checkNotNull(dispatcher).consentGranted

    internal fun setConsent(consent: TelemetryConsent, source: TelemetryEvent.ConsentSource): Boolean =
        checkNotNull(dispatcher).setConsent(consent, source)

    override fun record(event: TelemetryEvent) {
        dispatcher?.record(event)
    }
}

internal fun interface TelemetrySink {
    fun send(payload: TelemetryPayload, isCurrent: () -> Boolean)
    fun reconcileConsent(consent: TelemetryConsent, explicitGrant: Boolean = false): Boolean = true
    fun resetAfterDenial(): Boolean = true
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

    // The queue itself stamps each entry with its generation; cancelling it also rejects stale producers.
    @Volatile private var active: Generation? = null
    private val granted = MutableStateFlow(false)
    val consentGranted = granted.asStateFlow()
    private val wakeup = Channel<Unit>(Channel.CONFLATED)
    private val overflow = AtomicLong()
    internal val overflowDrops: Long get() = overflow.get()
    private val attempts = ArrayDeque<Long>(200)

    init {
        if (sink != null) {
            val consent = consentStore.read()
            val reconciled = sink.reconcileConsent(consent)
            if (consent == TelemetryConsent.GRANTED) {
                if (reconciled) {
                    active = Generation()
                    granted.value = true
                } else {
                    revoke()
                }
            }
            CoroutineScope(worker).launch { for (signal in wakeup) drain(sink) }
        }
    }

    override fun record(event: TelemetryEvent) {
        val generation = active ?: return
        val offered = generation.queue.trySend(event)
        if (offered.isSuccess) wakeup.trySend(Unit)
        else if (!offered.isClosed) overflow.incrementAndGet()
    }

    @Synchronized
    fun setConsent(consent: TelemetryConsent, source: TelemetryEvent.ConsentSource? = null): Boolean {
        if (consent == TelemetryConsent.GRANTED) {
            if (sink == null) return false
            if (active != null) return true
            if (!consentStore.write(consent)) return false
            if (!sink.reconcileConsent(consent, explicitGrant = true)) {
                revoke()
                return false
            }
            val generation = Generation()
            // Queue the opt-in before publishing the generation so producers cannot get ahead of it.
            if (source != null) check(generation.queue.trySend(TelemetryEvent.AnalyticsEnabled(source)).isSuccess)
            active = generation
            if (source != null) wakeup.trySend(Unit)
            granted.value = true
            return true
        }
        return revoke()
    }

    private fun revoke(): Boolean {
        val previous = active
        active = null
        granted.value = false
        val saved = consentStore.write(TelemetryConsent.DENIED)
        val stopped = sink?.reconcileConsent(TelemetryConsent.DENIED) != false
        previous?.queue?.cancel()
        val reset = sink?.resetAfterDenial() != false
        return saved && stopped && reset
    }

    private fun drain(sink: TelemetrySink) {
        val generation = active ?: return
        while (active === generation) {
            val event = generation.queue.tryReceive().getOrNull() ?: return
            val now = nowMillis()
            while (attempts.isNotEmpty() && now - attempts.first() >= 60 * MINUTE) attempts.removeFirst()
            if (attempts.size < 200 && generation.throttles.allow(event, now)) {
                val payload = event.toPayload()
                // This check admits the send; revocation never waits on an admitted call.
                if (active !== generation) return
                attempts.addLast(now)
                try {
                    sink.send(payload) { active === generation }
                } catch (_: Exception) {
                    log.warning("Telemetry sink failed")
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
