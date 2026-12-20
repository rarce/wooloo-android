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

/** Non-text marks need 3:1 (WCAG 1.4.11). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class DarkContrastTest {
    @get:Rule val compose = createComposeRule()

    private fun contrast(a: Color, b: Color): Double {
        val la = a.luminance().toDouble()
        val lb = b.luminance().toDouble()
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    private fun darkScheme(): ColorScheme {
        lateinit var scheme: ColorScheme
        compose.setContent { WoolooMobileTheme(darkTheme = true) { scheme = MaterialTheme.colorScheme } }
        return compose.runOnIdle { scheme }
    }

    private fun ColorScheme.grounds() = mapOf(
        "surface" to surface,
        "surfaceContainer" to surfaceContainer,
        "surfaceContainerHigh" to surfaceContainerHigh,
        "surfaceContainerHighest" to surfaceContainerHighest,
    )

    @Test fun darkStatusMarksReachThreeToOneOnEveryGround() {
        lateinit var scheme: ColorScheme
        lateinit var status: StatusColors
        compose.setContent {
            WoolooMobileTheme(darkTheme = true) {
                scheme = MaterialTheme.colorScheme
                status = LocalStatusColors.current
            }
        }
        compose.runOnIdle {
            val marks = mapOf(
                "blocked" to status.blocked,
                "done" to status.done,
                "working" to status.working,
                "idle" to status.idle,
                "unknown" to status.unknown,
            )
            marks.forEach { (mark, color) ->
                scheme.grounds().forEach { (ground, background) ->
                    val ratio = contrast(color, background)
                    assertTrue("$mark on $ground is %.2f:1".format(ratio), ratio >= 3.0)
                }
            }
        }
    }

    @Test fun darkSecondaryTextIsReadableWhereItIsDrawn() {
        val scheme = darkScheme()
        scheme.grounds().forEach { (ground, background) ->
            // No onSurfaceVariant text sits on surfaceContainerHighest (selected switcher chips and
            // key caps use onSurface); only the non-agent chip's terminal icon does, a 3:1 mark.
            val needed = if (ground == "surfaceContainerHighest") 3.0 else 4.5
            val ratio = contrast(scheme.onSurfaceVariant, background)
            assertTrue("onSurfaceVariant on $ground is %.2f:1, needs $needed".format(ratio), ratio >= needed)
        }
    }

    @Test fun darkOutlineReachesThreeToOneOnEveryGround() {
        val scheme = darkScheme()
        scheme.grounds().forEach { (ground, background) ->
            val ratio = contrast(scheme.outline, background)
            assertTrue("outline on $ground is %.2f:1".format(ratio), ratio >= 3.0)
        }
    }
}
