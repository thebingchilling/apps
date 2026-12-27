package app.quartz.bridge

import android.location.Location
import android.os.Parcel
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable

/**
 * Removes the mock mark from a location as it leaves the system process for an app. Android itself
 * still sees the mark, and so never feeds a mocked position to the satellite receiver.
 */
class MockMarkHook(private val guard: Guard) : XposedInterface.Hooker {
    val target: Executable =
        Location::class.java.getMethod("writeToParcel", Parcel::class.java, Int::class.java)

    @Volatile
    private var used = false

    override fun intercept(chain: XposedInterface.Chain): Any? {
        val location = chain.thisObject as Location
        if (!location.isMock) return chain.proceed()
        if (!used) {
            guard.arm()
            used = true
        }
        return chain.proceedWith(Location(location).apply { isMock = false })
    }
}
