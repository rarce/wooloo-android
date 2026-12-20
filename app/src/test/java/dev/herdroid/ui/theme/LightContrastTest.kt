package dev.herdroid.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.max
import kotlin.math.min

/** Non-text marks need 3:1 (WCAG 1.4.11); secondary text needs 4.5:1. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class LightContrastTest {
    @get:Rule val compose = createComposeRule()

    private fun contrast(a: Color, b: Color): Double {
        val la = a.luminance().toDouble()
        val lb = b.luminance().toDouble()
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    @Test fun lightMarksAndBordersReachThreeToOneOnEveryGround() {
        lateinit var scheme: ColorScheme
        lateinit var status: StatusColors
        compose.setContent {
            WoolooMobileTheme(darkTheme = false) {
                scheme = MaterialTheme.colorScheme
                status = LocalStatusColors.current
            }
        }
        compose.runOnIdle {
            val grounds = mapOf(
                "surface" to scheme.surface,
                "surfaceContainer" to scheme.surfaceContainer,
                "surfaceContainerHigh" to scheme.surfaceContainerHigh,
                "surfaceContainerHighest" to scheme.surfaceContainerHighest,
            )
            val marks = mapOf(
                "blocked" to status.blocked,
                "done" to status.done,
                "working" to status.working,
                "idle" to status.idle,
                "unknown" to status.unknown,
                "outline" to scheme.outline,
            )
            marks.forEach { (mark, color) ->
                grounds.forEach { (ground, background) ->
                    val ratio = contrast(color, background)
                    assertTrue("$mark on $ground is %.2f:1".format(ratio), ratio >= 3.0)
                }
            }
            grounds.forEach { (ground, background) ->
                val ratio = contrast(scheme.onSurfaceVariant, background)
                assertTrue("onSurfaceVariant text on $ground is %.2f:1".format(ratio), ratio >= 4.5)
            }
        }
    }
}
