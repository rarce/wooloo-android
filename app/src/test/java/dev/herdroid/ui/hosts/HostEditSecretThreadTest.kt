package dev.herdroid.ui.hosts

import android.content.Context
import android.os.Looper
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import dev.herdroid.WoolooMobileApp
import dev.herdroid.data.AuthMethod
import dev.herdroid.data.HostProfile
import dev.herdroid.data.SecretStore
import dev.herdroid.ui.theme.WoolooMobileTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Opening a saved machine checks on IO whether a password is saved. Under Compose UI tests the
 * effect's scope is unconfined, so without pinning the effect to the main thread, the result would be
 * written to Compose state from the IO worker (the race that broke ImportKeyRetryTest; see
 * BackgroundEditThreadTest).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = WoolooMobileApp::class)
class HostEditSecretThreadTest {
    @get:Rule val compose = createComposeRule()

    @Test fun savedSecretPresenceIsWrittenOnTheMainThread() {
        val app = RuntimeEnvironment.getApplication() as WoolooMobileApp
        val host = HostProfile(id = "thread-machine", hostname = "dev.example", username = "alice", auth = AuthMethod.PASSWORD)
        app.hosts.upsert(host)
        // Presence is all the screen reads; no Keystore is needed to mark a password as saved.
        app.getSharedPreferences("herdroid_secrets", Context.MODE_PRIVATE).edit()
            .putString(SecretStore.passwordKey(host.id), "sealed").commit()

        val offMain = CopyOnWriteArrayList<String>()
        val observer = Snapshot.registerGlobalWriteObserver {
            if (Looper.myLooper() != Looper.getMainLooper()) offMain += Thread.currentThread().name
        }
        try {
            compose.setContent { WoolooMobileTheme { HostEditScreen(host.id, onDone = { _, _ -> }, onImportKey = {}) } }
            compose.waitUntilMain {
                compose.onAllNodesWithText("Password (saved — leave empty to keep)").fetchSemanticsNodes().isNotEmpty()
            }
        } finally {
            observer.dispose()
        }
        assertEquals(emptyList<String>(), offMain)
    }
}
