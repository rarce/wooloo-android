package dev.herdroid.ui

import org.junit.rules.ExternalResource

/**
 * Gives a dialog's window the size it asks for, as Android does. By default Robolectric 4.15 gives it the whole
 * screen, so every layout measures the dialog at two widths; a text field in it writes its layout state each time,
 * which asks for another layout, and the test never gets idle. Goes outside the compose rule (a lower `order`).
 */
class RealDialogSize : ExternalResource() {
    private var previous: String? = null

    override fun before() { previous = System.setProperty(PROPERTY, "true") }

    override fun after() {
        previous?.let { System.setProperty(PROPERTY, it) } ?: System.clearProperty(PROPERTY)
    }

    private companion object { const val PROPERTY = "robolectric.windowManager.useRequestedSize" }
}
