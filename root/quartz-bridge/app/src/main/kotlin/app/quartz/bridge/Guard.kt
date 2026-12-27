package app.quartz.bridge

import android.os.Handler
import java.io.File

/**
 * Keeps a hook that crashes its process from crashing it again. A marker file exists only around
 * risky moments; finding it at start, written in the same boot, means the last run died there. The
 * feature then stays off until the phone reboots, so a crash can never become a loop.
 */
class Guard(private val marker: File, private val bootId: String, private val worker: Handler?) {
    private var armed = false
    private val disarm = Runnable { quietly(::release) }

    fun crashedThisBoot() = marker.exists() && marker.readText() == bootId

    /** Throws when the marker can't be written, and then nothing risky may follow. */
    @Synchronized
    fun arm() {
        if (!armed) marker.writeText(bootId)
        armed = true
        worker?.removeCallbacks(disarm)
        worker?.postDelayed(disarm, STABLE_MILLIS)
    }

    @Synchronized
    fun release() {
        armed = false
        marker.delete()
    }

    companion object {
        private const val STABLE_MILLIS = 120_000L

        fun bootId() = File("/proc/sys/kernel/random/boot_id").readText().trim()
    }
}

/** For code on threads of Android's own processes, where anything thrown would end the process. */
inline fun quietly(action: () -> Unit) {
    try {
        action()
    } catch (_: Throwable) {
    }
}
