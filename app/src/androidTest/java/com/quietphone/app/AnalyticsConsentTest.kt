package com.quietphone.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AnalyticsConsentTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val store = Store(context)
    private val consent = TelemetryConsentStore.open(context)
    private val consentPrefs = context.getSharedPreferences("quiet_telemetry_consent", 0)
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before fun clean() {
        assertTrue(ProcessTelemetry.setConsent(TelemetryConsent.DENIED, TelemetryEvent.ConsentSource.PRIVACY))
        // Represent a fresh install, or an upgrade with protection settings but no analytics choice.
        assertTrue(consentPrefs.edit().clear().commit())
        assertTrue(context.getSharedPreferences("quiet", 0).edit().clear().commit())
        FamilyTrip.until = 0
    }

    @After fun close() {
        scenario?.close()
        assertTrue(ProcessTelemetry.setConsent(TelemetryConsent.DENIED, TelemetryEvent.ConsentSource.PRIVACY))
        assertTrue(consentPrefs.edit().clear().commit())
    }

    @Test fun upgradeDefaultsOffAndHomePrivacyNeedsNoPin() {
        store.pin = Pin.create("2468")
        launch()
        tap(R.string.privacy)
        assertEquals(TelemetryConsent.UNKNOWN, consent.read())
        toggle().assertIsOff()
        if (BuildConfig.QP_ANALYTICS) {
            toggle().assertIsEnabled()
            toggle().performClick()
            see(R.string.analytics_decline)
            see(R.string.analytics_accept)
            choose(R.string.analytics_decline)
            waitForConsent(TelemetryConsent.DENIED)
            toggle().assertIsOff()
        } else {
            toggle().assertIsNotEnabled()
            see(R.string.analytics_unavailable)
            assertFalse(ProcessTelemetry.setConsent(TelemetryConsent.GRANTED, TelemetryEvent.ConsentSource.PRIVACY))
            assertEquals(TelemetryConsent.UNKNOWN, consent.read())
        }
        assertEquals(0L, store.settingsOpenUntil)
        assertEquals(0L, FamilyTrip.until)
    }

    @Test fun setupDeclineLeavesProtectionAlone() {
        launch()
        field(R.string.pin_new).performTextInput("2468")
        field(R.string.pin_again).performTextInput("2468")
        tap(R.string.save)
        if (BuildConfig.QP_ANALYTICS) {
            see(R.string.analytics_accept)
            see(R.string.analytics_decline)
            choose(R.string.analytics_decline)
            waitForConsent(TelemetryConsent.DENIED)
        }
        ui.onNodeWithText(s(R.string.turn_on)).performScrollTo().assertIsDisplayed()
        assertTrue(store.coverAds)
        assertTrue(store.installsLocked())
        assertTrue(store.settingsLocked())
        tap(R.string.privacy)
        toggle().assertIsOff()
    }

    @Test fun familyGrantCanBeRevokedWithoutPinAndStaysOffOnRelaunch() {
        assumeTrue("Requires a development analytics build", BuildConfig.QP_ANALYTICS)
        store.pin = Pin.create("2468")
        launch()
        tap(R.string.family_settings)
        field(R.string.pin).performTextInput("2468")
        tap(R.string.open)
        ui.waitUntil(5000) { ui.onAllNodesWithText(s(R.string.checklist)).fetchSemanticsNodes().isNotEmpty() }
        toggle().performScrollTo().performClick()
        choose(R.string.analytics_accept)
        waitForConsent(TelemetryConsent.GRANTED)
        toggle().assertIsOn()
        assertEquals(0L, store.settingsOpenUntil)
        assertEquals(0L, FamilyTrip.until)

        tap(R.string.back)
        tap(R.string.privacy)
        toggle().assertIsOn().performClick()
        waitForConsent(TelemetryConsent.DENIED)
        toggle().assertIsOff()
        scenario?.close()
        launch()
        tap(R.string.privacy)
        toggle().assertIsOff()
        assertEquals(TelemetryConsent.DENIED, consent.read())
    }

    private fun launch() { scenario = ActivityScenario.launch(MainActivity::class.java); ui.waitForIdle() }
    private fun s(id: Int) = context.getString(id)
    private fun field(label: Int) = ui.onNode(hasSetTextAction() and hasText(s(label)))
    private fun toggle() = ui.onNode(hasText(s(R.string.analytics_title)) and isToggleable())
    private fun tap(id: Int) = ui.onNodeWithText(s(id)).performScrollTo().performClick()
    private fun choose(id: Int) = ui.onNodeWithText(s(id)).performClick()
    private fun see(id: Int) = ui.onNodeWithText(s(id)).assertIsDisplayed()
    private fun waitForConsent(expected: TelemetryConsent) {
        ui.waitUntil(5000) {
            consent.read() == expected && ProcessTelemetry.consentGranted.value == (expected == TelemetryConsent.GRANTED) &&
                ui.onAllNodesWithText(s(R.string.analytics_accept)).fetchSemanticsNodes().isEmpty()
        }
    }
}
