package dev.herdroid

import android.content.res.Configuration
import android.os.Looper
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The activity handles rotation and light/dark itself. The system bars' icons must follow the
 * theme on a light/dark switch, but a rotation must not undo what a screen set for itself (the
 * always-dark terminal's light icons): that gave dark icons on the dark terminal in light mode.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = WoolooMobileApp::class, qualifiers = "port-notnight")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SystemBarsRotationTest {
    private val launched = mutableListOf<ActivityController<MainActivity>>()

    private fun launch() = Robolectric.buildActivity(MainActivity::class.java).also(launched::add).setup()

    /** Left open, Compose keeps recomposing for it: it then holds on to what every later test in this JVM shows. */
    @After fun tearDown() {
        launched.forEach { it.pause().stop().destroy() }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun ActivityController<MainActivity>.bars(): WindowInsetsControllerCompat =
        get().window.let { WindowCompat.getInsetsController(it, it.decorView) }

    private fun ActivityController<MainActivity>.change(edit: Configuration.() -> Unit) {
        configurationChange(Configuration(get().resources.configuration).apply(edit))
    }

    private fun Configuration.rotate() {
        val landscape = orientation != Configuration.ORIENTATION_LANDSCAPE
        orientation = if (landscape) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
        val width = screenWidthDp
        screenWidthDp = screenHeightDp
        screenHeightDp = width
    }

    private fun Configuration.night(on: Boolean) {
        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
            (if (on) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
    }

    @Test fun rotationKeepsTheIconsAScreenSetForItself() {
        val activity = launch()
        assertTrue("light theme: dark icons", activity.bars().isAppearanceLightStatusBars)
        // What the terminal does in light mode: light icons over its dark ground.
        activity.bars().isAppearanceLightStatusBars = false
        activity.bars().isAppearanceLightNavigationBars = false
        activity.change { rotate() }
        assertFalse("rotation put dark status icons over the terminal", activity.bars().isAppearanceLightStatusBars)
        assertFalse("rotation put dark navigation icons over the terminal", activity.bars().isAppearanceLightNavigationBars)
        activity.change { rotate() }
        assertFalse(activity.bars().isAppearanceLightStatusBars)
    }

    @Test fun lightAndDarkSwitchesStillFollowTheThemeAcrossRotations() {
        val activity = launch()
        assertTrue(activity.bars().isAppearanceLightStatusBars)
        activity.change { night(true) }
        assertFalse("dark theme: light icons", activity.bars().isAppearanceLightStatusBars)
        assertFalse(activity.bars().isAppearanceLightNavigationBars)
        activity.change { rotate() }
        assertFalse("still light icons after rotating in dark", activity.bars().isAppearanceLightStatusBars)
        activity.change { night(false) }
        assertTrue("light theme again: dark icons", activity.bars().isAppearanceLightStatusBars)
        activity.change { rotate() }
        assertTrue("still dark icons after rotating back in light", activity.bars().isAppearanceLightStatusBars)
    }
}
