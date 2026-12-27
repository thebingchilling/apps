package app.quartz.bridge

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.os.HandlerThread
import android.os.Looper
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.HookBuilder
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import java.lang.reflect.Executable
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** Starts the module the way Vector does, down to the answer its status screen gets. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 35], manifest = Config.NONE)
class ModuleTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val hooked = mutableListOf<Executable>()
    private var failAt = Int.MAX_VALUE
    private var unhooked = 0

    private inline fun <reified T> fake(crossinline answer: (String, Array<out Any?>) -> Any?): T =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(T::class.java)) { self, method, args ->
            if (method.returnType == T::class.java) self else answer(method.name, args.orEmpty())
        } as T

    private val framework = fake<XposedInterface> { name, args ->
        if (name != "hook") return@fake null
        fake<HookBuilder> { step, _ ->
            check(step == "intercept")
            if (hooked.size + 1 == failAt) error("refused")
            hooked += args[0] as Executable
            fake<XposedInterface.HookHandle> { call, _ -> if (call == "unhook") unhooked++; null }
        }
    }

    private fun module(process: String = PROCESS) = BridgeModule().apply {
        attachFramework(framework)
        onModuleLoaded(object : ModuleLoadedParam {
            override fun isSystemServer() = false
            override fun getProcessName() = process
        })
    }

    private fun ready(loader: ClassLoader = javaClass.classLoader!!, name: String = TETHERING) =
        fake<PackageReadyParam> { call, _ ->
            when (call) {
                "getPackageName" -> name
                "getClassLoader" -> loader
                "getApplicationInfo" -> ApplicationInfo().apply {
                    processName = PROCESS
                    deviceProtectedDataDir = folder.root.path
                }
                else -> null
            }
        }

    private fun state(): String? {
        ShadowLooper.shadowMainLooper().idle()
        Thread.getAllStackTraces().keys.filterIsInstance<HandlerThread>()
            .filter { it.name == "QuartzBridge" }.forEach { shadowOf(it.looper).idle() }
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions(Ping.PERMISSION)
        var extras: Bundle? = null
        val result = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (resultCode == Ping.ANSWERED) extras = getResultExtras(true)
            }
        }
        context.sendOrderedBroadcast(
            Intent(Ping.ACTION), null, result, null, Activity.RESULT_CANCELED, null, null,
        )
        Thread.getAllStackTraces().keys.filterIsInstance<HandlerThread>()
            .filter { it.name == "QuartzBridge" }.forEach { shadowOf(it.looper).idle() }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(BuildConfig.VERSION_CODE, extras?.getInt(Ping.VERSION))
        return extras?.getString(Feature.HOTSPOT.key)
    }

    @Test
    fun `Vector announcing the package again changes nothing`() {
        module().apply {
            onPackageReady(ready(loader = object : ClassLoader(null) {}))
            repeat(3) { onPackageReady(ready()) }
        }
        assertEquals(2, hooked.size)
        assertEquals("ON", state())
    }

    @Test
    fun `other packages and processes are left alone`() {
        module().onPackageReady(ready(name = "com.android.networkstack"))
        module(process = "com.android.settings").onPackageReady(ready())
        assertTrue(hooked.isEmpty())
    }

    @Test
    fun `a crash keeps the hooks out until the phone reboots`() {
        folder.root.resolve("quartz_bridge").writeText(Guard.bootId())
        module().onPackageReady(ready())
        assertTrue(hooked.isEmpty())
        assertEquals("CRASHED", state())
    }

    @Test
    fun `one hook refused takes the other out again`() {
        failAt = 2
        module().onPackageReady(ready())
        assertEquals(1, unhooked)
        assertEquals("FAILED", state())
    }

    private companion object {
        const val PROCESS = "com.android.networkstack.process"
        const val TETHERING = "com.android.networkstack.tethering"
    }
}
