package dev.herdroid.ui

import org.junit.Assume.assumeFalse
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Temporary, until the endless layout loop in the key forms is found: says where a test that never settles is
 * looping, and ends it. Under legacy graphics Robolectric keeps every text it lays out for the life of the JVM, so
 * such a loop runs out of memory and breaks the tests after it, and that error's stack is too short to name the loop.
 *
 * The samples go to stderr, which the test report keeps. Compose's own limit then fails a test that never gets
 * idle; a loop outside that wait is stopped. Goes outside the compose rule (a lower `order`).
 */
class StuckTestReport : TestRule {
    /** Call before showing anything: what a stuck test left in memory is never freed, so only one may run. */
    fun skipAfterAStuckTest() = assumeFalse("Skipped: an earlier test got stuck in a layout loop, see its samples", stuck)

    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            val test = Thread.currentThread()
            val finished = CountDownLatch(1)
            // Taken by the test when it ends or by the watcher to stop it, so a test that ended is never stopped.
            val ended = AtomicBoolean()
            val watcher = Thread {
                if (finished.await(4, TimeUnit.SECONDS)) return@Thread
                repeat(6) { sample ->
                    System.err.println("${description.displayName} is stuck, sample ${sample + 1}:\n${stackOf(test)}")
                    if (finished.await(1, TimeUnit.SECONDS)) return@Thread
                }
                if (finished.await(5, TimeUnit.SECONDS)) return@Thread
                if (!ended.compareAndSet(false, true)) return@Thread
                stuck = true
                // From here and before the stop, which can land anywhere in the test's own cleanup.
                idleLimit(DEFAULT_IDLE_SECONDS)
                // Not reachable through an interrupt: nothing in such a loop waits. Tests run on JDK 17, which still has it.
                runCatching { Thread::class.java.getMethod("stop").invoke(test) }
                    .onFailure { System.err.println("Could not stop the test: $it") }
            }
            watcher.isDaemon = true
            idleLimit(8)
            watcher.start()
            try {
                base.evaluate()
            } catch (failure: Throwable) {
                if (generateSequence(failure) { it.cause }.take(10)
                        .any { it is OutOfMemoryError || it.javaClass.simpleName == "AppNotIdleException" }) stuck = true
                throw failure
            } finally {
                if (ended.compareAndSet(false, true)) idleLimit(DEFAULT_IDLE_SECONDS)
                finished.countDown()
                watcher.join()
            }
        }
    }

    /** Without the generated frames, which otherwise hide most of the stack. */
    private fun stackOf(thread: Thread) = thread.stackTrace
        .filterNot { it.className.startsWith("java.lang.invoke.") || it.className.startsWith("jdk.internal.") }
        .joinToString("\n") { "    at $it" }

    /** How long Compose waits to get idle: Espresso's limit. Espresso is only on the runtime classpath here. */
    private fun idleLimit(seconds: Long) {
        Class.forName("androidx.test.espresso.IdlingPolicies")
            .getMethod("setMasterPolicyTimeout", Long::class.javaPrimitiveType, TimeUnit::class.java)
            .invoke(null, seconds, TimeUnit.SECONDS)
    }

    private companion object {
        const val DEFAULT_IDLE_SECONDS = 60L

        /** Robolectric loads this class once per graphics mode, as it does its text registry, so each has its own. */
        @Volatile var stuck = false
    }
}
