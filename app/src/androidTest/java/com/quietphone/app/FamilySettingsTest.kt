package com.quietphone.app

import android.app.Activity
import android.app.Instrumentation.ActivityResult
import android.content.Context
import android.provider.Settings
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.Intents.intended
import androidx.test.espresso.intent.Intents.intending
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.espresso.intent.matcher.IntentMatchers.isInternal
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.hamcrest.CoreMatchers.not
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Family setup, the PIN gate and every family setting, on a real phone.
 * Screens and Android dialogs the app opens are stubbed, so nothing leaves the app and nothing on the phone changes.
 */
@RunWith(AndroidJUnit4::class)
class FamilySettingsTest {
    @get:Rule val ui = createEmptyComposeRule()
    // Already granted, so "Turn on" goes straight to the VPN question.
    @get:Rule val notify: androidx.test.rule.GrantPermissionRule = androidx.test.rule.GrantPermissionRule.grant(android.Manifest.permission.POST_NOTIFICATIONS)
    private val ctx: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val store = Store(ctx)
    private var scenario: ActivityScenario<MainActivity>? = null
    private fun s(id: Int, vararg a: Any) = ctx.getString(id, *a)
    private val now get() = System.currentTimeMillis()

    @Before fun clean() {
        ctx.getSharedPreferences("quiet", Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences("alerts", Context.MODE_PRIVATE).edit().clear().commit()
        Live.running.value = false; Live.recentBlocked.value = emptyList()
        Phone.askingVpnUntil = 0; Phone.removingUntil = 0
        Intents.init()
        // Every screen outside the app (Settings, dialler, Android's own dialogs) answers "cancelled" without opening.
        intending(not(isInternal())).respondWith(ActivityResult(Activity.RESULT_CANCELED, null))
    }

    @After fun done() { Intents.release(); scenario?.close(); Live.running.value = false }

    private fun launch() { scenario = ActivityScenario.launch(MainActivity::class.java); ui.waitForIdle() }
    private fun field(label: String) = ui.onNode(hasSetTextAction() and hasText(label))
    private fun tap(text: String) = ui.onNodeWithText(text).performScrollTo().performClick().also { ui.waitForIdle() }
    private fun see(text: String) = ui.onNodeWithText(text).performScrollTo().assertIsDisplayed()
    /** The row with this title, for rows whose title also names their section. */
    private fun row(text: String) = ui.onAllNodesWithText(text).let { all ->
        (0 until all.fetchSemanticsNodes().size).map { all[it] }.last()
    }

    private fun openFamily(pin: String = "2468") {
        store.pin = Pin.create(pin)
        launch()
        tap(s(R.string.family_settings))
        field(s(R.string.pin)).performTextInput(pin)
        tap(s(R.string.open))
        ui.waitUntil(5000) { ui.onAllNodesWithText(s(R.string.checklist)).fetchSemanticsNodes().isNotEmpty() }
    }

    // ---------- setup and PIN ----------

    @Test fun firstRunSavesAHashedPinAndTheFamilyNumber() {
        launch()
        see(s(R.string.setup))
        field(s(R.string.pin_new)).performTextInput("1357")
        field(s(R.string.pin_again)).performTextInput("1357")
        field(s(R.string.family_number)).performTextInput("+821012345678")
        tap(s(R.string.save))
        assertNotEquals("1357", store.pin)
        assertTrue(Pin.matches("1357", store.pin!!))
        assertEquals("+821012345678", store.phone)
        see(s(R.string.family_settings)) // on to the home screen
    }

    @Test fun setupWillNotSaveMismatchedOrShortPins() {
        launch()
        field(s(R.string.pin_new)).performTextInput("1357")
        field(s(R.string.pin_again)).performTextInput("1358")
        see(s(R.string.pin_differs))
        ui.onNodeWithText(s(R.string.save)).performScrollTo().assertIsNotEnabled()
        field(s(R.string.pin_new)).performTextClearance(); field(s(R.string.pin_new)).performTextInput("12")
        field(s(R.string.pin_again)).performTextClearance(); field(s(R.string.pin_again)).performTextInput("12")
        ui.onNodeWithText(s(R.string.save)).performScrollTo().assertIsNotEnabled()
        assertNull(store.pin)
    }

    @Test fun familySettingsNeedThePin() {
        store.pin = Pin.create("2468")
        launch()
        assertTrue(ui.onAllNodesWithText(s(R.string.h_covers)).fetchSemanticsNodes().isEmpty())
        tap(s(R.string.family_settings))
        field(s(R.string.pin)).performTextInput("1111")
        tap(s(R.string.open))
        ui.waitUntil(5000) { ui.onAllNodesWithText(s(R.string.wrong_pin)).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(ui.onAllNodesWithText(s(R.string.h_covers)).fetchSemanticsNodes().isEmpty())
        field(s(R.string.pin)).performTextInput("2468")
        tap(s(R.string.open))
        ui.waitUntil(5000) { ui.onAllNodesWithText(s(R.string.h_covers)).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun fiveWrongTriesLockThePinEvenAgainstTheRightOne() {
        store.pin = Pin.create("2468")
        launch()
        tap(s(R.string.family_settings))
        repeat(5) {
            field(s(R.string.pin)).performTextInput("0000")
            tap(s(R.string.open))
            ui.waitUntil(5000) { ui.onAllNodes(hasText(s(R.string.wrong_pin)) or hasText(s(R.string.too_many))).fetchSemanticsNodes().isNotEmpty() }
        }
        see(s(R.string.too_many))
        assertTrue(store.lockedUntil > now + 240_000)
        field(s(R.string.pin)).performTextInput("2468")
        tap(s(R.string.open))
        ui.waitForIdle(); Thread.sleep(1500); ui.waitForIdle()
        see(s(R.string.too_many))
        assertTrue(ui.onAllNodesWithText(s(R.string.h_covers)).fetchSemanticsNodes().isEmpty())
    }

    // ---------- protection switches ----------

    @Test fun adCoverSwitchSavesAndRestores() {
        openFamily()
        assertTrue(store.coverAds)
        tap(s(R.string.h_covers)); assertFalse(store.coverAds)
        tap(s(R.string.h_covers)); assertTrue(store.coverAds)
    }

    @Test fun installLockSwitchAndFifteenMinuteWindow() {
        openFamily()
        assertTrue(store.installsLocked()); see(s(R.string.i_on))
        tap(s(R.string.h_install)); assertFalse(store.lockInstalls); assertFalse(store.installsLocked()); see(s(R.string.i_off))
        tap(s(R.string.h_install)); assertTrue(store.installsLocked()); see(s(R.string.i_on))
        tap(s(R.string.i_allow))
        assertFalse(store.installsLocked())
        assertTrue(store.installsOpenUntil in now + 14 * 60_000..now + 15 * 60_000)
        see(s(R.string.i_open))
        // Switching the lock off and on again ends the open window at once.
        tap(s(R.string.h_install)); tap(s(R.string.h_install))
        assertTrue(store.installsLocked())
    }

    @Test fun settingsProtectionSwitchAndFifteenMinuteWindow() {
        openFamily()
        assertTrue(store.settingsLocked()); see(s(R.string.set_on))
        tap(s(R.string.h_settings)); assertFalse(store.settingsLocked())
        tap(s(R.string.h_settings)); assertTrue(store.settingsLocked())
        tap(s(R.string.set_allow))
        assertFalse(store.settingsLocked())
        assertTrue(store.settingsOpenUntil in now + 14 * 60_000..now + 15 * 60_000)
        see(s(R.string.set_open))
    }

    @Test fun checklistRowsOpenSettingsForFiveMinutesOnly() {
        openFamily()
        tap(s(R.string.access))
        intended(hasAction(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        assertTrue(store.settingsOpenUntil in now + 4 * 60_000..now + 5 * 60_000)
    }

    // ---------- caretaker texts ----------

    @Test fun caretakerNumberSavesAndTextsSwitch() {
        openFamily()
        field(s(R.string.t_field)).performScrollTo().performTextInput("+82 10-1111-2222")
        tap(s(R.string.t_save))
        assertEquals("+82 10-1111-2222", store.phone)
        assertTrue(store.alertsOn)
        row(s(R.string.h_texts)).performScrollTo().performClick(); ui.waitForIdle()
        assertFalse(store.alertsOn)
        row(s(R.string.h_texts)).performScrollTo().performClick(); ui.waitForIdle()
        assertTrue(store.alertsOn)
    }

    @Test fun caretakerNumberDropsLettersAndSymbols() {
        openFamily()
        field(s(R.string.t_field)).performScrollTo().performTextInput("01O-12a3;4")
        tap(s(R.string.t_save))
        assertEquals("01-1234", store.phone)
    }

    // ---------- trust, allow and pause ----------

    @Test fun trustedAppCanBeUntrusted() {
        store.trusted = setOf("com.example.gone")
        openFamily()
        tap(s(R.string.untrust, Phone.label(ctx, "com.example.gone")))
        assertTrue(store.trusted.isEmpty())
    }

    @Test fun blockedSiteCanBeAllowedAndBlockedAgain() {
        Live.recentBlocked.value = listOf("tracker.example.com")
        openFamily()
        tap(s(R.string.allow_h, "tracker.example.com"))
        assertEquals(setOf("tracker.example.com"), store.allowed)
        tap(s(R.string.block_h, "tracker.example.com"))
        assertTrue(store.allowed.isEmpty())
    }

    @Test fun pauseAndResume() {
        Live.running.value = true
        openFamily()
        tap(s(R.string.pause))
        assertTrue(store.pausedUntil in now + 9 * 60_000..now + 10 * 60_000)
        see(s(R.string.paused10))
        tap(s(R.string.resume))
        assertEquals(0L, store.pausedUntil)
    }

    // ---------- the owner's own screen ----------

    @Test fun turnOnAsksForTheVpnWithoutOpeningSettings() {
        store.pin = Pin.create("2468")
        launch()
        tap(s(R.string.turn_on))
        ui.waitUntil(5000) { Phone.askingVpnUntil > now }
        assertEquals(0L, store.settingsOpenUntil)
        assertTrue(store.settingsLocked())
    }
}
