package dev.herdroid.ui

import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Says where a test that never settles is looping, and ends it before it fills the heap. Under legacy graphics
 * Robolectric keeps every text it lays out, so an endless layout loop runs out of memory and breaks the tests
 * after it, and that error's stack is too short to name the loop.
 *
 * The samples go to stderr, which the test report keeps. Compose's own limit then fails a test that never gets
 * idle; a loop outside that wait is stopped. Goes outside the compose rule (a lower `order`).
 */
internal class StuckTestReport : TestRule {
    override fun apply(base: Statement, description: Description) = object : Statement() {
        override fun evaluate() {
            val test = Thread.currentThread()
            val finished = CountDownLatch(1)
            val watcher = Thread {
                if (finished.await(8, TimeUnit.SECONDS)) return@Thread
                repeat(6) { sample ->
                    System.err.println("${description.displayName} is stuck, sample ${sample + 1}:\n${stackOf(test)}")
                    if (finished.await(1, TimeUnit.SECONDS)) return@Thread
                }
                if (finished.await(16, TimeUnit.SECONDS)) return@Thread
                // Not reachable through an interrupt: nothing in such a loop waits. Tests run on JDK 17, which still has it.
                runCatching { Thread::class.java.getMethod("stop").invoke(test) }
                    .onFailure { System.err.println("Could not stop the test: $it") }
            }
            idleLimit(20)
            watcher.isDaemon = true
            watcher.start()
            try { base.evaluate() } finally {
                finished.countDown()
                watcher.join()
                idleLimit(60)
            }
        }
    }

    /** Without the generated frames, which otherwise hide most of the stack. */
    private fun stackOf(thread: Thread) = thread.stackTrace
        .filterNot { it.className.startsWith("java.lang.invoke.") || it.className.startsWith("jdk.internal.") }
        .joinToString("\n") { "    at $it" }

    /** Compose waits for Espresso's limit, 60 seconds by default. Espresso is only on the runtime classpath here. */
    private fun idleLimit(seconds: Long) {
        Class.forName("androidx.test.espresso.IdlingPolicies")
            .getMethod("setMasterPolicyTimeout", Long::class.javaPrimitiveType, TimeUnit::class.java)
            .invoke(null, seconds, TimeUnit.SECONDS)
    }
}
