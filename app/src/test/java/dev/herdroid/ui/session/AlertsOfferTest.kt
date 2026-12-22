package dev.herdroid.ui.session

import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.core.app.ActivityOptionsCompat
import dev.herdroid.connection.ConnectionStatus
import dev.herdroid.connection.UserPrompt
import dev.herdroid.data.HostProfile
import dev.herdroid.ui.backInDialog
import dev.herdroid.ui.tapOutsideDialog
import kotlinx.coroutines.CompletableDeferred
import android.Manifest
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.herdroid.data.UiPreferences
import dev.herdroid.ui.theme.WoolooMobileTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h851dp", application = android.app.Application::class)
class AlertsOfferTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val store = RuntimeEnvironment.getApplication().getSharedPreferences("alerts-offer", Context.MODE_PRIVATE)
    private val preferences = UiPreferences(store)
    private val eligible = mutableStateOf(true)

    @Before fun withoutPermission() =
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)

    private val snackbar = SnackbarHostState()

    private fun offer() = compose.setContent {
        WoolooMobileTheme {
            SnackbarHost(snackbar)
            AlertsOffer(eligible.value, preferences, snackbar)
        }
    }

    private fun requested() = shadowOf(compose.activity).lastRequestedPermission

    @Test fun onlyTurnOnAlertsOpensTheSystemRequest() {
        offer()
        compose.onNodeWithText(TITLE).assertExists()
        compose.runOnIdle { assertNull(requested()) }
        compose.onNodeWithText("Turn on alerts").performClick()
        compose.runOnIdle {
            assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), requested().requestedPermissions.toList())
        }
        compose.onNodeWithText(TITLE).assertDoesNotExist()
    }

    @Test fun notNowIsRememberedWithoutARequest() {
        offer()
        compose.onNodeWithText("Not now").performClick()
        compose.onNodeWithText(TITLE).assertDoesNotExist()
        compose.runOnIdle {
            assertNull(requested())
            assertTrue(UiPreferences(store).alertsOfferAnswered.value)
        }
    }

    @Test fun anOutsideTapLeavesTheOfferUnansweredButBackMeansNotNow() {
        offer()
        compose.tapOutsideDialog()
        compose.onNodeWithText(TITLE).assertExists()
        compose.runOnIdle { assertFalse(preferences.alertsOfferAnswered.value) }
        compose.backInDialog()
        compose.onNodeWithText(TITLE).assertDoesNotExist()
        compose.runOnIdle {
            assertTrue(preferences.alertsOfferAnswered.value)
            assertNull(requested())
        }
    }

    @Test fun aDeniedRequestSaysWhereToTurnAlertsOn() {
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                dispatchResult(requestCode, false)
            }
        }
        val owner = object : ActivityResultRegistryOwner { override val activityResultRegistry = registry }
        compose.setContent {
            WoolooMobileTheme {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                    SnackbarHost(snackbar)
                    AlertsOffer(eligible = true, preferences, snackbar)
                }
            }
        }
        compose.onNodeWithText("Turn on alerts").performClick()
        compose.onNodeWithText("Alerts are off.", substring = true).assertExists()
    }

    @Test fun onlyAConnectedRealMachineWithAnAlertOnIsOffered() {
        val machine = HostProfile(hostname = "a.example")
        val connected = ConnectionStatus.Connected
        assertTrue(offersAlerts(machine, connected, null, busy = false))
        assertTrue(offersAlerts(machine.copy(notifyWhenDone = false), connected, null, busy = false))
        assertFalse(offersAlerts(machine.copy(demo = true), connected, null, busy = false))
        assertFalse(offersAlerts(machine.copy(notifyWhenBlocked = false, notifyWhenDone = false), connected, null, busy = false))
        assertFalse(offersAlerts(machine, connected, UserPrompt.Password("a.example", CompletableDeferred()), busy = false))
        assertFalse(offersAlerts(machine, connected, null, busy = true))
        assertFalse(offersAlerts(machine, ConnectionStatus.Idle, null, busy = false))
    }

    @Test fun waitsForTheScreenAndComesBackIfItWasNotAnswered() {
        eligible.value = false
        offer()
        compose.onNodeWithText(TITLE).assertDoesNotExist()
        compose.runOnIdle { eligible.value = true }
        compose.onNodeWithText(TITLE).assertExists()
        // A connection prompt arrives.
        compose.runOnIdle { eligible.value = false }
        compose.onNodeWithText(TITLE).assertDoesNotExist()
        compose.runOnIdle { assertFalse(preferences.alertsOfferAnswered.value) }
    }

    @Test fun waitsWhileAnotherScreenIsInFront() {
        // A navigation entry stays started, not resumed, under the screen opened from it.
        val entry = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this)
        }
        entry.lifecycle.currentState = Lifecycle.State.STARTED
        compose.setContent {
            WoolooMobileTheme {
                CompositionLocalProvider(LocalLifecycleOwner provides entry) {
                    AlertsOffer(eligible = true, preferences, snackbar)
                }
            }
        }
        compose.onNodeWithText(TITLE).assertDoesNotExist()
        compose.runOnIdle { entry.lifecycle.currentState = Lifecycle.State.RESUMED }
        compose.onNodeWithText(TITLE).assertExists()
    }

    @Test fun nothingIsOfferedWithThePermission() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        offer()
        compose.onNodeWithText(TITLE).assertDoesNotExist()
    }

    private companion object {
        const val TITLE = "Know when an agent needs you?"
    }
}
