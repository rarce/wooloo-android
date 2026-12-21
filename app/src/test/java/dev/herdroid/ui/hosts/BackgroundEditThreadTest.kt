package dev.herdroid.ui.hosts

import android.os.Looper
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.junit4.createComposeRule
import kotlinx.coroutines.CoroutineScope
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A composition's own scope is not always on the main thread: under Compose UI tests it is unconfined,
 * so code after `withContext(Dispatchers.IO)` used to continue on the IO worker. There it wrote `busy`
 * and `error` and sent snapshot apply notifications, which let the Recomposer recompose and apply
 * (BackHandler's SideEffect included) off the main thread while the main thread was handling focus and
 * the keyboard. That corrupted the slot table: Compose never went idle and disposing it threw
 * ArrayIndexOutOfBoundsException (ImportKeyRetryTest on CI).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackgroundEditThreadTest {
    @get:Rule val compose = createComposeRule()

    @Test fun completionAndStateChangesStayOnTheMainThreadEvenFromAnUnconfinedCompositionScope() {
        lateinit var scope: CoroutineScope
        val edit = BackgroundEdit()
        compose.setContent { scope = rememberCoroutineScope() }
        val seen = CopyOnWriteArrayList<String>()
        fun where() = if (Looper.myLooper() == Looper.getMainLooper()) "main" else Thread.currentThread().name

        compose.runOnUiThread {
            edit.submit(scope, "failed", work = { "ok" }, success = { seen += "success:${where()}" })
        }
        compose.waitUntilMain { !edit.busy }
        compose.runOnUiThread {
            edit.submit(scope, "failed", work = { throw IOException("x") }, success = { seen += "unexpected" })
        }
        compose.waitUntilMain { !edit.busy }
        compose.runOnIdle { assertEquals("failed", edit.error) }
        assertEquals(listOf("success:main"), seen)
    }
}
