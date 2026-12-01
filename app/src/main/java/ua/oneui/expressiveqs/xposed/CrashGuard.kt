package ua.oneui.expressiveqs.xposed

import java.util.concurrent.atomic.AtomicInteger

object CrashGuard {

    private const val MAX_ERRORS_PER_GROUP = 8
    private val errorCounts = mutableMapOf<String, AtomicInteger>()

    fun runSafely(group: String, block: () -> Unit) {
        val counter = synchronized(errorCounts) {
            errorCounts.getOrPut(group) { AtomicInteger(0) }
        }
        if (counter.get() >= MAX_ERRORS_PER_GROUP) return

        try {
            block()
        } catch (t: Throwable) {
            val count = counter.incrementAndGet()
            Api102Runtime.error("$group (#$count)", t)
            if (count == MAX_ERRORS_PER_GROUP) {
                Api102Runtime.log("CrashGuard muted '$group' after $count errors.")
            }
        }
    }
}
