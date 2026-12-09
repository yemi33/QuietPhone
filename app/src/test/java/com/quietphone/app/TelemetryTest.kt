package com.quietphone.app

import android.content.SharedPreferences
import com.quietphone.app.TelemetryEvent.*
import kotlinx.coroutines.CoroutineDispatcher
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.coroutines.CoroutineContext

class TelemetryTest {
    private val foreground = AppState(AppVisibility.FOREGROUND)
    private val background = AppState(AppVisibility.BACKGROUND)

    @Test fun onlyAnActiveGrantCollectsAndRegrantDoesNotReplay() {
        val f = Fixture()
        f.dispatcher.record(foreground)
        f.consent(TelemetryConsent.DENIED)
        f.dispatcher.record(foreground)
        f.consent(TelemetryConsent.GRANTED)
        f.recordAndDrain(background)
        f.dispatcher.record(foreground)
        f.consent(TelemetryConsent.DENIED)
        f.dispatcher.record(foreground)
        f.consent(TelemetryConsent.GRANTED)
        f.recordAndDrain(background)
        assertEquals(listOf(background, background).map { it.toPayload() }, f.received)
        assertEquals(0L, f.dispatcher.overflowDrops)
    }

    @Test fun disabledBackendDoesNotBufferOrGrantEvenWithStoredConsent() {
        val disk = TestDisk()
        Fixture(disk).consent(TelemetryConsent.GRANTED)
        val f = Fixture(disk, enabled = false)
        repeat(129) { f.dispatcher.record(foreground) }
        assertFalse(f.dispatcher.setConsent(TelemetryConsent.GRANTED))
        f.worker.drain()
        assertTrue(f.received.isEmpty())
        assertEquals(0L, f.dispatcher.overflowDrops)
        f.consent(TelemetryConsent.DENIED)
        val restarted = Fixture(disk)
        restarted.recordAndDrain(foreground)
        assertTrue(restarted.received.isEmpty())
    }

    @Test fun restartUsesOnlyCurrentValidConsentAndNeverRestoresQueuedEvents() {
        val disk = TestDisk()
        val original = Fixture(disk)
        original.consent(TelemetryConsent.GRANTED)
        original.dispatcher.record(foreground)

        val restarted = Fixture(disk)
        restarted.recordAndDrain(background)
        assertEquals(listOf(background.toPayload()), restarted.received)
        restarted.consent(TelemetryConsent.DENIED)
        val denied = Fixture(disk)
        denied.recordAndDrain(foreground)
        assertTrue(denied.received.isEmpty())

        for (invalid in listOf(
            mapOf("consent" to "granted"),
            mapOf("consent" to "granted", "disclosure_version" to TelemetryConsentStore.DISCLOSURE_VERSION - 1),
            mapOf("consent" to "granted", "disclosure_version" to "1"),
            mapOf("consent" to "not_a_choice", "disclosure_version" to TelemetryConsentStore.DISCLOSURE_VERSION),
        )) {
            val stale = Fixture(TestDisk(invalid))
            stale.recordAndDrain(foreground)
            assertTrue(stale.received.isEmpty())
        }
    }

    @Test fun failedConsentPersistenceDoesNotOpenOrKeepTheGate() {
        val disk = TestDisk()
        val f = Fixture(disk)
        disk.commits.addLast(false)
        assertFalse(f.dispatcher.setConsent(TelemetryConsent.GRANTED))
        f.recordAndDrain(foreground)
        assertTrue(f.received.isEmpty())
        assertEquals(TelemetryConsent.UNKNOWN, f.store.read())

        f.consent(TelemetryConsent.GRANTED)
        f.dispatcher.record(foreground)
        disk.commits.addLast(false)
        assertFalse(f.dispatcher.setConsent(TelemetryConsent.DENIED))
        f.recordAndDrain(foreground)
        assertTrue(f.received.isEmpty())
        val restarted = Fixture(disk)
        restarted.recordAndDrain(foreground)
        assertTrue(restarted.received.isEmpty())
    }

    @Test fun backendReconcilesColdStartAndOnlyEnablesAfterADurableGrant() {
        val states = mutableListOf<Pair<TelemetryConsent, TelemetryConsent>>()
        val disk = TestDisk()
        val reconcile = { requested: TelemetryConsent ->
            states.add(requested to TelemetryConsentStore(disk.open()).read())
            true
        }
        val f = Fixture(disk, reconcile = reconcile)
        assertEquals(listOf(TelemetryConsent.UNKNOWN to TelemetryConsent.UNKNOWN), states)

        disk.commits.addLast(false)
        assertFalse(f.dispatcher.setConsent(TelemetryConsent.GRANTED))
        assertEquals(1, states.size)
        f.consent(TelemetryConsent.GRANTED)
        assertEquals(TelemetryConsent.GRANTED to TelemetryConsent.GRANTED, states.last())

        val restarted = Fixture(disk, reconcile = reconcile)
        assertEquals(3, states.size)
        assertEquals(TelemetryConsent.GRANTED to TelemetryConsent.GRANTED, states.last())
        restarted.dispatcher.record(foreground)
        restarted.consent(TelemetryConsent.DENIED)
        assertEquals(TelemetryConsent.DENIED to TelemetryConsent.DENIED, states.last())
        restarted.worker.drain()
        assertTrue(restarted.received.isEmpty())
    }

    @Test fun failedBackendActivationDoesNotOpenTheGate() {
        val disk = TestDisk()
        Fixture(disk).consent(TelemetryConsent.GRANTED)
        val f = Fixture(disk, reconcile = { it != TelemetryConsent.GRANTED })
        assertFalse(f.dispatcher.setConsent(TelemetryConsent.GRANTED))
        assertEquals(TelemetryConsent.DENIED, f.store.read())
        f.recordAndDrain(foreground)
        assertTrue(f.received.isEmpty())
    }

    @Test fun explicitGrantsEmitOnceAfterActivationAndNeverReplayRevokedData() {
        val disk = TestDisk()
        val store = TelemetryConsentStore(disk.open())
        val calls = mutableListOf<String>()
        val events = mutableListOf<TelemetryPayload>()
        val worker = ManualWorker()
        val sink = object : TelemetrySink {
            override fun reconcileConsent(consent: TelemetryConsent, explicitGrant: Boolean): Boolean {
                if (consent != TelemetryConsent.UNKNOWN) assertEquals(consent, store.read())
                calls += if (explicitGrant) "grant" else consent.name.lowercase()
                return true
            }

            override fun resetAfterDenial(): Boolean {
                calls += "reset"
                return true
            }

            override fun send(payload: TelemetryPayload, isCurrent: () -> Boolean) {
                assertTrue(isCurrent())
                calls += "send"
                events += payload
            }
        }
        val dispatcher = TelemetryDispatcher(store, sink, worker = worker)

        dispatcher.record(foreground)
        assertTrue(dispatcher.setConsent(TelemetryConsent.GRANTED, ConsentSource.SETUP))
        assertTrue(dispatcher.setConsent(TelemetryConsent.GRANTED, ConsentSource.FAMILY))
        worker.drain()
        dispatcher.record(background) // Queued, then revoked before the worker runs.
        assertTrue(dispatcher.setConsent(TelemetryConsent.DENIED, ConsentSource.PRIVACY))
        dispatcher.record(foreground)
        val restarted = TelemetryDispatcher(store, sink, worker = worker)
        restarted.record(background)
        worker.drain()
        assertTrue(restarted.setConsent(TelemetryConsent.GRANTED, ConsentSource.PRIVACY))
        worker.drain()

        assertEquals(listOf("unknown", "grant", "send", "denied", "reset", "denied", "grant", "send"), calls)
        assertEquals(
            listOf("setup", "privacy").map { TelemetryPayload("qp_analytics_enabled", mapOf("source" to it), mapOf("schema_version" to 1)) },
            events,
        )
    }

    @Test fun fullQueueDropsNewEventsWithoutEvictingAcceptedEvents() {
        val f = Fixture()
        f.consent(TelemetryConsent.GRANTED)
        repeat(128) { f.dispatcher.record(foreground) }
        repeat(3) { f.dispatcher.record(background) }
        assertEquals(3L, f.dispatcher.overflowDrops)
        assertTrue(f.received.isEmpty())
        f.worker.drain()
        assertEquals(List(128) { foreground.toPayload() }, f.received)
        f.recordAndDrain(background)
        assertEquals(background.toPayload(), f.received.last())
    }

    @Test fun sinkFailureDoesNotEscapeOrStopTheWorker() {
        val f = Fixture()
        f.consent(TelemetryConsent.GRANTED)
        f.failNextSend = true
        f.recordAndDrain(foreground, background)
        assertEquals(listOf(background.toPayload()), f.received)
        assertEquals(0L, f.dispatcher.overflowDrops)
    }

    @Test fun concurrentOffersDuringRevocationAreDroppedWithoutWaitingForPersistence() {
        val disk = TestDisk()
        val f = Fixture(disk)
        f.consent(TelemetryConsent.GRANTED)
        f.dispatcher.record(foreground)
        val committing = CountDownLatch(1)
        val finishCommit = CountDownLatch(1)
        disk.beforeCommit = {
            committing.countDown()
            await(finishCommit)
        }
        val revoke = onThread { f.dispatcher.setConsent(TelemetryConsent.DENIED) }
        try {
            await(committing)
            onThread { repeat(129) { f.dispatcher.record(foreground) } }.get(5, TimeUnit.SECONDS)
            f.worker.drain()
            assertTrue(f.received.isEmpty())
            assertEquals(0L, f.dispatcher.overflowDrops)
        } finally {
            finishCommit.countDown()
        }
        assertTrue(revoke.get(5, TimeUnit.SECONDS))
        disk.beforeCommit = {}
        f.consent(TelemetryConsent.GRANTED)
        f.recordAndDrain(background)
        assertEquals(listOf(background.toPayload()), f.received)
    }

    @Test fun revocationPersistsAndDropsQueuedEventsWhileASendIsInFlight() {
        val f = Fixture()
        f.consent(TelemetryConsent.GRANTED)
        val sending = CountDownLatch(1)
        val finishSend = CountDownLatch(1)
        f.beforeSend = {
            sending.countDown()
            finishSend.await()
        }
        f.dispatcher.record(foreground)
        f.dispatcher.record(background)
        val drain = onThread(f.worker::drain)
        try {
            await(sending)
            val revoke = onThread { f.dispatcher.setConsent(TelemetryConsent.DENIED) }
            assertTrue(revoke.get(5, TimeUnit.SECONDS))
            f.dispatcher.record(background)

            val restarted = Fixture(f.disk)
            assertEquals(TelemetryConsent.DENIED, restarted.store.read())
            restarted.recordAndDrain(foreground)
            assertTrue(restarted.received.isEmpty())
        } finally {
            finishSend.countDown()
        }
        drain.get(5, TimeUnit.SECONDS)
        assertEquals(listOf(foreground.toPayload()), f.received)
    }

    @Test fun workerThrottlesOnlyMatchingKeysUntilEachIntervalExpires() {
        val f = Fixture()
        f.consent(TelemetryConsent.GRANTED)
        val cover = CoverShown(CoverReason.AD, CoverSurface.SHIELD, CountBucket.ONE)
        val payment = PaymentDetected(PaymentSource.BILLING)
        val failure = GuardFailure(GuardOperation.OVERLAY_ADD, true, GuardFailureCode.PERMISSION)
        val error = TelemetryEvent.Error(ErrorComponent.VPN, ErrorCode.UNAVAILABLE)
        val suppressed = AlertOutcome(AlertKind.PAYMENT, AlertStage.SUPPRESSED, AlertResult.COOLDOWN)
        val unrestricted = AlertOutcome(AlertKind.PAYMENT, AlertStage.RESULT, AlertResult.COOLDOWN)
        val events = arrayOf(cover, payment, failure, error, suppressed)
        val distinct = arrayOf(
            cover.copy(surface = CoverSurface.PATCH), cover.copy(reason = CoverReason.SETTINGS),
            payment.copy(source = PaymentSource.CARD_FORM),
            failure.copy(code = GuardFailureCode.WINDOW_UNAVAILABLE), failure.copy(operation = GuardOperation.SCAN),
            error.copy(component = ErrorComponent.CLEANUP),
            suppressed.copy(kind = AlertKind.AD), suppressed.copy(result = AlertResult.OFF),
            unrestricted, unrestricted,
        )
        f.recordAndDrain(*events, *distinct)
        assertEquals((events.toList() + distinct).map { it.toPayload() }, f.received)
        f.received.clear()

        f.now = 29_999
        f.recordAndDrain(cover.copy(count = CountBucket.TWO_FIVE), failure.copy(recoverable = false), *events)
        assertTrue(f.received.isEmpty())
        f.now = 30_000
        f.recordAndDrain(*events)
        f.now = 299_999
        f.recordAndDrain(failure, error, payment, suppressed)
        assertEquals(listOf(cover.toPayload()), f.received)
        f.now = 300_000
        f.recordAndDrain(failure, error, payment, suppressed)
        f.now = 599_999
        f.recordAndDrain(payment, suppressed)
        assertEquals(listOf(cover, failure, error).map { it.toPayload() }, f.received)
        f.now = 600_000
        f.recordAndDrain(payment, suppressed)
        assertEquals(listOf(cover, failure, error, payment, suppressed).map { it.toPayload() }, f.received)

        f.received.clear()
        f.consent(TelemetryConsent.DENIED)
        f.consent(TelemetryConsent.GRANTED)
        f.recordAndDrain(payment, suppressed)
        assertEquals(listOf(payment, suppressed).map { it.toPayload() }, f.received)
    }

    @Test fun globalCeilingRollsAcrossTheHourAndSurvivesRegrantButNotProcessRestart() {
        val f = Fixture()
        f.consent(TelemetryConsent.GRANTED)
        repeat(100) { f.dispatcher.record(foreground) }
        f.worker.drain()
        f.now = 1_000
        repeat(101) { f.dispatcher.record(foreground) }
        f.worker.drain()
        f.consent(TelemetryConsent.DENIED)
        f.consent(TelemetryConsent.GRANTED)
        f.now = 3_599_999
        f.recordAndDrain(background)
        assertEquals(List(200) { foreground.toPayload() }, f.received)
        assertEquals(0L, f.dispatcher.overflowDrops)
        f.now = 3_600_000
        repeat(101) { f.dispatcher.record(background) }
        f.worker.drain()
        assertEquals(List(100) { background.toPayload() }, f.received.drop(200))

        val restarted = Fixture(f.disk)
        restarted.recordAndDrain(background)
        assertEquals(listOf(background.toPayload()), restarted.received)
    }

    private class Fixture(
        val disk: TestDisk = TestDisk(),
        enabled: Boolean = true,
        reconcile: (TelemetryConsent) -> Boolean = { true },
    ) {
        var now = 0L
        var failNextSend = false
        var beforeSend: () -> Unit = {}
        val received = mutableListOf<TelemetryPayload>()
        val worker = ManualWorker()
        val store = TelemetryConsentStore(disk.open())
        private val sink = object : TelemetrySink {
            override fun reconcileConsent(consent: TelemetryConsent, explicitGrant: Boolean) = reconcile(consent)

            override fun send(payload: TelemetryPayload, isCurrent: () -> Boolean) {
                if (!isCurrent()) return
                beforeSend()
                if (failNextSend) {
                    failNextSend = false
                    throw IllegalStateException("Test sink error")
                }
                received.add(payload)
            }
        }
        val dispatcher = TelemetryDispatcher(store, sink.takeIf { enabled }, { now }, worker)

        fun consent(consent: TelemetryConsent) = assertTrue(dispatcher.setConsent(consent))

        fun recordAndDrain(vararg events: TelemetryEvent) {
            events.forEach(dispatcher::record)
            worker.drain()
        }
    }

    private class ManualWorker : CoroutineDispatcher() {
        private val work = ConcurrentLinkedQueue<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            work.add(block)
        }

        fun drain() {
            while (true) (work.poll() ?: return).run()
        }
    }

    private class TestDisk(initial: Map<String, Any> = emptyMap()) {
        private var durable = initial.toMap()
        val commits = ArrayDeque<Boolean>()
        var beforeCommit: () -> Unit = {}

        fun open(): SharedPreferences {
            val memory = durable.toMutableMap()
            return proxy<SharedPreferences> { method, _ ->
                when (method) {
                    "getAll" -> memory.toMap()
                    "edit" -> {
                        val updates = mutableMapOf<String, Any?>()
                        lateinit var editor: SharedPreferences.Editor
                        editor = proxy { operation, args ->
                            when (operation) {
                                "putInt", "putString" -> editor.also { updates[args[0] as String] = args[1] }
                                "remove" -> editor.also { updates[args[0] as String] = null }
                                "commit" -> {
                                    for ((key, value) in updates) {
                                        if (value == null) memory.remove(key) else memory[key] = value
                                    }
                                    beforeCommit()
                                    val success = commits.removeFirstOrNull() ?: true
                                    if (success) durable = memory.toMap()
                                    success
                                }
                                else -> error("Unexpected editor operation: $operation")
                            }
                        }
                        editor
                    }
                    else -> error("Unexpected preferences operation: $method")
                }
            }
        }

        private inline fun <reified T : Any> proxy(crossinline handle: (String, Array<out Any>) -> Any?): T {
            val proxy = Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
                handle(method.name, args.orEmpty())
            }
            return requireNotNull(T::class.java.cast(proxy))
        }
    }

    private fun await(latch: CountDownLatch) = assertTrue(latch.await(5, TimeUnit.SECONDS))

    private fun <T> onThread(action: () -> T): FutureTask<T> = FutureTask(action).also { task ->
        thread(isDaemon = true) { task.run() }
    }
}
